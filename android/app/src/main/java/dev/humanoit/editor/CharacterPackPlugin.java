package dev.humanoit.editor;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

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
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

@CapacitorPlugin(name = "CharacterPack")
public class CharacterPackPlugin extends Plugin {
    private static volatile Map<String, CharacterPackStore.ManifestEntry> cachedEntries;
    private static volatile long cachedManifestModified = -1L;
    private static volatile long cachedManifestLength = -1L;

    static File characterDir(Context context) {
        return new File(context.getFilesDir(), "character");
    }

    static File libraryDir(Context context) {
        return new File(context.getFilesDir(), "library");
    }

    static synchronized Map<String, CharacterPackStore.ManifestEntry> getCachedEntries(Context context) {
        File manifestFile = new File(characterDir(context), "manifest.json");
        if (!manifestFile.isFile()) {
            return null;
        }
        long mod = manifestFile.lastModified();
        long len = manifestFile.length();
        if (cachedEntries == null || cachedManifestModified != mod || cachedManifestLength != len) {
            cachedEntries = readEntries(manifestFile);
            cachedManifestModified = mod;
            cachedManifestLength = len;
        }
        return cachedEntries;
    }

    static synchronized File resolveLocalFile(Context context, String name) {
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
        cachedManifestLength = -1L;
    }

    private static final class BackupInfo {
        final boolean exists;
        final String displayPath;
        final long bytes;

        BackupInfo(boolean exists, String displayPath, long bytes) {
            this.exists = exists;
            this.displayPath = displayPath;
            this.bytes = bytes;
        }
    }

    private static String downloadsRelativePath() {
        return Environment.DIRECTORY_DOWNLOADS + "/" + CharacterPackStore.BACKUP_SUBDIR + "/";
    }

    private static String downloadsDisplayPath() {
        return "/storage/emulated/0/" + downloadsRelativePath() + CharacterPackStore.BACKUP_ZIP_NAME;
    }

    private static BackupInfo findExistingBackup(Context context) {
        String display = downloadsDisplayPath();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String[] projection = new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE};
            String selection = MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + "=?";
            String[] args = new String[]{downloadsRelativePath(), CharacterPackStore.BACKUP_ZIP_NAME};
            try (Cursor cursor = resolver.query(collection, projection, selection, args, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    long size = cursor.getLong(1);
                    if (size > 0) {
                        return new BackupInfo(true, display, size);
                    }
                }
            } catch (Exception ignored) {
            }
            return new BackupInfo(false, display, 0);
        }
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                CharacterPackStore.BACKUP_SUBDIR);
        File file = new File(dir, CharacterPackStore.BACKUP_ZIP_NAME);
        if (file.isFile() && file.length() > 0) {
            return new BackupInfo(true, file.getAbsolutePath(), file.length());
        }
        return new BackupInfo(false, file.getAbsolutePath(), 0);
    }

    /**
     * Exports a verified, uncompressed (STORED) ZIP containing manifest.json and every
     * character file to public Downloads/Humanoit/humanoit-character-pack.zip so the
     * user can see it in Samsung My Files / Google Files / USB and re-import it offline
     * with "Import local .zip". Re-reads the saved ZIP to verify integrity before returning.
     */
    private static BackupInfo exportBackupZipToDownloads(
            Context context,
            File charDir,
            String rawManifest,
            Map<String, CharacterPackStore.ManifestEntry> entries
    ) throws Exception {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver resolver = context.getContentResolver();
            Uri collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            String relPath = downloadsRelativePath();

            // Replace any previous backup copy created by this app so Android doesn't create "(1).zip".
            try {
                resolver.delete(
                        collection,
                        MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                        new String[]{relPath, CharacterPackStore.BACKUP_ZIP_NAME}
                );
            } catch (Exception ignored) {
            }

            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, CharacterPackStore.BACKUP_ZIP_NAME);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);

            Uri itemUri = resolver.insert(collection, values);
            if (itemUri == null) {
                throw new IllegalStateException("Android MediaStore refused to create " + downloadsDisplayPath());
            }
            try {
                long written;
                try (OutputStream out = resolver.openOutputStream(itemUri, "w")) {
                    if (out == null) {
                        throw new IllegalStateException("Could not open output stream for " + downloadsDisplayPath());
                    }
                    written = CharacterPackStore.writeVerifiedZip(charDir, rawManifest, entries, out);
                    out.flush();
                }

                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                resolver.update(itemUri, done, null, null);

                // Re-open the public file and verify manifest.json + every SHA-256 entry reads back intact.
                try (InputStream verifyIn = resolver.openInputStream(itemUri)) {
                    if (!CharacterPackStore.verifyZipContainsPack(verifyIn, entries)) {
                        throw new IllegalStateException("Saved backup ZIP failed read-back verification.");
                    }
                }
                return new BackupInfo(true, downloadsDisplayPath(), written);
            } catch (Exception e) {
                try {
                    resolver.delete(itemUri, null, null);
                } catch (Exception ignored) {
                }
                throw e;
            }
        }

        // Android 8-9 (API 26-28) legacy public Downloads folder.
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                CharacterPackStore.BACKUP_SUBDIR);
        CharacterPackStore.ensureDir(dir);
        File part = new File(dir, CharacterPackStore.BACKUP_ZIP_NAME + ".part");
        File dest = new File(dir, CharacterPackStore.BACKUP_ZIP_NAME);
        long written;
        try {
            try (FileOutputStream out = new FileOutputStream(part)) {
                written = CharacterPackStore.writeVerifiedZip(charDir, rawManifest, entries, out);
                out.flush();
                out.getFD().sync();
            }
            try (FileInputStream verifyIn = new FileInputStream(part)) {
                if (!CharacterPackStore.verifyZipContainsPack(verifyIn, entries)) {
                    throw new IllegalStateException("Saved backup ZIP failed read-back verification.");
                }
            }
            CharacterPackStore.atomicReplace(part, dest);
            return new BackupInfo(true, dest.getAbsolutePath(), written);
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        }
    }

    @PluginMethod
    public void getStatus(PluginCall call) {
        getBridge().execute(() -> {
            File dir = characterDir(getContext());
            File manifest = new File(dir, "manifest.json");
            boolean hasManifest = manifest.isFile();
            boolean accepted = CharacterPackStore.isTermsAccepted(dir);
            int missingCount = 0;
            int totalCount = 0;
            long cachedBytes = 0;
            long totalBytes = 0;
            String revision = null;
            if (hasManifest) {
                try (FileInputStream in = new FileInputStream(manifest)) {
                    String raw = CharacterPackStore.readUtf8Bounded(in, CharacterPackStore.MAX_MANIFEST_BYTES);
                    revision = CharacterPackStore.extractRevision(raw);
                    Map<String, CharacterPackStore.ManifestEntry> entries = parseManifestEntries(raw);
                    Map<String, CharacterPackStore.ManifestEntry> unique = CharacterPackStore.deduplicateEntries(entries);
                    totalCount = unique.size();
                    for (CharacterPackStore.ManifestEntry e : unique.values()) {
                        totalBytes += e.bytes;
                        File f = new File(dir, e.sha256);
                        if (f.isFile() && f.length() == e.bytes) {
                            cachedBytes += f.length();
                        } else {
                            missingCount++;
                        }
                    }
                } catch (Exception ignored) {
                }
            }
            BackupInfo backup = findExistingBackup(getContext());
            JSObject ret = new JSObject();
            ret.put("installed", hasManifest && totalCount > 0 && missingCount == 0);
            ret.put("hasManifest", hasManifest);
            ret.put("accepted", accepted);
            ret.put("totalCount", totalCount);
            ret.put("missingCount", missingCount);
            ret.put("cachedBytes", cachedBytes);
            ret.put("totalBytes", totalBytes);
            ret.put("revision", revision);
            ret.put("path", dir.getAbsolutePath());
            ret.put("cachePath", dir.getAbsolutePath());
            ret.put("backupExists", backup.exists);
            ret.put("backupPath", backup.displayPath);
            ret.put("backupBytes", backup.bytes);
            call.resolve(ret);
        });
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
                ret.put("sha256", expectedSha);
                ret.put("path", new File(dir, expectedSha).getAbsolutePath());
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
        final boolean exportBackup = !Boolean.FALSE.equals(call.getBoolean("exportBackup", true));
        getBridge().execute(() -> {
            try {
                Map<String, CharacterPackStore.ManifestEntry> entries = parseManifestEntries(content);
                if (entries.isEmpty()) {
                    call.reject("Manifest validation failed.");
                    return;
                }
                File dir = characterDir(getContext());
                // Strictly verify every single file's existence, byte size, and SHA-256 on disk
                // BEFORE marking the download complete or persisting manifest.json.
                CharacterPackStore.VerificationResult verify = CharacterPackStore.verifyPackOnDisk(dir, entries);
                if (!verify.ok) {
                    call.reject("Verification failed (" + verify.verifiedFiles + "/" + verify.totalFiles
                            + " verified). Missing or corrupt: " + String.join(", ", verify.missingOrCorrupt));
                    return;
                }

                CharacterPackStore.saveManifestAtomically(dir, content);
                CharacterPackStore.markTermsAccepted(dir);
                invalidateIndex();

                BackupInfo backup = new BackupInfo(false, downloadsDisplayPath(), 0);
                String backupError = null;
                if (exportBackup) {
                    try {
                        backup = exportBackupZipToDownloads(getContext(), dir, content, entries);
                    } catch (Exception e) {
                        backupError = e.getMessage();
                    }
                }

                JSObject ret = new JSObject();
                ret.put("verified", true);
                ret.put("fileCount", verify.verifiedFiles);
                ret.put("totalBytes", verify.verifiedBytes);
                ret.put("cachePath", dir.getAbsolutePath());
                ret.put("backupSaved", backup.exists);
                ret.put("backupPath", backup.displayPath);
                ret.put("backupBytes", backup.bytes);
                if (backupError != null) {
                    ret.put("backupError", backupError);
                }
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Could not verify and save manifest: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void verifyAndExport(PluginCall call) {
        getBridge().execute(() -> {
            try {
                File dir = characterDir(getContext());
                File manifest = new File(dir, "manifest.json");
                if (!manifest.isFile()) {
                    call.reject("No installed character manifest found.");
                    return;
                }
                String raw;
                try (FileInputStream in = new FileInputStream(manifest)) {
                    raw = CharacterPackStore.readUtf8Bounded(in, CharacterPackStore.MAX_MANIFEST_BYTES);
                }
                Map<String, CharacterPackStore.ManifestEntry> entries = parseManifestEntries(raw);
                CharacterPackStore.VerificationResult verify = CharacterPackStore.verifyPackOnDisk(dir, entries);
                if (!verify.ok) {
                    call.reject("Verification failed (" + verify.verifiedFiles + "/" + verify.totalFiles
                            + "). Missing or corrupt: " + String.join(", ", verify.missingOrCorrupt));
                    return;
                }
                BackupInfo backup = exportBackupZipToDownloads(getContext(), dir, raw, entries);
                JSObject ret = new JSObject();
                ret.put("verified", true);
                ret.put("fileCount", verify.verifiedFiles);
                ret.put("totalBytes", verify.verifiedBytes);
                ret.put("cachePath", dir.getAbsolutePath());
                ret.put("backupSaved", backup.exists);
                ret.put("backupPath", backup.displayPath);
                ret.put("backupBytes", backup.bytes);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Export failed: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void pickAndImportZip(PluginCall call) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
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
            try {
                File dir = characterDir(getContext());
                int extracted;
                try (InputStream rawIn = getContext().getContentResolver().openInputStream(pickedUri)) {
                    extracted = CharacterPackStore.importZipStream(
                            rawIn,
                            dir,
                            raw -> {
                                Map<String, CharacterPackStore.ManifestEntry> map = parseManifestEntries(raw);
                                return map.isEmpty() ? null : map;
                            }
                    );
                }
                invalidateIndex();
                File manifest = new File(dir, "manifest.json");
                Map<String, CharacterPackStore.ManifestEntry> entries = readEntries(manifest);
                CharacterPackStore.VerificationResult verify = CharacterPackStore.verifyPackOnDisk(dir, entries);
                if (!verify.ok) {
                    call.reject("Import verification failed (" + verify.verifiedFiles + "/" + verify.totalFiles
                            + "). Missing or corrupt: " + String.join(", ", verify.missingOrCorrupt));
                    return;
                }
                BackupInfo backup = findExistingBackup(getContext());
                JSObject ret = new JSObject();
                ret.put("cancelled", false);
                ret.put("extracted", extracted);
                ret.put("verified", true);
                ret.put("fileCount", verify.verifiedFiles);
                ret.put("totalBytes", verify.verifiedBytes);
                ret.put("cachePath", dir.getAbsolutePath());
                ret.put("backupExists", backup.exists);
                ret.put("backupPath", backup.displayPath);
                ret.put("backupBytes", backup.bytes);
                call.resolve(ret);
            } catch (Exception e) {
                call.reject("Import failed: " + e.getMessage());
            }
        });
    }
}
