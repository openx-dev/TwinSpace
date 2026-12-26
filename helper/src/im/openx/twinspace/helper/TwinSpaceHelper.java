package im.openx.twinspace.helper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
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
 * Unlocks Android 14-16's native multi-profile engines without Root or APK patching:
 *  - Engine 1: android.os.usertype.profile.CLONE   (Seamless Contacts + Gallery App Twin)
 *  - Engine 2: android.os.usertype.profile.MANAGED (Isolated Work Space + 1-Tap Freeze)
 *  - Engine 3: android.os.usertype.profile.PRIVATE (Hidden Private Vault + 1-Tap Lock)
 *
 * Launch command:
 *   CLASSPATH=/data/local/tmp/twinspace_helper.jar app_process /system/bin im.openx.twinspace.helper.TwinSpaceHelper
 */
public final class TwinSpaceHelper {
    public static final int PORT = 29528;
    public static final String VERSION = "1.2.2-standalone-android16";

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
                "com.google.android.gms",
                "com.google.android.gsf",
                "com.google.android.gsf.login",
                "com.gms.android.ncm.overlay.common",
                "im.openx.twinspace"
        };
        Collections.addAll(BLOCKED_ROM_PACKAGES, blocked);
    }

    private static volatile Set<String> sCachedUser0SystemPkgs = Collections.emptySet();
    private static volatile Set<String> sCachedUser0ThirdPartyPkgs = Collections.emptySet();
    private static volatile long sLastUser0CacheMs = 0L;

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "cli".equals(args[0])) {
            runCli(args);
            return;
        }
        System.out.println("[TwinSpaceHelper] Starting v" + VERSION + " on 127.0.0.1:" + PORT
                + " (uid=" + android.os.Process.myUid() + ")");

        ExecutorService pool = Executors.newCachedThreadPool();
        // Run non-blocking startup maintenance in background so HTTP port :29528 binds in <50ms!
        pool.submit(() -> {
            try {
                execShell("device_config put app_cloning enable_app_cloning_building_blocks true");
                execShell("device_config put app_cloning cloned_apps_enabled true");
                healBrokenDisabledManagedProfiles();
                refreshUser0PackageCache(true);
                JSONObject purged = purgeSystemLauncherAppsFromAllProfiles();
                System.out.println("[TwinSpaceHelper] Startup maintenance complete: " + purged.toString());
            } catch (Throwable t) {
                System.out.println("[TwinSpaceHelper] Startup maintenance warning: " + t.getMessage());
            }
        });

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
            healBrokenDisabledManagedProfiles();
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
            s.setSoTimeout(20000);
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
            if (userId < 0 || pkg.isEmpty()) throw new IllegalArgumentException("Invalid userId or packageName");
            ShellResult r = execShell("am force-stop --user " + userId + " " + pkg);
            JSONObject o = new JSONObject();
            o.put("ok", r.code == 0 && !r.out.contains("Error:"));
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
                    ? execShell("timeout 4 am start-user -w " + userId)
                    : execShell("timeout 4 am stop-user -f " + userId);
            boolean ok = r.code == 0 && !r.out.contains("Error:") && !r.out.contains("SecurityException");
            if (running && ok) {
                purgeSystemLauncherAppsFromUser(userId);
            }
            JSONObject o = new JSONObject();
            o.put("ok", ok);
            o.put("userId", userId);
            o.put("running", running);
            o.put("output", r.out);
            if (!ok) {
                o.put("error", r.out.trim().isEmpty() ? "空间处于系统休眠或密码锁定状态，请先解锁" : r.out.trim());
            }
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

    private static synchronized void refreshUser0PackageCache(boolean force) throws Exception {
        long now = System.currentTimeMillis();
        if (!force && !sCachedUser0SystemPkgs.isEmpty() && (now - sLastUser0CacheMs < 60_000L)) {
            return;
        }
        Set<String> sys = listPackagesWithFlag(0, "-s");
        Set<String> third = listPackagesWithFlag(0, "-3");
        if (!sys.isEmpty()) sCachedUser0SystemPkgs = sys;
        if (!third.isEmpty()) sCachedUser0ThirdPartyPkgs = third;
        sLastUser0CacheMs = now;
    }

    /**
     * Automatically cleans up any half-provisioned FLAG_DISABLED Managed Profile that contains
     * zero user-cloned third-party apps (e.g., left behind by an interrupted pre-v3.1 provisioning flow).
     */
    private static void healBrokenDisabledManagedProfiles() {
        try {
            ShellResult userListRes = execShell("cmd user list -v");
            List<SpaceRecord> spaces = parseUserList(userListRes.out);
            Map<Integer, Set<String>> fallbackByUser = null;
            for (SpaceRecord sp : spaces) {
                if (sp.userId <= 0 || !sp.disabled || !"managed".equals(classifySpaceKey(sp.type))) {
                    continue;
                }
                if (fallbackByUser == null) {
                    fallbackByUser = parseThirdPartyPackagesByUserFromDumpsys();
                }
                Set<String> pkgs = fallbackByUser.getOrDefault(sp.userId, Collections.emptySet());
                boolean hasRealClones = false;
                for (String p : pkgs) {
                    if (!"im.openx.twinspace".equals(p) && !BLOCKED_ROM_PACKAGES.contains(p) && !p.startsWith("com.stepos.")) {
                        hasRealClones = true;
                        break;
                    }
                }
                if (!hasRealClones) {
                    System.out.println("[TwinSpaceHelper] Removing empty stuck FLAG_DISABLED managed profile user " + sp.userId);
                    execShell("pm remove-user " + sp.userId);
                }
            }
        } catch (Throwable t) {
            System.out.println("[TwinSpaceHelper] healBrokenDisabledManagedProfiles warning: " + t.getMessage());
        }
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
        refreshUser0PackageCache(false);
        ShellResult launchRes = execShell("cmd package query-activities --brief --user " + userId
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER");
        if (launchRes.out.contains("SecurityException")) {
            return removed;
        }
        Set<String> candidatePkgs = new HashSet<>();
        for (String line : launchRes.out.split("\n")) {
            String t = line.trim();
            int slash = t.indexOf('/');
            if (slash > 0 && !t.startsWith("priority=") && !t.contains(" ")) {
                String p = t.substring(0, slash).trim();
                if (isSystemOrBuiltInPackage(p, sCachedUser0SystemPkgs)) {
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
            if (sp.userId <= 0 || sp.disabled) continue;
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
        refreshUser0PackageCache(false);
        ShellResult userListRes = execShell("cmd user list -v");
        List<SpaceRecord> spaces = parseUserList(userListRes.out);

        // If a broken empty DISABLED managed profile is found, heal it transparently
        boolean healedAny = false;
        for (SpaceRecord sp : spaces) {
            if (sp.userId > 0 && sp.disabled && "managed".equals(classifySpaceKey(sp.type))) {
                healBrokenDisabledManagedProfiles();
                healedAny = true;
                break;
            }
        }
        if (healedAny) {
            userListRes = execShell("cmd user list -v");
            spaces = parseUserList(userListRes.out);
        }

        Map<Integer, Map<String, Integer>> runningPidsByUser = queryRunningPidsByUser();
        Map<Integer, Set<String>> dumpsysFallback = null;

        JSONArray arr = new JSONArray();
        for (SpaceRecord sp : spaces) {
            if (sp.userId == 0 || sp.disabled) continue;

            JSONObject item = new JSONObject();
            item.put("userId", sp.userId);
            item.put("name", sp.name);
            item.put("rawType", sp.type);
            item.put("spaceKey", classifySpaceKey(sp.type));
            item.put("running", sp.running && !sp.quietMode);
            item.put("visible", sp.visible);

            ShellResult pmRes = execShell("pm list packages -3 --user " + sp.userId);
            Set<String> thirdPartyInSpace = new HashSet<>();
            if (pmRes.code == 0 && !pmRes.out.contains("SecurityException")) {
                for (String line : pmRes.out.split("\n")) {
                    String t = line.trim();
                    if (t.startsWith("package:")) {
                        thirdPartyInSpace.add(t.substring("package:".length()).trim());
                    }
                }
            } else {
                if (dumpsysFallback == null) {
                    dumpsysFallback = parseThirdPartyPackagesByUserFromDumpsys();
                }
                thirdPartyInSpace.addAll(dumpsysFallback.getOrDefault(sp.userId, Collections.emptySet()));
            }

            Set<String> clonedSet = new HashSet<>();
            for (String p : thirdPartyInSpace) {
                if (!isSystemOrBuiltInPackage(p, sCachedUser0SystemPkgs)) {
                    clonedSet.add(p);
                }
            }

            Map<String, Integer> pids = runningPidsByUser.getOrDefault(sp.userId, new HashMap<>());
            JSONArray pkgArray = new JSONArray();
            JSONObject pidMapJson = new JSONObject();
            int activeCloneProcs = 0;
            for (String p : clonedSet) {
                pkgArray.put(p);
                if (pids.containsKey(p)) {
                    pidMapJson.put(p, pids.get(p));
                    activeCloneProcs++;
                }
            }
            item.put("packages", pkgArray);
            item.put("runningPids", pidMapJson);
            item.put("activeProcessCount", activeCloneProcs);
            arr.put(item);
        }

        JSONObject user0PidsJson = new JSONObject();
        Map<String, Integer> u0Pids = runningPidsByUser.getOrDefault(0, Collections.emptyMap());
        if (u0Pids.containsKey("com.whatsapp.w4b")) {
            user0PidsJson.put("com.whatsapp.w4b", u0Pids.get("com.whatsapp.w4b"));
        }

        JSONObject root = new JSONObject();
        root.put("ok", true);
        root.put("helperVersion", VERSION);
        root.put("user0ThirdPartyCount", sCachedUser0ThirdPartyPkgs.size());
        root.put("user0CompanionPids", user0PidsJson);
        root.put("spaces", arr);
        return root;
    }

    private static JSONObject ensureSpace(String spaceType, String name) throws Exception {
        String targetKey = spaceType.toLowerCase();
        healBrokenDisabledManagedProfiles();
        ShellResult userListRes = execShell("cmd user list -v");
        for (SpaceRecord sp : parseUserList(userListRes.out)) {
            if (sp.userId != 0 && !sp.disabled && classifySpaceKey(sp.type).equals(targetKey)) {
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
        refreshUser0PackageCache(false);
        if (isSystemOrBuiltInPackage(pkg, sCachedUser0SystemPkgs)) {
            JSONObject blocked = new JSONObject();
            blocked.put("ok", false);
            blocked.put("userId", userId);
            blocked.put("packageName", pkg);
            blocked.put("error", "纯净多开策略已启用：系统应用禁止多开 (" + pkg + ")");
            return blocked;
        }
        long t0 = System.currentTimeMillis();
        execShell("am start-user -w " + userId);

        // Install base.apk + all split_*.apk zero-copy via pm install-existing (--wait ensures PackageManager broadcasts settle!)
        ShellResult r = execShell("pm install-existing --wait --user " + userId + " " + pkg);
        if (r.code != 0 && (r.out.contains("Unknown option") || r.out.contains("illegal option"))) {
            r = execShell("pm install-existing --user " + userId + " " + pkg);
        }

        boolean ok = r.code == 0 && (r.out.contains("installed for user")
                || r.out.contains("Received intent for package install"));
        if (!ok && !r.out.contains("SecurityException")) {
            // Double-check if package is already installed in target user
            ShellResult checkPath = execShell("pm path --user " + userId + " " + pkg);
            if (checkPath.code == 0 && checkPath.out.contains("package:")) {
                ok = true;
            }
        }
        if (ok) {
            // Ensure app is enabled and unhidden inside the target user
            execShell("pm enable --user " + userId + " " + pkg);
            execShell("cmd package unhide --user " + userId + " " + pkg);
        }

        long elapsed = System.currentTimeMillis() - t0;
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("userId", userId);
        o.put("packageName", pkg);
        o.put("elapsedMs", elapsed);
        o.put("output", r.out.trim());
        if (!ok) {
            o.put("error", r.out.trim());
        }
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
        if (!ok) {
            o.put("error", r.out.trim());
        }
        return o;
    }

    private static JSONObject launchAppInUser(int userId, String pkg, boolean dualLaunch) throws Exception {
        if (userId > 0) {
            execShell("am start-user -w " + userId);
        }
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
            String primaryComp = comp;
            if (userId == 0 && "com.whatsapp.w4b".equals(pkg)) {
                String waPrimary = resolveLauncherComponent(0, "com.whatsapp");
                if (!waPrimary.isEmpty()) {
                    primaryComp = waPrimary;
                }
            }
            execShell("am start --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000 -n " + primaryComp);
            Thread.sleep(280);
        }
        String flags = dualLaunch ? "0x10001000" : "0x10200000";
        ShellResult r = execShell("am start --user " + userId
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER"
                + " -f " + flags + " -n " + comp);
        boolean ok = r.code == 0 && !r.out.contains("Error:") && !r.out.contains("SecurityException");
        JSONObject o = new JSONObject();
        o.put("ok", ok);
        o.put("userId", userId);
        o.put("packageName", pkg);
        o.put("component", comp);
        o.put("dualLaunch", dualLaunch);
        o.put("output", r.out.trim());
        if (!ok) {
            o.put("error", r.out.trim());
        }
        return o;
    }

    private static String resolveLauncherComponent(int userId, String pkg) throws Exception {
        ShellResult r = execShell("cmd package resolve-activity --brief --user " + userId
                + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER " + pkg);
        if (!r.out.contains("SecurityException")) {
            for (String line : r.out.split("\n")) {
                String t = line.trim();
                if (t.contains("/") && !t.startsWith("priority=") && !t.startsWith("No activity") && !t.contains(" ")) {
                    return t;
                }
            }
        }
        return "";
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

    /**
     * Fallback package scanner using `dumpsys package` so even Managed Profiles with
     * `no_debugging_features` (where `pm list packages --user 11` throws SecurityException)
     * report accurate installed third-party packages.
     */
    private static Map<Integer, Set<String>> parseThirdPartyPackagesByUserFromDumpsys() throws Exception {
        Map<Integer, Set<String>> byUser = new HashMap<>();
        ShellResult r = execShell("dumpsys package");
        String currentPkg = null;
        boolean currentIsSystem = false;
        Pattern userPat = Pattern.compile("^User\\s+(\\d+):.*installed=true.*");

        for (String raw : r.out.split("\n")) {
            String line = raw.trim();
            if (line.startsWith("Package [")) {
                int open = line.indexOf('[');
                int close = line.indexOf(']', open + 1);
                if (open >= 0 && close > open) {
                    currentPkg = line.substring(open + 1, close).trim();
                    currentIsSystem = false;
                }
            } else if (currentPkg != null && line.startsWith("pkgFlags=[") && line.contains("SYSTEM")) {
                currentIsSystem = true;
            } else if (currentPkg != null && !currentIsSystem && line.startsWith("User ")) {
                Matcher m = userPat.matcher(line);
                if (m.matches()) {
                    int uid = Integer.parseInt(m.group(1));
                    if (uid > 0) {
                        byUser.computeIfAbsent(uid, k -> new HashSet<>()).add(currentPkg);
                    }
                }
            }
        }
        return byUser;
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
                sr.flags = m.group(4) != null ? m.group(4).trim() : "";
                sr.disabled = sr.flags.contains("DISABLED");
                sr.quietMode = sr.flags.contains("QUIET_MODE");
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
        String flags;
        boolean disabled;
        boolean quietMode;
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
