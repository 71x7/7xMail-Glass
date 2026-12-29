package xyz.minehunt.x7mail;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.content.SharedPreferences;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicBoolean;

public class TunnelService extends Service {
    private static final String CHANNEL = "x7_tunnel_status";
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Process process;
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
        }
        return START_STICKY;
    }

    private void connectionLoop() {
        while (running.get()) {
            try {
                SharedPreferences p = getSharedPreferences("x7_tunnel", MODE_PRIVATE);
                String token = p.getString("token", "");
                if (token.isEmpty()) { update("Falta configurar el token"); Thread.sleep(10000); continue; }
                File binary = new File(getApplicationInfo().nativeLibraryDir, "libcloudflared.so");
                if (!binary.exists()) { update("No se encontró cloudflared en el APK"); Thread.sleep(30000); continue; }
                File resolver = new File(getFilesDir(), "x7-resolv.conf");
                try (FileOutputStream out = new FileOutputStream(resolver)) {
                    out.write("nameserver 1.1.1.1\nnameserver 8.8.8.8\noptions timeout:2 attempts:2\n".getBytes("UTF-8"));
                }
                update("Conectando al túnel (HTTP/2)…");
                ProcessBuilder pb = new ProcessBuilder(binary.getAbsolutePath(), "tunnel", "--no-autoupdate", "--protocol", "http2", "run", "--token", token);
                pb.redirectErrorStream(true);
                pb.redirectInput(resolver);
                pb.environment().put("GODEBUG", "netdns=go");
                process = pb.start();
                Thread logReader = new Thread(() -> {
                    try (InputStream in = process.getInputStream()) {
                        byte[] buf = new byte[1024]; int n;
                        while ((n = in.read(buf)) != -1) {
                            String line = new String(buf, 0, n);
                            if (line.contains("Registered tunnel connection") || line.contains("Connection registered")) update("Túnel conectado · HTTP/2");
                            else if (line.toLowerCase().contains("error")) update("Cloudflare informa un error; reintentando…");
                        }
                    } catch (Exception ignored) {}
                }, "x7-tunnel-log");
                logReader.start();
                process.waitFor();
                process = null;
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
              catch (Exception e) { update("No se pudo iniciar cloudflared; reintentando…"); }
            if (running.get()) {
                update("Túnel desconectado · reconectando en 8 s");
                try { Thread.sleep(8000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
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
    @Override public void onTaskRemoved(Intent rootIntent) {
        // Stop the foreground tunnel when the user swipes the app away from Recents.
        running.set(false);
        if (process != null) process.destroy();
        if (worker != null) worker.interrupt();
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }
    @Override public void onDestroy() {
        running.set(false);
        if (process != null) process.destroy();
        if (worker != null) worker.interrupt();
        super.onDestroy();
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
// Service implementation included in the APK build source set.
