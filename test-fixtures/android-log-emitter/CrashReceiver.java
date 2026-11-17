package com.commit451.logneko.testfixture;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Intentionally crashes only the disposable fixture process to verify is:crash. */
public final class CrashReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        throw new IllegalStateException("Expected LogNeko fixture crash " + intent.getStringExtra("token"));
    }
}
