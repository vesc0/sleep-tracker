package com.vesco.sleeptracker;

import android.app.Application;
import android.os.*;
import java.util.concurrent.*;

public final class Tracker extends Application {
    static final ExecutorService storage = Executors.newSingleThreadExecutor();
    static final Handler main = new Handler(Looper.getMainLooper());
    static volatile String problem, endedId;
    static volatile boolean managing;
    static volatile long audioBytes;
    static volatile Runnable listener;
    @Override
    public void onCreate() {
        super.onCreate();
        Archive a = Archive.of(this);
        storage.execute(() -> {
            try {
                a.recover();
                retention(a);
            } catch (Exception e) {
                error(e);
            }
            changed();
        });
    }
    static void retention(Archive a) throws Exception {
        int days = a.prefs.getInt("retention", 0);
        audioBytes = a.manageAudio(days == 0 ? null : days);
    }
    static void error(Exception e) {
        problem = e.getLocalizedMessage() != null ? e.getLocalizedMessage() : e.getClass().getSimpleName();
        changed();
    }
    static void changed() {
        main.post(() -> {
            if (listener != null)
                listener.run();
        });
    }
}
