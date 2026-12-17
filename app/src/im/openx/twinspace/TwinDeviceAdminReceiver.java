package im.openx.twinspace;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * DeviceAdminReceiver enabling 100% standalone Managed Profile ownership on Android 12-16 (Android 设备).
 * Works completely offline without PC, ADB, Wi-Fi, or Root, and survives reboots permanently.
 */
public final class TwinDeviceAdminReceiver extends DeviceAdminReceiver {
    private static final String TAG = "TwinSpaceAdmin";

    @Override
    public void onEnabled(Context context, Intent intent) {
        super.onEnabled(context, intent);
        Log.i(TAG, "TwinDeviceAdminReceiver enabled");
    }

    @Override
    public void onProfileProvisioningComplete(Context context, Intent intent) {
        super.onProfileProvisioningComplete(context, intent);
        Log.i(TAG, "onProfileProvisioningComplete: initializing standalone TwinSpace Managed Profile");
        StandaloneProfileEngine.initializeManagedProfileOwner(context);

        // Return smoothly to MainActivity so user can immediately clone WeChat or other apps
        try {
            Intent launch = new Intent(context, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            context.startActivity(launch);
        } catch (Throwable t) {
            Log.w(TAG, "Failed launching MainActivity after provisioning: " + t.getMessage());
        }
    }
}
