package im.openx.twinspace;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 100% Zero-PC, Zero-Popup On-Device Bootstrapper for {@code TwinSpaceHelper} ({@code 127.0.0.1:29528}).
 *
 * Design Guarantees:
 *  1. Extracts the bundled {@code assets/twinspace_helper.dex.jar} and keeps {@code TwinSpaceHelper}
 *     alive across phone reboots and APK upgrades with ZERO PC connection required.
 *  2. NEVER sends ADB {@code CMD_AUTH(3, pubkey)} — 100% zero "Allow USB debugging?" popups.
 *  3. Gracefully no-ops in <50ms on stock devices without a local companion bridge or pre-authorized
 *     loopback adbd, allowing {@link StandaloneProfileEngine} (Managed Profile Owner) to handle
 *     offline cloning cleanly.
 */
public final class OnDeviceHelperBootstrapper {
    private static final String TAG = "TwinSpaceBootstrap";
    public static final String EXPECTED_HELPER_VERSION = "1.2.1-standalone-android16";
    public static final String HELPER_PING_URL = "http://127.0.0.1:29528/ping";
    private static final String ASSET_HELPER_JAR = "twinspace_helper.dex.jar";

    private static final String ACTION_SHARED_BUS_AUTH = "com.stepx.action.SHARED_BUS_AUTH";

    private static final int CMD_CNXN = 0x4e584e43;
    private static final int CMD_AUTH = 0x48545541;
    private static final int CMD_OPEN = 0x4e45504f;
    private static final int CMD_OKAY = 0x59414b4f;
    private static final int CMD_CLSE = 0x45534c43;
    private static final int CMD_WRTE = 0x45545257;
    private static final int PROTO_VERSION = 0x01000001;
    private static final int MAX_DATA = 1024 * 1024;

    private static final Object LOCK = new Object();
    private static volatile long sLastAttemptElapsedMs = 0L;

    private OnDeviceHelperBootstrapper() {}

    /** Fast health probe checking both liveness and up-to-date helper version. */
    public static boolean isHelperUpToDate() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(HELPER_PING_URL).openConnection();
            conn.setConnectTimeout(350);
            conn.setReadTimeout(700);
            if (conn.getResponseCode() == 200) {
                String body = readStream(conn.getInputStream());
                JSONObject j = new JSONObject(body);
                return j.optBoolean("ok", false)
                        && EXPECTED_HELPER_VERSION.equals(j.optString("version", ""));
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return false;
    }

    /** Returns true if any version of TwinSpaceHelper is responding on 127.0.0.1:29528. */
    public static boolean isHelperResponding() {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(HELPER_PING_URL).openConnection();
            conn.setConnectTimeout(350);
            conn.setReadTimeout(700);
            if (conn.getResponseCode() == 200) {
                JSONObject j = new JSONObject(readStream(conn.getInputStream()));
                return j.optBoolean("ok", false);
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return false;
    }

    public static void ensureHelperRunningAsync(final Context ctx, final String reason) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (StandaloneProfileEngine.isRunningInManagedProfile(appCtx)) {
            return;
        }
        new Thread(() -> ensureHelperRunning(appCtx, reason, 5000), "TwinSpaceHelperEnsure").start();
    }

    public static boolean ensureHelperRunning(Context ctx, String reason, int maxWaitMs) {
        if (ctx == null || StandaloneProfileEngine.isRunningInManagedProfile(ctx)) {
            return false;
        }
        if (isHelperUpToDate()) {
            return true;
        }
        synchronized (LOCK) {
            if (isHelperUpToDate()) {
                return true;
            }
            long now = SystemClock.elapsedRealtime();
            if (now - sLastAttemptElapsedMs < 1500L) {
                return isHelperResponding();
            }
            sLastAttemptElapsedMs = now;

            byte[] helperJar = readAssetBytes(ctx, ASSET_HELPER_JAR);
            if (helperJar == null || helperJar.length < 512) {
                Log.w(TAG, "Bundled " + ASSET_HELPER_JAR + " not found in APK assets");
                return isHelperResponding();
            }

            String deployScript = buildHelperDeployScript(helperJar);
            String authority = resolveSharedAuthAuthority(ctx);

            // Strategy 1: Signature-verified local standalone daemon exec (/v1/internal/exec)
            if (authority != null) {
                if (tryBootstrapViaDaemonExec(ctx, authority, deployScript, reason, maxWaitMs)) {
                    return true;
                }
                // Strategy 2: Pre-authorized loopback :5555 using shared signature key (CMD_AUTH(2) ONLY — zero popup!)
                if (tryBootstrapViaPreauthorizedLoopbackAdb(ctx, authority, deployScript, maxWaitMs)) {
                    return true;
                }
            }

            return isHelperResponding();
        }
    }

    private static boolean tryBootstrapViaDaemonExec(
            Context ctx,
            String authority,
            String deployScript,
            String reason,
            int maxWaitMs
    ) {
        HttpURLConnection conn = null;
        try {
            ContentResolver cr = ctx.getContentResolver();
            Uri uri = Uri.parse("content://" + authority);
            Bundle ticket = cr.call(uri, "get_daemon_ticket", "twinspace_" + reason, null);
            if (ticket == null || !ticket.getBoolean("ok", false)) {
                ticket = cr.call(uri, "ensure_standalone_bus", "twinspace_" + reason, null);
            }
            if (ticket == null) return false;

            int relayPort = ticket.getInt("relay_port", 18793);
            String token = ticket.getString("daemon_token", "");
            if (token == null || token.length() < 32) return false;

            JSONObject payload = new JSONObject();
            payload.put("command", deployScript);
            payload.put("timeout_ms", 12000);
            byte[] bodyBytes = payload.toString().getBytes(StandardCharsets.UTF_8);

            conn = (HttpURLConnection) new URL("http://127.0.0.1:" + relayPort + "/v1/internal/exec").openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(12000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("X-StepX-Token", token);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bodyBytes);
            }

            int code = conn.getResponseCode();
            if (code == 200) {
                Log.i(TAG, "Dispatched TwinSpaceHelper bootstrap via local daemon (" + reason + ")");
                return waitUntilHelperReady(maxWaitMs);
            }
        } catch (Throwable t) {
            Log.d(TAG, "Daemon exec bootstrap skipped: " + t.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
        return false;
    }

    private static boolean tryBootstrapViaPreauthorizedLoopbackAdb(
            Context ctx,
            String authority,
            String deployScript,
            int maxWaitMs
    ) {
        int[] ports = new int[]{5555, 5556};
        for (int port : ports) {
            if (!isTcpOpen(port, 160)) continue;
            try (Socket sock = new Socket()) {
                sock.connect(new InetSocketAddress("127.0.0.1", port), 1500);
                sock.setTcpNoDelay(true);
                sock.setSoTimeout(8000);
                InputStream in = sock.getInputStream();
                OutputStream out = sock.getOutputStream();

                byte[] banner = "host::features=shell_v2,cmd\0".getBytes(StandardCharsets.UTF_8);
                sendPacket(out, CMD_CNXN, PROTO_VERSION, MAX_DATA, banner);
                Packet pkt = readPacket(in);

                if (pkt.cmd == CMD_AUTH && pkt.arg0 == 1) {
                    // Sign challenge with paired key first, then master key — NEVER send CMD_AUTH(3)!
                    Uri uri = Uri.parse("content://" + authority);
                    Bundle extras = new Bundle();
                    extras.putByteArray("token", pkt.payload);
                    extras.putBoolean("create_if_missing", false);
                    Bundle sigRes = ctx.getContentResolver().call(uri, "sign_token", "paired_first", extras);
                    byte[] sig = sigRes != null ? sigRes.getByteArray("sig") : null;
                    if (sig != null && sig.length > 0) {
                        sendPacket(out, CMD_AUTH, 2, 0, sig);
                        pkt = readPacket(in);
                    }
                    if (pkt.cmd == CMD_AUTH && pkt.arg0 == 1) {
                        Bundle masterRes = ctx.getContentResolver().call(uri, "sign_token", "master_only", extras);
                        byte[] masterSig = masterRes != null ? masterRes.getByteArray("sig") : null;
                        if (masterSig != null && masterSig.length > 0) {
                            sendPacket(out, CMD_AUTH, 2, 0, masterSig);
                            pkt = readPacket(in);
                        }
                    }
                }

                if (pkt.cmd != CMD_CNXN) {
                    continue;
                }

                int localId = 1;
                byte[] cmdBytes = ("shell:" + deployScript + "\0").getBytes(StandardCharsets.UTF_8);
                sendPacket(out, CMD_OPEN, localId, 0, cmdBytes);

                long deadline = System.currentTimeMillis() + 8000L;
                int remoteId = 0;
                while (System.currentTimeMillis() < deadline) {
                    Packet p;
                    try {
                        p = readPacket(in);
                    } catch (EOFException eof) {
                        break;
                    }
                    if (p.cmd == CMD_OKAY && p.arg1 == localId) {
                        remoteId = p.arg0;
                    } else if (p.cmd == CMD_WRTE && p.arg1 == localId) {
                        remoteId = p.arg0;
                        sendPacket(out, CMD_OKAY, localId, remoteId, null);
                    } else if (p.cmd == CMD_CLSE) {
                        if (remoteId != 0) {
                            try { sendPacket(out, CMD_CLSE, localId, remoteId, null); } catch (Throwable ignored) {}
                        }
                        break;
                    }
                }
                if (waitUntilHelperReady(maxWaitMs)) {
                    return true;
                }
            } catch (Throwable t) {
                Log.d(TAG, "Loopback port " + port + " bootstrap skipped: " + t.getMessage());
            }
        }
        return false;
    }

    private static boolean waitUntilHelperReady(int maxWaitMs) {
        long deadline = SystemClock.elapsedRealtime() + Math.max(1200, maxWaitMs);
        while (SystemClock.elapsedRealtime() < deadline) {
            if (isHelperUpToDate() || isHelperResponding()) {
                return true;
            }
            try {
                Thread.sleep(140L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return isHelperResponding();
    }

    private static String resolveSharedAuthAuthority(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            int myUid = android.os.Process.myUid();
            Set<String> candidates = new LinkedHashSet<>();

            List<ResolveInfo> list = pm.queryIntentContentProviders(new Intent(ACTION_SHARED_BUS_AUTH), 0);
            if (list != null) {
                for (ResolveInfo ri : list) {
                    if (ri.providerInfo != null && ri.providerInfo.authority != null) {
                        candidates.add(ri.providerInfo.authority);
                    }
                }
            }

            for (String auth : candidates) {
                ProviderInfo pi = pm.resolveContentProvider(auth, 0);
                if (pi != null && pi.applicationInfo != null) {
                    if (pm.checkSignatures(myUid, pi.applicationInfo.uid) == PackageManager.SIGNATURE_MATCH) {
                        return auth;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String buildHelperDeployScript(byte[] jarBytes) {
        String b64 = Base64.encodeToString(jarBytes, Base64.NO_WRAP);
        StringBuilder sb = new StringBuilder(b64.length() + 1400);
        sb.append("rm -f /data/local/tmp/twinspace_helper.jar.b64 /data/local/tmp/twinspace_helper.jar.tmp; ");
        int chunk = 10000;
        for (int off = 0; off < b64.length(); off += chunk) {
            String part = b64.substring(off, Math.min(b64.length(), off + chunk));
            sb.append("printf '%s' '").append(part).append("' >> /data/local/tmp/twinspace_helper.jar.b64; ");
        }
        sb.append("base64 -d /data/local/tmp/twinspace_helper.jar.b64 > /data/local/tmp/twinspace_helper.jar.tmp && ")
          .append("rm -f /data/local/tmp/twinspace_helper.jar.b64 && ")
          .append("chmod 644 /data/local/tmp/twinspace_helper.jar.tmp && ")
          .append("mv /data/local/tmp/twinspace_helper.jar.tmp /data/local/tmp/twinspace_helper.jar && ")
          .append("dumpsys deviceidle whitelist +im.openx.twinspace >/dev/null 2>&1 || true; ")
          // Safely stop any older TwinSpaceHelper / StepCloneHelper supervisor without self-matching our deploy command
          .append("for p in $(ps -A -o pid,args | awk '/(TwinSpaceHelper|StepCloneHelper)/ && !/TWINSPACE_HELPER_BOOT_OK/ && !/awk/{print $1}'); do kill -9 \"$p\" >/dev/null 2>&1 || true; done; ")
          .append("sleep 0.15; ")
          .append("setsid sh -c 'while true; do CLASSPATH=/data/local/tmp/twinspace_helper.jar ")
          .append("/system/bin/app_process /system/bin im.openx.twinspace.helper.TwinSpaceHelper ")
          .append(">>/data/local/tmp/twinspace_helper.log 2>&1; sleep 1; done' </dev/null >/dev/null 2>&1 & ")
          .append("echo TWINSPACE_HELPER_BOOT_OK");
        return sb.toString();
    }

    private static boolean isTcpOpen(int port, int timeoutMs) {
        try (Socket s = new Socket()) {
            s.connect(new InetSocketAddress("127.0.0.1", port), timeoutMs);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static byte[] readAssetBytes(Context ctx, String assetName) {
        try (InputStream is = ctx.getAssets().open(assetName);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } catch (Throwable t) {
            return null;
        }
    }

    private static String readStream(InputStream is) throws IOException {
        if (is == null) return "";
        try (InputStream in = is; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static final class Packet {
        final int cmd;
        final int arg0;
        final int arg1;
        final byte[] payload;

        Packet(int cmd, int arg0, int arg1, byte[] payload) {
            this.cmd = cmd;
            this.arg0 = arg0;
            this.arg1 = arg1;
            this.payload = payload;
        }
    }

    private static void sendPacket(OutputStream out, int cmd, int arg0, int arg1, byte[] payload) throws IOException {
        int len = payload != null ? payload.length : 0;
        int sum = 0;
        if (payload != null) {
            for (byte b : payload) sum += (b & 0xFF);
        }
        ByteBuffer hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        hdr.putInt(cmd);
        hdr.putInt(arg0);
        hdr.putInt(arg1);
        hdr.putInt(len);
        hdr.putInt(sum);
        hdr.putInt(cmd ^ 0xFFFFFFFF);
        out.write(hdr.array());
        if (len > 0) out.write(payload);
        out.flush();
    }

    private static Packet readPacket(InputStream in) throws IOException {
        byte[] hdrBytes = new byte[24];
        int total = 0;
        while (total < 24) {
            int n = in.read(hdrBytes, total, 24 - total);
            if (n < 0) throw new EOFException("EOF reading ADB header");
            total += n;
        }
        ByteBuffer hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN);
        int cmd = hdr.getInt();
        int arg0 = hdr.getInt();
        int arg1 = hdr.getInt();
        int len = hdr.getInt();
        hdr.getInt();
        hdr.getInt();
        if (len < 0 || len > 2 * 1024 * 1024) {
            throw new IOException("Invalid ADB payload length: " + len);
        }
        byte[] body = len > 0 ? new byte[len] : null;
        int off = 0;
        while (off < len) {
            int n = in.read(body, off, len - off);
            if (n < 0) throw new EOFException("EOF reading ADB body");
            off += n;
        }
        return new Packet(cmd, arg0, arg1, body);
    }
}
