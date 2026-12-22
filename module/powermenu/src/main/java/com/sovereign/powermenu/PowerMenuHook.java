package com.sovereign.powermenu;

/*
 * Sovereign Power-Menu module.
 *
 * Adds "Reboot to Recovery" and "Reboot to Bootloader" to Android's real
 * long-press-Power menu (the global actions dialog), which only code running
 * inside SystemUI can touch. We run inside SystemUI as an Xposed/LSPosed module
 * loaded by the device's existing Magisk + Zygisk.
 *
 * ROM-agnostic by design ("do both"): we never hard-code a SystemUI class or an
 * Action layout. We discover the global-actions dialog class, discover the
 * internal Action interface from a real item already in the list, and clone an
 * existing item's styling so our rows render natively on whatever build we land
 * on — stock Pixel SystemUIGoogle or a custom ROM's SystemUI. Every bit of
 * reflection is wrapped so a mismatch degrades to "no extra items", never a
 * SystemUI crash.
 *
 * Safety (a wrong hook bootloops SystemUI, so this is non-negotiable):
 *   - OFF by default. Does nothing unless the enable flag file is present.
 *   - Crash guard: we "arm" a marker before hooking and disarm it 60s after a
 *     healthy load. If SystemUI dies before disarming, the next load sees a
 *     fresh arm marker and counts a crash; past MAX_CRASHES the module writes
 *     its own disable flag and stops hooking, so the UI comes back.
 *   - No-UI / no-root escape: dropping the disable file from recovery/adb turns
 *     it off without the app and without a working SystemUI.
 *
 * UNPROVEN until Cuttlefish: the inject point (createActionItems + the mItems
 * field) follows AOSP and the written spec, but the exact method/field can
 * drift per Android version and OEM skin. Prove on Cuttlefish running the target
 * SystemUI (7/7 of the test plan in docs/power-menu-module-spec.md) before this
 * ever touches the phone.
 */

import android.content.Context;
import android.os.PowerManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

public class PowerMenuHook implements IXposedHookLoadPackage {

    private static final String TAG = "SovereignPowerMenu";

    private static final String SYSTEMUI = "com.android.systemui";
    private static final String DIR = "/data/adb/sovereign";

    /** Feature is OFF unless this file exists. Sovereign's UI creates/removes it. */
    private static final String FLAG_ON = DIR + "/powermenu_on";
    /** Hard kill-switch. Drop this from recovery/adb to disable with no UI. */
    private static final String FLAG_DISABLE = DIR + "/powermenu_disabled";
    /** Set before hooking, cleared 60s after a healthy load. */
    private static final String FLAG_ARM = DIR + "/powermenu_arming";
    /** Rolling fast-crash counter. */
    private static final String FLAG_CRASHES = DIR + "/powermenu_crashes";

    private static final int MAX_CRASHES = 3;
    private static final long ARM_RECENT_MS = 90_000L;   // crash "soon after hook" window
    private static final long DISARM_DELAY_MS = 60_000L; // healthy-uptime before we trust it

    /** Captured once from the dialog instance; SystemUI's own context does the reboot. */
    private volatile Context sysuiContext;

    @Override
    public void handleLoadPackage(final LoadPackageParam lpparam) {
        if (!SYSTEMUI.equals(lpparam.packageName)) return;

        if (exists(FLAG_DISABLE)) { log("disable flag present — not hooking"); return; }
        if (!exists(FLAG_ON))     { return; } // feature off, silent

        // Crash guard: did the previous hook take SystemUI down quickly?
        try {
            if (armIsRecent()) {
                int crashes = readInt(FLAG_CRASHES) + 1;
                writeInt(FLAG_CRASHES, crashes);
                log("SystemUI restarted soon after hooking — crash count " + crashes);
                if (crashes >= MAX_CRASHES) {
                    touch(FLAG_DISABLE);
                    delete(FLAG_ARM);
                    log("crash guard tripped — self-disabled");
                    return;
                }
            }
        } catch (Throwable t) { XposedBridge.log(t); }

        try {
            arm();
            scheduleDisarm();

            Class<?> dialogClass = findDialogClass(lpparam.classLoader);
            if (dialogClass == null) { log("no global-actions dialog class found"); return; }

            hookActionList(dialogClass);
            log("hooked " + dialogClass.getName());
        } catch (Throwable t) {
            XposedBridge.log(t); // never let our failure crash SystemUI
        }
    }

    // --- locate the global actions dialog across versions/skins --------------

    private Class<?> findDialogClass(ClassLoader cl) {
        final String[] candidates = {
            "com.android.systemui.globalactions.GlobalActionsDialogLite",
            "com.android.systemui.globalactions.GlobalActionsDialog",
            "com.android.systemui.globalactions.GlobalActionsImpl"
        };
        for (String name : candidates) {
            try {
                return XposedHelpers.findClass(name, cl);
            } catch (Throwable ignore) { /* try next */ }
        }
        return null;
    }

    // --- inject our items after SystemUI builds its list ---------------------

    private void hookActionList(final Class<?> dialogClass) {
        // AOSP builds the on-screen items in createActionItems() and stores them
        // in the field mItems (List<Action>). We append after it runs.
        boolean hooked = false;
        for (Method m : dialogClass.getDeclaredMethods()) {
            if (!m.getName().equals("createActionItems")) continue;
            if (m.getParameterTypes().length != 0) continue;
            XposedBridge.hookMethod(m, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    try { injectInto(param.thisObject, dialogClass); }
                    catch (Throwable t) { XposedBridge.log(t); }
                }
            });
            hooked = true;
        }
        if (!hooked) {
            log("createActionItems() not found on " + dialogClass.getName()
                    + " — this build needs its inject point confirmed by decompile");
        }
    }

    @SuppressWarnings("unchecked")
    private void injectInto(Object dialog, Class<?> dialogClass) {
        if (dialog == null) return;

        // Capture SystemUI's context once; it holds the REBOOT permission.
        if (sysuiContext == null) {
            try { sysuiContext = (Context) XposedHelpers.getObjectField(dialog, "mContext"); }
            catch (Throwable ignore) { }
        }

        List<Object> items;
        try { items = (List<Object>) XposedHelpers.getObjectField(dialog, "mItems"); }
        catch (Throwable t) { log("no mItems field — inject point differs on this build"); return; }
        if (items == null || items.isEmpty()) return;

        // Don't double-add if createActionItems runs more than once.
        for (Object it : items) {
            if (it instanceof TaggedAction) return;
        }

        Object template = pickTemplate(items);          // an existing item to clone styling from
        Class<?> actionIface = findActionInterface(template);
        if (actionIface == null) { log("could not resolve Action interface"); return; }
        ClassLoader cl = dialogClass.getClassLoader();

        Object recovery = makeAction(cl, actionIface, template, "Reboot to recovery", "recovery");
        Object bootloader = makeAction(cl, actionIface, template, "Reboot to bootloader", "bootloader");
        if (recovery != null) items.add(recovery);
        if (bootloader != null) items.add(bootloader);
    }

    /** Prefer the Restart/Power item so our rows look identical to it. */
    private Object pickTemplate(List<Object> items) {
        for (Object it : items) {
            String n = it.getClass().getName().toLowerCase();
            if (n.contains("restart") || n.contains("reboot") || n.contains("power")) return it;
        }
        return items.get(0);
    }

    private Class<?> findActionInterface(Object template) {
        if (template == null) return null;
        Class<?> c = template.getClass();
        while (c != null) {
            for (Class<?> i : c.getInterfaces()) {
                String n = i.getName();
                if (n.endsWith("$Action") || i.getSimpleName().equals("Action")) return i;
            }
            c = c.getSuperclass();
        }
        return null;
    }

    /** Marker so we can recognise our own injected items. */
    private interface TaggedAction { }

    /**
     * A dynamic proxy that behaves EXACTLY like the template action (same row
     * view, same keyguard/provisioning rules) except: our label, our
     * accessibility label, and onPress() reboots to {@code reason} instead.
     */
    private Object makeAction(ClassLoader cl, Class<?> actionIface, final Object template,
                              final String label, final String reason) {
        try {
            InvocationHandler h = new InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    String name = method.getName();
                    switch (name) {
                        case "onPress":
                            reboot(reason);
                            return null;
                        case "getLabelForAccessibility":
                            return label;
                        case "create": {
                            // Clone the template's native row, then retitle it.
                            Object view = invokeOn(template, "create", method.getParameterTypes(), args);
                            if (view instanceof View) retitle((View) view, label);
                            return view;
                        }
                        case "toString":
                            return "SovereignAction[" + reason + "]";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == (args != null ? args[0] : null);
                        default:
                            // Everything else (showDuringKeyguard, isEnabled,
                            // showBeforeProvisioning, onLongPress, ...) mirrors
                            // the template so we stay consistent across builds.
                            try {
                                return invokeOn(template, name, method.getParameterTypes(), args);
                            } catch (Throwable t) {
                                return defaultFor(method.getReturnType());
                            }
                    }
                }
            };
            return Proxy.newProxyInstance(cl, new Class<?>[]{actionIface, TaggedAction.class}, h);
        } catch (Throwable t) {
            XposedBridge.log(t);
            return null;
        }
    }

    private Object invokeOn(Object target, String name, Class<?>[] types, Object[] args) throws Throwable {
        Method m = findMethod(target.getClass(), name, types);
        if (m == null) throw new NoSuchMethodException(name);
        m.setAccessible(true);
        return m.invoke(target, args);
    }

    private Method findMethod(Class<?> c, String name, Class<?>[] types) {
        while (c != null) {
            try { return c.getDeclaredMethod(name, types); }
            catch (NoSuchMethodException ignore) { c = c.getSuperclass(); }
        }
        return null;
    }

    private void retitle(View row, String label) {
        TextView tv = firstTextView(row);
        if (tv != null) tv.setText(label);
    }

    private TextView firstTextView(View v) {
        if (v instanceof TextView) return (TextView) v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                TextView t = firstTextView(g.getChildAt(i));
                if (t != null) return t;
            }
        }
        return null;
    }

    private Object defaultFor(Class<?> ret) {
        if (ret == boolean.class) return false;
        if (ret == int.class) return 0;
        if (ret == long.class) return 0L;
        if (ret == void.class || ret == Void.TYPE) return null;
        return null;
    }

    // --- the actual reboot (runs with SystemUI's privileges) -----------------

    private void reboot(String reason) {
        try {
            Context ctx = sysuiContext;
            if (ctx == null) { log("no context to reboot with"); return; }
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) pm.reboot(reason);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    // --- crash guard + flag-file helpers -------------------------------------

    private void arm() { writeLong(FLAG_ARM, System.currentTimeMillis()); }

    private boolean armIsRecent() {
        long t = readLong(FLAG_ARM);
        return t > 0 && (System.currentTimeMillis() - t) < ARM_RECENT_MS;
    }

    private void scheduleDisarm() {
        Thread th = new Thread(new Runnable() {
            @Override public void run() {
                try { Thread.sleep(DISARM_DELAY_MS); } catch (InterruptedException ignore) { }
                delete(FLAG_ARM);     // survived — not a fast crash
                writeInt(FLAG_CRASHES, 0);
            }
        });
        th.setDaemon(true);
        th.start();
    }

    private boolean exists(String path) { return new File(path).exists(); }
    private void delete(String path) { try { new File(path).delete(); } catch (Throwable ignore) { } }

    private void touch(String path) {
        try {
            new File(DIR).mkdirs();
            new FileOutputStream(path).close();
        } catch (Throwable ignore) { }
    }

    private void writeLong(String path, long v) { writeString(path, Long.toString(v)); }
    private void writeInt(String path, int v) { writeString(path, Integer.toString(v)); }

    private void writeString(String path, String v) {
        try {
            new File(DIR).mkdirs();
            FileOutputStream os = new FileOutputStream(path);
            os.write(v.getBytes());
            os.close();
        } catch (Throwable ignore) { }
    }

    private long readLong(String path) {
        try { return Long.parseLong(readString(path).trim()); }
        catch (Throwable t) { return 0L; }
    }

    private int readInt(String path) {
        try { return Integer.parseInt(readString(path).trim()); }
        catch (Throwable t) { return 0; }
    }

    private String readString(String path) {
        try {
            File f = new File(path);
            byte[] buf = new byte[(int) f.length()];
            java.io.FileInputStream is = new java.io.FileInputStream(f);
            int read = is.read(buf);
            is.close();
            return read > 0 ? new String(buf, 0, read) : "";
        } catch (Throwable t) { return ""; }
    }

    private void log(String msg) { XposedBridge.log(TAG + ": " + msg); }
}
