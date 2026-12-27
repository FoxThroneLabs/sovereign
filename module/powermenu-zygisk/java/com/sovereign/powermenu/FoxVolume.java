package com.sovereign.powermenu;

/*
 * FoxVolume — Sovereign's volume panel in place of Android's volume slider.
 *
 * How: System UI's volume controller keeps a list of listeners (the volume slider is
 * one, and so is a ROM's own slider). We swap that list for one that wraps each
 * listener: "show yourself" stops at the wrapper while the fox panel is on, everything
 * else (safety warnings, state, dismiss) still arrives. Our own listener on the same
 * list shows the fox panel. Volume changes go back through the same controller.
 *
 * Off unless Sovereign wrote its design to Settings.Global (KEY). Android's slider
 * shows when that is empty, when Sovereign isn't installed (the pictures are in its
 * APK), while a screen reader explores by touch, after the panel's "..." button, and
 * after any failure here.
 */

import android.app.Application;
import android.content.Context;
import android.content.res.AssetManager;
import android.database.ContentObserver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.SparseArray;
import android.view.accessibility.AccessibilityManager;

import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

final class FoxVolume {
    static final String TAG = "SovereignVolume";
    /** "effect;background;accent;secondary;ring" (colours RRGGBB), written by Sovereign; empty = off. */
    static final String KEY = "sovereign_fox_volume";
    private static final String CALLBACKS = "com.android.systemui.plugins.VolumeDialogController$Callbacks";
    private static final long STOCK_MS = 5_000;

    private static Application app;
    private static String pkg;
    private static Handler main;
    private static Object controller;
    private static Class<?> cbType;
    private static Object ours;

    private static volatile FoxVolumePanel.Look look;   // null: off
    private static volatile boolean broken;
    private static volatile long stockUntil;
    private static FoxVolumePanel panel;

    // The volume that is being changed, as System UI last reported it.
    static int stream = AudioManager.STREAM_MUSIC, level, min, max = 1;
    static boolean muted;
    static String label = "";
    private static final SparseArray<Integer> lastLoud = new SparseArray<>();

    private FoxVolume() {}

    /** On the main thread, once System UI's volume part exists. */
    static void attach(Application a, Object volumeUi, String sovereign) throws Exception {
        Object comp = get(volumeUi, "mVolumeComponent");
        Object ctl = get(comp, "mController");
        Object hub = get(ctl, "mCallbacks");
        Field mapField = FoxgateHook.findField(hub.getClass(), "mCallbackMap");
        Object map = mapField == null ? null : mapField.get(hub);
        if (!(map instanceof Map)) throw new IllegalStateException("no listener list");
        app = a;
        pkg = sovereign;
        controller = ctl;
        main = new Handler(Looper.getMainLooper());
        cbType = Class.forName(CALLBACKS, false, ctl.getClass().getClassLoader());
        ours = Proxy.newProxyInstance(cbType.getClassLoader(), new Class<?>[]{cbType}, new Ours());
        Listeners list = new Listeners();
        for (Map.Entry<?, ?> e : ((Map<?, ?>) map).entrySet()) list.put(e.getKey(), e.getValue());
        list.addOurs();
        mapField.set(hub, list);
        a.getContentResolver().registerContentObserver(Settings.Global.getUriFor(KEY), false,
                new ContentObserver(main) {
                    @Override public void onChange(boolean self) { reload(); }
                });
        reload();
        Log.i(TAG, "volume panel ready (" + (list.size() - 1) + " listeners)");
    }

    private static void reload() {
        String value = Settings.Global.getString(app.getContentResolver(), KEY);
        if (value == null || value.isEmpty() || value.equals("null")) {
            look = null;
            broken = false;
            if (panel != null) panel.hide(false);
            Log.i(TAG, "off: Android's slider");
            return;
        }
        new Thread(() -> {
            try {
                AssetManager art = app.createPackageContext(pkg, 0).getAssets();
                FoxVolumePanel.Look l = FoxVolumePanel.Look.parse(value, picture(art, "ring"), picture(art, "fox"));
                main.post(() -> {
                    if (panel != null) panel.hide(false);
                    broken = false;
                    look = l;
                    Log.i(TAG, "on: " + l.effect);
                });
            } catch (Throwable t) {
                look = null;
                Log.w(TAG, "can't load the design; Android's slider stays", t);
            }
        }, "sov-volume").start();
    }

    private static Bitmap picture(AssetManager art, String name) throws Exception {
        try (InputStream in = art.open("foxvolume/" + name + ".webp")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) throw new IllegalStateException("bad picture " + name);
            return b;
        }
    }

    private static boolean foxTurn() {
        if (look == null || broken) return false;
        long now = SystemClock.uptimeMillis();
        if (now < stockUntil) {
            stockUntil = now + STOCK_MS;   // still on Android's slider: stay there
            return false;
        }
        AccessibilityManager am = app.getSystemService(AccessibilityManager.class);
        return am == null || !am.isTouchExplorationEnabled();
    }

    // ---- what the panel asks for ----

    static void setLevel(int want) {
        want = Math.max(min, Math.min(max, want));
        if (want > min) lastLoud.put(stream, want);
        ask("setStreamVolume", stream, want);
    }

    static void toggleMute() {
        if (stream == AudioManager.STREAM_RING) {
            AudioManager am = app.getSystemService(AudioManager.class);
            boolean normal = am.getRingerMode() == AudioManager.RINGER_MODE_NORMAL;
            boolean canVibrate = Boolean.TRUE.equals(ask("hasVibrator"));
            ask("setRingerMode", !normal ? AudioManager.RINGER_MODE_NORMAL
                    : canVibrate ? AudioManager.RINGER_MODE_VIBRATE : AudioManager.RINGER_MODE_SILENT);
        } else if (isSilent()) {
            Integer back = lastLoud.get(stream);
            setLevel(back != null ? back : min + Math.max(1, (max - min) / 3));
        } else {
            setLevel(min);
        }
    }

    static boolean isSilent() { return muted || level == 0; }

    static void visible(boolean on) { ask("notifyVisible", on); }

    static void touched() { ask("userActivity"); }

    /** The "..." button: Android's own slider, with its other volumes and settings. */
    static void showStock() {
        stockUntil = SystemClock.uptimeMillis() + STOCK_MS;
        panel.hide(false);
        toOthers("onShowRequested", lastShow);
    }

    private static Object[] lastShow;

    private static void show(Object[] args) {
        lastShow = args;
        try {
            if (panel != null && panel.look != look) { panel.hide(false); panel = null; }
            if (panel == null) panel = new FoxVolumePanel(app, look);
            if (stockUntil != 0) {
                stockUntil = 0;
                toOthers("onDismissRequested", new Object[]{1});
            }
            panel.show();
        } catch (Throwable t) {
            fail("show", t);
        }
    }

    /** Anything wrong: put Android's slider back for good (until switched off and on). */
    static void fail(String where, Throwable t) {
        Log.w(TAG, where + " failed; Android's slider takes over", t);
        broken = true;
        try { if (panel != null) panel.hide(false); } catch (Throwable ignored) {}
        panel = null;
        if (lastShow != null) toOthers("onShowRequested", lastShow);
    }

    // ---- System UI's side ----

    private static final class Ours implements InvocationHandler {
        @Override public Object invoke(Object proxy, Method m, Object[] args) {
            Object own = own(proxy, m, args, "SovereignVolume");
            if (own != null) return own;
            try {
                switch (m.getName()) {
                    case "onShowRequested": if (foxTurn()) show(args); break;
                    case "onStateChanged": state(args[0]); break;
                    case "onDismissRequested":
                    case "onScreenOff":
                    case "onConfigurationChanged":
                    case "onShowSafetyWarning":
                    case "onShowCsdWarning":
                        if (panel != null) panel.hide(false);
                        break;
                    default:
                }
            } catch (Throwable t) {
                fail(m.getName(), t);
            }
            return null;
        }
    }

    private static final class Wrapped implements InvocationHandler {
        final Object real;
        Wrapped(Object real) { this.real = real; }

        @Override public Object invoke(Object proxy, Method m, Object[] args) throws Throwable {
            Object own = own(proxy, m, args, "SovereignVolume(" + real + ")");
            if (own != null) return own;
            if (m.getName().equals("onShowRequested") && foxTurn()) return null;
            return call(m, args);
        }

        Object call(Method m, Object[] args) throws Throwable {
            try {
                return m.invoke(real, args);
            } catch (InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
        }
    }

    private static Object own(Object proxy, Method m, Object[] args, String name) {
        if (m.getDeclaringClass() != Object.class) return null;
        switch (m.getName()) {
            case "equals": return args[0] == proxy;
            case "hashCode": return System.identityHashCode(proxy);
            default: return name;
        }
    }

    /** The controller's listener list; whoever is added later gets wrapped too. */
    private static final class Listeners extends ConcurrentHashMap<Object, Object> {
        private final transient Map<Object, Object> wrappers = new ConcurrentHashMap<>();

        void addOurs() { super.put(ours, main); }

        @Override public Object put(Object cb, Object handler) {
            Object w = wrappers.get(cb);
            if (w == null) {
                w = Proxy.newProxyInstance(cbType.getClassLoader(), new Class<?>[]{cbType}, new Wrapped(cb));
                wrappers.put(cb, w);
            }
            return super.put(w, handler);
        }

        @Override public Object remove(Object cb) {
            Object w = wrappers.remove(cb);
            return super.remove(w != null ? w : cb);
        }
    }

    private static void toOthers(String name, Object[] args) {
        try {
            Method method = null;
            for (Method m : cbType.getMethods()) if (m.getName().equals(name)) method = m;
            final Method m = method;
            Object hub = get(controller, "mCallbacks");
            for (Map.Entry<?, ?> e : ((Map<?, ?>) get(hub, "mCallbackMap")).entrySet()) {
                InvocationHandler h = Proxy.isProxyClass(e.getKey().getClass()) ? Proxy.getInvocationHandler(e.getKey()) : null;
                if (!(h instanceof Wrapped)) continue;
                ((Handler) e.getValue()).post(() -> {
                    try { ((Wrapped) h).call(m, args); } catch (Throwable t) { Log.w(TAG, name, t); }
                });
            }
        } catch (Throwable t) {
            Log.w(TAG, name, t);
        }
    }

    private static void state(Object s) throws Exception {
        int active = (int) get(s, "activeStream");
        SparseArray<?> all = (SparseArray<?>) get(s, "states");
        Object st = all.get(active);
        if (st == null) return;   // nothing is being changed yet
        stream = active;
        level = (int) get(st, "level");
        min = (int) get(st, "levelMin");
        max = Math.max(min + 1, (int) get(st, "levelMax"));
        muted = (boolean) get(st, "muted");
        if (!isSilent() && level > min) lastLoud.put(stream, level);
        String remote = (String) get(st, "remoteLabel");
        int name = (int) get(st, "name");
        String l = remote;
        if (l == null || l.isEmpty()) {
            try { l = name > 0 ? app.getString(name) : ""; } catch (RuntimeException e) { l = ""; }
        }
        label = l;
        if (panel != null) panel.changed();
    }

    // Calls the controller by name. Newer versions add a flag at the end (do it now
    // instead of on the controller's own thread): false.
    private static Object ask(String name, Object... args) {
        try {
            for (Method m : controller.getClass().getMethods()) {
                Class<?>[] p = m.getParameterTypes();
                if (!m.getName().equals(name) || p.length < args.length || p.length > args.length + 1) continue;
                if (p.length > args.length && p[args.length] != boolean.class) continue;
                Object[] full = new Object[p.length];
                System.arraycopy(args, 0, full, 0, args.length);
                if (p.length > args.length) full[args.length] = false;
                return m.invoke(controller, full);
            }
            Log.w(TAG, "no " + name);
        } catch (Throwable t) {
            Log.w(TAG, name, t);
        }
        return null;
    }

    private static Object get(Object o, String field) throws IllegalAccessException {
        Field f = FoxgateHook.findField(o.getClass(), field);
        if (f == null) throw new IllegalStateException(o.getClass().getName() + " has no " + field);
        return f.get(o);
    }

    /** "Muted" in the phone's language, from System UI's own texts. */
    static String mutedText(Context c) {
        int id = c.getResources().getIdentifier("volume_panel_hint_muted", "string", "com.android.systemui");
        String s = id != 0 ? c.getString(id) : "Muted";
        return s.isEmpty() ? "Muted" : s.substring(0, 1).toUpperCase() + s.substring(1);
    }

    /** ROMs built on LineageOS can put the volume panel on the left. */
    static boolean onLeft(Context c) {
        try {
            Class<?> secure = Class.forName("lineageos.providers.LineageSettings$Secure");
            return (int) secure.getMethod("getInt", android.content.ContentResolver.class, String.class, int.class)
                    .invoke(null, c.getContentResolver(), "volume_panel_on_left", 0) == 1;
        } catch (Throwable t) {
            return false;
        }
    }
}
