package dev.humanoit.editor;

import android.net.Uri;
import android.os.Bundle;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.getcapacitor.BridgeActivity;
import com.getcapacitor.BridgeWebViewClient;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Loads the live site directly in the WebView (configured with server.url).
 * The injected script adds request details below the character loading error
 * so a failure is visible without a device log.
 */
public class MainActivity extends BridgeActivity {
    private static final String APP_URL = "https://humanoit.dev/";
    private static final String APP_ORIGIN = "https://humanoit.dev";
    private static final String APP_HOST = "humanoit.dev";

    private static final String DIAGNOSTIC_SCRIPT = """
            (function(){
              window.__humanoitAndroidApp=true;
              if(window.__humanoitLoadDiagnostics)return;
              window.__humanoitLoadDiagnostics=true;
              var events=[];
              function assetPath(url){
                try{
                  var u=new URL(url,location.href);
                  if(u.origin===location.origin&&(u.pathname.indexOf('/character/')===0||u.pathname.indexOf('/library/')===0))return u.pathname;
                }catch(e){}
                return '';
              }
              var observer=null,scheduled=false;
              function schedule(){
                if(scheduled)return;
                scheduled=true;
                if(typeof requestAnimationFrame==='function')requestAnimationFrame(function(){scheduled=false;render();});
                else setTimeout(function(){scheduled=false;render();},50);
              }
              function add(event){
                events.push(event);
                if(events.length>24)events.shift();
                schedule();
              }
              var originalFetch=window.fetch;
              if(typeof originalFetch==='function'){
                window.fetch=function(input,init){
                  var raw='';
                  try{raw=typeof input==='string'?input:(input&&input.url)||String(input);}catch(e){}
                  var path=assetPath(raw);
                  var result=originalFetch.apply(this,arguments);
                  if(!path)return result;
                  return result.then(function(response){
                    var type='',length='';
                    try{type=response.headers.get('content-type')||'';length=response.headers.get('content-length')||'';}catch(e){}
                    add({path:path,status:response.status,type:type,length:length});
                    return response;
                  },function(error){
                    add({path:path,status:'network error',error:(error&&error.message)||String(error)});
                    throw error;
                  });
                };
              }
              window.addEventListener('error',function(event){
                add({path:'script error',status:'',error:(event&&event.message)||'Unknown error'});
              });
              window.addEventListener('unhandledrejection',function(event){
                var reason=event&&event.reason;
                add({path:'promise error',status:'',error:(reason&&(reason.message||String(reason)))||'Unknown error'});
              });
              function render(){
                try{
                  var status=document.querySelector('#loading [role=status]');
                  if(!status)return;
                  var text=status.textContent||'';
                  if(text.indexOf('Could not load')===-1)return;
                  var box=document.getElementById('humanoit-load-details');
                  if(!box){
                    box=document.createElement('pre');
                    box.id='humanoit-load-details';
                    box.style.cssText='max-width:min(680px,92vw);margin:10px auto 0;padding:8px 10px;text-align:left;white-space:pre-wrap;word-break:break-word;font:12px/1.45 ui-monospace,monospace;color:#ffb492;background:rgba(0,0,0,.25);border:1px solid rgba(255,180,146,.35);border-radius:6px';
                    status.parentNode.appendChild(box);
                  }
                  var lines=['Load details (Android app)','Page: '+location.href,'Online: '+navigator.onLine];
                  if(events.length){
                    for(var i=0;i<events.length;i++){
                      var e=events[i],line=e.path;
                      if(e.status!==''&&e.status!==undefined)line+=' -> '+e.status;
                      if(e.type)line+=' / '+e.type;
                      if(e.length)line+=' / length '+e.length;
                      if(e.error)line+=' / '+e.error;
                      lines.push(line);
                    }
                  }else{
                    lines.push('No /character/ or /library/ request was captured.');
                  }
                  box.textContent=lines.join('\\n');
                  if(observer){observer.disconnect();observer=null;}
                }catch(e){}
              }
              function watch(){
                try{
                  if(window.MutationObserver&&document.documentElement){
                    observer=new MutationObserver(schedule);
                    observer.observe(document.documentElement,{subtree:true,childList:true,characterData:true});
                  }
                }catch(e){}
                render();
              }
              if(document.readyState==='loading')document.addEventListener('DOMContentLoaded',watch);
              else watch();
            })();
            """;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        WebView webView = getBridge().getWebView();
        WebSettings settings = webView.getSettings();
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            try {
                WebViewCompat.addDocumentStartJavaScript(
                        webView, DIAGNOSTIC_SCRIPT, Collections.singleton(APP_ORIGIN));
            } catch (Exception ignored) {
                // The onPageFinished hook below still reports load errors.
            }
        }

        getBridge().setWebViewClient(new BridgeWebViewClient(getBridge()) {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                WebResourceResponse local = shellAsset(request);
                if (local != null) return local;
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null && url.startsWith(APP_ORIGIN)) {
                    view.evaluateJavascript(DIAGNOSTIC_SCRIPT, null);
                }
            }
        });

        // Load again so the document-start script is active for the first character request.
        webView.loadUrl(APP_URL);
    }

    /**
     * Serve the APK's matching web bundle under the humanoit.dev origin.
     * Character, library, usage and Companion requests still go directly to
     * the live server; only the app shell and its static files are local so
     * the installed APK always contains the same UI and quality code as the
     * published build.
     */
    private WebResourceResponse shellAsset(WebResourceRequest request) {
        if (request == null) return null;
        Uri uri = request.getUrl();
        if (uri == null || !"https".equals(uri.getScheme()) || !APP_HOST.equals(uri.getHost())) return null;
        String method = request.getMethod();
        if (method != null && !"GET".equalsIgnoreCase(method)) return null;
        String path = uri.getPath();
        if (path == null || path.isEmpty() || "/".equals(path) || "/index.html".equals(path)
                || "/editor".equals(path) || "/editor.html".equals(path)) {
            path = "/index.html";
        } else if (path.startsWith("/character/") || path.startsWith("/library/")
                || path.startsWith("/activity") || path.startsWith("/companion")) {
            return null;
        }
        while (path.startsWith("/")) path = path.substring(1);
        if (path.isEmpty() || path.contains("..")) return null;
        String mime = shellMime(path);
        try {
            InputStream stream = getAssets().open("public/" + path);
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            String encoding = mime.startsWith("text/") || mime.equals("application/javascript")
                    || mime.equals("application/json") || mime.equals("image/svg+xml") ? "utf-8" : null;
            return new WebResourceResponse(mime, encoding, 200, "OK", headers, stream);
        } catch (IOException missing) {
            return null;
        }
    }

    private static String shellMime(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".html") || lower.endsWith(".htm")) return "text/html";
        if (lower.endsWith(".js") || lower.endsWith(".mjs")) return "application/javascript";
        if (lower.endsWith(".css")) return "text/css";
        if (lower.endsWith(".json")) return "application/json";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".ico")) return "image/x-icon";
        if (lower.endsWith(".wasm")) return "application/wasm";
        if (lower.endsWith(".woff2")) return "font/woff2";
        if (lower.endsWith(".woff")) return "font/woff";
        if (lower.endsWith(".ttf")) return "font/ttf";
        if (lower.endsWith(".txt")) return "text/plain";
        if (lower.endsWith(".xml")) return "application/xml";
        return "application/octet-stream";
    }
}
