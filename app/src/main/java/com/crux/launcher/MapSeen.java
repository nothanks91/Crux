package com.crux.launcher;

import android.annotation.TargetApi;
import android.app.Activity;
import android.os.Handler;
import android.os.IBinder;
import android.window.TrustedPresentationThresholds;

import java.util.concurrent.Executor;
import java.util.function.Consumer;

/**
 * Android 15+: measures how much of Crux is actually visible, discounting windows covering it.
 * Used to confirm whether an external navigation window was successfully hidden on always-on-top OEMs.
 */
@TargetApi(35)
final class MapSeen implements Consumer<Boolean> {
    private final Activity a;
    private final Runnable onChange;
    private boolean on;
    /** 1 = mostly visible, 0 = occluded by another window, -1 = unknown yet. */
    int seen = -1;

    MapSeen(Activity a, Runnable onChange) { this.a = a; this.onChange = onChange; }

    boolean start(IBinder token, final Handler h) {
        if (on || token == null) return on;
        try {
            a.getWindowManager().registerTrustedPresentationListener(token, new TrustedPresentationThresholds(1f, 0.75f, 50),
                new Executor() { public void execute(Runnable r) { h.post(r); } }, this);
            on = true;
        } catch (Throwable e) { Guard.log("MapWin visibility listener error: " + e); }
        return on;
    }

    void stop() {
        if (!on) return;
        on = false;
        try { a.getWindowManager().unregisterTrustedPresentationListener(this); } catch (Throwable ignored) { }
    }

    @Override public void accept(Boolean b) {
        seen = b != null && b ? 1 : 0;
        onChange.run();
    }
}
