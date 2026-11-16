package com.commit451.lognekko.testfixture;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.TextView;

/** Disposable-emulator fixture, never a production target of LogNekko. */
public final class EmitterActivity extends Activity {
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String token = getIntent().getStringExtra("token");
        TextView view = new TextView(this);
        view.setText("LogNekko package/process filter verification fixture");
        setContentView(view);
        startService(new Intent(this, WorkerService.class).putExtra("token", token));
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            Log.i("FixtureAlpha", token + " alpha info");
            Log.w("FixtureBeta", token + " beta warning");
            Log.e("FixtureAlpha", token + " alpha error");
            Log.i("FixtureTrace", token + " nonfatal stacktrace", new IllegalStateException("Expected test trace"));
        }, 2500);
    }
}
