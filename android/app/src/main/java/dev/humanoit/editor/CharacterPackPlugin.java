package dev.humanoit.editor;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;

import androidx.activity.result.ActivityResult;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@CapacitorPlugin(name = "CharacterPack")
public class CharacterPackPlugin extends Plugin {
    private static final int BUFFER_SIZE = 65536;
    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private static volatile Map<String, String> cachedNameToHash;
    private static volatile long cachedManifestModified = -1L;

    static File characterDir(android.content.Context context) {
        return new File(context.getFilesDir(), "character");
    }

    static synchronized File resolveLocalFile(android.content.Context context, String name) {
        if (name == null || name.isEmpty() || name.contains("..") || name.startsWith("/") || name.contains("\\")) {
            return null;
        }
        File dir = characterDir(context);
        if ("manifest.json".equals(name)) {
            File manifest = new File(dir, "manifest.json");
            return manifest.isFile() ? manifest : null;
        }
        if (SHA256_HEX.matcher(name).matches()) {
            File direct = new File(dir, name);
            return direct.isFile() ? direct : null;
        }
        File manifestFile = new File(dir, "manifest.json");
        if (!manifestFile.isFile()) {
            return null;
        }
        long mod = manifestFile.lastModified();
        if (cachedNameToHash == null || cachedManifestModified != mod) {
            cachedNameToHash = readNameToHash(manifestFile);
            cachedManifestModified = mod;
        }
        String hash = cachedNameToHash.get(name);
        if (hash == null || !SHA256_HEX.matcher(hash).matches()) {
            return null;
        }
        File target = new File(dir, hash);
        return target.isFile() ? target : null;
    }

    static Map<String, String> readNameToHash(File manifestFile) {
        Map<String, String> map = new HashMap<>();
        try (FileInputStream in = new FileInputStream(manifestFile)) {
            String raw = readUtf8Bounded(in, MAX_MANIFEST_BYTES);
            parseManifestMap(raw, map);
        } catch (Exception ignored) {
        }
        return map;
    }

    static void parseManifestMap(String raw, Map<String, String> map) {
        try {
            JSONObject root = new JSONObject(raw);
            if (root.optInt("version", -1) != 1) {
                return;
            }
            JSONObject files = root.optJSONObject("files");
            if (files == null) {
                return;
            }
            Iterator<String> keys = files.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = files.optJSONObject(key);
                if (entry == null) continue;
                String sha = entry.optString("sha256", "");
                if (SHA256_HEX.matcher(sha).matches()) {
                    map.put(key, sha);
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static synchronized void invalidateIndex() {
        cachedNameToHash = null;
        cachedManifestModified = -1L;
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        File dir = characterDir(getContext());
        File manifest = new File(dir, "manifest.json");
        JSObject ret = new JSObject();
        ret.put("installed", manifest.isFile());
        ret.put("path", dir.getAbsolutePath());
        call.resolve(ret);
    }

    @PluginMethod
    public void fetchManifest(PluginCall call) {
        String urlString = call.getString("url");
        if (urlString == null || (!urlString.startsWith("https://") && !urlString.startsWith("http://"))) {
            call.reject("Invalid manifest URL.");
            return;
        }
        getBridge().execute(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlString).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setInstanceFollowRedirects(true);
                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    call.reject("Manifest download failed (HTTP " + code + ").");
                    return;
                }
                String content;
                try (InputStream in = new BufferedInputStream(conn.getInputStream())) {
                    content = readUtf8Bounded(in, MAX_MANIFEST_BYTES);
                }
                JSObject ret = new JSObject();
                ret.put("content", content);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Could not fetch manifest: " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    @PluginMethod
    public void downloadFile(PluginCall call) {
        String urlString = call.getString("url");
        String name = call.getString("name");
        String expectedSha = call.getString("sha256");
        Long expectedBytes = call.getLong("bytes");
        if (urlString == null || (!urlString.startsWith("https://") && !urlString.startsWith("http://"))
                || name == null || !SHA256_HEX.matcher(name).matches()
                || expectedSha == null || !SHA256_HEX.matcher(expectedSha).matches()
                || expectedBytes == null || expectedBytes <= 0) {
            call.reject("Invalid download parameters.");
            return;
        }
        getBridge().execute(() -> {
            File dir = characterDir(getContext());
            if (!dir.exists() && !dir.mkdirs()) {
                call.reject("Could not create offline storage directory.");
                return;
            }
            File dest = new File(dir, name);
            if (matchesFile(dest, expectedBytes, expectedSha)) {
                JSObject ret = new JSObject();
                ret.put("kept", true);
                call.resolve(ret);
                return;
            }
            File part = new File(dir, name + ".part");
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlString).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(90000);
                conn.setInstanceFollowRedirects(true);
                int code = conn.getResponseCode();
                if (code != HttpURLConnection.HTTP_OK) {
                    call.reject("Download failed for " + name + " (HTTP " + code + ").");
                    return;
                }
                MessageDigest digest = MessageDigest.getInstance("SHA-256");
                byte[] buffer = new byte[BUFFER_SIZE];
                long total = 0;
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream out = new FileOutputStream(part)) {
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        total += n;
                        if (total > expectedBytes) {
                            throw new IllegalStateException("File exceeded expected size.");
                        }
                        digest.update(buffer, 0, n);
                        out.write(buffer, 0, n);
                    }
                    out.flush();
                }
                String actualSha = toHex(digest.digest());
                if (total != expectedBytes || !expectedSha.equals(actualSha)) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    call.reject("Integrity check failed for " + name + ".");
                    return;
                }
                if (dest.exists()) {
                    //noinspection ResultOfMethodCallIgnored
                    dest.delete();
                }
                if (!part.renameTo(dest)) {
                    //noinspection ResultOfMethodCallIgnored
                    part.delete();
                    call.reject("Could not save " + name + ".");
                    return;
                }
                JSObject ret = new JSObject();
                ret.put("kept", false);
                ret.put("bytes", total);
                call.resolve(ret);
            } catch (Exception e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                call.reject("Download error: " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    @PluginMethod
    public void saveManifest(PluginCall call) {
        String content = call.getString("content");
        if (content == null || content.isEmpty() || content.length() > MAX_MANIFEST_BYTES) {
            call.reject("Invalid manifest content.");
            return;
        }
        try {
            JSONObject parsed = new JSONObject(content);
            if (parsed.optInt("version", -1) != 1 || parsed.optJSONObject("files") == null
                    || !SHA256_HEX.matcher(parsed.optString("revision", "")).matches()) {
                call.reject("Manifest validation failed.");
                return;
            }
            File dir = characterDir(getContext());
            if (!dir.exists() && !dir.mkdirs()) {
                call.reject("Could not create offline storage directory.");
                return;
            }
            File part = new File(dir, "manifest.json.part");
            File dest = new File(dir, "manifest.json");
            try (FileOutputStream out = new FileOutputStream(part)) {
                out.write(content.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            if (dest.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dest.delete();
            }
            if (!part.renameTo(dest)) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                call.reject("Could not save manifest.json.");
                return;
            }
            invalidateIndex();
            call.resolve();
        } catch (Exception e) {
            call.reject("Could not save manifest: " + e.getMessage());
        }
    }

    @PluginMethod
    public void pickAndImportZip(PluginCall call) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/zip", "application/x-zip-compressed", "application/octet-stream"});
        startActivityForResult(call, intent, "handleZipPicked");
    }

    @ActivityCallback
    private void handleZipPicked(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null || result.getData().getData() == null) {
            JSObject ret = new JSObject();
            ret.put("cancelled", true);
            call.resolve(ret);
            return;
        }
        Uri uri = result.getData().getData();
        getBridge().execute(() -> importZipStream(uri, call));
    }

    private void importZipStream(Uri uri, PluginCall call) {
        File dir = characterDir(getContext());
        if (!dir.exists() && !dir.mkdirs()) {
            call.reject("Could not create offline storage directory.");
            return;
        }
        File tempDir = new File(dir, ".import-tmp");
        deleteRecursive(tempDir);
        if (!tempDir.mkdirs()) {
            call.reject("Could not create temporary import directory.");
            return;
        }
        try {
            String rawManifest = null;
            byte[] buffer = new byte[BUFFER_SIZE];
            int extracted = 0;
            try (InputStream rawIn = getContext().getContentResolver().openInputStream(uri);
                 ZipInputStream zin = new ZipInputStream(new BufferedInputStream(rawIn))) {
                ZipEntry entry;
                while ((entry = zin.getNextEntry()) != null) {
                    if (entry.isDirectory()) continue;
                    String entryName = entry.getName().replace('\\', '/');
                    if (entryName.contains("..") || entryName.startsWith("/")) {
                        throw new IllegalArgumentException("Unsafe ZIP entry: " + entryName);
                    }
                    String base = entryName.substring(entryName.lastIndexOf('/') + 1);
                    if ("manifest.json".equals(base)) {
                        rawManifest = readUtf8Bounded(zin, MAX_MANIFEST_BYTES);
                    } else if (SHA256_HEX.matcher(base).matches()) {
                        File outFile = new File(tempDir, base);
                        MessageDigest md = MessageDigest.getInstance("SHA-256");
                        try (FileOutputStream out = new FileOutputStream(outFile)) {
                            int n;
                            while ((n = zin.read(buffer)) != -1) {
                                md.update(buffer, 0, n);
                                out.write(buffer, 0, n);
                            }
                            out.flush();
                        }
                        if (!base.equals(toHex(md.digest()))) {
                            throw new IllegalStateException("Checksum mismatch for " + base);
                        }
                        extracted++;
                    }
                    zin.closeEntry();
                }
            }
            if (rawManifest == null) {
                throw new IllegalArgumentException("ZIP does not contain character manifest.json.");
            }
            JSONObject manifest = new JSONObject(rawManifest);
            JSONObject files = manifest.optJSONObject("files");
            if (manifest.optInt("version", -1) != 1 || files == null
                    || !SHA256_HEX.matcher(manifest.optString("revision", "")).matches()) {
                throw new IllegalArgumentException("Invalid character manifest.json in ZIP.");
            }
            Iterator<String> keys = files.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject e = files.getJSONObject(k);
                String sha = e.getString("sha256");
                long bytes = e.getLong("bytes");
                File staged = new File(tempDir, sha);
                File existing = new File(dir, sha);
                if (!matchesFile(staged, bytes, sha) && !matchesFile(existing, bytes, sha)) {
                    throw new IllegalStateException("Missing or invalid file in ZIP: " + k);
                }
                if (staged.isFile()) {
                    if (existing.exists()) {
                        //noinspection ResultOfMethodCallIgnored
                        existing.delete();
                    }
                    if (!staged.renameTo(existing)) {
                        throw new IllegalStateException("Could not move " + k);
                    }
                }
            }
            File manifestPart = new File(dir, "manifest.json.part");
            File manifestDest = new File(dir, "manifest.json");
            try (FileOutputStream out = new FileOutputStream(manifestPart)) {
                out.write(rawManifest.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            if (manifestDest.exists()) {
                //noinspection ResultOfMethodCallIgnored
                manifestDest.delete();
            }
            if (!manifestPart.renameTo(manifestDest)) {
                throw new IllegalStateException("Could not finalize manifest.json.");
            }
            invalidateIndex();
            JSObject ret = new JSObject();
            ret.put("cancelled", false);
            ret.put("extracted", extracted);
            call.resolve(ret);
        } catch (Exception e) {
            call.reject("Import failed: " + e.getMessage());
        } finally {
            deleteRecursive(tempDir);
        }
    }

    private static boolean matchesFile(File file, long expectedBytes, String expectedSha) {
        if (!file.isFile() || file.length() != expectedBytes) return false;
        try (FileInputStream in = new FileInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[BUFFER_SIZE];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            return expectedSha.equals(toHex(md.digest()));
        } catch (Exception e) {
            return false;
        }
    }

    private static String readUtf8Bounded(InputStream in, int maxBytes) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) throw new IllegalStateException("Manifest too large.");
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String toHex(byte[] bytes) {
        char[] hex = new char[bytes.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            hex[i * 2] = digits[v >>> 4];
            hex[i * 2 + 1] = digits[v & 0x0F];
        }
        return new String(hex);
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
