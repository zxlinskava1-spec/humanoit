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

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

@CapacitorPlugin(name = "CharacterPack")
public class CharacterPackPlugin extends Plugin {
    private static volatile Map<String, CharacterPackStore.ManifestEntry> cachedEntries;
    private static volatile long cachedManifestModified = -1L;

    static File characterDir(android.content.Context context) {
        return new File(context.getFilesDir(), "character");
    }

    static File libraryDir(android.content.Context context) {
        return new File(context.getFilesDir(), "library");
    }

    static synchronized Map<String, CharacterPackStore.ManifestEntry> getCachedEntries(android.content.Context context) {
        File manifestFile = new File(characterDir(context), "manifest.json");
        if (!manifestFile.isFile()) {
            return null;
        }
        long mod = manifestFile.lastModified();
        if (cachedEntries == null || cachedManifestModified != mod) {
            cachedEntries = readEntries(manifestFile);
            cachedManifestModified = mod;
        }
        return cachedEntries;
    }

    static synchronized File resolveLocalFile(android.content.Context context, String name) {
        if (!CharacterPackStore.isSafeKey(name)) {
            return null;
        }
        File dir = characterDir(context);
        if ("manifest.json".equals(name)) {
            File manifest = new File(dir, "manifest.json");
            return manifest.isFile() ? manifest : null;
        }
        if (CharacterPackStore.isValidSha256(name)) {
            File direct = new File(dir, name);
            return direct.isFile() ? direct : null;
        }
        Map<String, CharacterPackStore.ManifestEntry> entries = getCachedEntries(context);
        if (entries == null) {
            return null;
        }
        CharacterPackStore.ManifestEntry entry = entries.get(name);
        if (entry == null || !CharacterPackStore.isValidSha256(entry.sha256)) {
            return null;
        }
        File target = new File(dir, entry.sha256);
        return target.isFile() ? target : null;
    }

    static synchronized boolean isPackComplete(android.content.Context context) {
        Map<String, CharacterPackStore.ManifestEntry> entries = getCachedEntries(context);
        if (entries == null || entries.isEmpty()) return false;
        File dir = characterDir(context);
        for (CharacterPackStore.ManifestEntry e : entries.values()) {
            File f = new File(dir, e.sha256);
            if (!f.isFile() || f.length() != e.bytes) return false;
        }
        return true;
    }

    static Map<String, CharacterPackStore.ManifestEntry> readEntries(File manifestFile) {
        try (FileInputStream in = new FileInputStream(manifestFile)) {
            String raw = CharacterPackStore.readUtf8Bounded(in, CharacterPackStore.MAX_MANIFEST_BYTES);
            return parseManifestEntries(raw);
        } catch (Exception ignored) {
            return new HashMap<>();
        }
    }

    static Map<String, CharacterPackStore.ManifestEntry> parseManifestEntries(String raw) {
        Map<String, CharacterPackStore.ManifestEntry> map = new HashMap<>();
        try {
            JSONObject root = new JSONObject(raw);
            if (root.optInt("version", -1) != 1) {
                return map;
            }
            if (!CharacterPackStore.isValidSha256(root.optString("revision", ""))) {
                return map;
            }
            JSONObject files = root.optJSONObject("files");
            if (files == null) {
                return map;
            }
            Iterator<String> keys = files.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject entry = files.optJSONObject(key);
                if (entry == null) continue;
                String sha = entry.optString("sha256", "");
                Long bytes = CharacterPackStore.parsePositiveLong(entry.opt("bytes"));
                if (CharacterPackStore.isValidSha256(sha) && bytes != null) {
                    map.put(key, new CharacterPackStore.ManifestEntry(key, sha, bytes));
                }
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    static void parseManifestMap(String raw, Map<String, String> map) {
        Map<String, CharacterPackStore.ManifestEntry> parsed = parseManifestEntries(raw);
        for (Map.Entry<String, CharacterPackStore.ManifestEntry> e : parsed.entrySet()) {
            map.put(e.getKey(), e.getValue().sha256);
        }
    }

    static synchronized void invalidateIndex() {
        cachedEntries = null;
        cachedManifestModified = -1L;
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        File dir = characterDir(getContext());
        File manifest = new File(dir, "manifest.json");
        boolean hasManifest = manifest.isFile();
        boolean accepted = CharacterPackStore.isTermsAccepted(dir);
        int missingCount = 0;
        int totalCount = 0;
        long cachedBytes = 0;
        if (hasManifest) {
            Map<String, CharacterPackStore.ManifestEntry> entries = getCachedEntries(getContext());
            if (entries != null) {
                Map<String, CharacterPackStore.ManifestEntry> unique = CharacterPackStore.deduplicateEntries(entries);
                totalCount = unique.size();
                for (CharacterPackStore.ManifestEntry e : unique.values()) {
                    File f = new File(dir, e.sha256);
                    if (f.isFile() && f.length() == e.bytes) {
                        cachedBytes += f.length();
                    } else {
                        missingCount++;
                    }
                }
            }
        }
        JSObject ret = new JSObject();
        ret.put("installed", hasManifest && totalCount > 0 && missingCount == 0);
        ret.put("hasManifest", hasManifest);
        ret.put("accepted", accepted);
        ret.put("totalCount", totalCount);
        ret.put("missingCount", missingCount);
        ret.put("cachedBytes", cachedBytes);
        ret.put("path", dir.getAbsolutePath());
        call.resolve(ret);
    }

    @PluginMethod
    public void fetchManifest(PluginCall call) {
        String urlString = call.getString("url");
        if (!CharacterPackStore.isAllowedUrl(urlString)) {
            call.reject("Invalid manifest URL.");
            return;
        }
        getBridge().execute(() -> {
            try {
                String content = CharacterPackStore.fetchUtf8(
                        urlString, CharacterPackStore.MAX_MANIFEST_BYTES, 15000, 30000);
                // Mark user acceptance once they explicitly initiate download from the setup dialog.
                if (Boolean.TRUE.equals(call.getBoolean("acceptTerms", false))) {
                    CharacterPackStore.markTermsAccepted(characterDir(getContext()));
                }
                JSObject ret = new JSObject();
                ret.put("content", content);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Could not fetch manifest: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void downloadFile(PluginCall call) {
        String urlString = call.getString("url");
        String name = call.getString("name");
        String expectedSha = call.getString("sha256");
        // Read via parsePositiveLong so Capacitor 7 accepts JSON integers (< 2^31)
        // that org.json parses as Integer instead of Long.
        Long expectedBytes = CharacterPackStore.parsePositiveLong(call.getData().opt("bytes"));
        if (!CharacterPackStore.isAllowedUrl(urlString)
                || !CharacterPackStore.isValidSha256(name)
                || !CharacterPackStore.isValidSha256(expectedSha)
                || expectedBytes == null
                || !name.equals(expectedSha)) {
            call.reject("Invalid download parameters (url=" + (urlString != null)
                    + ", name=" + (name != null)
                    + ", sha256=" + (expectedSha != null)
                    + ", bytes=" + call.getData().opt("bytes") + ").");
            return;
        }
        final long bytes = expectedBytes;
        getBridge().execute(() -> {
            try {
                File dir = characterDir(getContext());
                boolean kept = CharacterPackStore.downloadVerifiedFile(
                        urlString, dir, expectedSha, bytes, 15000, 90000);
                JSObject ret = new JSObject();
                ret.put("kept", kept);
                ret.put("bytes", bytes);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Download error: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void saveManifest(PluginCall call) {
        String content = call.getString("content");
        if (content == null || content.isEmpty() || content.length() > CharacterPackStore.MAX_MANIFEST_BYTES) {
            call.reject("Invalid manifest content.");
            return;
        }
        try {
            Map<String, CharacterPackStore.ManifestEntry> entries = parseManifestEntries(content);
            if (entries.isEmpty()) {
                call.reject("Manifest validation failed.");
                return;
            }
            File dir = characterDir(getContext());
            CharacterPackStore.saveManifestAtomically(dir, content);
            CharacterPackStore.markTermsAccepted(dir);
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
        // Use */* with EXTRA_MIME_TYPES so Android 13-16 file pickers always show .zip files
        // even when a provider reports an unexpected MIME type.
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/zip",
                "application/x-zip-compressed",
                "application/x-zip",
                "multipart/x-zip",
                "application/octet-stream"
        });
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivityForResult(call, intent, "handleZipPicked");
        } catch (Exception e) {
            // Fallback without MIME filter if a custom provider rejects EXTRA_MIME_TYPES.
            try {
                Intent fallback = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                fallback.addCategory(Intent.CATEGORY_OPENABLE);
                fallback.setType("*/*");
                fallback.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(call, fallback, "handleZipPicked");
            } catch (Exception err) {
                call.reject("Could not open file picker: " + err.getMessage());
            }
        }
    }

    @ActivityCallback
    private void handleZipPicked(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result == null || result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            JSObject ret = new JSObject();
            ret.put("cancelled", true);
            call.resolve(ret);
            return;
        }
        Uri uri = result.getData().getData();
        if (uri == null && result.getData().getClipData() != null && result.getData().getClipData().getItemCount() > 0) {
            uri = result.getData().getClipData().getItemAt(0).getUri();
        }
        if (uri == null) {
            JSObject ret = new JSObject();
            ret.put("cancelled", true);
            call.resolve(ret);
            return;
        }
        final Uri pickedUri = uri;
        getBridge().execute(() -> {
            try (InputStream rawIn = getContext().getContentResolver().openInputStream(pickedUri)) {
                int extracted = CharacterPackStore.importZipStream(
                        rawIn,
                        characterDir(getContext()),
                        raw -> {
                            Map<String, CharacterPackStore.ManifestEntry> map = parseManifestEntries(raw);
                            return map.isEmpty() ? null : map;
                        }
                );
                invalidateIndex();
                JSObject ret = new JSObject();
                ret.put("cancelled", false);
                ret.put("extracted", extracted);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Import failed: " + e.getMessage());
            }
        });
    }
}
