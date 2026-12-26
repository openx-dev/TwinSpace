package im.openx.twinspace;

import android.app.ActivityOptions;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.UserHandle;
import android.os.UserManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dual-mode Android 16 Multi-Space & App Cloning Client:
 *  - Mode A (Full Read/Write): Communicates with local uid=2000 TwinSpaceHelper on 127.0.0.1:29528
 *    to create CLONE / MANAGED / PRIVATE profiles, zero-copy clone apps, freeze/lock vaults, and dual-launch.
 *  - Mode B (Pure SDK Standalone Fallback): Uses Android 16's LauncherApps + UserManager + ACCESS_HIDDEN_PROFILES
 *    so already-cloned apps continue to enumerate, launch, and pin badged desktop shortcuts even offline after reboot!
 */
public final class TwinEngineClient {
    public static final String HELPER_BASE = "http://127.0.0.1:29528";
    public static final String STANDALONE_AI_RELAY_BASE = "http://127.0.0.1:18793";
    public static final String AI_GATEWAY_BASE = "http://127.0.0.1:18800";

    public static final String PKG_WHATSAPP = "com.whatsapp";
    public static final String PKG_WHATSAPP_COMPANION = "com.whatsapp.w4b";
    private static final String PREFS_COMPANION = "twinspace_companion";
    private static final String KEY_WA_COMPANION_DETACHED = "wa_companion_detached";

    public static final class SpaceStatus {
        public String spaceKey;   // "clone" | "managed" | "private"
        public String title;
        public String shortTag;   // "双开" | "工作" | "私密"
        public String subtitle;
        public int badgeColor;
        public String badgeLabel; // "2" | "工" | "密"
        public boolean exists;
        public int userId = -1;
        public boolean running;
        public int activeProcessCount;
        public Set<String> packages = new HashSet<>();
        public Map<String, Integer> runningPids = new HashMap<>();
    }

    public static final class AppEntry {
        public String packageName;
        public String label;
        public String category = "AI 与工具";
        public boolean isSystemApp;
        public Drawable icon;
        public int cloneUserId = -1;
        public int managedUserId = -1;
        public int privateUserId = -1;
        public int clonePid = 0;
        public int managedPid = 0;
        public int privatePid = 0;
        public boolean companionTwinActive = false;
    }

    public static final class ClonedInstance {
        public String packageName;
        public String primaryPackageName = "";
        public String label;
        public Drawable baseIcon;
        public String spaceKey;
        public String spaceTag;
        public String shortTag;
        public String badgeSymbol;
        public int badgeColor;
        public int userId;
        public int runningPid;
        public boolean spaceRunning;
        public boolean isOfficialCompanion;
    }

    public static final class EngineSnapshot {
        public boolean helperOnline;
        public boolean standaloneProfileReady;
        public boolean runningInsideManagedProfile;
        public boolean hasUnreadyProfile;
        public boolean oemCrossUserPkgBug;
        public boolean whatsappCompanionInstalled;
        public String helperVersion = "";
        public SpaceStatus cloneSpace;
        public SpaceStatus managedSpace;
        public SpaceStatus privateSpace;
        public List<ClonedInstance> clonedInstances = new ArrayList<>();
        public List<AppEntry> installableApps = new ArrayList<>();
    }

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
        for (String b : blocked) {
            BLOCKED_ROM_PACKAGES.add(b);
        }
    }

    public static boolean isSystemOrBuiltInApp(ApplicationInfo ai, String pkg) {
        if (pkg == null || pkg.isEmpty()) return true;
        if (BLOCKED_ROM_PACKAGES.contains(pkg)) return true;
        if (pkg.startsWith("com.stepos.")) return true;
        if (ai != null && (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0) return true;
        return false;
    }

    /**
     * Detects customized Android 16 ROMs whose system_server AppOps/CTA hook queries User 0's
     * PackageManager without clearing Binder calling identity during getInstalledPackages(0) in
     * secondary profiles (throwing SecurityException: INTERACT_ACROSS_USERS and breaking WhatsApp /v2/exist).
     */
    public static boolean hasOemSecondaryUserPackageListBug(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            pm.getPermissionInfo("com.android.permission.GET_INSTALLED_APPS", 0);
            try {
                pm.getPackageInfo("com.stepos.safe", 0);
                return true;
            } catch (Throwable ignored) {
            }
            try {
                pm.getPackageInfo("com.stepos.filemanager", 0);
                return true;
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public static boolean isPackageInstalledInUser0(Context ctx, String pkg) {
        try {
            ctx.getPackageManager().getApplicationInfo(pkg, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean isWhatsappCompanionDetached(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_COMPANION, Context.MODE_PRIVATE);
        return sp.getBoolean(KEY_WA_COMPANION_DETACHED, false);
    }

    public static void setWhatsappCompanionDetached(Context ctx, boolean detached) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS_COMPANION, Context.MODE_PRIVATE);
        sp.edit().putBoolean(KEY_WA_COMPANION_DETACHED, detached).apply();
    }

    public static EngineSnapshot loadSnapshot(Context ctx, boolean unusedIncludeSystemApps) {
        EngineSnapshot snap = new EngineSnapshot();
        snap.cloneSpace = buildDefaultSpace("clone");
        snap.managedSpace = buildDefaultSpace("managed");
        snap.privateSpace = buildDefaultSpace("private");

        // 1. Check 100% Standalone Managed Profile Owner engine (works offline with ZERO PC/Wi-Fi/ADB!)
        snap.runningInsideManagedProfile = StandaloneProfileEngine.isRunningInManagedProfile(ctx);
        snap.standaloneProfileReady = StandaloneProfileEngine.isStandaloneReady(ctx);

        // 2. Auto-bootstrap bundled TwinSpaceHelper (:29528) on-device (100% zero PC, zero popup) if available
        if (!snap.runningInsideManagedProfile && !OnDeviceHelperBootstrapper.isHelperUpToDate()) {
            OnDeviceHelperBootstrapper.ensureHelperRunning(ctx, "load_snapshot", 4500);
        }

        // 3. Probe TwinSpaceHelper (:29528) for 4-open (CLONE + MANAGED + PRIVATE)
        Map<String, Integer> user0CompanionPids = new HashMap<>();
        try {
            JSONObject res = httpJson("GET", HELPER_BASE + "/spaces", null, 5000);
            if (res != null && res.optBoolean("ok", false)) {
                snap.helperOnline = true;
                snap.helperVersion = res.optString("helperVersion", "1.2.1");
                JSONObject compPids = res.optJSONObject("user0CompanionPids");
                if (compPids != null) {
                    JSONArray cNames = compPids.names();
                    if (cNames != null) {
                        for (int k = 0; k < cNames.length(); k++) {
                            String ck = cNames.getString(k);
                            user0CompanionPids.put(ck, compPids.optInt(ck, 0));
                        }
                    }
                }
                JSONArray arr = res.optJSONArray("spaces");
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject sp = arr.getJSONObject(i);
                        String key = sp.optString("spaceKey", "");
                        SpaceStatus target = null;
                        if ("clone".equals(key)) target = snap.cloneSpace;
                        else if ("managed".equals(key)) target = snap.managedSpace;
                        else if ("private".equals(key)) target = snap.privateSpace;
                        if (target != null) {
                            target.exists = true;
                            target.userId = sp.optInt("userId", -1);
                            target.running = sp.optBoolean("running", false);
                            target.activeProcessCount = sp.optInt("activeProcessCount", 0);
                            JSONArray pkgs = sp.optJSONArray("packages");
                            if (pkgs != null) {
                                for (int j = 0; j < pkgs.length(); j++) {
                                    target.packages.add(pkgs.getString(j));
                                }
                            }
                            JSONObject pids = sp.optJSONObject("runningPids");
                            if (pids != null) {
                                JSONArray names = pids.names();
                                if (names != null) {
                                    for (int j = 0; j < names.length(); j++) {
                                        String pk = names.getString(j);
                                        target.runningPids.put(pk, pids.optInt(pk, 0));
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
            snap.helperOnline = false;
        }

        // 4. Always augment via Pure Android 16 SDK (LauncherApps + UserManager) so Profile-Owner Managed
        //    Profiles and offline spaces merge seamlessly in both Helper and Standalone modes!
        augmentFromLauncherAppsSdk(ctx, snap);
        snap.hasUnreadyProfile = !snap.helperOnline
                && !snap.standaloneProfileReady
                && (snap.managedSpace.exists || StandaloneProfileEngine.hasSecondaryProfile(ctx));

        // 3. Build Installed App Catalog & Cloned Instance Matrix (Pure Third-Party Apps Only)
        PackageManager pm = ctx.getPackageManager();
        Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
        mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> resolves = pm.queryIntentActivities(mainIntent, 0);

        Map<String, AppEntry> seen = new HashMap<>();
        for (ResolveInfo ri : resolves) {
            if (ri.activityInfo == null) continue;
            String pkg = ri.activityInfo.packageName;
            if (ctx.getPackageName().equals(pkg) || seen.containsKey(pkg)) continue;
            ApplicationInfo ai = ri.activityInfo.applicationInfo;
            if (isSystemOrBuiltInApp(ai, pkg)) {
                snap.cloneSpace.packages.remove(pkg);
                snap.managedSpace.packages.remove(pkg);
                snap.privateSpace.packages.remove(pkg);
                continue;
            }
            AppEntry entry = new AppEntry();
            entry.packageName = pkg;
            CharSequence lb = ri.loadLabel(pm);
            entry.label = lb != null ? lb.toString() : pkg;
            entry.category = UiKit.classifyAppCategory(pkg, entry.label);
            entry.isSystemApp = false;
            try {
                entry.icon = ri.loadIcon(pm);
            } catch (Throwable ignored) {
            }

            attachClonedSpaces(entry, snap);
            seen.put(pkg, entry);
        }

        // Fallback via LauncherApps for primary user (crucial on StepOS if GET_INSTALLED_APPS is denied!)
        try {
            LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            if (la != null) {
                List<LauncherActivityInfo> primaryActs = la.getActivityList(null, android.os.Process.myUserHandle());
                if (primaryActs != null) {
                    for (LauncherActivityInfo info : primaryActs) {
                        String pkg = info.getComponentName().getPackageName();
                        if (ctx.getPackageName().equals(pkg) || seen.containsKey(pkg)) continue;
                        ApplicationInfo ai = info.getApplicationInfo();
                        if (isSystemOrBuiltInApp(ai, pkg)) {
                            snap.cloneSpace.packages.remove(pkg);
                            snap.managedSpace.packages.remove(pkg);
                            snap.privateSpace.packages.remove(pkg);
                            continue;
                        }
                        AppEntry entry = new AppEntry();
                        entry.packageName = pkg;
                        CharSequence lb = info.getLabel();
                        entry.label = lb != null ? lb.toString() : pkg;
                        entry.category = UiKit.classifyAppCategory(pkg, entry.label);
                        entry.isSystemApp = false;
                        try {
                            entry.icon = info.getIcon(0);
                        } catch (Throwable ignored) {}
                        attachClonedSpaces(entry, snap);
                        seen.put(pkg, entry);
                    }
                }
            }
        } catch (Throwable ignored) {}

        // Also include any cloned package in a locked/quiet space whose icon comes from PM getApplicationInfo
        addRemainingSpacePackages(ctx, pm, snap.cloneSpace, seen, snap.clonedInstances);
        addRemainingSpacePackages(ctx, pm, snap.managedSpace, seen, snap.clonedInstances);
        addRemainingSpacePackages(ctx, pm, snap.privateSpace, seen, snap.clonedInstances);

        // 5. StepOS / OEM Cross-User Compatibility Engine for WhatsApp Dual-Open:
        //    When secondary profiles trigger OEM getInstalledPackages(0) INTERACT_ACROSS_USERS crashes
        //    in WhatsApp registration, seamlessly integrate User 0 official parallel WhatsApp (com.whatsapp.w4b)
        //    as a first-class zero-ban-risk dual-open instance inside TwinSpace!
        snap.oemCrossUserPkgBug = hasOemSecondaryUserPackageListBug(ctx);
        snap.whatsappCompanionInstalled = isPackageInstalledInUser0(ctx, PKG_WHATSAPP_COMPANION);
        if (snap.whatsappCompanionInstalled && isPackageInstalledInUser0(ctx, PKG_WHATSAPP)
                && !isWhatsappCompanionDetached(ctx)) {
            if (snap.oemCrossUserPkgBug && snap.helperOnline) {
                // Auto-retire any broken secondary-profile com.whatsapp stub so the user never hits "无法连接"
                if (snap.cloneSpace.exists && snap.cloneSpace.packages.remove(PKG_WHATSAPP)) {
                    try { removeClone(snap.cloneSpace.userId, PKG_WHATSAPP); } catch (Throwable ignored) {}
                }
                if (snap.managedSpace.exists && snap.managedSpace.packages.remove(PKG_WHATSAPP)) {
                    try { removeClone(snap.managedSpace.userId, PKG_WHATSAPP); } catch (Throwable ignored) {}
                }
                for (int i = snap.clonedInstances.size() - 1; i >= 0; i--) {
                    ClonedInstance existing = snap.clonedInstances.get(i);
                    if (PKG_WHATSAPP.equals(existing.packageName) && existing.userId > 0) {
                        snap.clonedInstances.remove(i);
                    }
                }
            }
            AppEntry waPrimary = seen.get(PKG_WHATSAPP);
            AppEntry waCompEntry = seen.remove(PKG_WHATSAPP_COMPANION);
            if (waPrimary != null) {
                waPrimary.companionTwinActive = true;
                if (snap.oemCrossUserPkgBug) {
                    waPrimary.cloneUserId = -1;
                    waPrimary.managedUserId = -1;
                }
            }
            Drawable compIcon = waPrimary != null && waPrimary.icon != null
                    ? waPrimary.icon
                    : (waCompEntry != null ? waCompEntry.icon : null);
            if (compIcon == null) {
                try {
                    compIcon = pm.getApplicationIcon(PKG_WHATSAPP_COMPANION);
                } catch (Throwable ignored) {}
            }
            ClonedInstance compCi = new ClonedInstance();
            compCi.packageName = PKG_WHATSAPP_COMPANION;
            compCi.primaryPackageName = PKG_WHATSAPP;
            compCi.label = "WhatsApp";
            compCi.baseIcon = compIcon;
            compCi.spaceKey = "clone";
            compCi.spaceTag = "官方独立双开舱";
            compCi.shortTag = "官方双开";
            compCi.badgeSymbol = "2";
            compCi.badgeColor = 0xFF10B981;
            compCi.userId = 0;
            compCi.runningPid = user0CompanionPids.getOrDefault(PKG_WHATSAPP_COMPANION, 0);
            compCi.spaceRunning = true;
            compCi.isOfficialCompanion = true;
            snap.clonedInstances.add(compCi);
        }

        snap.installableApps.addAll(seen.values());
        Collections.sort(snap.installableApps, new Comparator<AppEntry>() {
            @Override
            public int compare(AppEntry a, AppEntry b) {
                if (a.isSystemApp != b.isSystemApp) return a.isSystemApp ? 1 : -1;
                return a.label.compareToIgnoreCase(b.label);
            }
        });
        Collections.sort(snap.clonedInstances, new Comparator<ClonedInstance>() {
            @Override
            public int compare(ClonedInstance a, ClonedInstance b) {
                int c = Integer.compare(a.userId, b.userId);
                return c != 0 ? c : a.label.compareToIgnoreCase(b.label);
            }
        });
        return snap;
    }

    private static void attachClonedSpaces(AppEntry entry, EngineSnapshot snap) {
        String pkg = entry.packageName;
        if (snap.cloneSpace.exists && snap.cloneSpace.packages.contains(pkg)) {
            entry.cloneUserId = snap.cloneSpace.userId;
            entry.clonePid = snap.cloneSpace.runningPids.getOrDefault(pkg, 0);
            snap.clonedInstances.add(makeInstance(entry, snap.cloneSpace));
        }
        if (snap.managedSpace.exists && snap.managedSpace.packages.contains(pkg)) {
            entry.managedUserId = snap.managedSpace.userId;
            entry.managedPid = snap.managedSpace.runningPids.getOrDefault(pkg, 0);
            snap.clonedInstances.add(makeInstance(entry, snap.managedSpace));
        }
        if (snap.privateSpace.exists && snap.privateSpace.packages.contains(pkg)) {
            entry.privateUserId = snap.privateSpace.userId;
            entry.privatePid = snap.privateSpace.runningPids.getOrDefault(pkg, 0);
            snap.clonedInstances.add(makeInstance(entry, snap.privateSpace));
        }
    }

    private static void addRemainingSpacePackages(
            Context ctx,
            PackageManager pm,
            SpaceStatus sp,
            Map<String, AppEntry> seen,
            List<ClonedInstance> out
    ) {
        if (!sp.exists) return;
        for (String pkg : sp.packages) {
            if (ctx.getPackageName().equals(pkg)) continue;
            boolean alreadyAdded = false;
            for (ClonedInstance ci : out) {
                if (ci.userId == sp.userId && ci.packageName.equals(pkg)) {
                    alreadyAdded = true;
                    break;
                }
            }
            if (alreadyAdded) continue;
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                if (isSystemOrBuiltInApp(ai, pkg)) continue;
                AppEntry e = seen.get(pkg);
                if (e == null) {
                    e = new AppEntry();
                    e.packageName = pkg;
                    CharSequence lb = pm.getApplicationLabel(ai);
                    e.label = lb != null ? lb.toString() : pkg;
                    e.icon = pm.getApplicationIcon(ai);
                    e.isSystemApp = false;
                    seen.put(pkg, e);
                }
                out.add(makeInstance(e, sp));
            } catch (Throwable ignored) {
            }
        }
    }

    private static ClonedInstance makeInstance(AppEntry e, SpaceStatus sp) {
        ClonedInstance ci = new ClonedInstance();
        ci.packageName = e.packageName;
        ci.label = e.label;
        ci.baseIcon = e.icon;
        ci.spaceKey = sp.spaceKey;
        ci.spaceTag = sp.title;
        ci.shortTag = sp.shortTag;
        ci.badgeSymbol = sp.badgeLabel;
        ci.badgeColor = sp.badgeColor;
        ci.userId = sp.userId;
        ci.runningPid = sp.runningPids.getOrDefault(e.packageName, 0);
        ci.spaceRunning = sp.running;
        return ci;
    }

    private static SpaceStatus buildDefaultSpace(String key) {
        SpaceStatus s = new SpaceStatus();
        s.spaceKey = key;
        if ("managed".equals(key)) {
            s.title = "工作空间";
            s.shortTag = "工作";
            s.subtitle = "公私数据物理隔离 · 支持下班一键休眠免打扰";
            s.badgeColor = 0xFF3B82F6; // Ocean Blue
            s.badgeLabel = "工";
        } else if ("private".equals(key)) {
            s.title = "隐私空间";
            s.shortTag = "私密";
            s.subtitle = "独立密码保护 · 上锁后从桌面与通知彻底隐身";
            s.badgeColor = 0xFF8B5CF6; // Iris Violet
            s.badgeLabel = "密";
        } else {
            s.title = "应用双开";
            s.shortTag = "双开";
            s.subtitle = "适合日常副号 · 与主空间无缝共享相册与通讯录";
            s.badgeColor = 0xFF10B981; // Emerald Green
            s.badgeLabel = "2";
        }
        return s;
    }

    private static void augmentFromLauncherAppsSdk(Context ctx, EngineSnapshot snap) {
        try {
            LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            UserManager um = (UserManager) ctx.getSystemService(Context.USER_SERVICE);
            if (la == null || um == null) return;
            List<UserHandle> profiles = la.getProfiles();
            int idx = 0;
            for (UserHandle uh : profiles) {
                int uid = extractUserId(uh);
                if (uid <= 0) continue;
                idx++;
                boolean quiet = um.isQuietModeEnabled(uh);

                SpaceStatus slot = null;
                if (snap.cloneSpace.exists && snap.cloneSpace.userId == uid) {
                    slot = snap.cloneSpace;
                } else if (snap.managedSpace.exists && snap.managedSpace.userId == uid) {
                    slot = snap.managedSpace;
                } else if (snap.privateSpace.exists && snap.privateSpace.userId == uid) {
                    slot = snap.privateSpace;
                }

                if (slot == null && Build.VERSION.SDK_INT >= 35) {
                    try {
                        Object launcherUserInfo = la.getLauncherUserInfo(uh);
                        if (launcherUserInfo != null) {
                            Method getType = launcherUserInfo.getClass().getMethod("getUserType");
                            String ut = String.valueOf(getType.invoke(launcherUserInfo)).toLowerCase();
                            if (ut.contains("clone")) slot = snap.cloneSpace;
                            else if (ut.contains("managed")) slot = snap.managedSpace;
                            else if (ut.contains("private")) slot = snap.privateSpace;
                        }
                    } catch (Throwable ignored) {
                    }
                }

                if (slot == null) {
                    if (snap.standaloneProfileReady && !snap.managedSpace.exists) {
                        slot = snap.managedSpace;
                    } else {
                        slot = idx == 1 ? snap.cloneSpace : (idx == 2 ? snap.managedSpace : snap.privateSpace);
                    }
                }

                if (!slot.exists) {
                    slot.exists = true;
                    slot.userId = uid;
                    slot.running = !quiet;
                } else if (quiet) {
                    slot.running = false;
                }

                List<LauncherActivityInfo> acts = la.getActivityList(null, uh);
                if (acts != null) {
                    for (LauncherActivityInfo info : acts) {
                        String pkg = info.getComponentName().getPackageName();
                        ApplicationInfo ai = info.getApplicationInfo();
                        if (!isSystemOrBuiltInApp(ai, pkg)) {
                            slot.packages.add(pkg);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    public static JSONObject purgeSystemClones() throws Exception {
        return httpJson("POST", HELPER_BASE + "/purge_system_clones", new JSONObject(), 12000);
    }

    public static int extractUserId(UserHandle uh) {
        try {
            Method m = UserHandle.class.getDeclaredMethod("getIdentifier");
            m.setAccessible(true);
            return (Integer) m.invoke(uh);
        } catch (Throwable t) {
            String s = uh.toString();
            String digits = s.replaceAll("[^0-9]", "");
            return digits.isEmpty() ? 0 : Integer.parseInt(digits);
        }
    }

    public static UserHandle userHandleForId(int userId) {
        try {
            Method m = UserHandle.class.getDeclaredMethod("of", int.class);
            m.setAccessible(true);
            return (UserHandle) m.invoke(null, userId);
        } catch (Throwable t) {
            return UserHandle.getUserHandleForUid(userId * 100000);
        }
    }

    public static JSONObject ensureSpace(String spaceType) throws Exception {
        JSONObject req = new JSONObject().put("spaceType", spaceType);
        return httpJson("POST", HELPER_BASE + "/ensure_space", req, 12000);
    }

    public static JSONObject cloneApp(int userId, String spaceType, String packageName) throws Exception {
        JSONObject req = new JSONObject()
                .put("userId", userId)
                .put("spaceType", spaceType)
                .put("packageName", packageName);
        return httpJson("POST", HELPER_BASE + "/clone_app", req, 12000);
    }

    public static JSONObject removeClone(int userId, String packageName) throws Exception {
        JSONObject req = new JSONObject()
                .put("userId", userId)
                .put("packageName", packageName);
        return httpJson("POST", HELPER_BASE + "/remove_clone", req, 10000);
    }

    public static JSONObject setSpaceRunning(int userId, boolean running) throws Exception {
        JSONObject req = new JSONObject()
                .put("userId", userId)
                .put("running", running);
        return httpJson("POST", HELPER_BASE + "/set_space_running", req, 12000);
    }

    public static JSONObject forceStopClone(int userId, String packageName) throws Exception {
        JSONObject req = new JSONObject()
                .put("userId", userId)
                .put("packageName", packageName);
        return httpJson("POST", HELPER_BASE + "/stop_app", req, 8000);
    }

    /**
     * Launches a cloned instance using Android 16's native LauncherApps API first (works even offline without helper!),
     * auto-waking quiet/sleeping profiles and seamlessly falling back to TwinSpaceHelper (/launch_app) when needed.
     */
    public static boolean launchClonedApp(Context ctx, int userId, String packageName, boolean dualLaunch) {
        if (userId == 0) {
            try {
                PackageManager pm = ctx.getPackageManager();
                if (dualLaunch && PKG_WHATSAPP_COMPANION.equals(packageName)) {
                    Intent pIntent = pm.getLaunchIntentForPackage(PKG_WHATSAPP);
                    if (pIntent != null) {
                        pIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                        ctx.startActivity(pIntent);
                        Thread.sleep(260L);
                    }
                }
                Intent intent = pm.getLaunchIntentForPackage(packageName);
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    ctx.startActivity(intent);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }

        UserHandle uh = userHandleForId(userId);
        // 1. Auto-wake profile if currently in Quiet Mode (Work / Private space hibernation)
        try {
            UserManager um = (UserManager) ctx.getSystemService(Context.USER_SERVICE);
            if (um != null && um.isQuietModeEnabled(uh)) {
                um.requestQuietModeEnabled(false, uh);
                long deadline = System.currentTimeMillis() + 2600L;
                while (System.currentTimeMillis() < deadline && um.isQuietModeEnabled(uh)) {
                    Thread.sleep(120L);
                }
            }
        } catch (Throwable ignored) {
        }

        if (!dualLaunch) {
            try {
                LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
                if (la != null) {
                    List<LauncherActivityInfo> acts = la.getActivityList(packageName, uh);
                    if (acts != null && !acts.isEmpty()) {
                        ComponentName cn = acts.get(0).getComponentName();
                        ActivityOptions ao = ActivityOptions.makeBasic();
                        if (Build.VERSION.SDK_INT >= 34) {
                            try {
                                Method m = ActivityOptions.class.getMethod(
                                        "setPendingIntentBackgroundActivityStartMode", int.class);
                                m.invoke(ao, 1); // MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                            } catch (Throwable ignored) {
                            }
                        }
                        la.startMainActivity(cn, uh, null, ao.toBundle());
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        // Helper fallback (wakes stopped user if needed and supports dual-launch)
        try {
            OnDeviceHelperBootstrapper.ensureHelperRunning(ctx, "launch_fallback", 3000);
            JSONObject req = new JSONObject()
                    .put("userId", userId)
                    .put("packageName", packageName)
                    .put("dualLaunch", dualLaunch);
            JSONObject res = httpJson("POST", HELPER_BASE + "/launch_app", req, 9000);
            return res != null && res.optBoolean("ok", false);
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Renders a crisp 192x192 app icon with a colored corner pill badge ("②" / "③" / "④")
     * and pins a direct launch shortcut onto the Android 设备 home screen.
     */
    public static boolean pinBadgedShortcut(
            Context ctx,
            String packageName,
            String appLabel,
            Drawable baseIcon,
            int userId,
            String spaceKey,
            String badgeSymbol,
            int badgeColor
    ) {
        ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            return false;
        }
        Bitmap bmp = renderBadgedBitmap(baseIcon, badgeSymbol, badgeColor);
        String shortcutId = "twinspace_u" + userId + "_" + packageName;
        String shortLabel = appLabel + " " + badgeSymbol;

        Intent launchIntent = new Intent(ctx, ProxyLaunchActivity.class);
        launchIntent.setAction(Intent.ACTION_VIEW);
        launchIntent.putExtra(ProxyLaunchActivity.EXTRA_PACKAGE, packageName);
        launchIntent.putExtra(ProxyLaunchActivity.EXTRA_USER_ID, userId);
        launchIntent.putExtra(ProxyLaunchActivity.EXTRA_SPACE_KEY, spaceKey);
        launchIntent.putExtra(ProxyLaunchActivity.EXTRA_LABEL, shortLabel);

        ShortcutInfo info = new ShortcutInfo.Builder(ctx, shortcutId)
                .setShortLabel(shortLabel)
                .setLongLabel(appLabel + " (" + spaceKey.toUpperCase() + " #" + userId + ")")
                .setIcon(Icon.createWithBitmap(bmp))
                .setIntent(launchIntent)
                .build();

        return sm.requestPinShortcut(info, null);
    }

    public static Bitmap renderBadgedBitmap(Drawable baseIcon, String symbol, int badgeColor) {
        int size = 192;
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);

        if (baseIcon != null) {
            baseIcon.setBounds(10, 10, size - 14, size - 14);
            baseIcon.draw(canvas);
        } else {
            Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
            bg.setColor(0xFF1E293B);
            canvas.drawRoundRect(new RectF(10, 10, size - 14, size - 14), 38, 38, bg);
        }

        // Sleek rounded-squircle corner badge with dark halo & gradient sheen
        RectF haloRect = new RectF(size - 78f, size - 78f, size - 4f, size - 4f);
        Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        haloPaint.setColor(0xFF090D16);
        canvas.drawRoundRect(haloRect, 24f, 24f, haloPaint);

        RectF pillRect = new RectF(size - 73f, size - 73f, size - 9f, size - 9f);
        int endColor = badgeColor;
        if (badgeColor == 0xFF10B981) endColor = 0xFF06B6D4;
        else if (badgeColor == 0xFF3B82F6) endColor = 0xFF6366F1;
        else if (badgeColor == 0xFF8B5CF6) endColor = 0xFFD946EF;

        Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        fillPaint.setShader(new android.graphics.LinearGradient(
                pillRect.left, pillRect.top, pillRect.right, pillRect.bottom,
                badgeColor, endColor, android.graphics.Shader.TileMode.CLAMP));
        canvas.drawRoundRect(pillRect, 20f, 20f, fillPaint);

        Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(2.2f);
        rimPaint.setColor(0x66FFFFFF);
        canvas.drawRoundRect(pillRect, 20f, 20f, rimPaint);

        Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(symbol != null && symbol.length() == 1 && Character.isDigit(symbol.charAt(0)) ? 36f : 31f);
        textPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        textPaint.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        float ty = pillRect.centerY() - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(symbol != null ? symbol : "2", pillRect.centerX(), ty, textPaint);

        return bmp;
    }

    /**
     * Queries local OpenAI-compatible AI endpoint (:18800) for an AI privacy & multi-space placement plan,
     * with a deterministic offline heuristic engine when disconnected from local AI gateway.
     */
    public static String generateAISpacePlan(List<AppEntry> apps) {
        StringBuilder appSummary = new StringBuilder();
        int limit = Math.min(apps.size(), 18);
        for (int i = 0; i < limit; i++) {
            AppEntry a = apps.get(i);
            appSummary.append("- ").append(a.label).append(" (").append(a.packageName).append(")\n");
        }
        String promptText = "你是「双影空间」的智能多账号与隐私规划顾问。手机提供三种独立空间：\n"
                + "1. 应用双开：共享相册与通讯录，适合微信副号、小红书、WhatsApp、微博小号；\n"
                + "2. 工作空间：通讯录与相册物理隔离，支持下班一键休眠免打扰，适合企业微信、飞书、钉钉或购物App；\n"
                + "3. 隐私空间：支持密码上锁，锁定时从桌面与通知栏彻底隐身，适合金融理财或私密应用。\n"
                + "请根据本机以下已安装应用，用亲切简洁的语言给出一份分身摆放建议（200字以内，分3点列出具体应用名称与理由）：\n"
                + appSummary;

        String[][] endpoints = new String[][]{
                {STANDALONE_AI_RELAY_BASE + "/v1/chat/completions", "stepos-model-auto"},
                {AI_GATEWAY_BASE + "/v1/chat/completions", "step-router-v1"}
        };
        for (String[] ep : endpoints) {
            try {
                JSONObject msg = new JSONObject()
                        .put("role", "user")
                        .put("content", promptText);
                JSONObject body = new JSONObject()
                        .put("model", ep[1])
                        .put("temperature", 0.3)
                        .put("max_tokens", 1200)
                        .put("messages", new JSONArray().put(msg));
                JSONObject resp = httpJson("POST", ep[0], body, 10000);
                if (resp != null && resp.has("choices")) {
                    JSONObject msgObj = resp.getJSONArray("choices")
                            .getJSONObject(0)
                            .getJSONObject("message");
                    String content = msgObj.optString("content", "").trim();
                    content = content.replaceAll("(?s)<think>.*?</think>", "").trim();
                    if (!content.isEmpty()) {
                        return content;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("• 应用双开（共享相册与通讯录）：\n");
        sb.append("  推荐放入「微信副号、小红书、WhatsApp、微博」。发笔记配图可直接读取主相册，WhatsApp 可直接匹配手机通讯录好友，日常切换最顺手。\n\n");
        sb.append("• 工作空间（公私分离 · 下班免打扰）：\n");
        sb.append("  推荐放入「企业微信、飞书、钉钉」或购物出行类应用。工作文件与私人相册互不打扰，下班后一键休眠即可彻底静音省电。\n\n");
        sb.append("• 隐私空间（密码保护 · 锁定即隐身）：\n");
        sb.append("  推荐放入「个人财务、证券账本、私密笔记」。开启上锁后，图标、通知与后台卡片将从桌面全局隐藏。");
        return sb.toString();
    }

    private static JSONObject httpJson(String method, String urlStr, JSONObject payload, int timeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(timeoutMs);
        conn.setReadTimeout(timeoutMs);
        conn.setRequestProperty("Accept", "application/json");
        if (payload != null) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
        }
        int code = conn.getResponseCode();
        InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
        if (is == null) return null;
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) > 0) {
            bos.write(buf, 0, n);
        }
        String text = bos.toString(StandardCharsets.UTF_8.name()).trim();
        return text.startsWith("{") ? new JSONObject(text) : null;
    }
}
