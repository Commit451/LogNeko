package com.commit451.lognekko.testfixture;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

public final class WorkerService extends Service {
    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String token = intent.getStringExtra("token");
        new Handler(Looper.getMainLooper()).postDelayed(() -> Log.i("FixtureWorker", token + " worker process"), 2500);
        return START_NOT_STICKY;
    }
    @Override public IBinder onBind(Intent intent) { return null; }
}
