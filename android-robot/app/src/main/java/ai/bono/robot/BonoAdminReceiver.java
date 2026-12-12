package ai.bono.robot;

import android.app.admin.DeviceAdminReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Device Admin receiver declaration only.
 * NO policies are enforced against the device in development mode.
 * Device Owner provisioning / Lock Task activation requires explicit
 * owner approval (see PARENTAL_SECURITY_PLAN) and is never attempted
 * automatically by this component.
 */
public class BonoAdminReceiver extends DeviceAdminReceiver {
    @Override
    public void onEnabled(Context context, Intent intent) {
        super.onEnabled(context, intent);
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        super.onDisabled(context, intent);
    }
}
