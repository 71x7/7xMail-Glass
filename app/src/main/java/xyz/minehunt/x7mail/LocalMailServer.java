package xyz.minehunt.x7mail;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import fi.iki.elonen.NanoHTTPD;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Map;

public class LocalMailServer extends NanoHTTPD {
    private static final String DOMAIN = "@minehunt.xyz";
    private static LocalMailServer instance;
    private static final long TEN_MINUTES = 600000L;
    private final Context context;
    private final DB helper;
    private final SecureRandom random = new SecureRandom();

    private LocalMailServer(Context c) throws java.io.IOException {
        super("127.0.0.1", 3000);
        context = c.getApplicationContext();
        helper = new DB(context);
        start(SOCKET_READ_TIMEOUT, false);
    }

    public static synchronized void shutdown() {
        if (instance != null) instance.stopServer();
    }

    /** Quita espacios, saltos de línea y caracteres invisibles que se cuelan al copiar y pegar. */
    static String cleanSecret(String s) {
        return s == null ? "" : s.replaceAll("[\\s\\p{Z}\\p{Cf}]", "");
    }

    public static synchronized LocalMailServer getInstance(Context c) throws java.io.IOException {
        if (instance == null) instance = new LocalMailServer(c);
        return instance;
    }

    private static class DB extends SQLiteOpenHelper {
        DB(Context c) { super(c, "7xmail.db", null, 1); }
        public void onCreate(SQLiteDatabase d) {
            d.execSQL("CREATE TABLE emails(id INTEGER PRIMARY KEY AUTOINCREMENT,address TEXT UNIQUE,created_at INTEGER,expires_at INTEGER,is_permanent INTEGER NOT NULL DEFAULT 0,owner_token_hash TEXT)");
            d.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT,address TEXT,sender TEXT,subject TEXT,body TEXT,html TEXT,received_at INTEGER)");
        }
        public void onUpgrade(SQLiteDatabase d,int oldV,int newV) {}
    }

    private JSONObject json(String s) {
        try { return new JSONObject(s == null || s.isEmpty() ? "{}" : s); }
        catch(Exception e) { return new JSONObject(); }
    }
    private static final int MAX_BODY = 5 * 1024 * 1024;

    // NanoHTTPD asume US-ASCII si no se indica charset (rompe tildes), así que leemos los bytes y usamos UTF-8.
    private String readBody(IHTTPSession s) throws java.io.IOException {
        InputStream in = s.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        String encoding = s.getHeaders().get("transfer-encoding");
        if (encoding != null && encoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            while (true) {
                String size = readLine(in).split(";")[0].trim();
                int n = Integer.parseInt(size, 16);
                if (n == 0) { while (!readLine(in).isEmpty()) {} break; }
                copy(in, b, n);
                readLine(in);
            }
        } else {
            String length = s.getHeaders().get("content-length");
            if (length != null) copy(in, b, Integer.parseInt(length.trim()));
        }
        return new String(b.toByteArray(), "UTF-8");
    }
    private void copy(InputStream in, ByteArrayOutputStream out, int n) throws java.io.IOException {
        if (n < 0 || n > MAX_BODY - out.size()) throw new java.io.IOException("Body too large");
        byte[] buf = new byte[8192];
        while (n > 0) {
            int read = in.read(buf, 0, Math.min(buf.length, n));
            if (read < 0) throw new java.io.IOException("Incomplete body");
            out.write(buf, 0, read);
            n -= read;
        }
    }
    private String readLine(InputStream in) throws java.io.IOException {
        StringBuilder line = new StringBuilder();
        int c;
        while ((c = in.read()) != '\n') {
            if (c < 0 || line.length() > 1024) throw new java.io.IOException("Bad chunk");
            if (c != '\r') line.append((char) c);
        }
        return line.toString();
    }
    private void recordInbound(String result) {
        context.getSharedPreferences("x7_tunnel", Context.MODE_PRIVATE).edit()
            .putString("last_inbound", result).putLong("last_inbound_at", System.currentTimeMillis()).apply();
    }
    private Response out(Response.IStatus status, JSONObject o) {
        Response r = newFixedLengthResponse(status, "application/json; charset=utf-8", o.toString());
        r.addHeader("Cache-Control","no-store");
        r.addHeader("Access-Control-Allow-Origin","*");
        r.addHeader("Access-Control-Allow-Headers","Content-Type, X-7xMail-Owner, X-7xMail-Secret");
        r.addHeader("Access-Control-Allow-Methods","GET, POST, DELETE, OPTIONS");
        return r;
    }
    private Response ok(JSONObject o) { return out(Response.Status.OK,o); }
    private Response error(Response.IStatus st,String m) {
        JSONObject o=new JSONObject(); try{o.put("error",m);}catch(Exception ignored){}
        return out(st,o);
    }
    private String hash(String s) throws Exception {
        byte[] b=MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"));
        StringBuilder x=new StringBuilder(); for(byte v:b)x.append(String.format(Locale.US,"%02x",v&255)); return x.toString();
    }
    private String randomHex(int n) {
        byte[] b=new byte[n]; random.nextBytes(b);
        StringBuilder x=new StringBuilder(); for(byte v:b)x.append(String.format(Locale.US,"%02x",v&255)); return x.toString();
    }
    private boolean valid(String n) { return n.matches("[a-z0-9](?:[a-z0-9._-]{1,28}[a-z0-9])?"); }
    private void cleanup(SQLiteDatabase d) {
        long now=System.currentTimeMillis();
        d.execSQL("DELETE FROM messages WHERE address IN (SELECT address FROM emails WHERE is_permanent=0 AND expires_at<=?)",new Object[]{now});
        d.execSQL("DELETE FROM emails WHERE is_permanent=0 AND expires_at<=?",new Object[]{now});
    }
    private Cursor email(SQLiteDatabase d,String a) {
        return d.rawQuery("SELECT address,created_at,expires_at,is_permanent,owner_token_hash FROM emails WHERE address=?",new String[]{a});
    }
    private boolean auth(IHTTPSession s, Cursor c) throws Exception {
        if(c==null || !c.moveToFirst()) return false;
        String stored=c.getString(4);
        if(stored==null || stored.isEmpty()) return false;
        String supplied=s.getHeaders().get("x-7xmail-owner");
        return supplied!=null && MessageDigest.isEqual(hash(supplied).getBytes("UTF-8"),stored.getBytes("UTF-8"));
    }
    private Response create(SQLiteDatabase d,String custom) throws Exception {
        cleanup(d);
        String address;
        if(custom!=null && !custom.trim().isEmpty()) {
            String n=custom.trim().toLowerCase(Locale.ROOT);
            if(!valid(n)) return error(Response.Status.BAD_REQUEST,"Usa entre 3 y 30 caracteres: letras, números, puntos, guiones o guion bajo.");
            address=n+DOMAIN;
            Cursor c=email(d,address); boolean exists=c.moveToFirst(); c.close();
            if(exists)return error(Response.Status.CONFLICT,"Ese nombre ya está ocupado. Prueba con otro.");
        } else {
            do { address=randomHex(6)+DOMAIN; Cursor c=email(d,address); boolean exists=c.moveToFirst(); c.close(); if(!exists)break; } while(true);
        }
        long now=System.currentTimeMillis(), expires=now+TEN_MINUTES;
        String token=randomHex(32);
        android.content.ContentValues v=new android.content.ContentValues();
        v.put("address",address);v.put("created_at",now);v.put("expires_at",expires);v.put("is_permanent",0);v.put("owner_token_hash",hash(token));
        d.insertOrThrow("emails",null,v);
        JSONObject o=new JSONObject();o.put("address",address);o.put("ownerToken",token);o.put("expiresAt",expires);o.put("isPermanent",false);o.put("expiresIn",600);
        return ok(o);
    }

    @Override public Response serve(IHTTPSession s) {
        try {
            // Leer siempre el cuerpo: si se deja sin leer, corrompe la siguiente petición de la misma conexión.
            String requestBody=readBody(s);
            if(s.getMethod()==Method.OPTIONS)return ok(new JSONObject().put("success",true));
            String path=s.getUri();
            SQLiteDatabase d=helper.getWritableDatabase();
            if(path.equals("/") && s.getMethod()==Method.GET) {
                InputStream in=context.getAssets().open("public/index.html");
                ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] buf=new byte[8192];int n;
                while((n=in.read(buf))>0)b.write(buf,0,n);
                Response r=newFixedLengthResponse(Response.Status.OK,"text/html; charset=utf-8",new String(b.toByteArray(),"UTF-8"));
                r.addHeader("Cache-Control","no-store");return r;
            }
            if(path.equals("/api/health"))return ok(new JSONObject().put("status","online").put("service","7xMail"));
            if(path.equals("/api/emails") && s.getMethod()==Method.POST) return create(d,json(requestBody).optString("name",null));
            if(path.startsWith("/api/emails/check/") && s.getMethod()==Method.GET) {
                cleanup(d);String name=java.net.URLDecoder.decode(path.substring(18),"UTF-8").toLowerCase(Locale.ROOT);
                if(!valid(name))return error(Response.Status.BAD_REQUEST,"Nombre no válido.");
                String a=name+DOMAIN;Cursor c=email(d,a);boolean exists=c.moveToFirst();c.close();
                return ok(new JSONObject().put("available",!exists).put("address",a));
            }
            if(path.equals("/api/inbound") && s.getMethod()==Method.POST) {
                SharedPreferences p=context.getSharedPreferences("x7_tunnel",Context.MODE_PRIVATE);
                String expected=cleanSecret(p.getString("inbound_secret",""));
                String supplied=cleanSecret(s.getHeaders().get("x-7xmail-secret"));
                String problem=expected.isEmpty()?"Falta guardar el secreto en la app":supplied.isEmpty()?"El Worker no envió el secreto":
                    !MessageDigest.isEqual(expected.getBytes("UTF-8"),supplied.getBytes("UTF-8"))?"El secreto del Worker no coincide con el de la app":null;
                if(problem!=null){recordInbound("Rechazado (401): "+problem);return error(Response.Status.UNAUTHORIZED,"Unauthorized");}
                JSONObject b=json(requestBody);String a=b.optString("address","").trim().toLowerCase(Locale.ROOT);
                if(!a.endsWith(DOMAIN)){recordInbound("Rechazado (400): dirección no válida");return error(Response.Status.BAD_REQUEST,"Invalid address");}
                Cursor c=email(d,a);boolean exists=c.moveToFirst();
                boolean active=exists && (c.getInt(3)!=0 || c.getLong(2)>System.currentTimeMillis());c.close();
                if(!active){recordInbound("Rechazado (404): la dirección no existe o ha caducado");return error(Response.Status.NOT_FOUND,"Address expired or not found");}
                android.content.ContentValues v=new android.content.ContentValues();v.put("address",a);v.put("sender",b.optString("sender","Desconocido"));v.put("subject",b.optString("subject","(Sin asunto)"));v.put("body",b.optString("text",""));v.put("html",b.optString("html",""));v.put("received_at",System.currentTimeMillis());d.insertOrThrow("messages",null,v);
                recordInbound("Correo guardado correctamente");
                return ok(new JSONObject().put("success",true).put("message","7xMail: mensaje guardado"));
            }
            if(path.startsWith("/api/messages/")) {
                String rest=path.substring(14);String[] parts=rest.split("/");
                String a=java.net.URLDecoder.decode(parts[0],"UTF-8").toLowerCase(Locale.ROOT);
                Cursor c=email(d,a);
                if(!c.moveToFirst()){c.close();return error(Response.Status.NOT_FOUND,"Address expired or not found");}
                boolean active=c.getInt(3)!=0 || c.getLong(2)>System.currentTimeMillis();
                if(!active){c.close();return error(Response.Status.NOT_FOUND,"Address expired or not found");}
                boolean authorized=auth(s,c);c.close();
                if(!authorized)return error(Response.Status.FORBIDDEN,"Acceso privado. Recupera tu sesión original.");
                if(s.getMethod()==Method.GET && parts.length==1) {
                    Cursor m=d.rawQuery("SELECT id,sender,subject,body,html,received_at FROM messages WHERE address=? ORDER BY received_at DESC",new String[]{a});
                    JSONArray arr=new JSONArray();while(m.moveToNext()){JSONObject x=new JSONObject();x.put("id",m.getLong(0));x.put("sender",m.getString(1));x.put("subject",m.getString(2));x.put("body",m.getString(3));x.put("html",m.getString(4));x.put("received_at",m.getLong(5));arr.put(x);}m.close();
                    return arrayResponse(arr);
                }
                if(s.getMethod()==Method.DELETE && parts.length==1){d.delete("messages","address=?",new String[]{a});return ok(new JSONObject().put("success",true));}
                if(s.getMethod()==Method.DELETE && parts.length==2){long id=Long.parseLong(parts[1]);d.delete("messages","id=? AND address=?",new String[]{String.valueOf(id),a});return ok(new JSONObject().put("success",true));}
            }
            if(path.startsWith("/api/emails/")) {
                String[] pth=path.substring(12).split("/");
                String a=java.net.URLDecoder.decode(pth[0],"UTF-8").toLowerCase(Locale.ROOT);
                Cursor c=email(d,a);if(!c.moveToFirst()){c.close();return error(Response.Status.NOT_FOUND,"Dirección no encontrada.");}
                boolean authorized=auth(s,c);boolean permanent=c.getInt(3)!=0;long expiry=c.getLong(2);c.close();
                if(!authorized)return error(Response.Status.FORBIDDEN,"Acceso privado. Recupera tu sesión original.");
                if(pth.length==1 && s.getMethod()==Method.DELETE){d.delete("messages","address=?",new String[]{a});d.delete("emails","address=?",new String[]{a});return ok(new JSONObject().put("success",true));}
                if(pth.length==2 && pth[1].equals("permanent") && s.getMethod()==Method.POST){d.execSQL("UPDATE emails SET is_permanent=1,expires_at=NULL WHERE address=?",new Object[]{a});return ok(new JSONObject().put("success",true).put("isPermanent",true));}
                if(pth.length==2 && pth[1].equals("extend") && s.getMethod()==Method.POST){
                    if(permanent)return error(Response.Status.BAD_REQUEST,"Este correo ya es permanente.");
                    String duration=json(requestBody).optString("duration","");long add=duration.equals("10m")?600000L:duration.equals("1h")?3600000L:duration.equals("24h")?86400000L:duration.equals("7d")?604800000L:0;
                    if(add==0)return error(Response.Status.BAD_REQUEST,"Duración no válida.");
                    long exp=Math.max(System.currentTimeMillis(),expiry)+add;d.execSQL("UPDATE emails SET expires_at=? WHERE address=?",new Object[]{exp,a});return ok(new JSONObject().put("success",true).put("expiresAt",exp));
                }
                if(pth.length==2 && pth[1].equals("rename") && s.getMethod()==Method.POST){
                    String name=json(requestBody).optString("name","").trim().toLowerCase(Locale.ROOT);if(!valid(name))return error(Response.Status.BAD_REQUEST,"Nombre no válido.");
                    String next=name+DOMAIN;Cursor exists=email(d,next);boolean occupied=exists.moveToFirst();exists.close();
                    if(!next.equals(a)&&occupied)return error(Response.Status.CONFLICT,"Ese nombre ya está ocupado.");
                    d.execSQL("UPDATE messages SET address=? WHERE address=?",new Object[]{next,a});d.execSQL("UPDATE emails SET address=? WHERE address=?",new Object[]{next,a});
                    return ok(new JSONObject().put("success",true).put("address",next));
                }
            }
            return error(Response.Status.NOT_FOUND,"Ruta no encontrada.");
        } catch(Exception e) { return error(Response.Status.INTERNAL_ERROR,"Error interno del servidor."); }
    }
    private Response arrayResponse(JSONArray a) { return newFixedLengthResponse(Response.Status.OK,"application/json; charset=utf-8",a.toString()); }
    public void stopServer(){try{stop();}catch(Exception ignored){} if(instance==this) instance=null;}
}
