package im.openx.twinspace;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.admin.DevicePolicyManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Translucent zero-flash executor activity enabled ONLY inside the Managed Profile.
 * Uses Android's official Profile Owner privileges to silently clone (install), unhide,
 * uninstall, or clean up apps inside the Managed Profile with ZERO PC, ZERO Wi-Fi, and ZERO ADB.
 */
public final class StandaloneBridgeActivity extends Activity {
    private static final String TAG = "TwinSpaceBridge";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private BroadcastReceiver activeReceiver;
    private String receiverAction;
    private volatile boolean completed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        if (intent == null) {
            finishWith(false, "无效的分身请求");
            return;
        }

        final String op = intent.getStringExtra(StandaloneProfileEngine.EXTRA_OP);
        final String pkg = intent.getStringExtra(StandaloneProfileEngine.EXTRA_PACKAGE);
        final String label = intent.getStringExtra(StandaloneProfileEngine.EXTRA_LABEL);
        final ArrayList<String> apkPaths = intent.getStringArrayListExtra(StandaloneProfileEngine.EXTRA_APK_PATHS);

        if (!StandaloneProfileEngine.isRunningInManagedProfile(this)) {
            finishWith(false, "当前未处于独立分身空间上下文");
            return;
        }

        if (StandaloneProfileEngine.OP_PURGE_SYSTEM.equals(op)) {
            worker.submit(() -> {
                int count = StandaloneProfileEngine.purgeSystemAppsInManagedProfile(this);
                finishWith(true, count > 0 ? ("已隐藏 " + count + " 个冗余系统图标") : "独立分身空间纯净无多余系统图标");
            });
            return;
        }

        if (pkg == null || pkg.isEmpty()) {
            finishWith(false, "缺少目标应用包名");
            return;
        }

        if (StandaloneProfileEngine.OP_CLONE.equals(op)) {
            Toast.makeText(this, "正在离线创建「" + (label != null ? label : pkg) + "」独立分身...", Toast.LENGTH_SHORT).show();
            worker.submit(() -> executeCloneInProfile(pkg, label != null ? label : pkg, apkPaths));
        } else if (StandaloneProfileEngine.OP_REMOVE.equals(op)) {
            Toast.makeText(this, "正在卸载「" + (label != null ? label : pkg) + "」独立分身...", Toast.LENGTH_SHORT).show();
            worker.submit(() -> executeRemoveInProfile(pkg, label != null ? label : pkg));
        } else if (StandaloneProfileEngine.OP_SET_HIDDEN.equals(op)) {
            final boolean hidden = intent.getBooleanExtra(StandaloneProfileEngine.EXTRA_HIDDEN, false);
            worker.submit(() -> {
                try {
                    DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
                    ComponentName admin = StandaloneProfileEngine.adminComponent(this);
                    boolean ok = dpm != null && dpm.setApplicationHidden(admin, pkg, hidden);
                    finishWith(ok, ok ? (hidden ? "已隐藏分身" : "已恢复分身") : "切换状态失败");
                } catch (Throwable t) {
                    finishWith(false, "切换状态异常: " + t.getMessage());
                }
            });
        } else {
            finishWith(false, "不支持的操作类型: " + op);
        }
    }

    private void executeCloneInProfile(String pkg, String label, ArrayList<String> apkPaths) {
        try {
            DevicePolicyManager dpm = (DevicePolicyManager) getSystemService(Context.DEVICE_POLICY_SERVICE);
            ComponentName admin = StandaloneProfileEngine.adminComponent(this);

            // Fast path 1: If package already exists in this profile but was hidden, unhide instantly!
            try {
                if (dpm != null && dpm.isApplicationHidden(admin, pkg)) {
                    dpm.setApplicationHidden(admin, pkg, false);
                    finishWith(true, "已恢复「" + label + "」独立分身");
                    return;
                }
            } catch (Throwable ignored) {}

            // Fast path 2: If package is already installed and visible in this profile
            try {
                getPackageManager().getApplicationInfo(pkg, 0);
                finishWith(true, "「" + label + "」已在独立分身空间就绪");
                return;
            } catch (PackageManager.NameNotFoundException ignored) {}

            // Fast path 3 (PRIMARY ANDROID 16 PROFILE OWNER SUPERPOWER):
            // Official DevicePolicyManager.installExistingPackage(admin, pkg) —
            // 100% ZERO-COPY, 100% SILENT (zero confirmation popup!), ~50ms, supports all split APKs,
            // works 100% offline with ZERO PC / ZERO Wi-Fi / ZERO ADB / ZERO Root!
            if (dpm != null && Build.VERSION.SDK_INT >= 28) {
                try {
                    boolean installed = dpm.installExistingPackage(admin, pkg);
                    Log.i(TAG, "dpm.installExistingPackage(" + pkg + ") -> " + installed);
                    if (installed) {
                        try { dpm.setApplicationHidden(admin, pkg, false); } catch (Throwable ignored) {}
                        finishWith(true, "已成功离线创建「" + label + "」独立分身");
                        return;
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "dpm.installExistingPackage fallback to PackageInstaller: " + t.getMessage());
                }
            }

            if (apkPaths == null || apkPaths.isEmpty()) {
                finishWith(false, "未获取到「" + label + "」安装包路径");
                return;
            }

            // Stream base.apk + all split_*.apk into PackageInstaller session (Profile Owner silent install!)
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(pkg);
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            }

            long totalBytes = 0;
            for (String path : apkPaths) {
                File f = new File(path);
                if (!f.exists() || !f.canRead()) {
                    finishWith(false, "无法读取安装包文件: " + f.getName());
                    return;
                }
                totalBytes += f.length();
            }
            params.setSize(totalBytes);

            int sessionId = pi.createSession(params);
            PackageInstaller.Session session = pi.openSession(sessionId);
            byte[] buf = new byte[262144];
            try {
                for (int i = 0; i < apkPaths.size(); i++) {
                    File f = new File(apkPaths.get(i));
                    String splitName = (i == 0 ? "base" : "split_" + i) + ".apk";
                    try (InputStream in = new FileInputStream(f);
                         OutputStream out = session.openWrite(splitName, 0, f.length())) {
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            out.write(buf, 0, n);
                        }
                        session.fsync(out);
                    }
                }
                registerInstallerReceiver(label, true);
                Intent callbackIntent = new Intent(receiverAction);
                callbackIntent.setPackage(getPackageName());
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE;
                PendingIntent piCallback = PendingIntent.getBroadcast(this, sessionId, callbackIntent, flags);
                session.commit(piCallback.getIntentSender());
            } finally {
                try { session.close(); } catch (Throwable ignored) {}
            }
        } catch (Throwable t) {
            Log.e(TAG, "executeCloneInProfile failed: " + t.getMessage(), t);
            finishWith(false, "离线创建失败: " + t.getMessage());
        }
    }

    private void executeRemoveInProfile(String pkg, String label) {
        try {
            PackageInstaller pi = getPackageManager().getPackageInstaller();
            registerInstallerReceiver(label, false);
            Intent callbackIntent = new Intent(receiverAction);
            callbackIntent.setPackage(getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE;
            PendingIntent piCallback = PendingIntent.getBroadcast(this, pkg.hashCode(), callbackIntent, flags);
            pi.uninstall(pkg, piCallback.getIntentSender());
        } catch (Throwable t) {
            Log.e(TAG, "executeRemoveInProfile failed: " + t.getMessage(), t);
            finishWith(false, "卸载失败: " + t.getMessage());
        }
    }

    private void registerInstallerReceiver(final String label, final boolean isInstall) {
        receiverAction = "im.openx.twinspace.INSTALL_RESULT_" + UUID.randomUUID().toString();
        activeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                Log.i(TAG, "PackageInstaller status=" + status + " msg=" + msg);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    if (confirm != null) {
                        startActivity(confirm);
                    }
                    return;
                }
                if (status == PackageInstaller.STATUS_SUCCESS) {
                    finishWith(true, isInstall
                            ? ("已成功离线创建「" + label + "」独立分身")
                            : ("已卸载「" + label + "」独立分身"));
                } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    finishWith(false, isInstall
                            ? ("已取消创建「" + label + "」分身")
                            : ("已取消卸载「" + label + "」分身"));
                } else {
                    finishWith(false, (isInstall ? "创建失败: " : "卸载失败: ") + (msg != null ? msg : ("status=" + status)));
                }
            }
        };
        IntentFilter f = new IntentFilter(receiverAction);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(activeReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(activeReceiver, f);
        }
    }

    private void finishWith(final boolean ok, final String message) {
        if (completed) return;
        completed = true;
        runOnUiThread(() -> {
            Intent data = new Intent();
            data.putExtra(StandaloneProfileEngine.EXTRA_RESULT_OK, ok);
            data.putExtra(StandaloneProfileEngine.EXTRA_RESULT_MSG, message);
            setResult(ok ? RESULT_OK : RESULT_CANCELED, data);
            finish();
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (activeReceiver != null) {
            try { unregisterReceiver(activeReceiver); } catch (Throwable ignored) {}
            activeReceiver = null;
        }
        worker.shutdownNow();
    }
}
