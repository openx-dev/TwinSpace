package im.openx.twinspace;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Post-boot & post-update self-initializer for TwinSpace.
 *  - Uses goAsync() so aggressive OEM freezer policies cannot suspend the process mid-bootstrap.
 *  - Inside Managed Profile: idempotently refreshes Profile Owner policies & cross-profile intent filter.
 *  - Inside Primary User (User 0): silently ensures TwinSpaceHelper (:29528) is online without PC.
 */
public final class BootReceiver extends BroadcastReceiver {
    private static final String TAG = "TwinSpaceBoot";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) return;
        final String action = intent != null ? intent.getAction() : "boot";
        Log.i(TAG, "BootReceiver triggered: " + action);

        if (StandaloneProfileEngine.isRunningInManagedProfile(context)) {
            StandaloneProfileEngine.initializeManagedProfileOwner(context);
            return;
        }

        final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                OnDeviceHelperBootstrapper.ensureHelperRunning(appCtx, "receiver_" + action, 5000);
            } catch (Throwable t) {
                Log.w(TAG, "BootReceiver bootstrap warning: " + t.getMessage());
            } finally {
                try {
                    pending.finish();
                } catch (Throwable ignored) {
                }
            }
        }, "TwinSpaceBootWorker").start();
    }
}
