package im.openx.twinspace.helper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Privileged uid=2000 (com.android.shell) local daemon running on 127.0.0.1:29528.
 * Unlocks Android 16's native multi-profile engines on Android 设备 without Root or APK patching:
 *  - Engine 1: android.os.usertype.profile.CLONE   (Seamless Contacts + Gallery App Twin)
 *  - Engine 2: android.os.usertype.profile.MANAGED (Isolated Work Space + 1-Tap Freeze)
 *  - Engine 3: android.os.usertype.profile.PRIVATE (Hidden Private Vault + 1-Tap Lock)
 *
 * Launch command:
 *   CLASSPATH=/data/local/tmp/twinspace_helper.dex app_process / im.openx.twinspace.helper.TwinSpaceHelper
 */
public final class TwinSpaceHelper {
    public static final int PORT = 29528;
    public static final String VERSION = "1.1.0-pure-android16";

    private static final Pattern USER_LINE_PATTERN = Pattern.compile(
            "id=(\\d+),\\s*name=([^,]*),\\s*type=([^,]*),\\s*flags=([^\\s\\(]+)(.*)"
    );

    private static final Set<String> BLOCKED_ROM_PACKAGES = new HashSet<>();
    static {
        String[] blocked = new String[]{
                "com.android.browser",
                "com.android.dialer",
                "com.android.mms",
                "com.android.settings",
                "com.android.alarmclock",
                "com.android.calendar",
                "com.android.soundrecorder",
                "com.android.contacts",
                "com.android.deskclock",
                "com.android.calculator2",
                "com.android.documentsui",
                "com.android.vending",
                "im.openx.twinspace"
        };
        for (String b : blocked) {
            BLOCKED_ROM_PACKAGES.add(b);
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "cli".equals(args[0])) {
            runCli(args);
            return;
        }
        System.out.println("[TwinSpaceHelper] Starting on 127.0.0.1:" + PORT + " (uid=" + android.os.Process.myUid() + ")");
        try {
            execShell("device_config put app_cloning enable_app_cloning_building_blocks true");
            execShell("device_config put app_cloning cloned_apps_enabled true");
            JSONObject purged = purgeSystemLauncherAppsFromAllProfiles();
            System.out.println("[TwinSpaceHelper] Startup system-clone purge: " + purged.toString());
        } catch (Throwable ignored) {
        }
        ExecutorService pool = Executors.newCachedThreadPool();
        try (ServerSocket server = new ServerSocket(PORT, 32, InetAddress.getByName("127.0.0.1"))) {
            server.setReuseAddress(true);
            while (true) {
                final Socket client = server.accept();
                pool.submit(() -> handleClient(client));
            }
        }
    }

    private static void runCli(String[] args) throws Exception {
        String sub = args.length > 1 ? args[1] : "status";
        if ("status".equals(sub)) {
            System.out.println(querySpacesJson().toString(2));
        } else if ("bootstrap".equals(sub)) {
            JSONObject r1 = ensureSpace("clone", "TwinSpaceClone");
            JSONObject r2 = ensureSpace("managed", "TwinSpaceWork");
            JSONObject r3 = ensureSpace("private", "TwinSpaceVault");
            JSONObject clean = purgeSystemLauncherAppsFromAllProfiles();
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("clone", r1);
            out.put("managed", r2);
            out.put("private", r3);
            out.put("purgedSystemApps", clean);
            System.out.println(out.toString(2));
        } else if ("purge-system".equals(sub)) {
            System.out.println(purgeSystemLauncherAppsFromAllProfiles().toString(2));
        } else if ("clone".equals(sub) && args.length >= 3) {
            String pkg = args[2];
            String spaceType = args.length >= 4 ? args[3] : "clone";
            JSONObject ensured = ensureSpace(spaceType, defaultSpaceName(spaceType));
            int uid = ensured.optInt("userId", -1);
            System.out.println(cloneAppIntoUser(uid, pkg).toString(2));
        }
    }

    private static void handleClient(Socket sock) {
        try (Socket s = sock) {
            s.setSoTimeout(15000);
            InputStream in = s.getInputStream();
            OutputStream out = s.getOutputStream();

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;
            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String path = parts.length > 1 ? parts[1] : "/";

            int contentLength = 0;
            String headerLine;
            while ((headerLine = readLine(in)) != null && !headerLine.isEmpty()) {
                int colon = headerLine.indexOf(':');
                if (colon > 0) {
                    String k = headerLine.substring(0, colon).trim().toLowerCase();
                    String v = headerLine.substring(colon + 1).trim();
                    if ("content-length".equals(k)) {
                        contentLength = Integer.parseInt(v);
                    }
                }
            }

            String bodyStr = "";
            if (contentLength > 0 && contentLength < 1024 * 1024) {
                byte[] buf = new byte[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(buf, read, contentLength - read);
                    if (n <= 0) break;
                    read += n;
                }
                bodyStr = new String(buf, 0, read, StandardCharsets.UTF_8);
            }

            JSONObject reqJson = bodyStr.trim().startsWith("{") ? new JSONObject(bodyStr) : new JSONObject();
            JSONObject resp = route(method, path, reqJson);
            writeHttpJson(out, 200, resp.toString());
        } catch (Throwable t) {
            try {
                JSONObject err = new JSONObject();
                err.put("ok", false);
                err.put("error", String.valueOf(t.getMessage()));
                writeHttpJson(sock.getOutputStream(), 500, err.toString());
            } catch (Throwable ignored) {
            }
        }
    }

    private static JSONObject route(String method, String path, JSONObject body) throws Exception {
        if ("/ping".equals(path)) {
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("service", "TwinSpaceHelper");
            o.put("version", VERSION);
            o.put("uid", android.os.Process.myUid());
            return o;
        }
        if ("/spaces".equals(path)) {
            return querySpacesJson();
        }
        if ("/ensure_space".equals(path) && "POST".equals(method)) {
            String spaceType = body.optString("spaceType", "clone");
            String name = body.optString("name", defaultSpaceName(spaceType));
            return ensureSpace(spaceType, name);
        }
        if ("/clone_app".equals(path) && "POST".equals(method)) {
            int userId = body.optInt("userId", -1);
            String spaceType = body.optString("spaceType", "clone");
            String pkg = sanitizePkg(body.optString("packageName", ""));
            if (pkg.isEmpty()) throw new IllegalArgumentException("Invalid packageName");
            if (userId <= 0) {
                JSONObject ensured = ensureSpace(spaceType, defaultSpaceName(spaceType));
                userId = ensured.optInt("userId", -1);
            }
            if (userId <= 0) throw new IllegalStateException("Failed to resolve target profile userId");
            return cloneAppIntoUser(userId, pkg);
        }
        if ("/remove_clone".equals(path) && "POST".equals(method)) {
            int userId = body.optInt("userId", -1);
            String pkg = sanitizePkg(body.optString("packageName", ""));
            if (userId <= 0 || pkg.isEmpty()) throw new IllegalArgumentException("Invalid userId or packageName");
            return removeCloneFromUser(userId, pkg);
        }
        if ("/launch_app".equals(path) && "POST".equals(method)) {
            int userId = body.optInt("userId", -1);
            String pkg = sanitizePkg(body.optString("packageName", ""));
            boolean dual = body.optBoolean("dualLaunch", false);
            if (userId < 0 || pkg.isEmpty()) throw new IllegalArgumentException("Invalid userId or packageName");
            return launchAppInUser(userId, pkg, dual);
        }
        if ("/stop_app".equals(path) && "POST".equals(method)) {
            int userId = body.optInt("userId", -1);
            String pkg = sanitizePkg(body.optString("packageName", ""));
            if (userId <= 0 || pkg.isEmpty()) throw new IllegalArgumentException("Invalid userId or packageName");
            ShellResult r = execShell("am force-stop --user " + userId + " " + pkg);
            JSONObject o = new JSONObject();
            o.put("ok", r.code == 0);
            o.put("userId", userId);
            o.put("packageName", pkg);
            o.put("output", r.out);
            return o;
        }
        if ("/set_space_running".equals(path) && "POST".equals(method)) {
            int userId = body.optInt("userId", -1);
            boolean running = body.optBoolean("running", true);
            if (userId <= 0) throw new IllegalArgumentException("Cannot stop owner user 0");
            ShellResult r = running
                    ? execShell("am start-user -w " + userId)
                    : execShell("am stop-user -f " + userId);
            if (running) {
                purgeSystemLauncherAppsFromUser(userId);
            }
            JSONObject o = new JSONObject();
            o.put("ok", r.code == 0);
            o.put("userId", userId);
            o.put("running", running);
            o.put("output", r.out);
            return o;
        }
        if ("/purge_system_clones".equals(path)) {
            return purgeSystemLauncherAppsFromAllProfiles();
        }
        JSONObject notFound = new JSONObject();
        notFound.put("ok", false);
        notFound.put("error", "Unknown endpoint: " + path);
        return notFound;
    }

    private static String defaultSpaceName(String spaceType) {
        if ("managed".equalsIgnoreCase(spaceType)) return "TwinSpaceWork";
        if ("private".equalsIgnoreCase(spaceType)) return "TwinSpaceVault";
        return "TwinSpaceClone";
    }

    private static boolean isSystemOrBuiltInPackage(String pkg, Set<String> systemPackages) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (systemPackages != null && systemPackages.contains(pkg)) return true;
        if (BLOCKED_ROM_PACKAGES.contains(pkg)) return true;
        if (pkg.startsWith("com.stepos.")) return true;
        return false;
    }

    private static JSONArray purgeSystemLauncherAppsFromUser(int userId) throws Exception {
        JSONArray removed = new JSONArray();
        if (userId <= 0) return removed;
        Set<String> sysInUser = listPackagesWithFlag(userId, "-s");
        ShellResult launchRes = execShell("cmd package query-activities --brief --user " + userId
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER");
        Set<String> candidatePkgs = new HashSet<>();
        for (String line : launchRes.out.split("\n")) {
            String t = line.trim();
            int slash = t.indexOf('/');
            if (slash > 0 && !t.startsWith("priority=") && !t.contains(" ")) {
                String p = t.substring(0, slash).trim();
                if (isSystemOrBuiltInPackage(p, sysInUser)) {
                    candidatePkgs.add(p);
                }
            }
        }
        for (String p : candidatePkgs) {
            ShellResult ur = execShell("pm uninstall --user " + userId + " " + p);
            if (ur.code == 0 || ur.out.contains("Success")) {
                removed.put("u" + userId + ":" + p);
            }
        }
        return removed;
    }

    private static JSONObject purgeSystemLauncherAppsFromAllProfiles() throws Exception {
        ShellResult userListRes = execShell("cmd user list -v");
        List<SpaceRecord> spaces = parseUserList(userListRes.out);
        JSONArray totalRemoved = new JSONArray();
        for (SpaceRecord sp : spaces) {
            if (sp.userId <= 0) continue;
            JSONArray r = purgeSystemLauncherAppsFromUser(sp.userId);
            for (int i = 0; i < r.length(); i++) {
                totalRemoved.put(r.getString(i));
            }
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("removedCount", totalRemoved.length());
        out.put("removed", totalRemoved);
        return out;
    }

    private static JSONObject querySpacesJson() throws Exception {
        ShellResult userListRes = execShell("cmd user list -v");
        List<SpaceRecord> spaces = parseUserList(userListRes.out);

        Set<String> user0ThirdParty = listPackagesForUser(0, true);
        Set<String> user0System = listPackagesWithFlag(0, "-s");
        Map<Integer, Map<String, Integer>> runningPidsByUser = queryRunningPidsByUser();

        JSONArray arr = new JSONArray();
        for (SpaceRecord sp : spaces) {
            if (sp.userId == 0) continue;
            // Proactively purge any system launcher icons that Android might have auto-restored
            purgeSystemLauncherAppsFromUser(sp.userId);

            JSONObject item = new JSONObject();
            item.put("userId", sp.userId);
            item.put("name", sp.name);
            item.put("rawType", sp.type);
            item.put("spaceKey", classifySpaceKey(sp.type));
            item.put("running", sp.running);
            item.put("visible", sp.visible);

            Set<String> thirdPartyInSpace = listPackagesForUser(sp.userId, true);
            Set<String> clonedSet = new HashSet<>();
            for (String p : thirdPartyInSpace) {
                if (!isSystemOrBuiltInPackage(p, user0System)) {
                    clonedSet.add(p);
                }
            }

            Map<String, Integer> pids = runningPidsByUser.getOrDefault(sp.userId, new HashMap<>());
            JSONArray pkgArray = new JSONArray();
            JSONObject pidMapJson = new JSONObject();
            for (String p : clonedSet) {
                pkgArray.put(p);
                if (pids.containsKey(p)) {
                    pidMapJson.put(p, pids.get(p));
                }
            }
            item.put("packages", pkgArray);
            item.put("runningPids", pidMapJson);
            item.put("activeProcessCount", pids.size());
            arr.put(item);
        }

        JSONObject root = new JSONObject();
        root.put("ok", true);
        root.put("helperVersion", VERSION);
        root.put("user0ThirdPartyCount", user0ThirdParty.size());
        root.put("spaces", arr);
        return root;
    }

    private static JSONObject ensureSpace(String spaceType, String name) throws Exception {
        String targetKey = spaceType.toLowerCase();
        ShellResult userListRes = execShell("cmd user list -v");
        for (SpaceRecord sp : parseUserList(userListRes.out)) {
            if (sp.userId != 0 && classifySpaceKey(sp.type).equals(targetKey)) {
                if (!sp.running) {
                    execShell("am start-user -w " + sp.userId);
                }
                JSONArray purged = purgeSystemLauncherAppsFromUser(sp.userId);
                JSONObject o = new JSONObject();
                o.put("ok", true);
                o.put("created", false);
                o.put("userId", sp.userId);
                o.put("spaceKey", targetKey);
                o.put("name", sp.name);
                o.put("purgedSystemApps", purged);
                return o;
            }
        }

        String safeName = name.replaceAll("[^A-Za-z0-9_\\-\\u4e00-\\u9fa5]", "");
        if (safeName.isEmpty()) safeName = defaultSpaceName(targetKey);

        String createCmd;
        if ("managed".equals(targetKey)) {
            createCmd = "pm create-user --profileOf 0 --managed " + safeName;
        } else if ("private".equals(targetKey)) {
            createCmd = "pm create-user --profileOf 0 --user-type android.os.usertype.profile.PRIVATE " + safeName;
        } else {
            createCmd = "pm create-user --profileOf 0 --user-type android.os.usertype.profile.CLONE " + safeName;
        }

        ShellResult cr = execShell(createCmd);
        int newId = -1;
        Matcher m = Pattern.compile("created user id (\\d+)").matcher(cr.out);
        if (m.find()) {
            newId = Integer.parseInt(m.group(1));
        }
        JSONArray purged = new JSONArray();
        if (newId > 0) {
            execShell("am start-user -w " + newId);
            purged = purgeSystemLauncherAppsFromUser(newId);
        }
        JSONObject o = new JSONObject();
        o.put("ok", newId > 0);
        o.put("created", newId > 0);
        o.put("userId", newId);
        o.put("spaceKey", targetKey);
        o.put("purgedSystemApps", purged);
        o.put("output", cr.out);
        return o;
    }

    private static JSONObject cloneAppIntoUser(int userId, String pkg) throws Exception {
        Set<String> user0System = listPackagesWithFlag(0, "-s");
        if (isSystemOrBuiltInPackage(pkg, user0System)) {
            JSONObject blocked = new JSONObject();
            blocked.put("ok", false);
            blocked.put("userId", userId);
            blocked.put("packageName", pkg);
            blocked.put("error", "纯净多开策略已启用：系统应用禁止多开 (" + pkg + ")");
            return blocked;
        }
        long t0 = System.currentTimeMillis();
        execShell("am start-user -w " + userId);
        ShellResult r = execShell("pm install-existing --user " + userId + " " + pkg);
        long elapsed = System.currentTimeMillis() - t0;
        boolean ok = r.code == 0 && r.out.contains("installed for user");
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("userId", userId);
        o.put("packageName", pkg);
        o.put("elapsedMs", elapsed);
        o.put("output", r.out.trim());
        return o;
    }

    private static JSONObject removeCloneFromUser(int userId, String pkg) throws Exception {
        ShellResult r = execShell("pm uninstall --user " + userId + " " + pkg);
        boolean ok = r.code == 0 || r.out.contains("Success");
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("userId", userId);
        o.put("packageName", pkg);
        o.put("output", r.out.trim());
        return o;
    }

    private static JSONObject launchAppInUser(int userId, String pkg, boolean dualLaunch) throws Exception {
        execShell("am start-user -w " + userId);
        String comp = resolveLauncherComponent(userId, pkg);
        if (comp.isEmpty()) {
            comp = resolveLauncherComponent(0, pkg);
        }
        if (comp.isEmpty()) {
            JSONObject err = new JSONObject();
            err.put("ok", false);
            err.put("error", "未找到可启动的主界面 Activity: " + pkg);
            return err;
        }
        if (dualLaunch) {
            execShell("am start --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n " + comp);
            Thread.sleep(280);
        }
        ShellResult r = execShell("am start --user " + userId
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
                + (dualLaunch ? " -f 0x10001000 " : " ")
                + "-n " + comp);
        JSONObject o = new JSONObject();
        o.put("ok", r.code == 0 && !r.out.contains("Error:"));
        o.put("userId", userId);
        o.put("packageName", pkg);
        o.put("component", comp);
        o.put("dualLaunch", dualLaunch);
        o.put("output", r.out.trim());
        return o;
    }

    private static String resolveLauncherComponent(int userId, String pkg) throws Exception {
        ShellResult r = execShell("cmd package resolve-activity --brief --user " + userId
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " + pkg);
        for (String line : r.out.split("\n")) {
            String t = line.trim();
            if (t.contains("/") && !t.startsWith("priority=") && !t.startsWith("No activity")) {
                return t;
            }
        }
        return "";
    }

    private static Set<String> listPackagesForUser(int userId, boolean thirdPartyOnly) throws Exception {
        return listPackagesWithFlag(userId, thirdPartyOnly ? "-3" : "");
    }

    private static Set<String> listPackagesWithFlag(int userId, String flag) throws Exception {
        String f = (flag == null || flag.trim().isEmpty()) ? "" : (flag.trim() + " ");
        ShellResult r = execShell("pm list packages " + f + "--user " + userId);
        Set<String> out = new HashSet<>();
        for (String line : r.out.split("\n")) {
            String t = line.trim();
            if (t.startsWith("package:")) {
                out.add(t.substring("package:".length()).trim());
            }
        }
        return out;
    }

    private static Map<Integer, Map<String, Integer>> queryRunningPidsByUser() throws Exception {
        Map<Integer, Map<String, Integer>> map = new HashMap<>();
        ShellResult r = execShell("ps -A -o USER,PID,NAME");
        Pattern uPat = Pattern.compile("^u(\\d+)_a\\d+$");
        for (String line : r.out.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            String[] cols = t.split("\\s+");
            if (cols.length < 3) continue;
            Matcher m = uPat.matcher(cols[0]);
            if (!m.matches()) continue;
            int uid = Integer.parseInt(m.group(1));
            int pid;
            try {
                pid = Integer.parseInt(cols[1]);
            } catch (NumberFormatException e) {
                continue;
            }
            String proc = cols[2];
            int colon = proc.indexOf(':');
            String basePkg = colon > 0 ? proc.substring(0, colon) : proc;
            if (basePkg.contains(".")) {
                map.computeIfAbsent(uid, k -> new HashMap<>()).putIfAbsent(basePkg, pid);
            }
        }
        return map;
    }

    private static String classifySpaceKey(String rawType) {
        String lower = rawType.toLowerCase();
        if (lower.contains("clone")) return "clone";
        if (lower.contains("managed")) return "managed";
        if (lower.contains("private")) return "private";
        return "other";
    }

    private static List<SpaceRecord> parseUserList(String text) {
        List<SpaceRecord> list = new ArrayList<>();
        for (String line : text.split("\n")) {
            Matcher m = USER_LINE_PATTERN.matcher(line.trim());
            if (m.find()) {
                SpaceRecord sr = new SpaceRecord();
                sr.userId = Integer.parseInt(m.group(1));
                sr.name = m.group(2).trim();
                sr.type = m.group(3).trim();
                String rest = m.group(5) != null ? m.group(5) : "";
                sr.running = rest.contains("(running)");
                sr.visible = rest.contains("(visible)");
                list.add(sr);
            }
        }
        return list;
    }

    private static String sanitizePkg(String raw) {
        if (raw == null) return "";
        String clean = raw.trim();
        if (!clean.matches("^[A-Za-z0-9_\\.]{3,128}$")) return "";
        return clean;
    }

    private static final class SpaceRecord {
        int userId;
        String name;
        String type;
        boolean running;
        boolean visible;
    }

    private static final class ShellResult {
        int code;
        String out;
    }

    private static ShellResult execShell(String cmd) throws Exception {
        Process p = new ProcessBuilder("sh", "-c", cmd + " 2>&1").start();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (InputStream is = p.getInputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
        }
        ShellResult sr = new ShellResult();
        sr.code = p.waitFor();
        sr.out = bos.toString(StandardCharsets.UTF_8.name());
        return sr;
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int prev = -1;
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') {
                byte[] b = bos.toByteArray();
                int len = (prev == '\r' && b.length > 0) ? b.length - 1 : b.length;
                return new String(b, 0, len, StandardCharsets.UTF_8);
            }
            bos.write(c);
            prev = c;
            if (bos.size() > 8192) break;
        }
        return bos.size() == 0 ? null : bos.toString(StandardCharsets.UTF_8.name());
    }

    private static void writeHttpJson(OutputStream out, int status, String json) throws Exception {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        String statusText = status == 200 ? "200 OK" : "500 Internal Server Error";
        String hdr = "HTTP/1.1 " + statusText + "\r\n"
                + "Content-Type: application/json; charset=utf-8\r\n"
                + "Content-Length: " + body.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(hdr.getBytes(StandardCharsets.UTF_8));
        out.write(body);
        out.flush();
    }
}
