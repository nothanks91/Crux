package com.crux.launcher;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;

/**
 * Opens any map/navigation app (Waze, Google Maps, etc.) inside a freeform window over the map slot
 * in Horizon Glass or Cristal (ported from StradaOS 2.53).
 * Requires Android 9+ (API 28); uses standard ActivityOptions launch bounds + windowingMode bundle keys.
 */
final class MapWin {
    private MapWin() { }

    /** Windowing forms: Android standard freeform, Huawei/Honor, Oppo/Realme/OnePlus zoom, bounds-only. */
    static final int FREE = 0, HUAWEI = 1, ZOOM = 2, BOUNDS = 3, FORMS = 4;

    static boolean possible() { return Build.VERSION.SDK_INT >= 28; }

    /** Device declares freeform window management system feature. */
    static boolean feature(Context c) {
        try { return c.getPackageManager().hasSystemFeature("android.software.freeform_window_management"); }
        catch (Throwable e) { return false; }
    }

    /** Developer setting reader (1 = on, 0 = off, -1 = unavailable/unset). */
    static int global(Context c, String key) {
        try { return Settings.Global.getInt(c.getContentResolver(), key, -1); }
        catch (Throwable e) { return -1; }
    }

    static boolean testNo;

    static boolean supported(Context c) {
        return possible() && !testNo && (feature(c) || global(c, "enable_freeform_support") == 1);
    }

    /**
     * Android intercepts touch events up to ~30 dp outside a freeform window for resize handles.
     * Keep Crux interactive controls at least this far from window edges.
     */
    static final int AIR = 34;

    private static SharedPreferences store(Context c) {
        SharedPreferences p = c.getSharedPreferences("mapwin", 0);
        int boot = global(c, "boot_count");
        if (p.getInt("boot", -2) != boot || p.getInt("v", 0) != 2) p.edit().clear().putInt("boot", boot).putInt("v", 2).apply();
        return p;
    }

    static String tasks(Context c, String pkg) { return pkg == null ? "" : store(c).getString(pkg, ""); }
    static boolean known(Context c, String pkg) { return tasks(c, pkg).length() > 0; }
    static void forget(Context c) { store(c).edit().clear().apply(); }

    private static final int KEEP = 6;

    private static void each(Context c, String pkg, Bundle b) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        for (String r : tasks(c, pkg).split(",")) {
            int i = r.indexOf('-');
            if (i <= 0) continue;
            for (int t = Integer.parseInt(r.substring(0, i)), n = Integer.parseInt(r.substring(i + 1)); t <= n; t++)
                am.moveTaskToFront(t, ActivityManager.MOVE_TASK_NO_USER_ACTION, b);
        }
    }

    /** Creates and immediately removes a hidden MapMark task to bracket the new app's task ID. */
    static int mark(Activity a) {
        long t0 = android.os.SystemClock.uptimeMillis();
        try {
            ActivityManager am = (ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE);
            android.util.Size z = am.getAppTaskThumbnailSize();
            Intent i = new Intent(Intent.ACTION_VIEW).setClass(a, MapMark.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            int id = am.addAppTask(a, i, null, Bitmap.createBitmap(Math.max(1, z.getWidth()), Math.max(1, z.getHeight()), Bitmap.Config.ARGB_8888));
            for (ActivityManager.AppTask t : am.getAppTasks()) {
                ActivityManager.RecentTaskInfo ti = t.getTaskInfo();
                if (ti != null && ti.persistentId == id && id != a.getTaskId()) t.finishAndRemoveTask();
            }
            markMs = android.os.SystemClock.uptimeMillis() - t0;
            return id;
        } catch (Throwable e) { lastError = String.valueOf(e); return -1; }
    }
    static String lastError;
    private static long markMs;

    /** Records new task ID range between before-mark and after-mark (1 = learned new, 0 = already open, -1 = unknown). */
    static int learn(Activity a, String pkg, int before) {
        int after = mark(a);
        android.util.Log.i("CruxMapWin", "marks " + before + " and " + after + (after <= 0 ? " " + lastError : "") + " (" + markMs + " ms)");
        if (before <= 0 || after <= before || after > before + 4) return -1;
        if (after == before + 1) return 0;
        StringBuilder s = new StringBuilder().append(before + 1).append('-').append(after - 1);
        int n = 1;
        for (String r : tasks(a, pkg).split(",")) if (r.length() > 0 && n++ < KEEP) s.append(',').append(r);
        store(a).edit().putString(pkg, s.toString()).apply();
        return 1;
    }

    /** Moves an already-open window into bounds, or opens it if unknown. */
    static String move(Context c, String pkg, Rect r, int form) {
        return known(c, pkg) ? place(c, pkg, r, form) : open(c, pkg, r, form);
    }

    /** Brings Crux to front so the external map window hides behind it without closing. */
    static void cover(Activity a) {
        try { ((ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE)).moveTaskToFront(a.getTaskId(), ActivityManager.MOVE_TASK_NO_USER_ACTION); }
        catch (Throwable ignored) { }
    }

    /** Switches windowingMode to fullscreen briefly before cover() on always-on-top OEMs. */
    static String full(Activity a, String pkg, boolean start) {
        try {
            android.graphics.Point z = new android.graphics.Point();
            a.getWindowManager().getDefaultDisplay().getRealSize(z);
            Bundle b = options(FREE, new Rect(0, 0, z.x, z.y));
            b.putInt("android.activity.windowingMode", 1);
            if (start || !known(a, pkg)) {
                Intent i = a.getPackageManager().getLaunchIntentForPackage(pkg);
                if (i == null) return "not installed";
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                a.startActivity(i, b);
                return null;
            }
            each(a, pkg, b);
            return null;
        } catch (Throwable e) { return String.valueOf(e); }
    }

    /** Last-resort hide: push window to the bottom-right corner on OEMs that force freeform always on top. */
    static String corner(Activity a, String pkg, int form) {
        if (!known(a, pkg)) return "no task id";
        android.graphics.Point z = new android.graphics.Point();
        a.getWindowManager().getDefaultDisplay().getRealSize(z);
        return place(a, pkg, new Rect(z.x - 1, z.y - 1, z.x - 1 + z.x / 2, z.y - 1 + z.y / 2), form);
    }

    private static String place(Context c, String pkg, Rect r, int form) {
        try {
            each(c, pkg, options(form, r));
            return null;
        } catch (Throwable e) { return String.valueOf(e); }
    }

    /** System bar insets (even when hidden in immersive mode) so Android doesn't shift the window down. */
    static Rect bars(View v) {
        Rect o = new Rect();
        if (Build.VERSION.SDK_INT < 23) return o;
        WindowInsets w = v.getRootWindowInsets();
        if (w == null) return o;
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Insets i = w.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
            o.set(i.left, i.top, i.right, i.bottom);
        } else o.set(w.getStableInsetLeft(), w.getStableInsetTop(), w.getStableInsetRight(), w.getStableInsetBottom());
        return o;
    }

    static Bundle options(int form, Rect r) {
        ActivityOptions o = ActivityOptions.makeBasic();
        o.setLaunchBounds(r);
        Bundle b = o.toBundle();
        if (b == null) b = new Bundle();
        if (form == BOUNDS) return b;
        b.putInt("android.activity.windowingMode", form == HUAWEI ? 102 : form == ZOOM ? 100 : 5);
        return b;
    }

    /** Opens app in freeform bounds, or moves existing task into bounds. Returns null or error string. */
    static String open(Context c, String pkg, Rect r, int form) {
        try {
            PackageManager pm = c.getPackageManager();
            Intent i = pm.getLaunchIntentForPackage(pkg);
            if (i == null) return "not installed";
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            c.startActivity(i, options(form, r));
            return known(c, pkg) ? place(c, pkg, r, form) : null;
        } catch (Throwable e) { return String.valueOf(e); }
    }
}
