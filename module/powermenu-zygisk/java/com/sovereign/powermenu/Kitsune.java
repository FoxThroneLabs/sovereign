package com.sovereign.powermenu;

/*
 * Kitsune — Sovereign's first matched set: one look for System UI. This class reads what is
 * switched on and starts and stops the parts:
 *
 *   colors         the phone's theme, quick settings, the clock (KitColors)
 *   tiles          gold rims, the slider's light, petals under a tap (KitShade)
 *   fingerprint    the ring around the reader (KitFinger)
 *   lock           the gold line under the date, petals on waking (KitShade)
 *   notifications  petals beside a new one (KitShade)
 *   back, pill     petals for the back swipe and the swipe pill (KitTouch), the gold pill (KitColors)
 *   screenoff      petals while the screen goes out (KitStage)
 *
 * Off unless Sovereign wrote KEY to Settings.Global. A part that fails is switched off for
 * this run and leaves System UI as it was. Petals rest in battery saver and while the
 * phone's animations are off; colours stay.
 */

import android.animation.ValueAnimator;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Configuration;
import android.database.ContentObserver;
import android.graphics.Point;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.Log;

import java.lang.ref.Reference;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

final class Kitsune {
    static final String TAG = "SovereignKitsune";
    /** "kitsune": on. */
    static final String KEY = "sovereign_look";
    /** Parts the user switched off, separated by commas. */
    static final String KEY_WITHOUT = "sovereign_look_without";
    /** "part:anything": shows that part once, for the app's Try buttons. */
    static final String KEY_PLAY = "sovereign_look_play";
    private static final String SLEEP = "com.android.systemui.keyguard.WakefulnessLifecycle",
            HEADS_UP = "com.android.systemui.statusbar.notification.headsup.HeadsUpManagerImpl",
            EDGE = "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler",
            LOCK = "com.android.keyguard.KeyguardUpdateMonitor",
            HEADS_UP_OLD = "com.android.systemui.statusbar.phone.HeadsUpManagerPhone";

    static Handler main;
    private static Application app;
    private static String pkg;
    private static Handler worker;

    private static boolean on;
    private static Set<String> without = new HashSet<>();
    private static final Set<String> failed = new HashSet<>();
    private static BroadcastReceiver receiver;
    private static KitShade shade;
    private static KitTouch touch;
    private static KitFinger finger;
    private static KitStage closing;
    private static boolean searched, colored;
    private static Object edge;
    private static long popped;

    private Kitsune() {}

    /** On the main thread, once System UI runs. */
    static void attach(Application a, String sovereign) {
        app = a;
        pkg = sovereign;
        main = new Handler(Looper.getMainLooper());
        HandlerThread t = new HandlerThread("sov-look");
        t.start();
        worker = new Handler(t.getLooper());
        ContentObserver o = new ContentObserver(main) {
            @Override public void onChange(boolean self, Uri uri) {
                String k = uri == null ? "" : uri.getLastPathSegment();
                if (KEY_PLAY.equals(k)) guard("play", Kitsune::rehearse);
                else if (KitColors.THEME.equals(k)) recolor(1500);
                else {
                    failed.clear();   // switched by hand: give every part another go
                    reload();
                }
            }
        };
        for (String k : new String[]{KEY, KEY_WITHOUT, KEY_PLAY}) a.getContentResolver().registerContentObserver(Settings.Global.getUriFor(k), false, o);
        a.getContentResolver().registerContentObserver(Settings.Secure.getUriFor(KitColors.THEME), false, o);
        a.registerComponentCallbacks(new ComponentCallbacks() {
            @Override public void onConfigurationChanged(Configuration c) { recolor(900); }
            @Override public void onLowMemory() {}
        });
        reload();
        again(15_000, 40_000, 75_000);   // the last one after KitColors has its tries back
    }

    private static boolean wants(String part) { return on && !without.contains(part) && !failed.contains(part); }

    private static void reload() {
        String value = Settings.Global.getString(app.getContentResolver(), KEY), w = Settings.Global.getString(app.getContentResolver(), KEY_WITHOUT);
        boolean is = "kitsune".equals(value) && installed();
        if (is != on) Log.i(TAG, is ? "on" : "off");
        on = is;
        without = new HashSet<>(Arrays.asList(String.valueOf(w).split(",")));
        if (on || colored) {
            boolean colors = wants("colors"), gold = wants("pill");
            colored = on;
            worker.post(() -> guard("colors", () -> KitColors.set(app, colors, gold)));
        } else if (value == null && Settings.Global.getString(app.getContentResolver(), KitColors.BEFORE) != null
                || "kitsune".equals(value)) worker.post(() -> guard("colors", () -> KitColors.set(app, false, false)));   // switched off, or Sovereign gone, while System UI was down
        parts();
    }

    private static void recolor(long wait) {
        if (!on) return;
        worker.removeCallbacksAndMessages(TAG);
        worker.postAtTime(() -> guard("colors", () -> { if (on) KitColors.check(app); }), TAG, android.os.SystemClock.uptimeMillis() + wait);
    }

    /** Some ROMs lay their own colours over these late, after a start or an unlock, without a word: looks again. */
    private static void again(long... waits) {
        for (long w : waits) worker.postDelayed(() -> guard("colors", () -> { if (on && wants("colors")) KitColors.check(app); }), w);
    }

    /** Starts and stops the drawing parts to match the switches. */
    private static void parts() {
        boolean onShade = wants("tiles") || wants("lock") || wants("notifications") || wants("fingerprint");
        if (onShade && shade == null) guard("shade", () -> shade = KitShade.attach());
        if (onShade && shade == null && ++waits < 12) main.postDelayed(Kitsune::parts, 2000);   // the phone is still starting
        if (!onShade && shade != null) guard("shade", () -> { KitShade s = shade; shade = null; s.detach(); });
        if (wants("fingerprint") && finger == null) guard("fingerprint", () -> {
            KitFinger f = new KitFinger(app);
            if (f.start()) finger = f;
            else Log.i(TAG, "no fingerprint reader under this screen");
        });
        if (!wants("fingerprint") && finger != null) guard("fingerprint", () -> { KitFinger f = finger; finger = null; f.stop(); });
        boolean onTouch = wants("back") || wants("pill") || finger != null;
        if (onTouch && touch == null) guard("touch", () -> touch = new KitTouch(app));
        if (!onTouch && touch != null) guard("touch", () -> { KitTouch t = touch; touch = null; t.stop(); });
        if (touch != null) {
            touch.back = wants("back");
            touch.pill = wants("pill");
            touch.finger = finger;
            touch.gestures(edge);
        }
        if (shade != null) {
            shade.tiles = wants("tiles");
            shade.lock = wants("lock");
            shade.finger = finger;
            shade.invalidate();
        }
        if (on && receiver == null) {
            receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { guard("screen", () -> heard(String.valueOf(i.getAction()))); }
            };
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_USER_PRESENT);
            app.registerReceiver(receiver, f, null, main);
        } else if (!on && receiver != null) {
            app.unregisterReceiver(receiver);
            receiver = null;
        }
        if ((wants("notifications") || wants("screenoff") || wants("back") || wants("fingerprint")) && !searched) {
            searched = true;
            worker.post(() -> guard("search", Kitsune::hook));
        }
    }

    private static void heard(String action) {
        switch (action) {
            case Intent.ACTION_SCREEN_ON:
                open();
                if (shade == null || !shade.isAttachedToWindow()) {   // System UI made a new shade
                    shade = null;
                    parts();
                }
                boolean locked = app.getSystemService(KeyguardManager.class).isKeyguardLocked();
                if (shade != null) shade.wake(true, locked, lively());
                if (finger != null && lively()) finger.awake(true);
                break;
            case Intent.ACTION_SCREEN_OFF:
                if (shade != null) shade.wake(false, true, false);
                if (finger != null) finger.awake(false);
                break;
            default:
                if (shade != null) shade.unlocked();
                if (finger != null) finger.unlocked();
                again(1500, 8000, 65_000);
        }
    }

    /** False in battery saver and while the user has animations off. */
    static boolean lively() {
        return ValueAnimator.areAnimatorsEnabled() && !app.getSystemService(PowerManager.class).isPowerSaveMode();
    }

    // ---- The screen going out

    private static void sleeping() {
        if (!wants("screenoff") || !lively() || closing != null) return;
        Point s = KitStage.size(app);
        closing = KitStage.open(app, null, null).play(KitPaint.close(s.x, s.y, true));
        main.postDelayed(Kitsune::open, 1300);   // whatever happens, the black never stays
    }

    private static void open() {
        main.removeCallbacks(Kitsune::open);
        KitStage s = closing;
        closing = null;
        if (s != null) guard("screenoff", s::shut);
    }

    // ---- System UI's own objects that say when it goes to sleep and when a notification pops up

    private static final Map<String, Object> met = new java.util.HashMap<>();
    private static int looks, waits;

    /** While the phone starts, some of them don't exist yet: looks again for what is missing. On the worker thread. */
    private static void hook() throws Exception {
        Set<String> missing = new HashSet<>(Arrays.asList(SLEEP, HEADS_UP, HEADS_UP_OLD, EDGE, LOCK));
        missing.removeAll(met.keySet());
        if (met.containsKey(HEADS_UP) || met.containsKey(HEADS_UP_OLD)) missing.removeAll(Arrays.asList(HEADS_UP, HEADS_UP_OLD));
        Map<String, Object> found = find(app, missing);
        met.putAll(found);
        missing.removeAll(found.keySet());
        missing.removeAll(Arrays.asList(HEADS_UP, HEADS_UP_OLD));
        boolean pop = met.containsKey(HEADS_UP) || met.containsKey(HEADS_UP_OLD);
        Log.i(TAG, "found " + found.size() + (missing.isEmpty() && pop ? ", all there" : ", still missing " + missing + (pop ? "" : " and the pop-ups")));
        if ((!missing.isEmpty() || !pop) && ++looks < 8) worker.postDelayed(() -> guard("search", Kitsune::hook), 1500L * looks);
        main.post(() -> {
            if (found.containsKey(EDGE)) edge = found.get(EDGE);
            guard("finger", () -> watch(found.get(LOCK)));
            if (touch != null) touch.gestures(edge);
        });
        Object sleep = found.get(SLEEP), pops = found.containsKey(HEADS_UP) ? found.get(HEADS_UP) : found.get(HEADS_UP_OLD);
        if (sleep != null) listen(sleep, "addObserver", SLEEP + "$Observer", (name, args) -> {
            if (name.equals("onStartedGoingToSleep")) sleeping();
            else if (name.equals("onFinishedGoingToSleep") || name.equals("onStartedWakingUp")) open();
        });
        if (pops != null) {
            Class<?> type = null;
            for (java.lang.reflect.Method m : pops.getClass().getMethods())
                if (m.getName().equals("addListener") && m.getParameterTypes().length == 1 && m.getParameterTypes()[0].getName().endsWith("OnHeadsUpChangedListener")) type = m.getParameterTypes()[0];
            // Newer System UIs say "state changed", older ones "pinned", some both.
            if (type != null) listen(pops, "addListener", type.getName(), (name, args) -> {
                if (name.equals("onHeadsUpPinned") || name.equals("onHeadsUpStateChanged") && Boolean.TRUE.equals(args[1])) popped();
            });
        }
    }

    private static void popped() {
        long now = android.os.SystemClock.uptimeMillis();
        if (!wants("notifications") || shade == null || !lively() || now - popped < 700 || app.getSystemService(KeyguardManager.class).isKeyguardLocked()) return;
        popped = now;
        main.postDelayed(() -> guard("notifications", () -> { if (shade != null) shade.dropped(); }), 90);
    }

    private static Object lockState;
    private static Field pinPage;
    private static java.lang.reflect.Method allowed;

    private static void watch(Object monitor) throws Exception {
        if (monitor == null) return;
        pinPage = FoxgateHook.findField(monitor.getClass(), "mPrimaryBouncerIsOrWillBeShowing");
        for (java.lang.reflect.Method m : monitor.getClass().getDeclaredMethods())
            if (m.getName().equals("isUnlockingWithBiometricAllowed") && m.getParameterTypes().length == 1 && m.getParameterTypes()[0] == boolean.class) allowed = m;
        if (allowed != null) allowed.setAccessible(true);
        lockState = monitor;
        if (shade != null) shade.invalidate();
    }

    /** False while the lock screen takes no fingerprint: on its PIN page, and when it wants the PIN first (after a restart). */
    static boolean readerInUse() {
        if (lockState == null) return true;
        try {
            return !(pinPage != null && pinPage.getBoolean(lockState)) && (allowed == null || Boolean.TRUE.equals(allowed.invoke(lockState, true)));
        } catch (Exception e) {
            Log.w(TAG, "lock state", e);
            lockState = null;
            return true;
        }
    }

    private interface Said { void that(String method, Object[] args); }

    private static void listen(Object to, String add, String type, Said said) throws Exception {
        Class<?> t = Class.forName(type, false, to.getClass().getClassLoader());
        Object ears = Proxy.newProxyInstance(t.getClassLoader(), new Class<?>[]{t}, (self, m, args) -> {
            switch (m.getName()) {
                case "equals": return self == args[0];
                case "hashCode": return System.identityHashCode(self);
                case "toString": return "SovereignKitsune";
                default:
            }
            if (Looper.myLooper() == Looper.getMainLooper()) guard(m.getName(), () -> said.that(m.getName(), args));
            else main.post(() -> guard(m.getName(), () -> said.that(m.getName(), args)));
            return m.getReturnType() == boolean.class ? (Object) false : null;
        });
        main.post(() -> guard(add, () -> {
            for (Class<?> c = to.getClass(); c != null; c = c.getSuperclass())
                for (java.lang.reflect.Method m : c.getDeclaredMethods())
                    if (m.getName().equals(add) && m.getParameterTypes().length == 1 && m.getParameterTypes()[0].isInstance(ears)) {
                        m.setAccessible(true);
                        m.invoke(to, ears);
                        return;
                    }
            Log.w(TAG, "no " + add + " in " + to.getClass().getName());
        }));
    }

    /** Looks through what System UI's application holds, nearest first, for objects of these classes. Only reads fields. */
    private static Map<String, Object> find(Application app, Set<String> names) {
        Map<String, Object> found = new java.util.HashMap<>();
        Set<Object> met = Collections.newSetFromMap(new IdentityHashMap<>());
        ArrayDeque<Object> next = new ArrayDeque<>();
        next.add(app);
        met.add(app);
        int looked = 0;
        while (!next.isEmpty() && found.size() < names.size() && looked++ < 60_000) {
            Object o = next.poll();
            if (names.contains(o.getClass().getName())) found.putIfAbsent(o.getClass().getName(), o);
            try {
                if (o instanceof Reference) add(((Reference<?>) o).get(), met, next);
                else if (o instanceof Map) for (Object v : ((Map<?, ?>) o).values().toArray()) add(v, met, next);
                else if (o instanceof Collection) for (Object v : ((Collection<?>) o).toArray()) add(v, met, next);
                else if (o instanceof java.util.concurrent.atomic.AtomicReference) add(((java.util.concurrent.atomic.AtomicReference<?>) o).get(), met, next);
                else if (o.getClass().isArray()) { if (!o.getClass().getComponentType().isPrimitive()) for (int i = 0; i < Array.getLength(o); i++) add(Array.get(o, i), met, next); }
                else for (Class<?> c = o.getClass(); c != null && ours(c.getName()); c = c.getSuperclass())
                    for (Field f : c.getDeclaredFields()) {
                        if (f.getType().isPrimitive() || Modifier.isStatic(f.getModifiers())) continue;
                        f.setAccessible(true);
                        add(f.get(o), met, next);
                    }
            } catch (Throwable changing) { /* a list changed underneath, or a field is closed: go on */ }
        }
        return found;
    }

    private static boolean ours(String c) { return c.startsWith("com.android.systemui") || c.startsWith("com.google.android.systemui") || c.startsWith("dagger.") || c.startsWith("com.android.keyguard"); }

    private static void add(Object o, Set<Object> met, ArrayDeque<Object> next) {
        if (o == null || o instanceof android.view.View || o instanceof String) return;
        String c = o.getClass().getName();
        if ((ours(c) || o instanceof Map || o instanceof Collection || o instanceof Reference || o instanceof java.util.concurrent.atomic.AtomicReference || c.startsWith("[L")) && met.add(o)) next.add(o);
    }

    // ---- Shared

    private static void rehearse() throws Exception {
        String v = Settings.Global.getString(app.getContentResolver(), KEY_PLAY);
        if (v == null || !on) return;
        Point s = KitStage.size(app);
        float dp = app.getResources().getDisplayMetrics().density;
        switch (v.split(":")[0]) {
            case "fingerprint": (finger != null ? finger : new KitFinger(app)).rehearse(); break;
            case "notifications": KitStage.open(app, null, null).play(KitPaint.beside(dp * 12, s.x - dp * 12, dp * 36, dp * 130)); break;
            case "back": if (touch != null) touch.rehearse(true); break;
            case "pill": if (touch != null) touch.rehearse(false); break;
            case "screenoff": KitStage.open(app, null, null).play(KitPaint.close(s.x, s.y, false)); break;
            case "lock": KitStage.open(app, null, null).play(KitPaint.drift(s.x, s.y)); break;
            default:
        }
    }

    private static boolean installed() {
        try {
            app.getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) { return false; }
    }

    /** Runs one step; if it fails, that part goes away instead of taking System UI down. */
    static void guard(String part, FoxIsland.Step step) {
        try {
            step.run();
        } catch (Throwable t) {
            Log.w(TAG, part + " failed; it stays off until it is switched again", t);
            main.post(() -> {
                String p = part;
                if (p.equals("touch")) failed.addAll(Arrays.asList("back", "pill"));
                else if (p.equals("finger")) p = "fingerprint";
                else if (p.equals("shade")) failed.addAll(Arrays.asList("tiles", "lock", "notifications"));
                if (!failed.add(p)) return;
                try { parts(); } catch (Throwable ignored) {}
            });
        }
    }
}
