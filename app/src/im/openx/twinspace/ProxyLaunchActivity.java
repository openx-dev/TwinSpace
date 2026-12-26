package im.openx.twinspace;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.widget.EditText;
import android.widget.Toast;

/**
 * Zero-flash desktop shortcut trampoline for cloned apps across CLONE (②), MANAGED (③), and PRIVATE (④) spaces.
 * Enforces optional PIN verification before waking & launching apps inside the Private Vault.
 */
public final class ProxyLaunchActivity extends Activity {
    public static final String EXTRA_PACKAGE = "extra_pkg";
    public static final String EXTRA_USER_ID = "extra_user_id";
    public static final String EXTRA_SPACE_KEY = "extra_space_key";
    public static final String EXTRA_LABEL = "extra_label";

    public static final String PREFS_SECURITY = "twinspace_security";
    public static final String KEY_VAULT_PIN = "vault_pin";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        final String pkg = intent != null ? intent.getStringExtra(EXTRA_PACKAGE) : null;
        final int userId = intent != null ? intent.getIntExtra(EXTRA_USER_ID, -1) : -1;
        final String spaceKey = intent != null ? intent.getStringExtra(EXTRA_SPACE_KEY) : "clone";
        final String label = intent != null ? intent.getStringExtra(EXTRA_LABEL) : pkg;

        if (pkg == null || pkg.isEmpty() || userId <= 0) {
            finish();
            return;
        }

        SharedPreferences sp = getSharedPreferences(PREFS_SECURITY, Context.MODE_PRIVATE);
        final String savedPin = sp.getString(KEY_VAULT_PIN, "");
        if ("private".equals(spaceKey) && !savedPin.isEmpty()) {
            promptPinAndLaunch(savedPin, userId, pkg, label);
        } else {
            doLaunch(userId, pkg, label);
        }
    }

    private void promptPinAndLaunch(final String expectedPin, final int userId, final String pkg, final String label) {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setHint("请输入 4~8 位保险箱密码");

        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("🔒 解锁隐身保险箱 · " + label)
                .setView(input)
                .setCancelable(false)
                .setPositiveButton("解锁启动", (d, w) -> {
                    String entered = input.getText() != null ? input.getText().toString().trim() : "";
                    if (expectedPin.equals(entered)) {
                        doLaunch(userId, pkg, label);
                    } else {
                        Toast.makeText(ProxyLaunchActivity.this, "密码错误，已拒绝访问私密分身", Toast.LENGTH_SHORT).show();
                        finish();
                    }
                })
                .setNegativeButton("取消", (d, w) -> finish())
                .show();
    }

    private void doLaunch(final int userId, final String pkg, final String label) {
        new Thread(() -> {
            final boolean ok = TwinEngineClient.launchClonedApp(ProxyLaunchActivity.this, userId, pkg, false);
            runOnUiThread(() -> {
                if (!ok) {
                    Toast.makeText(ProxyLaunchActivity.this, "无法唤醒分身: " + label, Toast.LENGTH_SHORT).show();
                }
                finish();
            });
        }).start();
    }
}
