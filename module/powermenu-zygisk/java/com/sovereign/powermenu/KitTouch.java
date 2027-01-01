package com.sovereign.powermenu;

/*
 * Follows the finger for the parts that answer it: a petal behind the back swipe, one from
 * the swipe pill, and the touch on the fingerprint reader. Android hands System UI a copy
 * of every touch for its own gestures (an input monitor); this listens to the same copy,
 * keeps nothing and takes nothing away from the app underneath.
 *
 * Once Android claims a finger (a back swipe, a fingerprint) the copy ends with a cancel.
 * The back petal then follows Android's own back arrow, which knows how far the finger is.
 */

import android.app.Application;
import android.graphics.Canvas;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.InputChannel;
import android.view.InputEvent;
import android.view.InputEventReceiver;
import android.view.MotionEvent;

final class KitTouch {
    private final Application app;
    private final float dp;
    private final Object monitor;
    private final InputEventReceiver ears;
    boolean back, pill;
    KitFinger finger;

    private float downX, downY;
    private Point screen = new Point();
    private boolean fromEdge, fromPill;
    private Trail trail;
    private Object gestures;            // System UI's EdgeBackGestureHandler

    KitTouch(Application app) throws Exception {
        this.app = app;
        dp = app.getResources().getDisplayMetrics().density;
        monitor = InputManager.class.getMethod("monitorGestureInput", String.class, int.class).invoke(app.getSystemService(InputManager.class), "sovereign-kitsune", 0);
        ears = new InputEventReceiver((InputChannel) monitor.getClass().getMethod("getInputChannel").invoke(monitor), Looper.getMainLooper()) {
            @Override public void onInputEvent(InputEvent e) {
                try {
                    if (e instanceof MotionEvent) Kitsune.guard("touch", () -> hear((MotionEvent) e));
                } finally {
                    finishInputEvent(e, true);
                }
            }
        };
    }

    void stop() {
        ears.dispose();
        try { monitor.getClass().getMethod("dispose").invoke(monitor); } catch (ReflectiveOperationException ignored) {}
    }

    private void hear(MotionEvent e) throws IllegalAccessException {
        float x = e.getRawX(), y = e.getRawY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                downX = x;
                downY = y;
                screen = KitStage.size(app);
                boolean swipes = Settings.Secure.getInt(app.getContentResolver(), "navigation_mode", 0) == 2;
                fromPill = pill && swipes && y > screen.y - dp * 30 && Math.abs(x - screen.x / 2f) < screen.x * 0.3f;
                fromEdge = back && swipes && !app.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked() && !fromPill && y < screen.y - dp * 40 && (x < dp * 28 || x > screen.x - dp * 28);
                if (finger != null) finger.touch(x, y, true);
                break;
            }
            case MotionEvent.ACTION_MOVE:
                if (fromPill && downY - y > dp * 26) {
                    fromPill = false;
                    lift();
                }
                if (fromEdge) {
                    float in = downX < screen.x / 2f ? x - downX : downX - x;
                    if (trail == null && Math.abs(y - downY) > Math.max(dp * 20, in)) fromEdge = false;
                    else if (trail == null && in > dp * 10) {
                        trail = new Trail(downX < screen.x / 2f ? 0 : screen.x, downY);
                        KitStage.open(app, null, null).play(trail);
                    }
                    if (trail != null) trail.to(x, y);
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                if (finger != null) finger.claimed();
                Object arrow = fromEdge ? arrow() : null;
                if (arrow != null && pulling(arrow)) {
                    if (trail == null) KitStage.open(app, null, null).play(trail = new Trail(downX < screen.x / 2f ? 0 : screen.x, downY));
                    trail.arrow = arrow;
                } else if (trail != null) trail.let();
                trail = null;
                fromEdge = fromPill = false;
                break;
            case MotionEvent.ACTION_UP:
                if (trail != null) trail.let();
                trail = null;
                fromEdge = fromPill = false;
                if (finger != null) finger.touch(x, y, false);
                break;
            default:
        }
    }

    void gestures(Object handler) { gestures = handler; }

    /** The back arrow's controller; System UI makes a new one now and then, so it is asked for each time. */
    private Object arrow() throws IllegalAccessException {
        if (gestures == null) return null;
        java.lang.reflect.Field one = FoxgateHook.findField(gestures.getClass(), "mEdgeBackPlugin"), all = FoxgateHook.findField(gestures.getClass(), "mDisplayBackGestureHandlers");
        Object a = one == null ? null : one.get(gestures);
        if (a == null && all != null) for (Object h : ((java.util.Map<?, ?>) all.get(gestures)).values()) {
            java.lang.reflect.Field f = FoxgateHook.findField(h.getClass(), "edgeBackPlugin");
            if (f != null && a == null) a = f.get(h);
        }
        return a;
    }

    /** True while a finger pulls the arrow. */
    private static boolean pulling(Object arrow) throws IllegalAccessException {
        java.lang.reflect.Field f = FoxgateHook.findField(arrow.getClass(), "currentState");
        String s = f == null ? "" : String.valueOf(f.get(arrow));
        return s.equals("ENTRY") || s.equals("ACTIVE") || s.equals("INACTIVE");
    }

    private void lift() {
        int h = Math.round(dp * 150);
        KitStage.open(app, new Rect(0, screen.y - h, screen.x, screen.y), null).play(KitPaint.lift(screen.x / 2f, screen.y - dp * 12));
    }

    /** Plays both without a finger. */
    void rehearse(boolean edge) {
        screen = KitStage.size(app);
        if (!edge) {
            lift();
            return;
        }
        Trail t = new Trail(0, screen.y * 0.45f);
        KitStage.open(app, null, null).play(t);
        for (int i = 1; i <= 24; i++) {
            float v = i / 24f;
            Kitsune.main.postDelayed(() -> { if (v < 1) t.to(dp * 120 * KitPaint.out(v), screen.y * (0.45f - 0.02f * v)); else t.let(); }, i * 22L);
        }
    }

    /** One petal that hangs 200 ms behind the finger, and a faint line of light to it. */
    private final class Trail implements KitPaint.Act {
        private final float edge, y0;
        private float tx, ty, x, y, turn;
        private long last, gone;
        private Object arrow;           // set: follow this, the finger isn't told any more

        Trail(float edge, float y) {
            this.edge = tx = x = edge;
            ty = this.y = y0 = y;
        }

        void to(float nx, float ny) {
            tx = nx;
            ty = ny;
        }

        void let() { gone = SystemClock.uptimeMillis(); }

        @Override public boolean draw(Canvas c, KitPaint p, long t) {
            long now = SystemClock.uptimeMillis();
            float dt = last == 0 ? 16 : Math.min(50, now - last), k = 1 - (float) Math.exp(-dt / 70f), fade = gone == 0 ? 1 : 1 - KitPaint.part(now - gone, 0, 260);
            last = now;
            if (arrow != null && gone == 0) try {
                java.lang.reflect.Field far = FoxgateHook.findField(arrow.getClass(), "previousXTranslation");
                if (far != null && pulling(arrow)) tx = edge + (edge == 0 ? 1 : -1) * Math.abs(far.getFloat(arrow));
                else let();
            } catch (IllegalAccessException e) { let(); }
            x += (tx - x) * k;
            y += (ty - y) * k;
            if (gone != 0) y += dt * 0.05f * p.dp;
            turn += dt * 0.22f;
            float far = KitPaint.part(Math.round(Math.abs(x - edge)), 0, Math.round(p.dp * 60));
            p.path.rewind();
            p.path.moveTo(edge, y0);
            p.path.quadTo((edge + x) / 2, y0, x, y);
            p.glowing(c, p.path, p.dp * 1.2f, KitPaint.RED, 0.45f * fade * far, p.dp * 6);
            p.light(c, x, y, p.dp * 34, KitPaint.PINK, 0.35f * fade * far);
            p.petal(c, x, y, p.dp * 24, turn, 0.4f + 0.4f * KitPaint.wave(t / 900f), KitPaint.PINK, fade * Math.max(0.4f, far));
            return fade > 0 && t < 20_000;
        }
    }
}
