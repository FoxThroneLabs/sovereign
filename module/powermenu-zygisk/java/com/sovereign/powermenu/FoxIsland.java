package com.sovereign.powermenu;

/*
 * FoxIsland — the Sovereign Island: a dark pill around the front camera, drawn by
 * System UI. This class decides what it shows; FoxIslandView draws it.
 *
 *   chip    the time left of the camera, the battery right of it (the normal state)
 *   card    "Charging", for a few seconds after the charger is plugged in
 *   hidden  screen off, lock screen, full-screen apps, sideways
 *
 * Nothing here runs on a timer: Android's own broadcasts (minute tick, battery,
 * charger, screen, unlock) drive every change, and they are only listened to while the
 * island is on.
 *
 * With Sovereign's charge animation: that one plays when the phone is locked or asleep
 * (ChargeAnim.maybeShow), the card only when the phone is in use, so just one of them
 * ever answers the charger.
 *
 * Off unless Sovereign wrote KEY to Settings.Global. Any failure takes the island away
 * and leaves System UI as it was.
 */

import android.app.Application;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.icu.text.MeasureFormat;
import android.icu.util.Measure;
import android.icu.util.MeasureUnit;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.util.Log;

import java.net.URLDecoder;
import java.util.Date;
import java.util.Locale;

final class FoxIsland {
    static final String TAG = "SovereignIsland";
    /** "Charging;Fully charged;Full in %s" in the app's language, each URL-encoded; empty = off. */
    static final String KEY = "sovereign_island";
    private static final long CARD_MS = 6000;

    private static Application app;
    private static String pkg;
    private static Handler main, worker;

    private static FoxIslandView view;      // null: off
    private static BroadcastReceiver receiver;
    private static String charging, charged, fullIn;

    private static boolean screenOn, locked, plugged, card;
    private static int level = -1;
    private static boolean full;
    private static String eta = "";

    private FoxIsland() {}

    /** On the main thread, once System UI runs. */
    static void attach(Application a, String sovereign) {
        app = a;
        pkg = sovereign;
        main = new Handler(Looper.getMainLooper());
        a.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(main) {
                    @Override public void onChange(boolean self) { reload(); }
                });
        a.registerComponentCallbacks(new ComponentCallbacks() {
            @Override public void onConfigurationChanged(Configuration c) { if (view != null) guard("turn", () -> view.measureScreen()); }
            @Override public void onLowMemory() {}
        });
        reload();
    }

    private static void reload() {
        guard("start", () -> {
            String value = Settings.Global.getString(app.getContentResolver(), KEY);
            String[] p = value == null ? new String[0] : value.split(";");
            if (p.length != 3 || !installed()) {
                stop();
                return;
            }
            charging = URLDecoder.decode(p[0], "UTF-8");
            charged = URLDecoder.decode(p[1], "UTF-8");
            fullIn = URLDecoder.decode(p[2], "UTF-8");
            if (view == null) start();
            words();
        });
    }

    private static boolean installed() {
        try {
            app.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static void start() {
        HandlerThread t = new HandlerThread("sov-island");
        t.start();
        worker = new Handler(t.getLooper());
        screenOn = app.getSystemService(PowerManager.class).isInteractive();
        locked = isLocked();
        card = false;
        eta = "";
        view = new FoxIslandView(app);
        view.attach();
        IntentFilter f = new IntentFilter(Intent.ACTION_TIME_TICK);
        for (String s : new String[]{Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
                Intent.ACTION_LOCALE_CHANGED, Intent.ACTION_BATTERY_CHANGED, Intent.ACTION_POWER_CONNECTED,
                Intent.ACTION_POWER_DISCONNECTED, Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF,
                Intent.ACTION_USER_PRESENT}) f.addAction(s);
        receiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { guard(i.getAction(), () -> heard(i)); }
        };
        Intent battery = app.registerReceiver(receiver, f, null, main);
        if (battery != null) battery(battery);
        Log.i(TAG, "on");
    }

    private static void stop() {
        if (view == null) return;
        main.removeCallbacks(closeCard);
        if (receiver != null) try { app.unregisterReceiver(receiver); } catch (RuntimeException ignored) {}
        receiver = null;
        worker.getLooper().quit();
        try { view.detach(); } finally { view = null; }
        Log.i(TAG, "off");
    }

    private static void heard(Intent i) {
        if (view == null) return;
        switch (String.valueOf(i.getAction())) {
            case Intent.ACTION_BATTERY_CHANGED:
                battery(i);
                break;
            case Intent.ACTION_POWER_CONNECTED:
                plugged = true;
                // Plugging in wakes the phone, so screenOn (from SCREEN_ON) tells whether it was in use before.
                if (!screenOn || isLocked()) break;
                eta = "";
                card = true;
                askTimeToFull();
                main.removeCallbacks(closeCard);
                main.postDelayed(closeCard, CARD_MS);
                break;
            case Intent.ACTION_POWER_DISCONNECTED:
                plugged = false;
                closeCard.run();
                return;
            case Intent.ACTION_SCREEN_OFF:
                screenOn = false;
                card = false;
                break;
            case Intent.ACTION_SCREEN_ON:
                screenOn = true;
                locked = isLocked();
                break;
            case Intent.ACTION_USER_PRESENT:
                locked = false;
                break;
            default:   // the clock
        }
        words();
    }

    private static void battery(Intent i) {
        int l = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), of = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        if (l >= 0 && of > 0) level = l * 100 / of;
        plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        full = i.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL || level >= 100;
        if (card) askTimeToFull();   // Android often knows it only a moment after plugging in
    }

    private static final Runnable closeCard = () -> guard("close", () -> {
        FoxIsland.card = false;
        words();
    });

    /** Hands the view its texts and its state. */
    private static void words() {
        if (view == null) return;
        String time = DateFormat.format(DateFormat.is24HourFormat(app) ? "HH:mm" : "h:mm", new Date()).toString();
        view.text(time, level, plugged, full ? charged : charging, full ? "" : eta);
        view.state(!screenOn || locked ? FoxIslandView.State.HIDDEN
                : card ? FoxIslandView.State.CARD : FoxIslandView.State.CHIP);
    }

    /** Asks Android how long charging takes, away from the main thread. */
    private static void askTimeToFull() {
        worker.post(() -> {
            long ms = -1;
            try { ms = app.getSystemService(BatteryManager.class).computeChargeTimeRemaining(); } catch (RuntimeException ignored) {}
            long minutes = ms > 0 ? Math.max(1, Math.round(ms / 60000.0)) : 0;
            main.post(() -> guard("time to full", () -> {
                if (view == null || !card) return;
                eta = minutes == 0 ? "" : fullIn.replace("%s", length(minutes));
                words();
            }));
        });
    }

    /** "23 min" or "1 hr, 5 min", in the phone's language. */
    private static String length(long minutes) {
        MeasureFormat f = MeasureFormat.getInstance(Locale.getDefault(), MeasureFormat.FormatWidth.SHORT);
        Measure m = new Measure(minutes % 60, MeasureUnit.MINUTE), h = new Measure(minutes / 60, MeasureUnit.HOUR);
        return minutes < 60 ? f.formatMeasures(m) : minutes % 60 == 0 ? f.formatMeasures(h) : f.formatMeasures(h, m);
    }

    private static boolean isLocked() {
        KeyguardManager km = app.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    interface Step { void run() throws Exception; }

    /** Runs one step; if it fails, the island goes away instead of taking System UI down. */
    static void guard(String where, Step step) {
        try {
            step.run();
        } catch (Throwable t) {
            Log.w(TAG, where + " failed; the island is off until it is switched on again", t);
            main.post(() -> { try { stop(); } catch (Throwable ignored) {} });
        }
    }
}
