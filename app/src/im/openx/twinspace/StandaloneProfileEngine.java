package im.openx.twinspace;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.UserHandle;
import android.os.UserManager;
import android.provider.Settings;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * 100% Standalone (Zero-PC, Zero-Wi-Fi, Zero-ADB, Zero-Root) Android 12-16 App Cloning Engine
 * backed by Android's official DevicePolicyManager Managed Profile Owner APIs.
 *
 * Architecture (same proven mechanism as Island / Shelter):
 *  1. First activation calls ACTION_PROVISION_MANAGED_PROFILE (takes ~3 seconds on-device, survives reboots forever).
 *  2. Inside the Managed Profile, TwinDeviceAdminReceiver.onProfileProvisioningComplete() enables
 *     StandaloneBridgeActivity ONLY inside the Managed Profile and registers a CrossProfileIntentFilter
 *     for ACTION_STANDALONE_WORK (FLAG_PARENT_CAN_ACCESS_MANAGED).
 *  3. From User 0 MainActivity, cloning/removing/purging any app dispatches ACTION_STANDALONE_WORK
 *     straight into StandaloneBridgeActivity inside the Managed Profile, where Profile Owner privileges
 *     allow silent PackageInstaller cloning (including multi-split APKs!) and silent uninstall.
 */
public final class StandaloneProfileEngine {
    private static final String TAG = "TwinSpaceStandalone";

    public static final String ACTION_STANDALONE_WORK = "im.openx.twinspace.ACTION_STANDALONE_WORK";
    public static final String EXTRA_OP = "op";
    public static final String EXTRA_PACKAGE = "pkg";
    public static final String EXTRA_LABEL = "label";
    public static final String EXTRA_APK_PATHS = "apk_paths";
    public static final String EXTRA_HIDDEN = "hidden";
    public static final String EXTRA_RESULT_OK = "result_ok";
    public static final String EXTRA_RESULT_MSG = "result_msg";

    public static final String OP_CLONE = "clone";
    public static final String OP_REMOVE = "remove";
    public static final String OP_SET_HIDDEN = "set_hidden";
    public static final String OP_PURGE_SYSTEM = "purge_system";

    private static final String[] REDUNDANT_SYSTEM_APPS = new String[]{
            "com.stepos.appstore",
            "com.stepos.media.camera",
            "com.stepos.media.gallery",
            "com.stepos.filemanager",
            "com.stepos.weather",
            "com.stepos.calculator",
            "com.stepos.scanner",
            "com.android.browser",
            "com.android.mms",
            "com.android.dialer",
            "com.android.settings",
            "com.android.contacts",
            "com.android.calendar",
            "com.android.alarmclock",
            "com.android.soundrecorder"
    };

    public static ComponentName adminComponent(Context ctx) {
        return new ComponentName(ctx.getPackageName(), TwinDeviceAdminReceiver.class.getName());
    }

    /** Returns true when this process is running INSIDE the Managed Profile as Profile Owner. */
    public static boolean isRunningInManagedProfile(Context ctx) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) ctx.getSystemService(Context.DEVICE_POLICY_SERVICE);
            return dpm != null && dpm.isProfileOwnerApp(ctx.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Called inside the Managed Profile on provisioning complete (and idempotently on launch):
     * enables the profile, clears unknown-source install restrictions, enables StandaloneBridgeActivity
     * inside the Managed Profile ONLY, registers the cross-profile intent filter, and hides ROM clutter.
     */
    public static void initializeManagedProfileOwner(Context ctx) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) ctx.getSystemService(Context.DEVICE_POLICY_SERVICE);
            if (dpm == null || !dpm.isProfileOwnerApp(ctx.getPackageName())) {
                Log.w(TAG, "initializeManagedProfileOwner skipped: not Profile Owner");
                return;
            }
            ComponentName admin = adminComponent(ctx);
            try {
                dpm.setProfileName(admin, "双影独立空间");
            } catch (Throwable ignored) {}
            try {
                dpm.setProfileEnabled(admin);
            } catch (Throwable ignored) {}
            try {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_APPS);
            } catch (Throwable ignored) {}
            try {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES);
            } catch (Throwable ignored) {}
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    dpm.clearUserRestriction(admin, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY);
                }
            } catch (Throwable ignored) {}
            try {
                dpm.clearUserRestriction(admin, UserManager.DISALLOW_DEBUGGING_FEATURES);
            } catch (Throwable ignored) {}
            // Allow cross-profile contact lookup so messaging apps like WhatsApp in Managed Profile can find contacts
            try {
                dpm.setCrossProfileContactsSearchDisabled(admin, false);
                dpm.setCrossProfileCallerIdDisabled(admin, false);
            } catch (Throwable ignored) {}

            // Enable StandaloneBridgeActivity ONLY inside the Managed Profile so User 0 cross-profile intent resolves unambiguously!
            PackageManager pm = ctx.getPackageManager();
            pm.setComponentEnabledSetting(
                    new ComponentName(ctx, StandaloneBridgeActivity.class),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
            );

            // Register bidirectional CrossProfileIntentFilter for ACTION_STANDALONE_WORK
            try {
                dpm.clearCrossProfileIntentFilters(admin);
                IntentFilter filter = new IntentFilter(ACTION_STANDALONE_WORK);
                filter.addCategory(Intent.CATEGORY_DEFAULT);
                dpm.addCrossProfileIntentFilter(
                        admin,
                        filter,
                        DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED
                                | DevicePolicyManager.FLAG_MANAGED_CAN_ACCESS_PARENT
                );
            } catch (Throwable t) {
                Log.w(TAG, "addCrossProfileIntentFilter failed: " + t.getMessage());
            }

            // Hide redundant system app icons inside the Managed Profile to keep launcher spotless
            purgeSystemAppsInManagedProfile(ctx);

            // Hide TwinSpace's own duplicate MainActivity launcher icon inside the Managed Profile!
            // StandaloneBridgeActivity, ProvisioningActivity, and TwinDeviceAdminReceiver remain active,
            // while User 0 keeps the single clean "双影空间" home screen icon (zero phantom duplicate icon!).
            try {
                pm.setComponentEnabledSetting(
                        new ComponentName(ctx, MainActivity.class),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                );
            } catch (Throwable t) {
                Log.w(TAG, "Disable MainActivity in Managed Profile skipped: " + t.getMessage());
            }
            Log.i(TAG, "Standalone Managed Profile initialized successfully!");
        } catch (Throwable t) {
            Log.e(TAG, "initializeManagedProfileOwner error: " + t.getMessage(), t);
        }
    }

    public static int purgeSystemAppsInManagedProfile(Context ctx) {
        int hiddenCount = 0;
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) ctx.getSystemService(Context.DEVICE_POLICY_SERVICE);
            if (dpm == null || !dpm.isProfileOwnerApp(ctx.getPackageName())) return 0;
            ComponentName admin = adminComponent(ctx);
            for (String pkg : REDUNDANT_SYSTEM_APPS) {
                try {
                    if (!dpm.isApplicationHidden(admin, pkg)) {
                        if (dpm.setApplicationHidden(admin, pkg, true)) {
                            hiddenCount++;
                        }
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        return hiddenCount;
    }

    /**
     * From User 0, checks whether our Standalone Managed Profile is provisioned and cross-profile bridge is live.
     */
    public static boolean isStandaloneReady(Context ctx) {
        if (isRunningInManagedProfile(ctx)) return true;
        try {
            PackageManager pm = ctx.getPackageManager();
            // Ensure local User 0 StandaloneBridgeActivity remains disabled so intent always crosses to Managed Profile
            int localState = pm.getComponentEnabledSetting(new ComponentName(ctx, StandaloneBridgeActivity.class));
            if (localState == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(
                        new ComponentName(ctx, StandaloneBridgeActivity.class),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                );
            }
            Intent probe = new Intent(ACTION_STANDALONE_WORK);
            probe.addCategory(Intent.CATEGORY_DEFAULT);
            List<ResolveInfo> matches = pm.queryIntentActivities(probe, 0);
            return matches != null && !matches.isEmpty();
        } catch (Throwable t) {
            return false;
        }
    }

    /** Finds an existing Managed Profile handle (explicitly skipping CLONE / PRIVATE profiles on Android 15+). */
    public static UserHandle findSecondaryProfileHandle(Context ctx) {
        try {
            LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            if (la != null) {
                UserHandle fallback = null;
                for (UserHandle uh : la.getProfiles()) {
                    if (TwinEngineClient.extractUserId(uh) <= 0) continue;
                    if (Build.VERSION.SDK_INT >= 35) {
                        try {
                            Object info = la.getLauncherUserInfo(uh);
                            if (info != null) {
                                String ut = String.valueOf(info.getClass().getMethod("getUserType").invoke(info)).toLowerCase();
                                if (ut.contains("managed")) {
                                    return uh;
                                }
                                if (ut.contains("clone") || ut.contains("private")) {
                                    continue;
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                    if (fallback == null) fallback = uh;
                }
                if (fallback != null) return fallback;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    public static boolean hasSecondaryProfile(Context ctx) {
        return findSecondaryProfileHandle(ctx) != null;
    }

    /**
     * Attempts to wake & repair an already-created Managed Profile whose Profile Owner
     * never ran initializeManagedProfileOwner() by invoking ProvisioningActivity / MainActivity inside that profile.
     */
    public static boolean tryRepairStuckProfile(Context ctx) {
        try {
            UserHandle profile = findSecondaryProfileHandle(ctx);
            if (profile == null) return false;
            LauncherApps la = (LauncherApps) ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE);
            if (la == null) return false;
            String[] candidates = new String[]{
                    ctx.getPackageName() + ".ProvisioningSuccessAlias",
                    MainActivity.class.getName()
            };
            for (String cls : candidates) {
                try {
                    ComponentName cn = new ComponentName(ctx.getPackageName(), cls);
                    la.startMainActivity(cn, profile, null, null);
                    return true;
                } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Log.w(TAG, "tryRepairStuckProfile failed: " + t.getMessage());
        }
        return false;
    }

    /** Opens Android's Accounts / Work Profile settings so the user can remove a stuck DISABLED profile. */
    public static boolean openWorkProfileRemovalSettings(Context ctx) {
        String[] actions = new String[]{
                Settings.ACTION_SYNC_SETTINGS,
                Settings.ACTION_SETTINGS
        };
        for (String action : actions) {
            try {
                Intent i = new Intent(action);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
                return true;
            } catch (Throwable ignored) {}
        }
        return false;
    }

    /** Checks if the device supports Android's built-in Managed Profile provisioning wizard. */
    public static boolean canProvisionManagedProfile(Context ctx) {
        try {
            PackageManager pm = ctx.getPackageManager();
            if (!pm.hasSystemFeature(PackageManager.FEATURE_MANAGED_USERS)) return false;
            Intent intent = buildProvisionIntent(ctx);
            return intent.resolveActivity(pm) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Intent buildProvisionIntent(Context ctx) {
        Intent intent = new Intent(DevicePolicyManager.ACTION_PROVISION_MANAGED_PROFILE);
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME, adminComponent(ctx));
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_SKIP_ENCRYPTION, true);
        intent.putExtra(DevicePolicyManager.EXTRA_PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED, false);
        return intent;
    }

    /** Collects base.apk + all split_*.apk paths for an installed package in User 0. */
    public static ArrayList<String> collectApkPaths(Context ctx, String packageName) throws Exception {
        ApplicationInfo ai = ctx.getPackageManager().getApplicationInfo(packageName, 0);
        ArrayList<String> paths = new ArrayList<>();
        if (ai.publicSourceDir != null && !ai.publicSourceDir.isEmpty()) {
            paths.add(ai.publicSourceDir);
        } else if (ai.sourceDir != null && !ai.sourceDir.isEmpty()) {
            paths.add(ai.sourceDir);
        }
        if (ai.splitPublicSourceDirs != null) {
            for (String sp : ai.splitPublicSourceDirs) {
                if (sp != null && !sp.isEmpty()) paths.add(sp);
            }
        } else if (ai.splitSourceDirs != null) {
            for (String sp : ai.splitSourceDirs) {
                if (sp != null && !sp.isEmpty()) paths.add(sp);
            }
        }
        if (paths.isEmpty()) {
            throw new IllegalStateException("无法读取应用安装包路径: " + packageName);
        }
        return paths;
    }

    /** Dispatches a 100% offline standalone app clone into the Managed Profile. */
    public static boolean dispatchCloneApp(Activity activity, String packageName, String label, int requestCode) {
        try {
            ArrayList<String> apkPaths = new ArrayList<>();
            try {
                apkPaths = collectApkPaths(activity, packageName);
            } catch (Throwable pathWarn) {
                Log.w(TAG, "collectApkPaths non-fatal fallback (installExistingPackage will be used): " + pathWarn.getMessage());
            }
            Intent intent = new Intent(ACTION_STANDALONE_WORK);
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.putExtra(EXTRA_OP, OP_CLONE);
            intent.putExtra(EXTRA_PACKAGE, packageName);
            intent.putExtra(EXTRA_LABEL, label != null ? label : packageName);
            intent.putStringArrayListExtra(EXTRA_APK_PATHS, apkPaths);
            activity.startActivityForResult(intent, requestCode);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "dispatchCloneApp failed: " + t.getMessage(), t);
            return false;
        }
    }

    /** Dispatches a 100% offline standalone clone uninstall into the Managed Profile. */
    public static boolean dispatchRemoveClone(Activity activity, String packageName, String label, int requestCode) {
        try {
            Intent intent = new Intent(ACTION_STANDALONE_WORK);
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.putExtra(EXTRA_OP, OP_REMOVE);
            intent.putExtra(EXTRA_PACKAGE, packageName);
            intent.putExtra(EXTRA_LABEL, label != null ? label : packageName);
            activity.startActivityForResult(intent, requestCode);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "dispatchRemoveClone failed: " + t.getMessage(), t);
            return false;
        }
    }

    /** Dispatches a 100% offline system bloatware hide inside the Managed Profile. */
    public static boolean dispatchPurgeSystem(Activity activity, int requestCode) {
        try {
            Intent intent = new Intent(ACTION_STANDALONE_WORK);
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.putExtra(EXTRA_OP, OP_PURGE_SYSTEM);
            activity.startActivityForResult(intent, requestCode);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "dispatchPurgeSystem failed: " + t.getMessage(), t);
            return false;
        }
    }

    /** Toggles Android native Work Profile quiet mode (offline hibernation/wake) without any helper daemon. */
    public static boolean setProfileQuietMode(Context ctx, int userId, boolean quiet) {
        try {
            UserManager um = (UserManager) ctx.getSystemService(Context.USER_SERVICE);
            if (um == null) return false;
            UserHandle uh = TwinEngineClient.userHandleForId(userId);
            return um.requestQuietModeEnabled(quiet, uh);
        } catch (Throwable t) {
            Log.w(TAG, "requestQuietModeEnabled failed: " + t.getMessage());
            return false;
        }
    }
}
