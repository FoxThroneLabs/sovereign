package com.sovereign.powermenu;

/*
 * PowerMenuInjector — framework-agnostic injection logic for the power-menu
 * items, compiled into a small helper dex that the Zygisk module loads into the
 * SystemUI process.
 *
 * This is the SAME reflection/clone approach as the earlier Xposed module, with
 * all Xposed imports removed: nothing here depends on LSPosed/Xposed. The native
 * Zygisk side (zygisk_module.cpp) is what gets this running — it LSPlant-hooks
 * GlobalActionsDialogLite.createActionItems() and, after it runs, calls
 * install(dialog) here to append our two actions to the live mItems list.
 *
 * Why native→Java like this: adding a power-menu row means handing SystemUI a
 * real Action object whose create() returns a native-looking row. That's Java
 * work, so the native hook just forwards to this class. The reboot runs through
 * SystemUI's own PowerManager — it already holds REBOOT.
 *
 * Everything is wrapped so a per-ROM mismatch degrades to "no extra items",
 * never a SystemUI crash. Enable/disable + crash-guard live on the native side.
 */

import android.content.Context;
import android.os.PowerManager;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

public final class PowerMenuInjector {

    private PowerMenuInjector() {}

    /**
     * LSPlant hook target. The native side calls lsplant::Hook(createActionItems,
     * hooker, callback); LSPlant invokes callback(Object[] args) with args[0] =
     * the dialog instance. We run the original via the stored backup (so the
     * stock items populate), then append ours.
     *
     * The callback signature MUST be `Object callback(Object[])` — LSPlant's
     * contract. backup is set by the native side after Hook returns.
     */
    public static final class Hooker {
        public java.lang.reflect.Method backup;

        public Object callback(Object[] args) {
            Object thiz = (args != null && args.length > 0) ? args[0] : null;
            Object result = null;
            try {
                if (backup != null) result = backup.invoke(thiz);   // original createActionItems()
            } catch (Throwable ignore) {}
            try {
                install(thiz);                                       // our rows
            } catch (Throwable ignore) {}
            return result;
        }
    }

    /** Entry point the native hook calls, with the GlobalActionsDialog(Lite) instance. */
    @SuppressWarnings("unchecked")
    public static void install(Object dialog) {
        try {
            if (dialog == null) return;

            Context ctx = (Context) getField(dialog, "mContext");
            List<Object> items = (List<Object>) getField(dialog, "mItems");
            if (items == null || items.isEmpty()) return;

            // Don't double-add if createActionItems runs again.
            for (Object it : items) {
                if (it instanceof Tagged) return;
            }

            Object template = pickTemplate(items);
            Class<?> actionIface = findActionInterface(template);
            if (actionIface == null) return;
            ClassLoader cl = dialog.getClass().getClassLoader();

            Object recovery = make(cl, actionIface, template, ctx, "Reboot to recovery", "recovery");
            Object bootloader = make(cl, actionIface, template, ctx, "Reboot to bootloader", "bootloader");
            if (recovery != null) items.add(recovery);
            if (bootloader != null) items.add(bootloader);
        } catch (Throwable t) {
            // Swallow: never take SystemUI down.
        }
    }

    /** Marker so we recognise our own injected items. */
    private interface Tagged {}

    private static Object pickTemplate(List<Object> items) {
        for (Object it : items) {
            String n = it.getClass().getName().toLowerCase();
            if (n.contains("restart") || n.contains("reboot") || n.contains("power")) return it;
        }
        return items.get(0);
    }

    private static Class<?> findActionInterface(Object template) {
        if (template == null) return null;
        Class<?> c = template.getClass();
        while (c != null) {
            for (Class<?> i : c.getInterfaces()) {
                if (i.getName().endsWith("$Action") || i.getSimpleName().equals("Action")) return i;
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Object make(ClassLoader cl, Class<?> actionIface, final Object template,
                               final Context ctx, final String label, final String reason) {
        try {
            InvocationHandler h = new InvocationHandler() {
                @Override public Object invoke(Object proxy, Method method, Object[] args) throws Throwable {
                    switch (method.getName()) {
                        case "onPress":
                            reboot(ctx, reason);
                            return null;
                        case "getLabelForAccessibility":
                            return label;
                        case "create": {
                            Object v = invokeOn(template, "create", method.getParameterTypes(), args);
                            if (v instanceof View) retitle((View) v, label);
                            return v;
                        }
                        case "toString": return "SovereignAction[" + reason + "]";
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals":   return proxy == (args != null ? args[0] : null);
                        default:
                            try { return invokeOn(template, method.getName(), method.getParameterTypes(), args); }
                            catch (Throwable t) { return defaultFor(method.getReturnType()); }
                    }
                }
            };
            return Proxy.newProxyInstance(cl, new Class<?>[]{actionIface, Tagged.class}, h);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void reboot(Context ctx, String reason) {
        try {
            if (ctx == null) return;
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) pm.reboot(reason);
        } catch (Throwable ignore) {}
    }

    // --- small reflection helpers ---

    private static Object getField(Object target, String name) {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(target);
            } catch (NoSuchFieldException e) { c = c.getSuperclass(); }
            catch (Throwable t) { return null; }
        }
        return null;
    }

    private static Object invokeOn(Object target, String name, Class<?>[] types, Object[] args) throws Throwable {
        Class<?> c = target.getClass();
        while (c != null) {
            try {
                Method m = c.getDeclaredMethod(name, types);
                m.setAccessible(true);
                return m.invoke(target, args);
            } catch (NoSuchMethodException e) { c = c.getSuperclass(); }
        }
        throw new NoSuchMethodException(name);
    }

    private static void retitle(View row, String label) {
        TextView tv = firstTextView(row);
        if (tv != null) tv.setText(label);
    }

    private static TextView firstTextView(View v) {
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

    private static Object defaultFor(Class<?> ret) {
        if (ret == boolean.class) return false;
        if (ret == int.class) return 0;
        if (ret == long.class) return 0L;
        return null;
    }
}
