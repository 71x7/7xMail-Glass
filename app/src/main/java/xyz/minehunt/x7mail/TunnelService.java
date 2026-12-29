package xyz.minehunt.x7mail;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.content.SharedPreferences;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.util.concurrent.atomic.AtomicBoolean;

public class TunnelService extends Service {
    private static final String CHANNEL = "x7_tunnel_status";
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile Process process;
    private volatile String activeToken = "";
    private Thread worker;

    @Override public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(701, notification("Preparando Cloudflare Tunnel…"));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (running.compareAndSet(false, true)) {
            worker = new Thread(this::connectionLoop, "x7-cloudflared");
            worker.start();
        } else {
            // Si se cambió el token, reiniciar cloudflared para usar el nuevo.
            Process current = process;
            if (current != null && !token().equals(activeToken)) current.destroy();
        }
        return START_STICKY;
    }

    private String token() {
        return getSharedPreferences("x7_tunnel", MODE_PRIVATE).getString("token", "");
    }

    private void connectionLoop() {
        while (running.get()) {
            try {
                String token = token();
                if (token.isEmpty()) { update("Falta configurar el token"); Thread.sleep(10000); continue; }
                // El servicio garantiza el servidor, también cuando Android lo recrea sin abrir la pantalla.
                try {
                    synchronized (this) { if (!running.get()) break; LocalMailServer.getInstance(this); }
                } catch (java.io.IOException e) { update("Puerto 3000 ocupado; el túnel espera"); Thread.sleep(8000); continue; }
                File binary = new File(getApplicationInfo().nativeLibraryDir, "libcloudflared.so");
                if (!binary.exists()) { update("No se encontró cloudflared en el APK"); Thread.sleep(30000); continue; }
                File resolver = new File(getFilesDir(), "x7-resolv.conf");
                try (FileOutputStream out = new FileOutputStream(resolver)) {
                    out.write("nameserver 1.1.1.1\nnameserver 8.8.8.8\noptions timeout:2 attempts:2\n".getBytes("UTF-8"));
                }
                update("Conectando al túnel (HTTP/2)…");
                ProcessBuilder pb = new ProcessBuilder(binary.getAbsolutePath(), "tunnel", "--no-autoupdate", "--protocol", "http2", "run");
                pb.redirectErrorStream(true);
                pb.redirectInput(resolver);
                pb.environment().put("TUNNEL_TOKEN", token);
                pb.environment().put("GODEBUG", "netdns=go");
                pb.environment().put("SSL_CERT_DIR", "/system/etc/security/cacerts");
                Process started = pb.start();
                activeToken = token;
                process = started;
                if (!running.get()) started.destroy();
                Thread logReader = new Thread(() -> readLog(started), "x7-tunnel-log");
                logReader.start();
                started.waitFor();
                process = null;
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
              catch (Exception e) { update("No se pudo iniciar cloudflared; reintentando…"); }
            if (running.get()) {
                update("Túnel desconectado · reconectando en 8 s");
                try { Thread.sleep(8000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
    }

    // cloudflared abre varias conexiones: un error en una no significa que el túnel esté caído.
    private void readLog(Process source) {
        java.util.Set<String> connections = new java.util.HashSet<>();
        java.util.regex.Pattern index = java.util.regex.Pattern.compile("connIndex=(\\d+)");
        try (BufferedReader in = new BufferedReader(new InputStreamReader(source.getInputStream(), "UTF-8"))) {
            String line;
            while ((line = in.readLine()) != null) {
                java.util.regex.Matcher m = index.matcher(line);
                String id = m.find() ? m.group(1) : "0";
                if (line.contains("Registered tunnel connection")) connections.add(id);
                else if (line.contains(" ERR ")) connections.remove(id);
                else continue;
                if (running.get()) update(connections.isEmpty() ? "Cloudflare informa un error; reintentando…" : "Túnel conectado · HTTP/2");
            }
        } catch (Exception ignored) {}
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel c = new NotificationChannel(CHANNEL, "7xMail Tunnel", NotificationManager.IMPORTANCE_LOW);
            c.setDescription("Estado de la conexión de Cloudflare Tunnel");
            getSystemService(NotificationManager.class).createNotificationChannel(c);
        }
    }
    private Notification notification(String text) {
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        b.setContentTitle("7xMail Glass · Cloudflare").setContentText(text).setSmallIcon(android.R.drawable.stat_sys_upload).setOngoing(true);
        return b.build();
    }
    private void update(String text) {
        NotificationManager nm = (NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        nm.notify(701, notification(text));
    }
    private synchronized void shutdown() {
        running.set(false);
        Process current = process;
        if (current != null) current.destroy();
        if (worker != null) worker.interrupt();
        LocalMailServer.shutdown();
    }
    @Override public void onTaskRemoved(Intent rootIntent) {
        // Stop the foreground tunnel when the user swipes the app away from Recents.
        shutdown();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }
    @Override public void onDestroy() {
        shutdown();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
// Service implementation included in the APK build source set.
