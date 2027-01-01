package com.sovereign.powermenu;

/*
 * FoxgateHook — runs inside System UI (loaded by the Zygisk module) and puts
 * Sovereign's Foxgate in front of Android's power menu.
 *
 * How: System UI's GlobalActionsComponent shows the power menu by calling
 * mPlugin.showGlobalActions(manager). We wrap mPlugin in a Proxy. When the menu is
 * asked for, the Proxy opens Sovereign's PowerMenuActivity instead. Every other call,
 * and every case where that activity can't open (Sovereign not installed, its Foxgate
 * switched off, the phone not yet unlocked once since boot), goes to the real menu.
 * On the lock screen the activity itself decides: with a Sovereign lock code set it
 * asks for it before any action, with none it hands back to the real menu.
 *
 * Only plain reflection on System UI's own objects: no method hooking, nothing in
 * Android's code changes. Any failure leaves the stock menu as it was.
 *
 * Sovereign's "Phone menu" button sends ACTION_STOCK; the next menu request then
 * goes to the stock menu (Emergency, Lockdown and the rest).
 *
 * It also passes "charger plugged in / unplugged" on to Sovereign (PlugReceiver there):
 * Android doesn't deliver that broadcast to apps that aren't running, and System UI
 * always is. Sovereign's charge animation and charge alarm start from it.
 *
 * And it puts Sovereign's volume panel in place of Android's volume slider (FoxVolume)
 * and draws the Sovereign Island around the front camera (FoxIsland).
 */

import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.util.Log;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

public final class FoxgateHook {
    private static final String TAG = "SovereignPowerMenu";
    private static final String COMPONENT = "com.android.systemui.globalactions.GlobalActionsComponent";
    public static final String ACTION_STOCK = "com.sovereign.powermenu.SHOW_STOCK";

    private static final String VOLUME = "com.android.systemui.volume.VolumeUI";
    private static final String PLUGGED = "com.sovereign.app.PLUGGED";
    private static final String UNPLUGGED = "com.sovereign.app.UNPLUGGED";
    private static final String PLUG_RECEIVER = "com.sovereign.app.PlugReceiver";
    /** How long Sovereign may start its charge alarm watcher after the message. */
    private static final long ALLOW_MS = 10_000;

    private static volatile ComponentName target;
    private static volatile boolean stockOnce;
    private static Handler main;
    private static final String PLUGIN = "com.android.systemui.plugins.GlobalActions";
    private static Object component;
    private static Class<?> pluginType;
    private static boolean receiverOn;
    private static boolean plugOn;
    private static boolean volumeOn;

    private FoxgateHook() {}

    /** Called once from native code, before System UI's own start-up runs. */
    public static void start(String targetComponent) {
        target = ComponentName.unflattenFromString(targetComponent);
        Thread t = new Thread(FoxgateHook::waitForSystemUi, "sov-powermenu");
        t.setDaemon(true);
        t.start();
    }

    // System UI builds its parts after this process starts; wait for the ones we need.
    private static void waitForSystemUi() {
        boolean menuOn = false;
        for (int i = 0; i < 240; i++) {
            try { Thread.sleep(1000); } catch (InterruptedException e) { return; }
            try {
                Application app = currentApplication();
                if (app == null) continue;
                if (!plugOn) {   // on its own: works even if the power-menu part is never found
                    plugOn = true;
                    watchCharger(app);
                    new Handler(Looper.getMainLooper()).post(() -> {
                        try {
                            FoxIsland.attach(app, target.getPackageName());
                        } catch (Throwable t) {
                            Log.w(TAG, "no island here", t);
                        }
                        try {
                            Kitsune.attach(app, target.getPackageName());
                        } catch (Throwable t) {
                            Log.w(TAG, "no matched set here", t);
                        }
                    });
                }
                if (main == null) main = new Handler(Looper.getMainLooper());
                if (!volumeOn) {
                    Object volume = findComponent(app, VOLUME);
                    if (volume != null) {
                        volumeOn = true;
                        main.post(() -> {
                            try {
                                FoxVolume.attach(app, volume, target.getPackageName());
                            } catch (Throwable t) {
                                Log.w(TAG, "no volume panel here; Android's slider stays", t);
                            }
                        });
                    }
                }
                if (!menuOn) {
                    Object comp = findComponent(app, COMPONENT);
                    if (comp != null) {
                        pluginType = Class.forName(PLUGIN, false, comp.getClass().getClassLoader());
                        component = comp;
                        menuOn = true;
                        main.post(() -> wrap(app));
                    }
                }
                if (menuOn && volumeOn) return;
            } catch (Throwable t) {
                Log.w(TAG, "waiting for System UI", t);
            }
        }
        if (!menuOn) Log.w(TAG, "power-menu part never appeared; leaving the stock menu");
        if (!volumeOn) Log.w(TAG, "volume part never appeared; leaving Android's slider");
    }

    // On the main thread: wrap the menu, and check now and then that it is still ours
    // (System UI can swap it when a plugin package changes). System UI keeps it in two
    // places: GlobalActionsComponent.mPlugin and, on newer builds the one actually
    // used, its extension's mItem.
    private static void wrap(Application app) {
        try {
            boolean any = wrapField(app, component, "mPlugin");
            Field ext = findField(component.getClass(), "mExtension");
            Object extension = ext != null ? ext.get(component) : null;
            if (extension != null) any |= wrapField(app, extension, "mItem");
            if (any) Log.i(TAG, "Foxgate power menu ready");
            if (!receiverOn) {
                IntentFilter filter = new IntentFilter(ACTION_STOCK);
                app.registerReceiver(new BroadcastReceiver() {
                    @Override public void onReceive(Context c, Intent i) { showStock(); }
                }, filter, null, main, Context.RECEIVER_EXPORTED);
                receiverOn = true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "wrap failed; stock menu stays", t);
        }
        main.postDelayed(() -> wrap(app), 10_000);
    }

    private static void watchCharger(Application app) {
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_POWER_CONNECTED);
            filter.addAction(Intent.ACTION_POWER_DISCONNECTED);
            app.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    tellSovereign(app, Intent.ACTION_POWER_CONNECTED.equals(i.getAction()));
                }
            }, filter, null, new Handler(Looper.getMainLooper()));
            Log.i(TAG, "watching the charger");
        } catch (Throwable t) {
            Log.w(TAG, "can't watch the charger", t);
        }
    }

    private static void tellSovereign(Context c, boolean plugged) {
        ComponentName t = target;
        if (t == null) return;
        try {
            Intent i = new Intent(plugged ? PLUGGED : UNPLUGGED)
                    .setClassName(t.getPackageName(), PLUG_RECEIVER)
                    .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
            try {
                UserHandle current = (UserHandle) UserHandle.class.getField("CURRENT").get(null);
                Context.class.getMethod("sendBroadcastAsUser", Intent.class, UserHandle.class, String.class, Bundle.class)
                        .invoke(c, i, current, null, allowWatcher());
            } catch (ReflectiveOperationException e) {
                c.sendBroadcast(i);
            }
            Log.i(TAG, plugged ? "plugged in: told Sovereign" : "unplugged: told Sovereign");
        } catch (Throwable e) {
            Log.w(TAG, "couldn't tell Sovereign about the charger", e);
        }
    }

    /** Lets Sovereign start its charge alarm watcher from the message; null where Android has no such option. */
    private static Bundle allowWatcher() {
        try {
            Class<?> o = Class.forName("android.app.BroadcastOptions");
            Object opts = o.getMethod("makeBasic").invoke(null);
            o.getMethod("setTemporaryAppAllowlist", long.class, int.class, int.class, String.class)
                    .invoke(opts, ALLOW_MS, 0 /* may start a foreground service */, 0, "charger");
            return (Bundle) o.getMethod("toBundle").invoke(opts);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean wrapField(Context app, Object holder, String name) throws IllegalAccessException {
        Field f = findField(holder.getClass(), name);
        if (f == null) return false;
        Object cur = f.get(holder);
        if (cur == null || !pluginType.isInstance(cur) || isOurs(cur)) return false;
        f.set(holder, Proxy.newProxyInstance(pluginType.getClassLoader(), new Class<?>[]{pluginType},
                new Wrapper(app, cur)));
        return true;
    }

    private static boolean isOurs(Object o) {
        return Proxy.isProxyClass(o.getClass()) && Proxy.getInvocationHandler(o) instanceof Wrapper;
    }

    private static void showStock() {
        try {
            stockOnce = true;
            Method m = component.getClass().getMethod("handleShowGlobalActionsMenu");
            m.invoke(component);
        } catch (Throwable t) {
            stockOnce = false;
            Log.w(TAG, "stock menu request failed", t);
        }
    }

    private static final class Wrapper implements InvocationHandler {
        private final Context context;
        private final Object real;

        Wrapper(Context context, Object real) { this.context = context; this.real = real; }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (method.getDeclaringClass() == Object.class) {
                if (name.equals("equals")) return args != null && args.length == 1 && args[0] == proxy;
                if (name.equals("hashCode")) return System.identityHashCode(proxy);
                if (name.equals("toString")) return "SovereignFoxgate(" + real + ")";
            }
            boolean show = name.equals("showGlobalActions") || name.equals("showOrHideGlobalActions");
            if (show) {
                Log.i(TAG, "menu asked for (" + name + ")");
                boolean stock = stockOnce;
                stockOnce = false;
                if (!stock && openFoxgate()) {
                    // Tell Android the menu came up (else it shows its fallback menu after
                    // 5 s) and that it closed again: the Foxgate is Sovereign's own screen.
                    Object manager = args != null && args.length > 0 ? args[0] : null;
                    call(manager, "onGlobalActionsShown");
                    call(manager, "onGlobalActionsHidden");
                    return null;
                }
            }
            try {
                return method.invoke(real, args);
            } catch (InvocationTargetException e) {
                throw e.getCause() != null ? e.getCause() : e;
            }
        }

        private boolean openFoxgate() {
            ComponentName t = target;
            if (t == null) return false;
            try {
                Intent i = new Intent().setComponent(t)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                // Android doesn't always report a switched-off (disabled) activity as an
                // error here, so check first: only an enabled Foxgate is opened.
                if (context.getPackageManager().queryIntentActivities(i, 0).isEmpty()) {
                    Log.i(TAG, "Foxgate is off or not installed: stock menu");
                    return false;
                }
                try {
                    UserHandle current = (UserHandle) UserHandle.class.getField("CURRENT").get(null);
                    Context.class.getMethod("startActivityAsUser", Intent.class, UserHandle.class)
                            .invoke(context, i, current);
                } catch (InvocationTargetException e) {
                    throw e.getCause() != null ? e.getCause() : e;
                } catch (ReflectiveOperationException e) {
                    context.startActivity(i);
                }
                return true;
            } catch (Throwable e) {
                // Not installed, switched off in Sovereign, or not allowed: stock menu.
                Log.i(TAG, "Foxgate not opened, stock menu: " + e);
                return false;
            }
        }
    }

    private static void call(Object o, String method) {
        if (o == null) return;
        try { o.getClass().getMethod(method).invoke(o); } catch (Throwable ignored) {}
    }

    private static Application currentApplication() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            return (Application) at.getMethod("currentApplication").invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    // The parts we need are among System UI's started services (mServices).
    private static Object findComponent(Application app, String type) throws IllegalAccessException {
        for (Class<?> c = app.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) {
                f.setAccessible(true);
                Object found = search(f.get(app), type, 0);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Object search(Object v, String type, int depth) {
        if (v == null || depth > 2) return null;
        if (v.getClass().getName().equals(type)) return v;
        if (v instanceof AtomicReference) return search(((AtomicReference<?>) v).get(), type, depth + 1);
        if (v instanceof Map) return searchAll(((Map<?, ?>) v).values(), type, depth);
        if (v instanceof Collection) return searchAll((Collection<?>) v, type, depth);
        if (v.getClass().isArray() && !v.getClass().getComponentType().isPrimitive()) {
            int n = Array.getLength(v);
            for (int i = 0; i < n; i++) {
                Object r = search(Array.get(v, i), type, depth + 1);
                if (r != null) return r;
            }
        }
        return null;
    }

    private static Object searchAll(Collection<?> items, String type, int depth) {
        for (Object o : items) {
            Object r = search(o, type, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    static Field findField(Class<?> c, String name) {
        for (; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        return null;
    }
}
