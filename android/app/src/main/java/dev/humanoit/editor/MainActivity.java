package dev.humanoit.editor;

import android.content.Context;
import android.content.res.AssetManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.ServiceWorkerClient;
import android.webkit.ServiceWorkerController;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends BridgeActivity {
    private static volatile Map<String, String> bundledNameToHash;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(CharacterPackPlugin.class);
        super.onCreate(savedInstanceState);

        WebView webView = getBridge().getWebView();
        WebSettings settings = webView.getSettings();
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        final Context appContext = getApplicationContext();
        getBridge().setWebViewClient(new BridgeWebViewClient(getBridge()) {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse handled = interceptHybridAsset(appContext, request);
                if (handled != null) return handled;
                return super.shouldInterceptRequest(view, request);
            }
        });

        try {
            ServiceWorkerController.getInstance().setServiceWorkerClient(new ServiceWorkerClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                    return interceptHybridAsset(appContext, request);
                }
            });
        } catch (Exception ignored) {
            // ServiceWorker interception may be unavailable on older WebView builds.
        }
    }

    private static WebResourceResponse interceptHybridAsset(Context context, WebResourceRequest request) {
        Uri url = request.getUrl();
        if (url == null) return null;
        String host = url.getHost();
        if (host == null || !host.equals("localhost")) return null;
        String path = url.getPath();
        if (path == null) return null;

        if (path.startsWith("/character/")) {
            String key = path.substring("/character/".length());
            return interceptCharacter(context, key);
        }
        if (path.startsWith("/library/")) {
            String sha = path.substring("/library/".length());
            return interceptLibrary(context, sha);
        }
        return null;
    }

    private static WebResourceResponse interceptCharacter(Context context, String key) {
        if (!CharacterPackStore.isSafeKey(key)) {
            return notFound("Invalid character asset path.");
        }

        // 1. Prefer privately bundled APK assets (when built with HUMANOIT_BUNDLE_CHARACTER=1).
        WebResourceResponse bundled = openBundledAsset(context, key);
        if (bundled != null) return bundled;

        File dir = CharacterPackPlugin.characterDir(context);

        // 2. Serve from persistent app-private storage (works 100% offline once cached).
        File local = CharacterPackPlugin.resolveLocalFile(context, key);
        if (local != null) {
            return fileResponse(key, local);
        }

        // 3. Hybrid online streaming + caching: once the user has reviewed/accepted terms
        //    (by clicking Accept & Download or importing a pack), fetch any missing file
        //    online, verify SHA-256, cache it locally, and serve it seamlessly.
        if (CharacterPackStore.isTermsAccepted(dir) && isOnline(context)) {
            try {
                if ("manifest.json".equals(key)) {
                    String raw = CharacterPackStore.fetchUtf8(
                            CharacterPackStore.DEFAULT_CHARACTER_BASE + "manifest.json",
                            CharacterPackStore.MAX_MANIFEST_BYTES, 8000, 15000);
                    Map<String, CharacterPackStore.ManifestEntry> entries = CharacterPackPlugin.parseManifestEntries(raw);
                    if (!entries.isEmpty()) {
                        CharacterPackStore.saveManifestAtomically(dir, raw);
                        CharacterPackPlugin.invalidateIndex();
                        return jsonResponse(raw);
                    }
                } else {
                    CharacterPackStore.ManifestEntry entry = resolveManifestEntry(context, key);
                    if (entry != null) {
                        String remoteUrl = CharacterPackStore.DEFAULT_CHARACTER_BASE + entry.sha256;
                        CharacterPackStore.downloadVerifiedFile(remoteUrl, dir, entry.sha256, entry.bytes, 8000, 90000);
                        File downloaded = new File(dir, entry.sha256);
                        if (downloaded.isFile()) {
                            return fileResponse(key, downloaded);
                        }
                    }
                }
            } catch (Exception ignored) {
                // Fall through to explicit 404 so JS setup/retry UI handles offline errors cleanly.
            }
        }

        // Explicit 404 prevents Capacitor's SPA fallback from returning index.html.
        return notFound("Character file not cached.");
    }

    private static WebResourceResponse interceptLibrary(Context context, String sha) {
        if (!CharacterPackStore.isValidSha256(sha)) {
            return notFound("Invalid library asset hash.");
        }
        File libDir = CharacterPackPlugin.libraryDir(context);
        File cached = new File(libDir, sha);
        if (cached.isFile() && cached.length() > 0) {
            return fileResponse(sha, cached);
        }
        if (isOnline(context)) {
            try {
                File fetched = CharacterPackStore.fetchAndCacheLibraryObject(
                        libDir, CharacterPackStore.DEFAULT_LIBRARY_BASE, sha);
                if (fetched != null && fetched.isFile()) {
                    return fileResponse(sha, fetched);
                }
            } catch (Exception ignored) {
                // Fall through to 404 when offline or upstream fails.
            }
        }
        return notFound("Library asset unavailable offline.");
    }

    private static CharacterPackStore.ManifestEntry resolveManifestEntry(Context context, String key) {
        Map<String, CharacterPackStore.ManifestEntry> entries = CharacterPackPlugin.getCachedEntries(context);
        if (entries == null || entries.isEmpty()) return null;
        if (CharacterPackStore.isValidSha256(key)) {
            for (CharacterPackStore.ManifestEntry e : entries.values()) {
                if (key.equals(e.sha256)) return e;
            }
            return null;
        }
        return entries.get(key);
    }

    private static boolean isOnline(Context context) {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return true;
            Network active = cm.getActiveNetwork();
            if (active == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(active);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (Exception e) {
            return true;
        }
    }

    private static WebResourceResponse fileResponse(String key, File file) {
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("Cross-Origin-Resource-Policy", "same-origin");
            headers.put("X-Content-Type-Options", "nosniff");
            headers.put("Content-Length", String.valueOf(file.length()));
            return new WebResourceResponse(
                    mimeFor(key),
                    "manifest.json".equals(key) || key.endsWith(".json") ? "UTF-8" : null,
                    200,
                    "OK",
                    headers,
                    new FileInputStream(file)
            );
        } catch (Exception e) {
            return null;
        }
    }

    private static WebResourceResponse jsonResponse(String raw) {
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Cross-Origin-Resource-Policy", "same-origin");
        headers.put("X-Content-Type-Options", "nosniff");
        headers.put("Content-Length", String.valueOf(bytes.length));
        return new WebResourceResponse("application/json", "UTF-8", 200, "OK", headers, new ByteArrayInputStream(bytes));
    }

    private static WebResourceResponse notFound(String message) {
        byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Content-Length", String.valueOf(bytes.length));
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", headers, new ByteArrayInputStream(bytes));
    }

    private static WebResourceResponse openBundledAsset(Context context, String key) {
        AssetManager assets = context.getAssets();
        String assetPath = "public/character/" + key;
        InputStream stream = tryOpen(assets, assetPath);
        if (stream == null && !"manifest.json".equals(key)) {
            Map<String, String> map = getBundledMap(assets);
            String hash = map.get(key);
            if (hash != null) {
                stream = tryOpen(assets, "public/character/" + hash);
            }
        }
        if (stream == null) return null;
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Cross-Origin-Resource-Policy", "same-origin");
        headers.put("X-Content-Type-Options", "nosniff");
        return new WebResourceResponse(
                mimeFor(key),
                "manifest.json".equals(key) || key.endsWith(".json") ? "UTF-8" : null,
                200,
                "OK",
                headers,
                stream
        );
    }

    private static synchronized Map<String, String> getBundledMap(AssetManager assets) {
        if (bundledNameToHash != null) return bundledNameToHash;
        Map<String, String> map = new HashMap<>();
        try (InputStream in = assets.open("public/character/manifest.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > CharacterPackStore.MAX_MANIFEST_BYTES) break;
                out.write(buf, 0, n);
            }
            CharacterPackPlugin.parseManifestMap(new String(out.toByteArray(), StandardCharsets.UTF_8), map);
        } catch (Exception ignored) {
        }
        bundledNameToHash = map;
        return map;
    }

    private static InputStream tryOpen(AssetManager assets, String path) {
        try {
            return assets.open(path);
        } catch (Exception e) {
            return null;
        }
    }

    private static String mimeFor(String key) {
        if (key.endsWith(".json")) return "application/json";
        if (key.endsWith(".gz")) return "application/gzip";
        return "application/octet-stream";
    }
}
