package com.sovereign.powermenu;

/*
 * A see-through window above everything that takes no touches. It exists only while an act
 * (KitPaint.Act) plays on it, and goes away by itself with the last one.
 */

import android.app.Application;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;

import java.util.ArrayList;
import java.util.List;

final class KitStage extends View {
    private static final int WINDOW_TYPE = 2024;   // TYPE_NAVIGATION_BAR_PANEL: over the lock screen and the shade too

    private final WindowManager wm;
    private final KitPaint paint;
    private final List<KitPaint.Act> acts = new ArrayList<>();
    private final List<Long> since = new ArrayList<>();
    private final Rect at;
    private final Runnable over;
    private boolean up, resting;

    private KitStage(Context c, Rect at, Runnable over) {
        super(c);
        wm = c.getSystemService(WindowManager.class);
        paint = new KitPaint(getResources().getDisplayMetrics().density);
        this.at = at;
        this.over = over;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    /** Opens a stage over [at] (screen px; null: the whole screen). [over] runs when it has closed by itself. */
    static KitStage open(Application app, Rect at, Runnable over) {
        Context c = app;
        try {
            c = app.createWindowContext(app.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY), WINDOW_TYPE, null);
        } catch (Throwable before11) { /* the app's own context will do */ }
        KitStage s = new KitStage(c, at == null ? new Rect(0, 0, size(app).x, size(app).y) : at, over);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(s.at.width(), s.at.height(), WINDOW_TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.x = s.at.left;
        p.y = s.at.top;
        p.setTitle("SovereignKitsune");
        p.layoutInDisplayCutoutMode = android.os.Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (android.os.Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0);
        // Touches that pass through here must not count as covered for the app underneath.
        try { WindowManager.LayoutParams.class.getMethod("setTrustedOverlay").invoke(p); } catch (ReflectiveOperationException ignored) {}
        s.wm.addView(s, p);
        s.up = true;
        return s;
    }

    @SuppressWarnings("deprecation")
    static Point size(Application app) {
        Point p = new Point();
        app.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(p);
        return p;
    }

    KitStage play(KitPaint.Act act) {
        acts.add(act);
        since.add(SystemClock.uptimeMillis());
        invalidate();
        return this;
    }

    /** Called while drawing: keep this picture, and draw again only when asked to (invalidate). */
    void rest() { resting = true; }

    void shut() {
        if (!up) return;
        up = false;
        acts.clear();
        since.clear();
        wm.removeViewImmediate(this);
    }

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        resting = false;
        try {
            c.translate(-at.left, -at.top);
            for (int i = acts.size() - 1; i >= 0; i--)
                if (!acts.get(i).draw(c, paint, now - since.get(i))) {
                    acts.remove(i);
                    since.remove(i);
                }
        } catch (Throwable t) {
            android.util.Log.w(Kitsune.TAG, "an effect failed", t);
            acts.clear();
            since.clear();
        }
        if (!acts.isEmpty()) {
            if (!resting) postInvalidateOnAnimation();
        } else post(() -> {   // never take a window away while it is being drawn
            if (!up || !acts.isEmpty()) return;
            shut();
            if (over != null) over.run();
        });
    }
}
