package xyz.minehunt.x7mail;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.graphics.Color;
import android.text.InputType;
import android.view.View;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebResourceError;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.content.SharedPreferences;

public class MainActivity extends Activity {
    private static final String HOME = "http://127.0.0.1:3000";
    private WebView web;
    private SharedPreferences prefs;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("x7_tunnel", MODE_PRIVATE);
        getWindow().setStatusBarColor(Color.rgb(16, 13, 29));
        getWindow().setNavigationBarColor(Color.rgb(9, 8, 18));
        askNotificationPermission();
        buildWebView();
        openHome(state);
        if (prefs.getString("token", "").isEmpty()) showTokenDialog(false);
        else { startTunnel(); showInboundSecretDialog(); }
    }

    private void openHome(Bundle state) {
        try { LocalMailServer.getInstance(this); }
        catch (Exception e) { showServerError(e); return; }
        setContentView(web);
        if (state == null || web.restoreState(state) == null) web.loadUrl(HOME);
    }

    // Si el puerto 3000 está ocupado no se carga HOME: mostraría la web de otro programa.
    private void showServerError(Exception e) {
        final String detail = "No se pudo iniciar el servidor local: " + e.getMessage();
        showError("No se pudo iniciar 7xMail", detail);
        new Thread(() -> {
            String owner = portOwner();
            runOnUiThread(() -> { if (!isFinishing()) showError("Puerto 3000 ocupado", owner + "\n\n" + detail); });
        }).start();
    }

    private String portOwner() {
        String stop = "Ciérrala por completo (Ajustes de Android > Aplicaciones > Forzar detención) o reinicia el teléfono.";
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) new java.net.URL(HOME + "/api/health").openConnection();
            c.setConnectTimeout(2000);
            c.setReadTimeout(2000);
            try (java.util.Scanner in = new java.util.Scanner(c.getInputStream(), "UTF-8").useDelimiter("\\A")) {
                if (in.hasNext() && in.next().contains("7xMail"))
                    return "Otro servidor 7xMail (por ejemplo, el antiguo de Termux/Node) ya usa el puerto. " + stop;
            }
        } catch (Exception ignored) {
        } finally { if (c != null) c.disconnect(); }
        return "Otra aplicación ya usa el puerto. " + stop;
    }

    private void buildWebView() {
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
        settings.setSupportMultipleWindows(false);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String host = request.getUrl().getHost();
                String scheme = request.getUrl().getScheme();
                if ("http".equalsIgnoreCase(scheme) && ("127.0.0.1".equals(host) || "localhost".equals(host))) return false;
                // Los enlaces de los correos se abren en el navegador, solo si el usuario los toca.
                if (request.hasGesture() && ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme) || "mailto".equalsIgnoreCase(scheme))) openExternal(request.getUrl());
                return true;
            }
            @Override public void onPageFinished(WebView view, String url) {
                view.evaluateJavascript("(function(){if(document.getElementById('x7-glass-style'))return;var s=document.createElement('style');s.id='x7-glass-style';s.textContent=`:root{--bg:#0b0915!important;--surface:rgba(255,255,255,.075)!important;--surface2:rgba(255,255,255,.10)!important;--surface3:rgba(255,255,255,.13)!important;--line:rgba(210,195,255,.18)!important;--text:#f7f3ff!important;--muted:#b5a9cc!important;--soft:#d8cfee!important}body{background:radial-gradient(ellipse at 15% 0%,#38235d 0,transparent 42%),radial-gradient(ellipse at 100% 40%,#182c55 0,transparent 40%),#0b0915!important;color:#f7f3ff!important}.top,.side,.panel,.modalbox,.timer,.avatar,input,button.btn{background:rgba(255,255,255,.075)!important;border-color:rgba(220,205,255,.20)!important;color:#f7f3ff!important;backdrop-filter:blur(22px);-webkit-backdrop-filter:blur(22px);box-shadow:0 8px 30px rgba(0,0,0,.18)!important}.top{background:rgba(15,12,29,.76)!important}.side{background:rgba(20,16,38,.65)!important}.panel{border-radius:20px!important}.message:hover,.side .nav:hover,.side .nav.active{background:rgba(190,160,255,.16)!important}.primary{background:linear-gradient(135deg,#b69cff,#8064d9)!important;color:#100b20!important;border:0!important}.brand span{color:#b69cff!important}input{background:rgba(8,7,17,.45)!important}a{color:#cbb8ff!important}@media(max-width:650px){main{padding:22px 15px!important}.top{padding:0 17px!important}.panel{padding:17px!important}}`;document.head.appendChild(s)})()", null);
            }
            @Override public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showError("No se pudo cargar 7xMail", error.getDescription().toString());
            }
        });
    }

    private void openExternal(android.net.Uri url) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE)); }
        catch (android.content.ActivityNotFoundException e) { Toast.makeText(this, "No hay ninguna app para abrir este enlace", Toast.LENGTH_LONG).show(); }
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 77);
    }

    private void showTokenDialog(boolean replacing) {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Pega el token de Cloudflare Tunnel");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setText(prefs.getString("token", ""));
        new AlertDialog.Builder(this)
            .setTitle(replacing ? "Cambiar token Cloudflare" : "Configurar Cloudflare Tunnel")
            .setMessage("Pega el token completo del túnel 7xMail. Se guarda solo en este dispositivo, dentro del almacenamiento privado de la app. No lo publiques en GitHub.")
            .setView(input)
            .setCancelable(replacing)
            .setPositiveButton("Guardar y conectar", (d, w) -> {
                String token = input.getText().toString().trim();
                if (token.isEmpty()) { Toast.makeText(this, "Token vacío", Toast.LENGTH_LONG).show(); return; }
                prefs.edit().putString("token", token).apply();
                startTunnel();
                if (!replacing) showInboundSecretDialog();
            })
            .setNeutralButton("Configurar secreto de recepción", (d,w) -> showInboundSecretDialog())
            .show();
    }

    private void showInboundSecretDialog() {
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setHint("Secreto INBOUND_SECRET del Worker");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setText(prefs.getString("inbound_secret", ""));
        new AlertDialog.Builder(this)
            .setTitle("Recepción de correos")
            .setMessage("Pega el mismo INBOUND_SECRET configurado en tu Cloudflare Worker. Se guarda solo en este dispositivo; nunca se sube a GitHub." + lastInbound())
            .setView(input)
            .setPositiveButton("Guardar", (d,w) -> {
                String secret = LocalMailServer.cleanSecret(input.getText().toString());
                if (!secret.isEmpty()) prefs.edit().putString("inbound_secret", secret).apply();
            })
            .setNegativeButton("Después", null)
            .show();
    }

    private String lastInbound() {
        String result = prefs.getString("last_inbound", "");
        if (result.isEmpty()) return "\n\nTodavía no ha llegado ningún correo del Worker.";
        return "\n\nÚltimo envío del Worker (" + java.text.DateFormat.getDateTimeInstance().format(new java.util.Date(prefs.getLong("last_inbound_at", 0))) + "): " + result;
    }

    private void startTunnel() {
        Intent i = new Intent(this, TunnelService.class);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
    }

    @Override protected void onResume() {
        super.onResume();
        if (prefs != null && !prefs.getString("token", "").isEmpty()) startTunnel();
    }

    private void showError(String title, String detail) {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(android.view.Gravity.CENTER);
        layout.setPadding(36,36,36,36);
        layout.setBackgroundColor(Color.rgb(12,10,22));
        TextView heading = new TextView(this); heading.setText(title); heading.setTextColor(Color.WHITE); heading.setTextSize(22); heading.setGravity(android.view.Gravity.CENTER);
        TextView message = new TextView(this); message.setText(detail + "\n\nComprueba que el servidor local de 7xMail se haya iniciado correctamente."); message.setTextColor(Color.LTGRAY); message.setTextSize(15); message.setGravity(android.view.Gravity.CENTER); message.setPadding(0,20,0,28);
        TextView retry = new TextView(this); retry.setText("REINTENTAR"); retry.setTextColor(Color.rgb(20,12,35)); retry.setTextSize(16); retry.setGravity(android.view.Gravity.CENTER); retry.setPadding(28,16,28,16); retry.setBackgroundColor(Color.rgb(182,156,255)); retry.setOnClickListener(v -> { openHome(null); if (!prefs.getString("token", "").isEmpty()) startTunnel(); });
        TextView settings = new TextView(this); settings.setText("CONFIGURAR TOKEN DEL TÚNEL"); settings.setTextColor(Color.rgb(203,184,255)); settings.setPadding(0,28,0,0); settings.setOnClickListener(v -> showTokenDialog(true));
        layout.addView(heading); layout.addView(message); layout.addView(retry); layout.addView(settings); setContentView(layout);
    }

    @Override protected void onSaveInstanceState(Bundle out) { super.onSaveInstanceState(out); if (web != null) web.saveState(out); }
    // "Atrás" solo minimiza. El servidor y el túnel se cierran al quitar la app de Recientes.
    @Override public void onBackPressed() { if (web != null && web.canGoBack()) web.goBack(); else moveTaskToBack(true); }
}