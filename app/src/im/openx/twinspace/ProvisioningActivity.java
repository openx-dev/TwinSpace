package im.openx.twinspace;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

/**
 * Android 12-16 (API 31-36) ManagedProvisioning Compliance & Finalization Activity.
 *
 * Handles:
 *  - android.app.action.GET_PROVISIONING_MODE
 *  - android.app.action.ADMIN_POLICY_COMPLIANCE
 *  - android.app.action.PROVISIONING_SUCCESSFUL
 *
 * Without these handlers on Android 12-16 (especially targetSdk=36 / StepOS Build 36),
 * ManagedProvisioning leaves the newly created Managed Profile in FLAG_DISABLED (provisioningState=3)
 * permanently because onProfileProvisioningComplete alone is deprecated/skipped.
 */
public final class ProvisioningActivity extends Activity {
    private static final String TAG = "TwinSpaceProvision";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String action = intent != null ? intent.getAction() : null;
        Log.i(TAG, "ProvisioningActivity invoked with action=" + action);

        if (DevicePolicyManager.ACTION_GET_PROVISIONING_MODE.equals(action)) {
            Intent res = new Intent();
            res.putExtra(
                    DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                    DevicePolicyManager.PROVISIONING_MODE_MANAGED_PROFILE
            );
            setResult(RESULT_OK, res);
            finish();
            return;
        }

        if (DevicePolicyManager.ACTION_ADMIN_POLICY_COMPLIANCE.equals(action)
                || DevicePolicyManager.ACTION_PROVISIONING_SUCCESSFUL.equals(action)
                || DevicePolicyManager.ACTION_MANAGED_PROFILE_PROVISIONED.equals(action)) {
            if (StandaloneProfileEngine.isRunningInManagedProfile(this)) {
                StandaloneProfileEngine.initializeManagedProfileOwner(this);
            }
            setResult(RESULT_OK);
            finish();
            return;
        }

        // Fallback: if launched inside Managed Profile for any reason, initialize idempotently
        if (StandaloneProfileEngine.isRunningInManagedProfile(this)) {
            StandaloneProfileEngine.initializeManagedProfileOwner(this);
        }
        setResult(RESULT_OK);
        finish();
    }
}
