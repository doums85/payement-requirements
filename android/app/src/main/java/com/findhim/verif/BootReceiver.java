package com.findhim.verif;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (App.prefs(context).getString(App.CLE_PAYLOAD, null) == null) return;
        try {
            context.startForegroundService(new Intent(context, CoreService.class)
                    .putExtra(CoreService.EXTRA_PAYLOAD, App.prefs(context).getString(App.CLE_PAYLOAD, null))
                    .putExtra(CoreService.EXTRA_SUPPRIMER, false)
                    .putExtra("orig", "boot:" + intent.getAction()));
        } catch (Exception ignored) {
        }
    }
}
