package dev.humanoit.editor;

import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The web build loads character and library files from same-origin paths
 * (/character/ and /library/). On Android those paths are served by streaming
 * them live from humanoit.dev. Nothing is cached or bundled, so the app always
 * behaves like the online browser version.
 */
public class MainActivity extends BridgeActivity {
    private static final String CHARACTER_BASE = "https://humanoit.dev/character/";
    private static final String LIBRARY_BASE = "https://humanoit.dev/library/";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 90000;
    private static final int MAX_REDIRECTS = 5;
    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WebView webView = getBridge().getWebView();
        WebSettings settings = webView.getSettings();
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        getBridge().setWebViewClient(new BridgeWebViewClient(getBridge()) {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse proxied = proxyLiveAsset(request);
                if (proxied != null) return proxied;
                return super.shouldInterceptRequest(view, request);
            }
        });
    }

    private static WebResourceResponse proxyLiveAsset(WebResourceRequest request) {
        if (request == null || !"GET".equalsIgnoreCase(request.getMethod())) return null;
        Uri url = request.getUrl();
        if (url == null) return null;
        if (!"localhost".equals(url.getHost())) return null;
        String path = url.getPath();
        if (path == null) return null;

        if (path.startsWith("/character/")) {
            String key = path.substring("/character/".length());
            if (key.isEmpty() || key.contains("..") || key.startsWith("/") || key.contains("\\")) {
                return notFound("Invalid character path.");
            }
            return fetchLive(CHARACTER_BASE + key, path);
        }
        if (path.startsWith("/library/")) {
            String sha = path.substring("/library/".length());
            if (!SHA256_HEX.matcher(sha).matches()) {
                return notFound("Invalid library path.");
            }
            return fetchLive(LIBRARY_BASE + sha, path);
        }
        return null;
    }

    private static WebResourceResponse fetchLive(String remoteUrl, String requestPath) {
        String current = remoteUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(current);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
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
                        return notFound("Bad upstream redirect.");
                    }
                    current = new URL(url, location).toString();
                    continue;
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    closeQuietly(conn.getErrorStream());
                    conn.disconnect();
                    return notFound("Upstream returned HTTP " + code + ".");
                }

                Map<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                headers.put("Cross-Origin-Resource-Policy", "same-origin");
                headers.put("X-Content-Type-Options", "nosniff");
                String length = conn.getHeaderField("Content-Length");
                if (length != null) headers.put("Content-Length", length);

                String contentType = conn.getContentType();
                String mime = contentType != null ? contentType.split(";")[0].trim().toLowerCase() : "";
                if (mime.isEmpty()) mime = mimeFor(requestPath);
                boolean isJson = mime.contains("json");
                InputStream stream = conn.getInputStream();
                return new WebResourceResponse(mime, isJson ? "UTF-8" : null, code, "OK", headers, stream);
            } catch (Exception e) {
                if (conn != null) conn.disconnect();
                return notFound("Could not reach the character server.");
            }
        }
        return notFound("Too many upstream redirects.");
    }

    private static WebResourceResponse notFound(String message) {
        byte[] bytes = message.getBytes(StandardCharsets.UTF_8);
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        headers.put("Content-Length", String.valueOf(bytes.length));
        return new WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", headers, new ByteArrayInputStream(bytes));
    }

    private static String mimeFor(String key) {
        if (key.endsWith(".json")) return "application/json";
        if (key.endsWith(".gz")) return "application/gzip";
        return "application/octet-stream";
    }

    private static void closeQuietly(InputStream stream) {
        if (stream == null) return;
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }
}
