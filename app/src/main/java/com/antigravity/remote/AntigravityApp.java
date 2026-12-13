package com.antigravity.remote;

import android.app.Application;
import android.content.Context;

import androidx.annotation.NonNull;

/**
 * Application class holding a single process-wide MihomoManager instance so Activity
 * configuration/locale recreations never kill or orphan the embedded proxy process.
 */
public class AntigravityApp extends Application {

    private MihomoManager mihomoManager;

    @Override
    public void onCreate() {
        super.onCreate();
        mihomoManager = new MihomoManager(this);
    }

    @NonNull
    public static MihomoManager getMihomoManager(@NonNull Context context) {
        AntigravityApp app = (AntigravityApp) context.getApplicationContext();
        return app.mihomoManager;
    }
}
