package dev.humanoit.editor;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Pure Java storage, HTTP download, integrity verification, and ZIP import/export
 * logic for Humanoit character and library packs. Kept free of Android APIs
 * so it can be unit-tested directly on the JVM.
 */
final class CharacterPackStore {
    static final int BUFFER_SIZE = 65536;
    static final int MAX_MANIFEST_BYTES = 1024 * 1024;
    static final long MAX_LIBRARY_FILE_BYTES = 128L * 1024L * 1024L;
    static final long MAX_ZIP_ENTRY_BYTES = 128L * 1024L * 1024L;
    static final int MAX_REDIRECTS = 5;
    static final String DEFAULT_CHARACTER_BASE = "https://humanoit.dev/character/";
    static final String DEFAULT_LIBRARY_BASE = "https://humanoit.dev/library/";
    static final String TERMS_MARKER = ".terms-accepted";
    static final String BACKUP_SUBDIR = "Humanoit";
    static final String BACKUP_ZIP_NAME = "humanoit-character-pack.zip";
    static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    private static final Pattern VERSION_1 = Pattern.compile("\"version\"\\s*:\\s*1\\b");
    private static final Pattern REVISION = Pattern.compile("\"revision\"\\s*:\\s*\"([0-9a-f]{64})\"");
    private static final Pattern FILES_OBJ = Pattern.compile("\"files\"\\s*:\\s*\\{");

    private CharacterPackStore() {
    }

    static final class ManifestEntry {
        final String name;
        final String sha256;
        final long bytes;

        ManifestEntry(String name, String sha256, long bytes) {
            this.name = name;
            this.sha256 = sha256;
            this.bytes = bytes;
        }
    }

    /**
     * Parses a positive integer/long passed from Capacitor JS.
     * Capacitor 7's PluginCall.getLong() returns null for JSON integers that
     * org.json parses as Integer, so we accept any exact integral Number or
     * base-10 numeric String.
     */
    static Long parsePositiveLong(Object raw) {
        if (raw == null) return null;
        long value;
        if (raw instanceof Long || raw instanceof Integer || raw instanceof Short || raw instanceof Byte) {
            value = ((Number) raw).longValue();
        } else if (raw instanceof Double || raw instanceof Float) {
            double d = ((Number) raw).doubleValue();
            if (!Double.isFinite(d) || Math.rint(d) != d || d <= 0 || d > Long.MAX_VALUE) {
                return null;
            }
            value = (long) d;
        } else if (raw instanceof Number) {
            double d = ((Number) raw).doubleValue();
            if (!Double.isFinite(d) || Math.rint(d) != d || d <= 0 || d > Long.MAX_VALUE) {
                return null;
            }
            value = (long) d;
        } else if (raw instanceof String) {
            try {
                value = Long.parseLong(((String) raw).trim());
            } catch (NumberFormatException e) {
                return null;
            }
        } else {
            return null;
        }
        return value > 0 ? value : null;
    }

    static boolean isAllowedUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    static boolean isValidSha256(String value) {
        return value != null && SHA256_HEX.matcher(value).matches();
    }

    static boolean isSafeKey(String key) {
        return key != null && !key.isEmpty() && !key.contains("..") && !key.startsWith("/") && !key.contains("\\");
    }

    static boolean isValidManifestShape(String raw) {
        if (raw == null || raw.isEmpty() || raw.length() > MAX_MANIFEST_BYTES) return false;
        return VERSION_1.matcher(raw).find()
                && REVISION.matcher(raw).find()
                && FILES_OBJ.matcher(raw).find();
    }

    static HttpURLConnection openWithRedirects(String urlString, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String current = urlString;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!isAllowedUrl(current)) {
                throw new IOException("Disallowed redirect URL.");
            }
            URL url = new URL(current);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM
                    || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER
                    || code == 307
                    || code == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isEmpty()) {
                    throw new IOException("Redirect without Location header.");
                }
                current = new URL(url, location).toString();
                continue;
            }
            return conn;
        }
        throw new IOException("Too many redirects.");
    }

    static String fetchUtf8(String urlString, int maxBytes, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        HttpURLConnection conn = openWithRedirects(urlString, connectTimeoutMs, readTimeoutMs);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("HTTP " + code);
            }
            try (InputStream in = new BufferedInputStream(conn.getInputStream())) {
                return readUtf8Bounded(in, maxBytes);
            }
        } finally {
            conn.disconnect();
        }
    }

    static boolean downloadVerifiedFile(
            String urlString,
            File dir,
            String sha256,
            long expectedBytes,
            int connectTimeoutMs,
            int readTimeoutMs
    ) throws Exception {
        if (!isAllowedUrl(urlString) || !isValidSha256(sha256) || expectedBytes <= 0) {
            throw new IllegalArgumentException("Invalid download parameters.");
        }
        ensureDir(dir);
        File dest = new File(dir, sha256);
        if (matchesFile(dest, expectedBytes, sha256)) {
            return true; // already cached & verified
        }
        File part = new File(dir, sha256 + ".part-" + Thread.currentThread().getId() + "-" + System.nanoTime());
        HttpURLConnection conn = openWithRedirects(urlString, connectTimeoutMs, readTimeoutMs);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("Download failed for " + sha256 + " (HTTP " + code + ").");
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
                out.getFD().sync();
            }
            String actualSha = toHex(digest.digest());
            if (total != expectedBytes || !sha256.equals(actualSha)) {
                throw new IllegalStateException("Integrity check failed for " + sha256 + " (got " + total + " bytes).");
            }
            atomicReplace(part, dest);
            return false;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    /**
     * Streams an immutable SHA-256-addressed library asset from online storage
     * into app-private cache storage for offline reuse.
     */
    static File fetchAndCacheLibraryObject(File libraryDir, String baseUrl, String sha256) throws Exception {
        if (!isValidSha256(sha256)) return null;
        ensureDir(libraryDir);
        File dest = new File(libraryDir, sha256);
        if (dest.isFile() && dest.length() > 0) {
            return dest;
        }
        String url = (baseUrl.endsWith("/") ? baseUrl : baseUrl + "/") + sha256;
        File part = new File(libraryDir, sha256 + ".part-" + Thread.currentThread().getId() + "-" + System.nanoTime());
        HttpURLConnection conn = openWithRedirects(url, 8000, 90000);
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                return null;
            }
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[BUFFER_SIZE];
            long total = 0;
            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream out = new FileOutputStream(part)) {
                int n;
                while ((n = in.read(buffer)) != -1) {
                    total += n;
                    if (total > MAX_LIBRARY_FILE_BYTES) {
                        throw new IllegalStateException("Library file too large.");
                    }
                    digest.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
                out.flush();
                out.getFD().sync();
            }
            if (total <= 0 || !sha256.equals(toHex(digest.digest()))) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                return null;
            }
            atomicReplace(part, dest);
            return dest;
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    static final class VerificationResult {
        final boolean ok;
        final int totalFiles;
        final int verifiedFiles;
        final long totalBytes;
        final long verifiedBytes;
        final List<String> missingOrCorrupt;

        VerificationResult(
                int totalFiles,
                int verifiedFiles,
                long totalBytes,
                long verifiedBytes,
                List<String> missingOrCorrupt
        ) {
            this.ok = totalFiles > 0 && verifiedFiles == totalFiles && missingOrCorrupt.isEmpty();
            this.totalFiles = totalFiles;
            this.verifiedFiles = verifiedFiles;
            this.totalBytes = totalBytes;
            this.verifiedBytes = verifiedBytes;
            this.missingOrCorrupt = missingOrCorrupt;
        }
    }

    /**
     * Strictly verifies every unique file listed in the manifest exists on disk
     * with exact byte length and matching SHA-256 digest.
     */
    static VerificationResult verifyPackOnDisk(File dir, Map<String, ManifestEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return new VerificationResult(0, 0, 0, 0, Collections.singletonList("manifest.json"));
        }
        Map<String, ManifestEntry> unique = deduplicateEntries(entries);
        int verifiedFiles = 0;
        long totalBytes = 0;
        long verifiedBytes = 0;
        List<String> bad = new ArrayList<>();
        List<String> sortedHashes = new ArrayList<>(unique.keySet());
        Collections.sort(sortedHashes);
        for (String sha : sortedHashes) {
            ManifestEntry e = unique.get(sha);
            totalBytes += e.bytes;
            File file = new File(dir, sha);
            if (matchesFile(file, e.bytes, sha)) {
                verifiedFiles++;
                verifiedBytes += e.bytes;
            } else {
                bad.add(e.name);
            }
        }
        return new VerificationResult(unique.size(), verifiedFiles, totalBytes, verifiedBytes, bad);
    }

    /**
     * Writes a verified, uncompressed (STORED) ZIP archive containing manifest.json
     * plus every unique character file named by its manifest key (e.g. model.json,
     * studio/epic.ao). Uses streaming 64 KB buffers so peak RAM stays minimal.
     */
    static long writeVerifiedZip(
            File dir,
            String rawManifest,
            Map<String, ManifestEntry> entries,
            OutputStream rawOut
    ) throws Exception {
        VerificationResult check = verifyPackOnDisk(dir, entries);
        if (!check.ok) {
            throw new IllegalStateException("Cannot export incomplete pack; missing or invalid: "
                    + String.join(", ", check.missingOrCorrupt));
        }
        byte[] manifestBytes = rawManifest.getBytes(StandardCharsets.UTF_8);
        byte[] buf = new byte[BUFFER_SIZE];
        CountingOutputStream counter = new CountingOutputStream(rawOut);
        try (ZipOutputStream zos = new ZipOutputStream(counter)) {
            zos.setMethod(ZipOutputStream.STORED);
            writeStoredEntry(zos, "manifest.json", manifestBytes);

            // Include every manifest key once (pointing to verified cached bytes).
            // Note: duplicate SHA-256 entries are extremely rare in the character pack;
            // sorting keys gives deterministic ZIP structure.
            List<String> keys = new ArrayList<>(entries.keySet());
            Collections.sort(keys);
            Set<String> writtenHashes = new HashSet<>();
            for (String key : keys) {
                ManifestEntry e = entries.get(key);
                if (!isSafeKey(key) || e == null || writtenHashes.contains(e.sha256)) continue;
                File src = new File(dir, e.sha256);
                long crcValue = computeCrc32(src, e.bytes, buf);
                ZipEntry ze = new ZipEntry(key);
                ze.setMethod(ZipEntry.STORED);
                ze.setSize(e.bytes);
                ze.setCompressedSize(e.bytes);
                ze.setCrc(crcValue);
                zos.putNextEntry(ze);
                try (FileInputStream in = new FileInputStream(src)) {
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        zos.write(buf, 0, n);
                    }
                }
                zos.closeEntry();
                writtenHashes.add(e.sha256);
            }
            zos.finish();
        }
        return counter.bytesWritten;
    }

    /**
     * Re-reads an exported backup ZIP stream and confirms manifest.json and every
     * unique SHA-256 entry listed in expectedEntries is readable and matches size + SHA-256.
     */
    static boolean verifyZipContainsPack(InputStream rawIn, Map<String, ManifestEntry> expectedEntries) throws Exception {
        if (rawIn == null || expectedEntries == null || expectedEntries.isEmpty()) return false;
        Map<String, ManifestEntry> unique = deduplicateEntries(expectedEntries);
        Set<String> verifiedHashes = new HashSet<>();
        boolean sawManifest = false;
        byte[] buf = new byte[BUFFER_SIZE];
        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(rawIn))) {
            ZipEntry entry;
            while ((entry = zin.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    zin.closeEntry();
                    continue;
                }
                String name = entry.getName().replace('\\', '/');
                if ("manifest.json".equals(name)) {
                    String raw = readUtf8Bounded(zin, MAX_MANIFEST_BYTES);
                    sawManifest = isValidManifestShape(raw);
                } else {
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    long size = 0;
                    int n;
                    while ((n = zin.read(buf)) != -1) {
                        size += n;
                        md.update(buf, 0, n);
                    }
                    String sha = toHex(md.digest());
                    ManifestEntry expected = unique.get(sha);
                    if (expected != null && expected.bytes == size) {
                        verifiedHashes.add(sha);
                    }
                }
                zin.closeEntry();
            }
        }
        return sawManifest && verifiedHashes.size() == unique.size();
    }

    private static void writeStoredEntry(ZipOutputStream zos, String name, byte[] bytes) throws IOException {
        CRC32 crc = new CRC32();
        crc.update(bytes);
        ZipEntry ze = new ZipEntry(name);
        ze.setMethod(ZipEntry.STORED);
        ze.setSize(bytes.length);
        ze.setCompressedSize(bytes.length);
        ze.setCrc(crc.getValue());
        zos.putNextEntry(ze);
        zos.write(bytes);
        zos.closeEntry();
    }

    private static long computeCrc32(File file, long expectedBytes, byte[] buf) throws IOException {
        CRC32 crc = new CRC32();
        long total = 0;
        try (FileInputStream in = new FileInputStream(file)) {
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                crc.update(buf, 0, n);
            }
        }
        if (total != expectedBytes) {
            throw new IOException("File size changed while archiving: " + file.getName());
        }
        return crc.getValue();
    }

    private static final class CountingOutputStream extends OutputStream {
        private final OutputStream delegate;
        long bytesWritten = 0;

        CountingOutputStream(OutputStream delegate) {
            this.delegate = delegate;
        }

        @Override
        public void write(int b) throws IOException {
            delegate.write(b);
            bytesWritten++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            delegate.write(b, off, len);
            bytesWritten += len;
        }

        @Override
        public void flush() throws IOException {
            delegate.flush();
        }

        @Override
        public void close() throws IOException {
            delegate.close();
        }
    }

    /**
     * Imports a character pack ZIP stream supporting BOTH layouts:
     *   - SHA-256-addressed entries (<sha256>)
     *   - Human-readable manifest filenames (model.json, studio/epic.ao, etc.)
     * Entries may also live inside a single top-level wrapper directory.
     * manifest.json may appear anywhere in the archive.
     */
    static int importZipStream(
            InputStream rawIn,
            File targetDir,
            ManifestParser parser
    ) throws Exception {
        if (rawIn == null) {
            throw new IllegalArgumentException("Could not open the selected ZIP file.");
        }
        ensureDir(targetDir);
        File tempDir = new File(targetDir, ".import-tmp");
        deleteRecursive(tempDir);
        if (!tempDir.mkdirs()) {
            throw new IOException("Could not create temporary import directory.");
        }
        try {
            String rawManifest = null;
            byte[] buffer = new byte[BUFFER_SIZE];
            int stagedCount = 0;
            int entrySeq = 0;
            int totalEntriesSeen = 0;

            try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(rawIn))) {
                ZipEntry entry;
                while ((entry = zin.getNextEntry()) != null) {
                    totalEntriesSeen++;
                    if (entry.isDirectory()) {
                        zin.closeEntry();
                        continue;
                    }
                    String entryName = entry.getName().replace('\\', '/');
                    if (entryName.contains("..") || entryName.startsWith("/")) {
                        throw new IllegalArgumentException("Unsafe ZIP entry: " + entryName);
                    }
                    if (entryName.startsWith("__MACOSX/") || entryName.endsWith("/.DS_Store") || ".DS_Store".equals(entryName)) {
                        zin.closeEntry();
                        continue;
                    }
                    String base = entryName.substring(entryName.lastIndexOf('/') + 1);
                    if (base.isEmpty()) {
                        zin.closeEntry();
                        continue;
                    }
                    if ("manifest.json".equals(base)) {
                        rawManifest = readUtf8Bounded(zin, MAX_MANIFEST_BYTES);
                        zin.closeEntry();
                        continue;
                    }

                    // Stream any file entry into a temp file while computing its SHA-256.
                    // Indexing by content hash handles both SHA-256-named ZIPs and
                    // filename-named ZIPs regardless of whether manifest.json comes first or last.
                    File rawTmp = new File(tempDir, "entry-" + (entrySeq++) + ".tmp");
                    MessageDigest md = MessageDigest.getInstance("SHA-256");
                    long size = 0;
                    try (FileOutputStream out = new FileOutputStream(rawTmp)) {
                        int n;
                        while ((n = zin.read(buffer)) != -1) {
                            size += n;
                            if (size > MAX_ZIP_ENTRY_BYTES) {
                                throw new IllegalStateException("ZIP entry too large: " + entryName);
                            }
                            md.update(buffer, 0, n);
                            out.write(buffer, 0, n);
                        }
                        out.flush();
                        out.getFD().sync();
                    }
                    String sha = toHex(md.digest());
                    if (isValidSha256(base) && !base.equals(sha)) {
                        //noinspection ResultOfMethodCallIgnored
                        rawTmp.delete();
                        throw new IllegalStateException("Checksum mismatch for " + base);
                    }
                    File hashedFile = new File(tempDir, sha);
                    if (hashedFile.isFile()) {
                        //noinspection ResultOfMethodCallIgnored
                        rawTmp.delete();
                    } else {
                        atomicReplace(rawTmp, hashedFile);
                        stagedCount++;
                    }
                    zin.closeEntry();
                }
            }

            if (totalEntriesSeen == 0) {
                throw new IllegalArgumentException("Selected file is not a valid .zip archive (no ZIP entries found).");
            }
            if (rawManifest == null) {
                throw new IllegalArgumentException("ZIP does not contain character manifest.json.");
            }
            Map<String, ManifestEntry> entries = parser.parseEntries(rawManifest);
            if (entries == null || entries.isEmpty()) {
                throw new IllegalArgumentException("Invalid character manifest.json in ZIP.");
            }

            Set<String> moved = new HashSet<>();
            for (ManifestEntry e : entries.values()) {
                if (!isValidSha256(e.sha256) || e.bytes <= 0) {
                    throw new IllegalArgumentException("Invalid manifest entry for " + e.name);
                }
                if (moved.contains(e.sha256)) continue;
                File staged = new File(tempDir, e.sha256);
                File existing = new File(targetDir, e.sha256);
                if (matchesFile(staged, e.bytes, e.sha256)) {
                    atomicReplace(staged, existing);
                    moved.add(e.sha256);
                } else if (matchesFile(existing, e.bytes, e.sha256)) {
                    moved.add(e.sha256);
                } else {
                    throw new IllegalStateException("Missing or invalid file in ZIP: " + e.name);
                }
            }

            VerificationResult verify = verifyPackOnDisk(targetDir, entries);
            if (!verify.ok) {
                throw new IllegalStateException("Verification failed after import; missing or corrupt: "
                        + String.join(", ", verify.missingOrCorrupt));
            }
            saveManifestAtomically(targetDir, rawManifest);
            markTermsAccepted(targetDir);
            return stagedCount;
        } finally {
            deleteRecursive(tempDir);
        }
    }

    interface ManifestParser {
        Map<String, ManifestEntry> parseEntries(String rawManifest) throws Exception;
    }

    static void saveManifestAtomically(File dir, String content) throws IOException {
        ensureDir(dir);
        File part = new File(dir, "manifest.json.part-" + System.nanoTime());
        File dest = new File(dir, "manifest.json");
        try (FileOutputStream out = new FileOutputStream(part)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        }
        atomicReplace(part, dest);
    }

    static void markTermsAccepted(File dir) throws IOException {
        ensureDir(dir);
        File marker = new File(dir, TERMS_MARKER);
        if (!marker.exists()) {
            try (FileOutputStream out = new FileOutputStream(marker)) {
                out.write("1\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
                out.getFD().sync();
            }
        }
    }

    static boolean isTermsAccepted(File dir) {
        return new File(dir, TERMS_MARKER).isFile() || new File(dir, "manifest.json").isFile();
    }

    static void ensureDir(File dir) throws IOException {
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Could not create directory: " + dir.getAbsolutePath());
        }
    }

    static void atomicReplace(File part, File dest) throws IOException {
        if (dest.exists() && !dest.delete()) {
            // Try rename anyway on POSIX filesystems where rename atomically replaces.
        }
        if (!part.renameTo(dest)) {
            // Fallback copy+delete if rename across locations fails
            try (InputStream in = new FileInputStream(part);
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[BUFFER_SIZE];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                out.flush();
                out.getFD().sync();
            } finally {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
        }
    }

    static boolean matchesFile(File file, long expectedBytes, String expectedSha) {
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

    static String readUtf8Bounded(InputStream in, int maxBytes) throws IOException {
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

    static String toHex(byte[] bytes) {
        char[] hex = new char[bytes.length * 2];
        final char[] digits = "0123456789abcdef".toCharArray();
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            hex[i * 2] = digits[v >>> 4];
            hex[i * 2 + 1] = digits[v & 0x0F];
        }
        return new String(hex);
    }

    static void deleteRecursive(File file) {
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

    static Map<String, ManifestEntry> deduplicateEntries(Map<String, ManifestEntry> entries) {
        Map<String, ManifestEntry> unique = new HashMap<>();
        for (ManifestEntry e : entries.values()) {
            if (!unique.containsKey(e.sha256)) unique.put(e.sha256, e);
        }
        return unique;
    }

    static String extractRevision(String raw) {
        Matcher m = REVISION.matcher(raw);
        return m.find() ? m.group(1) : null;
    }
}
