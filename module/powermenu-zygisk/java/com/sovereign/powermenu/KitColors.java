package com.sovereign.powermenu;

/*
 * The colours of the Kitsune set, for the whole phone: Android's own theme gets the torii
 * red as its seed, and the colours the design names exactly (main, second, background,
 * quick settings tiles, lock screen clock, swipe pill) are laid over it.
 *
 * System UI owns these layers (it makes Android's theme layers too). Android keeps them over
 * a restart but puts every new theme on top of them, so check() looks after every change
 * whether they still show and lays them again if not. restore.sh takes them off when this
 * class isn't there to do it.
 *
 * The theme the user had is kept in BEFORE and comes back when the colours go off, unless
 * they picked another one meanwhile. All on the worker thread.
 */

import android.app.Application;
import android.content.ContentResolver;
import android.content.res.Resources;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

final class KitColors {
    static final String THEME = "theme_customization_overlay_packages", BEFORE = "sovereign_look_before";
    private static final String SEED = "D92338", P = "android.theme.customization.", OWNER = "com.android.systemui";
    private static final String[] LAUNCHERS = {"com.android.launcher3", "com.google.android.apps.nexuslauncher"};

    // name, dark, light: android:color/system_<name>_dark and _light; "" leaves Android's own.
    private static final String[] TABLE = {
        "primary", "FFD92338", "FFB91C2E", "on_primary", "FFFFFFFF", "FFFFFFFF",
        "primary_dim", "FFB91C2E", "FF9C1525", "primary_container", "FF5C101C", "FFFFDADC", "on_primary_container", "FFFFDADC", "FF5C101C",
        "secondary", "FFF2A7C3", "FFA8436A", "on_secondary", "FF3E1526", "FFFFFFFF",
        "secondary_container", "FF4B2735", "FFFFD9E4", "on_secondary_container", "FFFFD9E4", "FF4B2735",
        "tertiary", "FFE8B34B", "FF8A5F0A", "on_tertiary", "FF2B1D00", "FFFFFFFF",
        "tertiary_container", "FF4A3610", "FFFFE3AE", "on_tertiary_container", "FFFFE3AE", "FF4A3610",
        "background", "FF0B0B10", "FFFBF3EF", "on_background", "FFF5F3F4", "FF1D1517",
        "surface", "FF0B0B10", "FFFBF3EF", "on_surface", "FFF5F3F4", "FF1D1517",
        "surface_dim", "FF0B0B10", "FFEADFDB", "surface_bright", "FF33323B", "FFFBF3EF",
        "surface_container_lowest", "FF07070B", "FFFFFFFF", "surface_container_low", "FF121218", "FFF8EEEA",
        "surface_container", "FF17171D", "FFF4E8E4", "surface_container_high", "FF212128", "FFEFE2DE", "surface_container_highest", "FF2B2B33", "FFEADCD8",
        "surface_variant", "FF3A3842", "FFEADCD8", "on_surface_variant", "FFC9C5CE", "FF574649",
        "outline", "FF8E8A96", "FF8A7578", "outline_variant", "FF44414C", "FFDCC9C7",
        "shade_active", "FFD92338", "FFB91C2E", "on_shade_active", "FFFFFFFF", "FFFFFFFF", "on_shade_active_variant", "FFFFE1E4", "FFFFE1E4",
        "shade_inactive", "FF3A3842", "", "on_shade_inactive", "FFD6D4DD", "", "on_shade_inactive_variant", "FFB9B7C2", "", "shade_disabled", "FF232229", "",
        "surface_effect_0", "CC121217", "", "surface_effect_1", "D93A3842", "", "surface_effect_2", "33FFFFFF", "", "surface_effect_3", "1AFFFFFF", "",
        "surface_effect_0_fallback", "FF17171D", "",
        "clock_hour", "FFFFFFFF", "", "clock_minute", "FFFFFFFF", "", "clock_second", "FFE8B34B", ""
    };

    private static boolean on, pill, compared;
    private static long window;
    private static int tries;

    private KitColors() {}

    /** Brings the phone's colours to what is wanted: [colors] for everything, [gold] for the swipe pill. */
    static void set(Application app, boolean colors, boolean gold) throws Exception {
        boolean was = on;
        on = colors;
        pill = gold;
        tries = 0;
        if (colors) {
            if (seed(app)) SystemClock.sleep(1500);   // Android lays its new theme first
        } else {
            unseed(app);
            if (was || lies(app, "SovereignKit")) lay(app, "SovereignKit", "android", null);
        }
        check(app);
    }

    /** Lays what is missing or covered. True when it had to. */
    static boolean check(Application app) throws Exception {
        long now = SystemClock.elapsedRealtime();
        if (now - window > 60_000) {
            window = now;
            tries = 0;
        }
        boolean did = false;
        if (on) {
            Map<String, Integer> want = new LinkedHashMap<>();
            Resources r = app.getResources();
            for (int i = 0; i < TABLE.length; i += 3)
                for (int day = 0; day < 2; day++) {
                    String name = "system_" + TABLE[i] + (day == 0 ? "_dark" : "_light"), v = TABLE[i + 1 + day];
                    if (!v.isEmpty() && r.getIdentifier(name, "color", "android") != 0) want.put("android:color/" + name, (int) Long.parseLong(v, 16));
                }
            want.put("android:color/system_accent1_800", 0xFF33323D);   // the tint behind the blurred shade, and dark text on light red
            want.put("android:color/system_accent1_100", 0xFFFFFDFB);   // the lock screen clock
            // The first look since System UI started compares everything (an update may have brought other
            // values); later ones only the main colour, so a ROM that keeps one of its own isn't fought over.
            boolean right = shows(app, "android", "system_primary_dark", 0xFFD92338);
            if (right && !compared) for (Map.Entry<String, Integer> e : want.entrySet())
                right &= shows(app, "android", e.getKey().substring(e.getKey().indexOf('/') + 1), e.getValue());
            compared = true;
            if (!right) {
                if (++tries > 4) {   // something else insists on its colours; let it
                    Log.i(Kitsune.TAG, "colours covered again; leaving them for now");
                    return false;
                }
                lay(app, "SovereignKit", "android", want);
                Log.i(Kitsune.TAG, "colours laid: " + want.size());
                did = true;
            }
        }
        for (String l : LAUNCHERS) {
            String light = "taskbar_stashed_handle_light_color", name = "SovereignPill_" + l.substring(l.lastIndexOf('.') + 1);
            Map<String, Integer> want = new LinkedHashMap<>();
            try {
                Resources r = app.getPackageManager().getResourcesForApplication(l);
                if (r.getIdentifier(light, "color", l) == 0) continue;
                want.put(l + ":color/" + light, KitPaint.GOLD);
                want.put(l + ":color/taskbar_stashed_handle_dark_color", KitPaint.GOLD_DEEP);
            } catch (android.content.pm.PackageManager.NameNotFoundException none) { continue; }
            if (pill != lies(app, name)) {
                lay(app, name, l, pill ? want : null);
                did = true;
            }
        }
        return did;
    }

    private static boolean shows(Application app, String pkg, String name, int color) {
        int id = app.getResources().getIdentifier(name, "color", pkg);
        return id == 0 || app.getResources().getColor(id, null) == color;
    }

    // ---- Android's theme setting

    private static boolean seed(Application app) throws Exception {
        ContentResolver cr = app.getContentResolver();
        String now = Settings.Secure.getString(cr, THEME);
        JSONObject j = json(now);
        if (SEED.equalsIgnoreCase(j.optString(P + "system_palette"))) return false;
        if (Settings.Global.getString(cr, BEFORE) == null) Settings.Global.putString(cr, BEFORE, "=" + (now == null ? "" : now));
        j.put(P + "system_palette", SEED).put(P + "accent_color", SEED).put(P + "color_source", "preset").put(P + "theme_style", "TONAL_SPOT")
                .put("_applied_timestamp", System.currentTimeMillis());
        Settings.Secure.putString(cr, THEME, j.toString());
        return true;
    }

    private static void unseed(Application app) {
        ContentResolver cr = app.getContentResolver();
        String before = Settings.Global.getString(cr, BEFORE);
        if (before == null) return;
        if (SEED.equalsIgnoreCase(json(Settings.Secure.getString(cr, THEME)).optString(P + "system_palette"))) {
            String old = before.startsWith("=") ? before.substring(1) : before;
            JSONObject j = json(old);
            try { if (j.length() > 0) old = j.put("_applied_timestamp", System.currentTimeMillis()).toString(); } catch (org.json.JSONException ignored) {}
            // An empty value is how Android's own picker says "no choice".
            Settings.Secure.putString(cr, THEME, old.isEmpty() ? "{}" : old);
        }
        Settings.Global.putString(cr, BEFORE, null);
    }

    private static JSONObject json(String s) {
        try { return s == null || s.isEmpty() ? new JSONObject() : new JSONObject(s); } catch (org.json.JSONException e) { return new JSONObject(); }
    }

    // ---- The layers (android.content.om, by reflection: part of it is hidden)

    private static Object service(Application app) { return app.getSystemService("overlay"); }

    private static Object fabricated(String name, String target) throws Exception {
        Class<?> b = Class.forName("android.content.om.FabricatedOverlay$Builder");
        return b.getConstructor(String.class, String.class, String.class).newInstance(OWNER, name, target);
    }

    private static Object identifier(String name) throws Exception {
        Object b = fabricated(name, "android"), o = b.getClass().getMethod("build").invoke(b);
        return o.getClass().getMethod("getIdentifier").invoke(o);
    }

    private static boolean lies(Application app, String name) throws Exception {
        Object id = identifier(name), info = service(app).getClass().getMethod("getOverlayInfo", id.getClass(), UserHandle.class)
                .invoke(service(app), id, android.os.Process.myUserHandle());
        return info != null && Boolean.TRUE.equals(info.getClass().getMethod("isEnabled").invoke(info));
    }

    /** Takes the layer [name] away and, with [values], lays it anew on top of all others. */
    private static void lay(Application app, String name, String target, Map<String, Integer> values) throws Exception {
        Class<?> tb = Class.forName("android.content.om.OverlayManagerTransaction$Builder");
        Object id = identifier(name), sys = service(app);
        Method commit = sys.getClass().getMethod("commit", Class.forName("android.content.om.OverlayManagerTransaction"));
        Object old = sys.getClass().getMethod("getOverlayInfo", id.getClass(), UserHandle.class).invoke(sys, id, android.os.Process.myUserHandle());
        Object t = tb.getConstructor().newInstance();
        if (old != null) tb.getMethod("unregisterFabricatedOverlay", id.getClass()).invoke(t, id);
        if (values != null) {
            Object b = fabricated(name, target);
            Method put = b.getClass().getMethod("setResourceValue", String.class, int.class, int.class);
            for (Map.Entry<String, Integer> e : values.entrySet()) put.invoke(b, e.getKey(), 0x1c /* TYPE_INT_COLOR_ARGB8 */, e.getValue());
            Object o = b.getClass().getMethod("build").invoke(b);
            tb.getMethod("registerFabricatedOverlay", o.getClass()).invoke(t, o);
            tb.getMethod("setEnabled", id.getClass(), boolean.class).invoke(t, id, true);
        } else if (old == null) return;
        commit.invoke(sys, tb.getMethod("build").invoke(t));
    }
}
