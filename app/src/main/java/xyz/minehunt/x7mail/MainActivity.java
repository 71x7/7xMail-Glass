package xyz.minehunt.x7mail;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceError;
import android.widget.LinearLayout;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final String HOME = "https://7xmail.minehunt.xyz";
    private WebView web;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.rgb(16, 13, 29));
        getWindow().setNavigationBarColor(Color.rgb(9, 8, 18));

        web = new WebView(this);
        web.setBackgroundColor(Color.rgb(12, 10, 22));
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(true);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.set supportMultipleWindows(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // Allow HTTPS redirects and Cloudflare challenge resources to finish normally.
                return !"https".equalsIgnoreCase(request.getUrl().getScheme());
            }

            @Override public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript("(function(){if(document.getElementById('x7-glass-style'))return;var s=document.createElement('style');s.id='x7-glass-style';s.textContent=`:root{--bg:#0b0915!important;--surface:rgba(255,255,255,.075)!important;--surface2:rgba(255,255,255,.10)!important;--surface3:rgba(255,255,255,.13)!important;--line:rgba(210,195,255,.18)!important;--text:#f7f3ff!important;--muted:#b5a9cc!important;--soft:#d8cfee!important}body{background:radial-gradient(ellipse at 15% 0%,#38235d 0,transparent 42%),radial-gradient(ellipse at 100% 40%,#182c55 0,transparent 40%),#0b0915!important;color:#f7f3ff!important}.top,.side,.panel,.modalbox,.timer,.avatar,input,button.btn{background:rgba(255,255,255,.075)!important;border-color:rgba(220,205,255,.20)!important;color:#f7f3ff!important;backdrop-filter:blur(22px);-webkit-backdrop-filter:blur(22px);box-shadow:0 8px 30px rgba(0,0,0,.18)!important}.top{background:rgba(15,12,29,.76)!important}.side{background:rgba(20,16,38,.65)!important}.panel{border-radius:20px!important}.message:hover,.side .nav:hover,.side .nav.active{background:rgba(190,160,255,.16)!important}.primary{background:linear-gradient(135deg,#b69cff,#8064d9)!important;color:#100b20!important;border:0!important}.brand span{color:#b69cff!important}input{background:rgba(8,7,17,.45)!important}a{color:#cbb8ff!important}@media(max-width:650px){main{padding:22px 15px!important}.top{padding:0 17px!important}.panel{padding:17px!important}}`;document.head.appendChild(s)})()", null);
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showError("No se pudo cargar 7xMail", error.getDescription().toString());
            }
        });

        setContentView(web);
        if (state == null) web.loadUrl(HOME); else web.restoreState(state);
    }

    private void showError(String title, String detail) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(android.view.Gravity.CENTER);
        layout.setPadding(36, 36, 36, 36);
        layout.setBackgroundColor(Color.rgb(12, 10, 22));

        TextView heading = new TextView(this);
        heading.setText(title);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(22);
        heading.setGravity(android.view.Gravity.CENTER);

        TextView message = new TextView(this);
        message.setText(detail + "\\n\\nComprueba tu conexión o que 7xmail.minehunt.xyz esté disponible.");
        message.setTextColor(Color.LTGRAY);
        message.setTextSize(15);
        message.setGravity(android.view.Gravity.CENTER);
        message.setPadding(0, 20, 0, 28);

        TextView retry = new TextView(this);
        retry.setText("REINTENTAR");
        retry.setTextColor(Color.rgb(20, 12, 35));
        retry.setTextSize(16);
        retry.setGravity(android.view.Gravity.CENTER);
        retry.setPadding(28, 16, 28, 16);
        retry.setBackgroundColor(Color.rgb(182, 156, 255));
        retry.setOnClickListener(v -> { setContentView(web); web.loadUrl(HOME); });

        layout.addView(heading);
        layout.addView(message);
        layout.addView(retry);
        setContentView(layout);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (web != null) web.saveState(out);
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
