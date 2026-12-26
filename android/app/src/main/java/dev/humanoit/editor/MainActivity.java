package dev.humanoit.editor;

import android.content.Context;
import android.content.res.AssetManager;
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
                WebResourceResponse local = interceptCharacter(appContext, request);
                if (local != null) return local;
                return super.shouldInterceptRequest(view, request);
            }
        });

        try {
            ServiceWorkerController.getInstance().setServiceWorkerClient(new ServiceWorkerClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebResourceRequest request) {
                    return interceptCharacter(appContext, request);
                }
            });
        } catch (Exception ignored) {
            // ServiceWorker interception may be unavailable on older WebView builds.
        }
    }

    private static WebResourceResponse interceptCharacter(Context context, WebResourceRequest request) {
        Uri url = request.getUrl();
        if (url == null) return null;
        String host = url.getHost();
        if (host == null || !host.equals("localhost")) return null;
        String path = url.getPath();
        if (path == null || !path.startsWith("/character/")) return null;
        String key = path.substring("/character/".length());
        if (key.isEmpty() || key.contains("..") || key.contains("\\")) return null;

        // 1. Prefer privately bundled APK assets (when built with HUMANOIT_BUNDLE_CHARACTER=1).
        WebResourceResponse bundled = openBundledAsset(context, key);
        if (bundled != null) return bundled;

        // 2. Otherwise serve from persistent app-private storage (downloaded/imported once).
        File local = CharacterPackPlugin.resolveLocalFile(context, key);
        if (local == null) return null;
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("Cross-Origin-Resource-Policy", "same-origin");
            headers.put("X-Content-Type-Options", "nosniff");
            headers.put("Content-Length", String.valueOf(local.length()));
            return new WebResourceResponse(
                    mimeFor(key),
                    "manifest.json".equals(key) || key.endsWith(".json") ? "UTF-8" : null,
                    200,
                    "OK",
                    headers,
                    new FileInputStream(local)
            );
        } catch (Exception e) {
            return null;
        }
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
                if (total > 1024 * 1024) break;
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
