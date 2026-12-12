package ai.bono.robot.agent;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Reschedules automations/dreaming after reboot by instantiating the
 *  persistent runtime (DB-backed state survives process death). */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        try {
            AgentCore core = new AgentCore(context);
            core.tickAutomations();
            Log.i(AgentCore.TAG, "boot receiver: automations checked");
        } catch (Exception e) {
            Log.e(AgentCore.TAG, "boot receiver failed", e);
        }
    }
}
