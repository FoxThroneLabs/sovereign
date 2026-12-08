package com.sovereign.app;

import android.app.Activity;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Bundle;
import android.os.Process;
import android.util.Base64;
import android.util.Log;
import java.io.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** CF-only stand-in: mirrors SovereignSu.kt openAuthedSocket()+exec() byte for byte,
 *  except TOKEN_PATH = /dev/sovereign/token (the proposed app fix). */
public class T extends Activity {
    static final String TAG = "SOVTEST";
    static final String TOKEN_PATH = "/dev/sovereign/token";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        new Thread(new Runnable() { public void run() {
            try { go(); } catch (Throwable e) { Log.i(TAG, "RESULT FAIL " + e); }
            finish();
        }}).start();
    }

    static String ctx() {
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/self/attr/current"))) {
            return r.readLine().trim();
        } catch (Exception e) { return "?"; }
    }

    void go() throws Exception {
        Log.i(TAG, "peer uid=" + Process.myUid() + " ctx=" + ctx());
        LocalSocket s = new LocalSocket();
        s.connect(new LocalSocketAddress("sovereignd", LocalSocketAddress.Namespace.ABSTRACT));
        s.setSoTimeout(10000);
        OutputStream out = s.getOutputStream();
        DataInputStream in = new DataInputStream(s.getInputStream());
        String first = new String(readFrame(in), StandardCharsets.UTF_8);
        Log.i(TAG, "frame1: " + first.split(" ")[0]);
        if (!first.startsWith("nonce ")) { Log.i(TAG, "RESULT FAIL gate: " + first); return; }
        byte[] nonce = hex(first.substring(6).trim());
        String tok;
        try (BufferedReader r = new BufferedReader(new FileReader(TOKEN_PATH))) { tok = r.readLine().trim(); }
        Log.i(TAG, "token read OK (" + tok.length() + " hex chars)");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(hex(tok), "HmacSHA256"));
        writeFrame(out, ("auth " + hexs(mac.doFinal(nonce))).getBytes(StandardCharsets.UTF_8));
        writeFrame(out, "exec {\"argv\":[\"/system/bin/sh\",\"-c\",\"id\"]}".getBytes(StandardCharsets.UTF_8));
        writeFrame(out, new byte[0]);
        s.setSoTimeout(130000);
        StringBuilder so = new StringBuilder();
        while (true) {
            byte[] f = readFrame(in);
            if (f == null) { Log.i(TAG, "RESULT FAIL connection-closed"); return; }
            String t = new String(f, StandardCharsets.UTF_8);
            if (t.startsWith("out ")) so.append(new String(Base64.decode(t.substring(4), Base64.NO_WRAP), StandardCharsets.UTF_8));
            else if (t.startsWith("exit ")) { Log.i(TAG, "RESULT exit=" + t.substring(5) + " stdout=" + so.toString().trim()); return; }
            else if (t.startsWith("err ") && !isB64Err(t)) { Log.i(TAG, "RESULT FAIL daemon: " + t); return; }
            else Log.i(TAG, "frame: " + t);
        }
    }
    static boolean isB64Err(String t) { return t.length() > 4 && !t.substring(4).contains("-") && !t.substring(4).contains(" "); }

    static void writeFrame(OutputStream o, byte[] p) throws IOException {
        int n = p.length;
        o.write(new byte[]{(byte)(n>>>24),(byte)(n>>>16),(byte)(n>>>8),(byte)n}); o.write(p); o.flush();
    }
    static byte[] readFrame(DataInputStream i) {
        try { int n = i.readInt(); if (n < 0 || n > 1<<20) return null; byte[] b = new byte[n]; i.readFully(b); return b; }
        catch (Exception e) { return null; }
    }
    static byte[] hex(String s) { byte[] b = new byte[s.length()/2];
        for (int k = 0; k < b.length; k++) b[k] = (byte) Integer.parseInt(s.substring(2*k, 2*k+2), 16); return b; }
    static String hexs(byte[] b) { StringBuilder sb = new StringBuilder(); for (byte x : b) sb.append(String.format("%02x", x)); return sb.toString(); }
}
