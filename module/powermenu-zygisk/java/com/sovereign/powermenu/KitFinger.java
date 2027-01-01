package com.sovereign.powermenu;

/*
 * The ring around the fingerprint reader under the screen: waiting, touched, recognised,
 * refused. Android says when it listens for a finger and how that went
 * (AuthenticationStateListener); the touch itself comes from KitTouch.
 *
 * The reader's own circle is cut out of everything drawn here, in every state: it lights
 * the finger through that spot. After two rounds of waiting the petals go and the ring
 * stands still, so nothing keeps moving on a screen nobody touches.
 */

import android.app.Application;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.biometrics.AuthenticationStateListener;
import android.hardware.biometrics.BiometricSourceType;
import android.hardware.biometrics.events.*;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;

final class KitFinger implements KitPaint.Act {
    private enum State { WAIT, TOUCH, OK, FAIL }
    private static final long LOOP = 6000, REST = 2 * LOOP;
    private static final float[] R = KitPaint.random(7 * 4, 11);

    private final Application app;
    private Object service;
    private AuthenticationStateListener ears;
    private boolean listening, awake = true;
    private KitStage stage;

    private float x, y, r;              // the reader, px
    private State state = State.WAIT;
    private long stateAt, shownAt;
    private final Path cut = new Path(), ring = new Path();

    KitFinger(Application app) { this.app = app; }

    /** False when this phone has no reader under its screen. */
    boolean start() throws Exception {
        if (!place()) return false;
        ears = new AuthenticationStateListener.Stub() {
            @Override public void onAuthenticationAcquired(AuthenticationAcquiredInfo i) {}
            @Override public void onAuthenticationHelp(AuthenticationHelpInfo i) {}
            @Override public void onAuthenticationError(AuthenticationErrorInfo i) { if (finger(i.getBiometricSourceType())) say(() -> listen(false)); }
            @Override public void onAuthenticationStarted(AuthenticationStartedInfo i) { if (finger(i.getBiometricSourceType())) say(() -> listen(true)); }
            @Override public void onAuthenticationStopped(AuthenticationStoppedInfo i) { if (finger(i.getBiometricSourceType())) say(() -> listen(false)); }
            @Override public void onAuthenticationFailed(AuthenticationFailedInfo i) { if (finger(i.getBiometricSourceType())) say(() -> turn(State.FAIL)); }
            @Override public void onAuthenticationSucceeded(AuthenticationSucceededInfo i) { if (finger(i.getBiometricSourceType())) say(() -> turn(State.OK)); }
        };
        service = app.getSystemService("biometric");
        service.getClass().getMethod("registerAuthenticationStateListener", AuthenticationStateListener.class).invoke(service, ears);
        // Android only tells what changes from here on; on a lock screen it is listening already.
        awake = app.getSystemService(android.os.PowerManager.class).isInteractive();
        listening = app.getSystemService(android.app.KeyguardManager.class).isKeyguardLocked() && enrolled();
        sync();
        return true;
    }

    void stop() {
        if (ears != null) try {
            service.getClass().getMethod("unregisterAuthenticationStateListener", AuthenticationStateListener.class).invoke(service, ears);
        } catch (Exception e) { Log.w(Kitsune.TAG, "fingerprint listener stays", e); }
        ears = null;
        hide();
    }

    private static boolean finger(BiometricSourceType t) { return t == BiometricSourceType.FINGERPRINT; }
    private static void say(FoxIsland.Step s) { Kitsune.main.post(() -> Kitsune.guard("finger", s)); }

    private boolean enrolled() {
        try {
            Object fm = app.getSystemService("fingerprint");
            return Boolean.TRUE.equals(fm.getClass().getMethod("hasEnrolledFingerprints").invoke(fm));
        } catch (Exception e) { return false; }
    }

    private boolean place() throws Exception {
        Object fm = app.getSystemService("fingerprint");
        if (fm == null) return false;
        for (Object s : (List<?>) fm.getClass().getMethod("getSensorPropertiesInternal").invoke(fm)) {
            if (!Boolean.TRUE.equals(s.getClass().getMethod("isAnyUdfpsType").invoke(s))) continue;
            Object at = s.getClass().getMethod("getLocation").invoke(s);
            // Given for the panel's full resolution; the screen may run at a smaller one.
            android.view.Display d = app.getSystemService(android.hardware.display.DisplayManager.class).getDisplay(0);
            int full = 0;
            for (android.view.Display.Mode m : d.getSupportedModes()) full = Math.max(full, m.getPhysicalWidth());
            float k = full > 0 ? Math.min(KitStage.size(app).x, KitStage.size(app).y) / (float) full : 1;
            x = at.getClass().getField("sensorLocationX").getInt(at) * k;
            y = at.getClass().getField("sensorLocationY").getInt(at) * k;
            r = at.getClass().getField("sensorRadius").getInt(at) * k;
            return r > 0;
        }
        return false;
    }

    private void listen(boolean now) {
        if (listening == now) return;
        listening = now;
        sync();
    }

    void awake(boolean now) {
        awake = now;
        sync();
    }

    /** The lock screen is gone, however it was opened. An app that asks for a finger says so itself. */
    void unlocked() {
        if (state == State.WAIT || state == State.TOUCH) listen(false);
    }

    private void sync() {
        boolean want = listening && awake && upright();
        if (want && stage == null) show();
        else if (!want && stage != null && state != State.OK && state != State.FAIL) hide();
    }

    private boolean upright() { return KitStage.size(app).x < KitStage.size(app).y; }

    private void show() {
        state = State.WAIT;
        stateAt = shownAt = SystemClock.uptimeMillis();
        int m = Math.round(r * 3.4f);
        stage = KitStage.open(app, new Rect(Math.round(x) - m, Math.round(y) - m, Math.round(x) + m, Math.round(y) + m), () -> {
            stage = null;
            sync();
        });
        stage.play(this);
    }

    private void hide() {
        if (stage != null) stage.shut();
        stage = null;
    }

    private void turn(State s) {
        if (stage == null) {
            if (!awake || s == State.TOUCH) return;
            listening = s != State.OK;
            show();
        }
        state = s;
        stateAt = SystemClock.uptimeMillis();
        stage.invalidate();
    }

    /** A finger went down somewhere, or up again. */
    void touch(float tx, float ty, boolean down) {
        if (stage == null) return;
        boolean on = Math.hypot(tx - x, ty - y) < r * 1.35f;
        if (down && on && state == State.WAIT) turn(State.TOUCH);
        else if (!down && state == State.TOUCH) turn(State.WAIT);
    }

    /** Android has taken the finger for itself and won't say when it lifts: hold on until the answer. */
    void claimed() {
        if (state != State.TOUCH) return;
        long since = stateAt;
        Kitsune.main.postDelayed(() -> Kitsune.guard("finger", () -> { if (stage != null && state == State.TOUCH && stateAt == since) turn(State.WAIT); }), 1500);
    }

    /** How much of the lock screen's own fingerprint icon shows: the ring goes with it. */
    void veil(float a) { if (stage != null && stage.getAlpha() != a) stage.setAlpha(a); }

    /** Shows one round of all states, without a finger. */
    void rehearse() {
        if (r == 0) {
            x = KitStage.size(app).x / 2f;
            y = KitStage.size(app).y * 0.78f;
            r = 34 * app.getResources().getDisplayMetrics().density;
        }
        if (stage != null) return;
        listening = true;
        show();
        State[] s = {State.TOUCH, State.FAIL, State.TOUCH, State.OK};
        long[] at = {2600, 3400, 4700, 5500};
        for (int i = 0; i < s.length; i++) {
            State next = s[i];
            Kitsune.main.postDelayed(() -> Kitsune.guard("finger", () -> { if (stage != null) turn(next); }), at[i]);
        }
        Kitsune.main.postDelayed(() -> listen(false), 5600);
    }

    @Override public boolean draw(Canvas c, KitPaint p, long unused) {
        long now = SystemClock.uptimeMillis(), t = now - stateAt, age = now - shownAt;
        float in = KitPaint.out(KitPaint.part(age, 0, 320)), g = r * 1.34f, halo = r * 1.58f;
        cut.rewind();
        cut.addCircle(x, y, r * 1.02f, Path.Direction.CW);
        c.save();
        c.clipOutPath(cut);
        boolean alive = true;
        switch (state) {
            case WAIT: {
                float petals = 1 - KitPaint.part(age, REST - 900, 900), breath = petals > 0 ? 0.5f + 0.5f * KitPaint.wave(age / 2800f) : 0.5f;
                circle(c, p, halo + p.dp * 2 * breath, p.dp * 1.2f, KitPaint.GOLD, in * (0.14f + 0.16f * breath), p.dp * 3);
                circle(c, p, g * KitPaint.mix(0.9f, 1, in), p.dp * 3, KitPaint.GOLD, 0.6f * in, p.dp * 4);
                for (int i = 0; i < 5 && petals > 0; i++) {
                    float v = ((age / (float) LOOP) + i / 5f) % 1, e = KitPaint.inOut(v), side = i % 2 == 0 ? -1 : 1;
                    p.petal(c, x + side * (g * (0.72f + 0.5f * R[i * 4])) + p.dp * 9 * KitPaint.wave(v * 1.5f + R[i * 4 + 1]), y + r * KitPaint.mix(-2.5f, 2.5f, e),
                            r * (0.26f + 0.10f * R[i * 4 + 2]), 360 * R[i * 4 + 3] + 200 * v, 0.5f + 0.5f * KitPaint.wave(v * 2 + R[i * 4]),
                            i % 2 == 0 ? KitPaint.PINK : KitPaint.RED, 0.9f * in * petals * (float) Math.sin(Math.PI * v));
                }
                if (petals <= 0) {   // stand still: the last picture stays until something happens
                    c.restore();
                    KitStage s = stage;
                    if (s != null) s.rest();
                    return true;
                }
                break;
            }
            case TOUCH: {
                float v = KitPaint.out(KitPaint.part(t, 0, 180)), far = KitPaint.out(KitPaint.part(t, 0, 520));
                p.light(c, x, y, r * KitPaint.mix(1.3f, 2.9f, v), KitPaint.RED, 0.62f * v);
                circle(c, p, halo, p.dp * 2, KitPaint.RED, v, p.dp * 6);
                circle(c, p, g, p.dp * 4.2f, KitPaint.GOLD, KitPaint.mix(0.6f, 1, v), p.dp * 7);
                for (int i = 0; i < 7; i++) {
                    double a = Math.PI * 2 * (i + R[i * 4]) / 7;
                    float d = g * KitPaint.mix(1.05f, 1.55f + 0.45f * R[i * 4 + 1], far);
                    p.petal(c, x + (float) Math.cos(a) * d, y + (float) Math.sin(a) * d, r * (0.26f + 0.12f * R[i * 4 + 2]), (float) Math.toDegrees(a) + 160 * far,
                            0.5f + 0.5f * KitPaint.wave(far + R[i * 4 + 3]), i % 2 == 0 ? KitPaint.RED : KitPaint.PINK, 1 - 0.45f * KitPaint.part(t, 300, 400));
                }
                break;
            }
            case OK: {
                float v = KitPaint.part(t, 0, 300), swirl = KitPaint.out(KitPaint.part(t, 0, 450)), end = 1 - KitPaint.part(t, 760, 220);
                p.light(c, x, y, r * 2.8f, KitPaint.GOLD, 0.42f * v * end);
                circle(c, p, halo + r * 0.16f * swirl, p.dp * 1.6f, KitPaint.GOLD, 0.6f * v * end, p.dp * 4);
                circle(c, p, g, p.dp * 3, KitPaint.GOLD, 0.5f * end, p.dp * 4);
                ring.rewind();
                ring.addArc(x - g, y - g, x + g, y + g, -90, 359.9f * KitPaint.inOut(v));
                p.glowing(c, ring, p.dp * 5, KitPaint.GOLD, end, p.dp * 9);
                for (int i = 0; i < 7; i++) {
                    double a = Math.PI * 2 * (i / 7f + swirl * 0.9f);
                    float d = g * (1.35f + 0.28f * R[i * 4 + 1]);
                    p.petal(c, x + (float) Math.cos(a) * d, y + (float) Math.sin(a) * d, r * (0.24f + 0.12f * R[i * 4 + 2]), (float) Math.toDegrees(a) + 90,
                            0.3f + 0.3f * KitPaint.wave(swirl + R[i * 4]), i % 2 == 0 ? KitPaint.PINK : KitPaint.RED, end);
                }
                float badge = KitPaint.part(t, 180, 120) * end;   // the tick, at 4 o'clock on the ring
                if (badge > 0) {
                    float bx = x + g * 0.866f, by = y + g * 0.5f, b = Math.max(p.dp * 9, r * 0.27f);
                    p.fill.setShader(null);
                    p.fill.setColor(KitPaint.GOLD);
                    p.fill.setAlpha(Math.round(255 * badge));
                    c.drawCircle(bx, by, b, p.fill);
                    ring.rewind();
                    ring.moveTo(bx - b * 0.42f, by + b * 0.02f);
                    ring.lineTo(bx - b * 0.10f, by + b * 0.34f);
                    ring.lineTo(bx + b * 0.44f, by - b * 0.30f);
                    p.line.setMaskFilter(null);
                    p.line.setColor(KitPaint.INK);
                    p.line.setAlpha(Math.round(255 * badge));
                    p.line.setStrokeWidth(b * 0.24f);
                    c.drawPath(ring, p.line);
                }
                alive = end > 0;
                break;
            }
            case FAIL: {
                float grey = KitPaint.part(t, 0, 120), end = listening && awake ? 1 : 1 - KitPaint.part(t, 420, 200);
                float shake = t < 180 ? p.dp * 6 * KitPaint.wave(t / 60f) * (1 - t / 240f) : 0;
                int color = KitPaint.mixColor(KitPaint.GOLD, 0xFF9A4A54, grey);
                circle(c, p, halo + shake * 0.4f, p.dp * 1.4f, color, 0.35f * end, p.dp * 3, shake * 1.5f);
                circle(c, p, g, p.dp * 3.4f, color, 0.9f * end, p.dp * 4, shake);
                float v = KitPaint.part(t, 0, 250);
                for (int i = 0; i < 6; i++)
                    p.petal(c, x + g * (i % 2 == 0 ? -1 : 1) * (0.8f + 0.5f * R[i * 4]), y + r * (-0.6f + 0.9f * R[i * 4 + 1]) + r * 1.7f * v * v, r * (0.24f + 0.10f * R[i * 4 + 2]),
                            360 * R[i * 4 + 3], 0.4f, i % 2 == 0 ? KitPaint.RED : 0xFFB98A99, 1 - v);
                if (t > 700) {
                    if (!listening || !awake) alive = false;
                    else {
                        state = State.WAIT;
                        stateAt = shownAt = now;
                    }
                }
                break;
            }
        }
        c.restore();
        return alive;
    }

    private void circle(Canvas c, KitPaint p, float radius, float width, int color, float alpha, float spread) { circle(c, p, radius, width, color, alpha, spread, 0); }

    private void circle(Canvas c, KitPaint p, float radius, float width, int color, float alpha, float spread, float aside) {
        ring.rewind();
        ring.addCircle(x + aside, y, radius, Path.Direction.CW);
        p.glowing(c, ring, width, color, alpha, spread);
    }
}
