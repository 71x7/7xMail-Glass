package xyz.minehunt.x7mail;

import static org.junit.Assert.*;

import android.content.Context;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.Scanner;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class LocalMailServerTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @After public void stop() { LocalMailServer.shutdown(); }

    private static final class Reply {
        final int code; final String body;
        Reply(int code, String body) { this.code = code; this.body = body; }
    }

    private Reply call(String method, String path, String header, String value, String body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:3000" + path).openConnection();
        c.setRequestMethod(method);
        c.setReadTimeout(5000);
        c.setRequestProperty("Connection", "close");
        if (header != null) c.setRequestProperty(header, value);
        if (body != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            try (OutputStream out = c.getOutputStream()) { out.write(body.getBytes("UTF-8")); }
        }
        int code = c.getResponseCode();
        InputStream in = code < 400 ? c.getInputStream() : c.getErrorStream();
        if (in == null) return new Reply(code, "");
        try (Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) {
            return new Reply(code, s.hasNext() ? s.next() : "");
        }
    }

    private void saveSecret(String secret) {
        context.getSharedPreferences("x7_tunnel", Context.MODE_PRIVATE).edit().putString("inbound_secret", secret).commit();
    }

    @Test public void inboundMailReachesInbox() throws Exception {
        LocalMailServer.getInstance(context);
        saveSecret(" clave-de-prueba\u200B\n");
        JSONObject account = new JSONObject(call("POST", "/api/emails", null, null, "{}").body);
        String address = account.getString("address");
        String mail = new JSONObject().put("address", address).put("sender", "a@b.com")
            .put("subject", "Código ñandú").put("text", "Verificación").toString();

        assertEquals(401, call("POST", "/api/inbound", "X-7xMail-Secret", "otra", mail).code);
        assertEquals(200, call("POST", "/api/inbound", "X-7xMail-Secret", "clave-de-prueba", mail).code);

        Reply inbox = call("GET", "/api/messages/" + address, "X-7xMail-Owner", account.getString("ownerToken"), null);
        assertEquals(200, inbox.code);
        JSONArray messages = new JSONArray(inbox.body);
        assertEquals(1, messages.length());
        assertEquals("Código ñandú", messages.getJSONObject(0).getString("subject"));
        assertEquals("Verificación", messages.getJSONObject(0).getString("body"));
    }

    @Test public void unknownAddressIsRejected() throws Exception {
        LocalMailServer.getInstance(context);
        saveSecret("k");
        assertEquals(404, call("POST", "/api/inbound", "X-7xMail-Secret", "k", "{\"address\":\"nadie@minehunt.xyz\"}").code);
    }

    @Test public void rejectedRequestDoesNotCorruptTheConnection() throws Exception {
        LocalMailServer.getInstance(context);
        saveSecret("k");
        try (Socket socket = new Socket("127.0.0.1", 3000)) {
            socket.setSoTimeout(5000);
            socket.getOutputStream().write(("POST /api/inbound HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\n\r\n{}").getBytes("UTF-8"));
            InputStream in = socket.getInputStream();
            byte[] buf = new byte[4096];
            String first = new String(buf, 0, in.read(buf), "UTF-8");
            assertTrue(first, first.startsWith("HTTP/1.1 401"));
            if (!first.contains("Unauthorized")) in.read(buf);
            socket.getOutputStream().write("GET /api/health HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".getBytes("UTF-8"));
            StringBuilder rest = new StringBuilder();
            for (int n; (n = in.read(buf)) != -1; ) rest.append(new String(buf, 0, n, "UTF-8"));
            assertTrue(rest.toString(), rest.toString().contains("online"));
        }
    }

    @Test public void singleInstanceAndCleanRestart() throws Exception {
        LocalMailServer first = LocalMailServer.getInstance(context);
        assertSame(first, LocalMailServer.getInstance(context));
        LocalMailServer.shutdown();
        assertNotSame(first, LocalMailServer.getInstance(context));
        assertEquals(200, call("GET", "/api/health", null, null, null).code);
    }

    @Test public void busyPortFailsAndRecovers() throws Exception {
        try (ServerSocket other = new ServerSocket(3000, 1, InetAddress.getByName("127.0.0.1"))) {
            assertThrows(java.io.IOException.class, () -> LocalMailServer.getInstance(context));
        }
        assertNotNull(LocalMailServer.getInstance(context));
    }
}
