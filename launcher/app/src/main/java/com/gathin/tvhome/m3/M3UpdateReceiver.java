package com.gathin.tvhome.m3;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

/**
 * Fires when M3 Home finishes installing an update so the user knows they can return to Home from another app.
 */
public final class M3UpdateReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) return;
        Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(app, "M3 Home updated \u2014 you can return to Home now!", Toast.LENGTH_LONG).show());
    }
}
