package com.sovereign.powermenu;

/*
 * The fox volume panel: draws and handles one volume bar at the edge of the screen,
 * in the look of the Foxgate design picked in Sovereign. The handle is the fox in the
 * burning portal ring; it turns to stone when muted. The three dots open the full
 * panel: the ring / vibrate / silent buttons and a bar with its own fox per volume.
 *
 * Two windows, so the effects never block the app underneath: a wide one that only
 * draws, and a narrow one over the bar that takes the touches.
 * Sizes are in dp, on a W x H board that is scaled down on short screens; the drawing
 * window is PAD taller at both ends, so no glow is cut off in a straight line.
 */

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.media.AudioManager;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

final class FoxVolumePanel {
    private static final float W = 300, H = 462, PAD = 95, EDGE = 62, TOP = 78, BOT = 318, HW = 21, MR = 39;
    private static final float MUTE_Y = BOT + 70, MORE_Y = BOT + 116, BUTTON_R = 19, TOUCH_W = 104, CARD = 52;
    private static final float TAU = (float) (Math.PI * 2);
    private static final int WINDOW_TYPE = 2020;   // TYPE_VOLUME_OVERLAY
    private static final int SHOW_MS = 3000, SHOW_FULL_MS = 5000;
    // The full panel, on the same heights as the single bar (it starts FULL_UP above it).
    private static final float FULL_UP = 66, FULL_H = 524, STEP = 62, FULL_HW = 15, FULL_MR = 25, MARGIN = 10;
    private static final float RINGER_Y = -26, PERCENT_Y = 30, ICON_Y = BOT + 48, FOOT_Y = BOT + 96;

    /** One design: its effect, colours and ready-made pictures. */
    static final class Look {
        String effect;
        int bg, accent, soft, ring, icon;
        boolean light;
        Bitmap ringLive, ringStone, foxLive, foxStone;
        private final Map<Integer, Bitmap> glows = new HashMap<>();

        static Look parse(String value, Bitmap ring, Bitmap fox) {
            String[] p = value.split(";");
            if (p.length != 5) throw new IllegalArgumentException("design: " + value);
            Look l = new Look();
            l.effect = p[0];
            l.bg = Color.parseColor("#" + p[1]);
            l.accent = Color.parseColor("#" + p[2]);
            l.soft = Color.parseColor("#" + p[3]);
            l.ring = Color.parseColor("#" + p[4]);
            l.light = Color.luminance(l.bg) > 0.5f;
            l.icon = l.light ? 0x7A4304 : Color.luminance(l.soft) > 0.15f ? l.soft : l.accent;
            boolean dim = l.effect.equals("smoke");
            float[] hsv = new float[3];
            Color.colorToHSV(l.accent, hsv);
            // The ring picture is orange (hue 24): turn it to the design's colour.
            ColorMatrix live = hue(hsv[0] - 24);
            live.postConcat(gray(Math.min(1.2f, hsv[1] * 1.4f) * (dim ? 0.7f : 1f), dim ? 0.75f : 1.12f));
            l.ringLive = filtered(ring, live);
            l.ringStone = filtered(ring, gray(0, 0.45f));
            l.foxLive = round(fox, gray(1, dim ? 0.85f : 1.12f));
            l.foxStone = round(fox, gray(0, 0.4f));
            return l;
        }

        /** A soft round light of one colour, drawn at any size. */
        Bitmap glow(int color) {
            Bitmap b = glows.get(color);
            if (b == null) {
                b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
                Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                p.setDither(true);
                p.setShader(new RadialGradient(64, 64, 64, alpha(color, 1), alpha(color, 0), Shader.TileMode.CLAMP));
                new Canvas(b).drawCircle(64, 64, 64, p);
                glows.put(color, b);
            }
            return b;
        }

        private static Bitmap filtered(Bitmap src, ColorMatrix m) {
            Bitmap b = Bitmap.createBitmap(src.getWidth(), src.getHeight(), Bitmap.Config.ARGB_8888);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setColorFilter(new ColorMatrixColorFilter(m));
            new Canvas(b).drawBitmap(src, 0, 0, p);
            return b;
        }

        private static Bitmap round(Bitmap src, ColorMatrix m) {
            float s = src.getWidth(), r = s / 2 * 0.92f;
            Bitmap b = Bitmap.createBitmap((int) (r * 2), (int) (r * 2), Bitmap.Config.ARGB_8888);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            BitmapShader shader = new BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix move = new Matrix();
            move.setTranslate(r - s / 2, r - s / 2);
            shader.setLocalMatrix(move);
            p.setShader(shader);
            p.setColorFilter(new ColorMatrixColorFilter(m));
            new Canvas(b).drawCircle(r, r, r, p);
            return b;
        }

        private static ColorMatrix gray(float saturation, float light) {
            ColorMatrix m = new ColorMatrix();
            m.setSaturation(saturation);
            ColorMatrix s = new ColorMatrix();
            s.setScale(light, light, light, 1);
            m.postConcat(s);
            return m;
        }

        private static ColorMatrix hue(float degrees) {
            double a = Math.toRadians(degrees);
            float c = (float) Math.cos(a), s = (float) Math.sin(a), r = 0.213f, g = 0.715f, b = 0.072f;
            return new ColorMatrix(new float[]{
                    r + c * (1 - r) - s * r, g - c * g - s * g, b - c * b + s * (1 - b), 0, 0,
                    r - c * r + s * 0.143f, g + c * (1 - g) + s * 0.140f, b - c * b - s * 0.283f, 0, 0,
                    r - c * r - s * (1 - r), g - c * g + s * g, b + c * (1 - b) + s * b, 0, 0,
                    0, 0, 0, 1, 0});
        }
    }

    /** Google's Material icons (Apache License 2.0), on a 24 x 24 board. */
    private enum Icon {
        BELL("M12,22c1.1,0 2,-0.9 2,-2h-4c0,1.1 0.9,2 2,2zM18,16v-5c0,-3.07 -1.63,-5.64 -4.5,-6.32V4c0,-0.83 "
            + "-0.67,-1.5 -1.5,-1.5s-1.5,0.67 -1.5,1.5v0.68C7.64,5.36 6,7.92 6,11v5l-2,2v1h16v-1l-2,-2z"),
        BELL_OFF("M20,18.69L7.84,6.14 5.27,3.49 4,4.76l2.8,2.8v0.01c-0.52,0.99 -0.8,2.16 "
            + "-0.8,3.42v5l-2,2v1h13.73l2,2L21,19.72l-1,-1.03zM12,22c1.11,0 2,-0.89 2,-2h-4c0,1.11 0.89,2 "
            + "2,2zM18,14.68V11c0,-3.08 -1.64,-5.64 -4.5,-6.32V4c0,-0.83 -0.67,-1.5 -1.5,-1.5s-1.5,0.67 "
            + "-1.5,1.5v0.68c-0.5,0.12 -0.98,0.3 -1.43,0.55L18,14.68z"),
        VIBRATE("M0,15h2V9H0v6zM3,17h2V7H3v10zM22,9v6h2V9h-2zM19,17h2V7h-2v10zM16.5,3h-9C6.67,3 6,3.67 "
            + "6,4.5v15c0,0.83 0.67,1.5 1.5,1.5h9c0.83,0 1.5,-0.67 1.5,-1.5v-15c0,-0.83 -0.67,-1.5 "
            + "-1.5,-1.5zM16,19H8V5h8v14z"),
        ALARM("M22,5.72l-4.6,-3.86 -1.29,1.53 4.6,3.86L22,5.72zM7.88,3.39L6.6,1.86 2,5.71l1.29,1.53 "
            + "4.59,-3.85zM12.5,8H11v6l4.75,2.85 0.75,-1.23 -4,-2.37V8zM12,4c-4.97,0 -9,4.03 -9,9s4.02,9 9,9c4.97,0 "
            + "9,-4.03 9,-9s-4.03,-9 -9,-9zM12,20c-3.87,0 -7,-3.13 -7,-7s3.13,-7 7,-7 7,3.13 7,7 -3.13,7 -7,7z"),
        RING("M23.71,16.67C20.66,13.78 16.54,12 12,12 7.46,12 3.34,13.78 0.29,16.67c-0.18,0.18 -0.29,0.43 "
            + "-0.29,0.71 0,0.28 0.11,0.53 0.29,0.71l2.48,2.48c0.18,0.18 0.43,0.29 0.71,0.29 0.27,0 0.52,-0.11 "
            + "0.7,-0.28 0.79,-0.74 1.69,-1.36 2.66,-1.85 0.33,-0.16 0.56,-0.5 0.56,-0.9v-3.1c1.45,-0.48 3,-0.73 "
            + "4.6,-0.73s3.15,0.25 4.6,0.72v3.1c0,0.39 0.23,0.74 0.56,0.9 0.98,0.49 1.87,1.12 2.66,1.85 0.18,0.18 "
            + "0.43,0.28 0.7,0.28 0.28,0 0.53,-0.11 0.71,-0.29l2.48,-2.48c0.18,-0.18 0.29,-0.43 0.29,-0.71 0,-0.28 "
            + "-0.12,-0.52 -0.3,-0.7zM21.16,6.26l-1.41,-1.41 -3.56,3.55 1.41,1.41zM13,2h-2v5h2V2zM6.4,9.81L7.81,8.4 "
            + "4.26,4.84 2.84,6.26z"),
        MUSIC("M12,3v10.55c-0.59,-0.34 -1.27,-0.55 -2,-0.55 -2.21,0 -4,1.79 -4,4s1.79,4 4,4 4,-1.79 4,-4V7h4V3h-6z"),
        CALL("M6.62,10.79c1.44,2.83 3.76,5.14 6.59,6.59l2.2,-2.2c0.27,-0.27 0.67,-0.36 1.02,-0.24 1.12,0.37 "
            + "2.33,0.57 3.57,0.57 0.55,0 1,0.45 1,1V20c0,0.55 -0.45,1 -1,1 -9.39,0 -17,-7.61 -17,-17 0,-0.55 "
            + "0.45,-1 1,-1h3.5c0.55,0 1,0.45 1,1 0,1.25 0.2,2.45 0.57,3.57 0.11,0.35 0.03,0.74 "
            + "-0.25,1.02l-2.2,2.2z"),
        SCREEN("M20,18c1.1,0 1.99,-0.9 1.99,-2L22,6c0,-1.1 -0.9,-2 -2,-2H4c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 "
            + "2,2H0v2h24v-2h-4zM4,6h16v10H4V6z"),
        GEAR("M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94 0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 "
            + "0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 "
            + "-1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 "
            + "-0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 "
            + "-0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 "
            + "0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 "
            + "0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 "
            + "0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 "
            + "0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 "
            + "-3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z");

        final Path shape = new Path();

        Icon(String d) {
            // The few path commands these icons use: M m L l H h V v C c S s Z z.
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("([A-Za-z])([^A-Za-z]*)").matcher(d);
            float x = 0, y = 0, sx = 0, sy = 0, cx = 0, cy = 0;   // the pen, the figure's start, the last curve's handle
            while (m.find()) {
                char op = m.group(1).charAt(0), kind = Character.toLowerCase(op);
                boolean rel = op == kind;
                if (kind == 'z') { shape.close(); x = sx; y = sy; cx = x; cy = y; continue; }
                String[] n = m.group(2).trim().split("[ ,]+");
                int take = kind == 'c' ? 6 : kind == 's' ? 4 : kind == 'h' || kind == 'v' ? 1 : 2;
                for (int i = 0; i + take <= n.length; i += take) {
                    float[] v = new float[take];
                    for (int j = 0; j < take; j++) {
                        boolean across = kind == 'h' || kind != 'v' && j % 2 == 0;
                        v[j] = Float.parseFloat(n[i + j]) + (rel ? across ? x : y : 0);
                    }
                    float hx = 2 * x - cx, hy = 2 * y - cy;
                    if (kind == 'h') x = v[0];
                    else if (kind == 'v') y = v[0];
                    else { x = v[take - 2]; y = v[take - 1]; }
                    cx = x; cy = y;
                    if (kind == 'c') { shape.cubicTo(v[0], v[1], v[2], v[3], x, y); cx = v[2]; cy = v[3]; }
                    else if (kind == 's') { shape.cubicTo(hx, hy, v[0], v[1], x, y); cx = v[0]; cy = v[1]; }
                    else if (kind == 'm' && i == 0) { shape.moveTo(x, y); sx = x; sy = y; }
                    else shape.lineTo(x, y);
                }
            }
        }

        static Icon of(FoxVolume.Row r) {
            if (r.remote()) return SCREEN;
            switch (r.stream) {
                case AudioManager.STREAM_ALARM: return ALARM;
                case AudioManager.STREAM_NOTIFICATION: return BELL;
                case AudioManager.STREAM_RING: return RING;
                case AudioManager.STREAM_MUSIC: return MUSIC;
                default: return CALL;
            }
        }
    }

    final Look look;
    private final Context context;
    private final WindowManager wm;
    private final Board board;
    private final Grip grip;
    private final float[][] seeds = new float[60][6];

    private boolean on, leaving, left;
    private float u = 1, x0 = W - EDGE;        // px per board unit, the bar's centre
    private float appear;                      // 0..1
    private final Map<Integer, Float> shown = new HashMap<>();   // the drawn share per volume, 0..1
    private boolean full, gear, vibrates;
    private float boardW = W;
    private List<FoxVolume.Row> rows = Collections.emptyList();
    private boolean dragging;
    private FoxVolume.Row drag;                // the volume under the finger
    private float finger;
    private long born, lastFrame;
    private int sentLevel = -1;
    private String mutedText;

    FoxVolumePanel(Context app, Look look) {
        this.look = look;
        Context c = app;
        try {
            c = app.createWindowContext(app.getSystemService(android.hardware.display.DisplayManager.class)
                    .getDisplay(0), WINDOW_TYPE, null);
        } catch (Throwable ignored) {}   // before Android 11
        context = c;
        wm = c.getSystemService(WindowManager.class);
        Random r = new Random(7);
        for (float[] k : seeds) for (int i = 0; i < 6; i++) k[i] = r.nextFloat();
        board = new Board(c);
        grip = new Grip(c);
    }

    void show() {
        board.removeCallbacks(gone);
        leaving = false;
        if (!on) {
            DisplayMetrics dm = new DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            rows = FoxVolume.rows;
            full = full && !rows.isEmpty();
            float room = Math.min(1f, dm.heightPixels / dm.density / ((full ? FULL_H : H) + 20));
            if (full) room = Math.min(room, dm.widthPixels / dm.density / (cardWidth() + 2 * MARGIN));
            u = dm.density * room;
            boardW = full ? dm.widthPixels / u : W;
            left = FoxVolume.onLeft(context);
            x0 = left ? EDGE : W - EDGE;
            gear = full && FoxVolume.canOpenSettings();
            vibrates = full && FoxVolume.canVibrate();
            mutedText = FoxVolume.mutedText(context);
            appear = 0;
            shown.clear();
            sentLevel = -1;
            dragging = false;
            born = lastFrame = SystemClock.uptimeMillis();
            wm.addView(board, window(boardW, (full ? FULL_H : H) + 2 * PAD, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, "SovereignVolume"));
            on = true;
            wm.addView(grip, window(full ? cardWidth() + MARGIN : TOUCH_W, full ? FULL_H : H, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, "SovereignVolumeTouch"));
            FoxVolume.visible(true);
        }
        stay();
        board.invalidate();
    }

    private float cardWidth() { return rows.size() * STEP + 18; }

    /** The centre of a bar in the full panel, on the board. */
    private float columnX(int i) {
        float x = MARGIN + 9 + STEP / 2;
        return left ? x + i * STEP : boardW - x - (rows.size() - 1 - i) * STEP;
    }

    /** The three dots: the same windows again, bigger. */
    private void expand() {
        hide(false);
        full = true;
        show();
        appear = 0.3f;
    }

    private WindowManager.LayoutParams window(float width, float height, int flags, String title) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                Math.round(width * u), Math.round(height * u), WINDOW_TYPE,
                flags | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.CENTER_VERTICAL | (left ? Gravity.LEFT : Gravity.RIGHT);
        p.setTitle(title);
        p.windowAnimations = 0;
        return p;
    }

    private final Runnable leave = () -> hide(true);
    private final Runnable gone = () -> hide(false);

    private void stay() {
        board.removeCallbacks(leave);
        int ms = full ? SHOW_FULL_MS : SHOW_MS;
        AccessibilityManager am = context.getSystemService(AccessibilityManager.class);
        if (am != null) ms = am.getRecommendedTimeoutMillis(ms, AccessibilityManager.FLAG_CONTENT_CONTROLS);
        board.postDelayed(leave, ms);
    }

    void hide(boolean fade) {
        if (!on) return;
        board.removeCallbacks(leave);
        board.removeCallbacks(gone);
        if (fade) {
            if (dragging) { stay(); return; }
            leaving = true;
            board.invalidate();
            board.postDelayed(gone, 260);
            return;
        }
        on = false;
        leaving = false;
        dragging = false;
        full = false;
        try { wm.removeViewImmediate(board); } catch (RuntimeException ignored) {}
        try { wm.removeViewImmediate(grip); } catch (RuntimeException ignored) {}
        FoxVolume.visible(false);
    }

    /** System UI reported a new volume. */
    void changed() {
        if (!on) return;
        if (full && !leaving) {
            boolean same = rows.size() == FoxVolume.rows.size();
            for (int i = 0; same && i < rows.size(); i++) same = rows.get(i).stream == FoxVolume.rows.get(i).stream;
            if (same) {
                rows = FoxVolume.rows;
            } else if (!dragging) {   // a volume came or went (a call, another device): lay out again
                expand();
                appear = 1;
            }
        }
        board.invalidate();
    }

    private boolean held(FoxVolume.Row r) { return dragging && drag != null && drag.stream == r.stream; }

    private float target(FoxVolume.Row r) { return held(r) ? finger : r.share(); }

    // ---- touch ----

    private final class Grip extends View {
        private int button;   // 1 mute, 2 more, 3 the ringer row, 4 settings

        Grip(Context c) {
            super(c);
            setForceDarkAllowed(false);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, r - l, b - t)));
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            try {
                return touch(e);
            } catch (Throwable t) {
                FoxVolume.fail("touch", t);
                return true;
            }
        }

        private boolean touch(MotionEvent e) {
            float y = e.getY() / u - (full ? FULL_UP : 0);
            float x = full ? e.getX() / u + (left ? 0 : boardW - cardWidth() - MARGIN) : 0;   // on the board
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_OUTSIDE:
                    hide(true);
                    return true;
                case MotionEvent.ACTION_DOWN:
                    if (leaving) show();
                    if (full) button = y < RINGER_Y + 30 ? 3 : y > FOOT_Y - 24 ? 4 : 0;
                    else button = y > (MUTE_Y + MORE_Y) / 2 ? 2 : y > MUTE_Y - BUTTON_R - 5 ? 1 : 0;
                    dragging = button == 0;
                    if (dragging) {
                        drag = full ? rows.get(nearest(x)) : FoxVolume.now;
                        sentLevel = -1;
                        if (full) FoxVolume.setActive(drag);
                        slide(y);
                    }
                    FoxVolume.touched();
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) slide(y);
                    break;
                case MotionEvent.ACTION_UP:
                    if (dragging) slide(y);
                    dragging = false;
                    if (button == 1 && Math.abs(y - MUTE_Y) < BUTTON_R + 8) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        FoxVolume.toggleMute();
                    } else if (button == 2 && Math.abs(y - MORE_Y) < BUTTON_R + 8) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        expand();
                        return true;
                    } else if (button == 3 && y < RINGER_Y + 34) {
                        for (int mode = 0; mode < 3; mode++) {
                            if (mode == AudioManager.RINGER_MODE_VIBRATE && !vibrates || Math.abs(x - ringerX(mode)) > 32) continue;
                            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                            FoxVolume.setRinger(mode);
                        }
                    } else if (button == 4 && gear && Math.abs(x - gearX()) < 32) {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                        FoxVolume.openSettings();
                        return true;
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    break;
                default:
            }
            stay();
            board.invalidate();
            return true;
        }

        private void slide(float y) {
            finger = Math.max(0, Math.min(1, (BOT - y) / (BOT - TOP)));
            int want = drag.min + Math.round(finger * (drag.max - drag.min));
            if (want == sentLevel) return;
            if (sentLevel != -1) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            sentLevel = want;
            FoxVolume.setLevel(drag, want);
        }

        private int nearest(float x) {
            int best = 0;
            for (int i = 1; i < rows.size(); i++) if (Math.abs(x - columnX(i)) < Math.abs(x - columnX(best))) best = i;
            return best;
        }
    }

    private float cardMiddle() { return (columnX(0) + columnX(rows.size() - 1)) / 2; }

    private float gearX() { return cardMiddle() + cardWidth() / 2 - 31; }

    /** Ring, vibrate, silent from left to right (AudioManager counts them the other way round). */
    private float ringerX(int mode) {
        float step = vibrates ? cardWidth() * 0.29f : cardWidth() * 0.2f;
        return cardMiddle() + (mode == AudioManager.RINGER_MODE_NORMAL ? -step : mode == AudioManager.RINGER_MODE_SILENT ? step : 0);
    }

    // ---- drawing ----

    static int alpha(int color, float a) {
        return (color & 0xFFFFFF) | (Math.round(Math.max(0, Math.min(1, a)) * 255) << 24);
    }

    private static float loop(float t, float speed, float offset) { return (t * speed + offset) % 1f; }
    private static float sin(float v) { return (float) Math.sin(v); }
    private static float cos(float v) { return (float) Math.cos(v); }

    private final class Board extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pic = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        private final Paint liquid = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ribbon = new Paint();
        private final TextPaint big = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint small = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final Path path = new Path();
        private final Matrix matrix = new Matrix();
        private final LinearGradient liquidShade = new LinearGradient(0, 0, 0, 1,
                new int[]{look.soft, look.accent, alpha(look.accent, 0.35f)}, new float[]{0, 0.35f, 1}, Shader.TileMode.CLAMP);
        private final LinearGradient[] ribbons = {ribbonShade(look.accent), ribbonShade(look.soft), ribbonShade(0x5AB4E8)};
        private final int ink = look.light ? 0xFF7A4304 : 0xFFFFFFFF;
        private float show;   // everything fades with this
        private boolean add;

        Board(Context c) {
            super(c);
            setForceDarkAllowed(false);
            line.setStyle(Paint.Style.STROKE);
            liquid.setShader(liquidShade);
            big.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            big.setTextSize(30);
            small.setTextSize(13);
        }

        private LinearGradient ribbonShade(int color) {
            return new LinearGradient(0, 0, 0, 1, alpha(color, 0), alpha(color, 1), Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas c) {
            try {
                boolean moving = ValueAnimator.areAnimatorsEnabled();
                long now = SystemClock.uptimeMillis();
                float dt = Math.min(0.05f, (now - lastFrame) / 1000f);
                lastFrame = now;
                if (full) for (FoxVolume.Row r : rows) follow(r, dt, moving);
                else follow(FoxVolume.now, dt, moving);
                appear = moving ? Math.max(0, Math.min(1, appear + (leaving ? -dt : dt) / 0.2f)) : (leaving ? 0 : 1);
                float t = moving ? (now - born) / 1000f + 3 : 7.3f;
                show = appear * appear * (3 - 2 * appear);
                if (show > 0) {
                    c.scale(u, u);
                    c.translate((left ? -1 : 1) * (1 - show) * 40, PAD + (full ? FULL_UP : 0));
                    if (full) paintFull(c, t); else paint(c, t);
                }
                if (moving) postInvalidateOnAnimation();
            } catch (Throwable t) {
                post(() -> FoxVolume.fail("draw", t));
            }
        }

        /** Moves the drawn level towards the real one. */
        private void follow(FoxVolume.Row r, float dt, boolean moving) {
            float want = target(r);
            Float at = shown.get(r.stream);
            float v = at == null || !moving ? want : at + (want - at) * (1 - (float) Math.exp(-dt * 16));
            shown.put(r.stream, Math.abs(want - v) < 0.003f ? want : v);
        }

        private float drawn(FoxVolume.Row r) {
            Float v = shown.get(r.stream);
            return v == null ? target(r) : v;
        }

        private boolean live(FoxVolume.Row r) { return held(r) ? finger > 0 : !r.silent(); }

        private String percent(FoxVolume.Row r) {
            return Math.round(100f * (held(r) ? Math.round(finger * r.max) : r.silent() ? 0 : r.level) / r.max) + "%";
        }

        private final boolean behind = look.effect.equals("aurora") || look.effect.equals("rays") || look.effect.equals("smoke");

        /** Every volume with its own fox, the ringer buttons on top. */
        private void paintFull(Canvas c, float t) {
            float middle = cardMiddle(), half = cardWidth() / 2;
            int lit = rows.size() - 1;
            for (int i = 0; i < rows.size(); i++) if (rows.get(i).stream == (dragging ? drag : FoxVolume.now).stream) lit = i;
            FoxVolume.Row main = rows.get(lit);
            float f = drawn(main), my = BOT - (BOT - TOP) * f;
            x0 = columnX(lit);   // the design's effect plays around the volume in use
            boolean live = live(main);
            float halo = live ? (look.light ? 0.3f : 0.12f + 0.3f * f) : 0;

            add = false;
            glow(c, x0, my, 150, look.accent, halo);
            box.set(middle - half, -FULL_UP + 6, middle + half, FULL_H - FULL_UP - 6);
            card(c, 36);
            c.save();
            path.rewind();
            path.addRoundRect(box, 36, 36, Path.Direction.CW);
            c.clipPath(path);
            glow(c, x0, my, 130, look.accent, halo);
            c.restore();

            float e = live ? 0.35f + 0.65f * f : 0;
            add = !look.light;
            if (behind) effect(c, t, f, my, e);
            for (int i = 0; i < rows.size(); i++) {
                FoxVolume.Row r = rows.get(i);
                float x = columnX(i);
                bar(c, t + i * 1.7f, x, drawn(r), live(r), FULL_HW, FULL_MR, i == lit ? 18 : 9);
                words(small, Paint.Align.CENTER, i == lit ? 1 : 0.8f);
                c.drawText(percent(r), x, PERCENT_Y, small);
                icon(c, Icon.of(r), x, ICON_Y, i == lit ? 25 : 22, i == lit ? 1 : 0.8f);
            }
            add = !look.light && !look.effect.equals("sakura");
            if (!behind) effect(c, t, f, my, e);
            add = false;

            // Ring, vibrate, silent: the portal burns around the one in use.
            for (int mode = 0; mode < 3; mode++) {
                if (mode == AudioManager.RINGER_MODE_VIBRATE && !vibrates) continue;
                boolean chosen = mode == FoxVolume.ringer;
                float x = ringerX(mode);
                if (chosen) glow(c, x, RINGER_Y, 40, look.accent, 0.4f);
                button(c, x, RINGER_Y);
                if (chosen) {
                    c.save();
                    c.rotate((float) Math.toDegrees(t * 0.4f), x, RINGER_Y);
                    picture(c, look.ringLive, x, RINGER_Y, 29, 29, 1);
                    c.restore();
                    fill.setColor(alpha(look.light ? 0xFFFCF5 : 0x0A080C, 0.9f * show));   // keeps the icon clear
                    c.drawCircle(x, RINGER_Y, 18.5f, fill);
                }
                icon(c, mode == AudioManager.RINGER_MODE_NORMAL ? Icon.BELL : mode == AudioManager.RINGER_MODE_VIBRATE ? Icon.VIBRATE : Icon.BELL_OFF,
                        x, RINGER_Y, 21, chosen ? 1 : 0.8f);
            }

            // Which volume is in use, and the way to the phone's sound settings.
            float room = half * 2 - 36 - (gear ? 48 : 0);
            words(small, Paint.Align.LEFT, 0.85f);
            c.drawText(TextUtils.ellipsize(main.label, small, room, TextUtils.TruncateAt.END).toString(), middle - half + 20, FOOT_Y + 5, small);
            if (gear) {
                button(c, gearX(), FOOT_Y);
                icon(c, Icon.GEAR, gearX(), FOOT_Y, 20, 1);
            }
        }

        private void words(TextPaint p, Paint.Align side, float a) {
            p.setTextAlign(side);
            p.setColor(alpha(ink, a * show));
            p.setShadowLayer(5, 0, 0, alpha(look.light ? 0xFFF8E8 : 0, 0.9f * show));
        }

        private void paint(Canvas c, float t) {
            FoxVolume.Row row = FoxVolume.now;
            float f = drawn(row), X = x0, my = BOT - (BOT - TOP) * f;
            boolean live = live(row);

            // A halo, then a card in the design's own background colour: reads over any app.
            add = false;
            float halo = live ? (look.light ? 0.3f : 0.12f + 0.3f * f) : 0;
            glow(c, X, my, 150, look.accent, halo);
            pill(X, TOP - CARD - 2, MORE_Y + CARD - 22, CARD);
            card(c, CARD);
            c.save();
            path.rewind();
            path.addRoundRect(box, CARD, CARD, Path.Direction.CW);
            c.clipPath(path);
            glow(c, X, my, 130, look.accent, halo);
            c.restore();

            float e = live ? 0.35f + 0.65f * f : 0;
            add = !look.light;
            if (behind) effect(c, t, f, my, e);

            bar(c, t, X, f, live, HW, MR, 22);

            add = !look.light && !look.effect.equals("sakura");
            if (!behind) effect(c, t, f, my, e);
            add = false;

            text(c, row, live, X, my);
            button(c, X, MUTE_Y);
            speaker(c, X, MUTE_Y, live);
            button(c, X, MORE_Y);
            fill.setColor(alpha(look.icon, show));
            for (int i = -1; i < 2; i++) c.drawCircle(X + i * 6.5f, MORE_Y, 2, fill);
        }

        /** One bar, what fills it, and its fox; hw and mr: half its width and the fox's radius. */
        private void bar(Canvas c, float t, float X, float f, boolean live, float hw, float mr, int flames) {
            float my = BOT - (BOT - TOP) * f, size = mr / MR;
            add = false;
            fill.setBlendMode(null);
            fill.setColor(alpha(look.light ? 0xFFFCF5 : 0x0A080C, 0.84f * show));
            pill(X, TOP - hw, BOT + hw, hw);
            c.drawRoundRect(box, hw, hw, fill);
            line.setColor(alpha(look.ring, 0.75f * show));
            line.setStrokeWidth(1.4f);
            c.drawRoundRect(box, hw, hw, line);
            if (live) {
                c.save();
                pill(X, TOP - hw + 4, BOT + hw - 4, hw - 4);
                path.rewind();
                path.addRoundRect(box, hw - 4, hw - 4, Path.Direction.CW);
                c.clipPath(path);
                matrix.setScale(1, BOT + hw - my);
                matrix.postTranslate(0, my);
                liquidShade.setLocalMatrix(matrix);
                liquid.setAlpha(Math.round(255 * show));
                c.drawRect(X - hw, my, X + hw, BOT + hw, liquid);
                for (int i = 0; i < 16; i++) {
                    float[] k = seeds[i + 30];
                    float p = loop(t, 0.22f + k[1] * 0.25f, k[2]);
                    glow(c, X + (k[0] - 0.5f) * 1.5f * hw, BOT + hw - p * (BOT + hw - my), (7 + k[3] * 10) * size,
                            k[5] > 0.5f ? 0xFFFFFF : look.soft, 0.34f * sin(p * TAU / 2));
                }
                c.restore();
            }

            // The handle: flames, the portal ring, the fox.
            add = !look.light;
            if (live) for (int i = 0; i < flames; i++) {
                float an = i / (float) flames * TAU, n = 0.5f + 0.5f * sin(t * (5 + i % 4) + i * 2.1f);
                float len = mr - 1 + (5 + 15 * f) * n * size;
                glow(c, X + cos(an) * len, my + sin(an) * len - 3 * f, (7 + 8 * f) * (0.35f + 0.65f * size), i % 2 == 1 ? look.accent : look.soft,
                        0.32f * (0.4f + f * 0.6f));
            }
            add = false;
            fill.setColor(alpha(0x08070A, show));
            c.drawCircle(X, my, mr * 0.86f, fill);
            c.save();
            if (live) c.rotate((float) Math.toDegrees(t * 0.4f), X, my);
            picture(c, live ? look.ringLive : look.ringStone, X, my, mr * 1.13f, mr * 1.13f, 1);
            c.restore();
            picture(c, live ? look.foxLive : look.foxStone, X, my, mr * 0.79f, mr * 0.79f, 1);

        }

        private void icon(Canvas c, Icon icon, float x, float y, float size, float a) {
            fill.setColor(alpha(look.icon, a * show));
            c.save();
            c.translate(x - size / 2, y - size / 2);
            c.scale(size / 24, size / 24);
            c.drawPath(icon.shape, fill);
            c.restore();
        }

        private void pill(float x, float top, float bottom, float half) { box.set(x - half, top, x + half, bottom); }

        /** Fills [box] as a card in the design's background colour. */
        private void card(Canvas c, float corner) {
            fill.setColor(alpha(look.bg, (full ? 0.965f : 0.9f) * show));
            c.drawRoundRect(box, corner, corner, fill);
            line.setColor(alpha(look.ring, 0.35f * show));
            line.setStrokeWidth(1);
            c.drawRoundRect(box, corner, corner, line);
        }

        private void picture(Canvas c, Bitmap b, float x, float y, float rx, float ry, float a) {
            pic.setBlendMode(add ? BlendMode.PLUS : null);
            pic.setAlpha(Math.round(255 * Math.max(0, Math.min(1, a * show))));
            box.set(x - rx, y - ry, x + rx, y + ry);
            c.drawBitmap(b, null, box, pic);
        }

        private void glow(Canvas c, float x, float y, float r, int color, float a) {
            if (a > 0.004f) picture(c, look.glow(color & 0xFFFFFF), x, y, r, r, a);
        }

        private void dot(Canvas c, float x, float y, float r, int color, float a) {
            fill.setBlendMode(add ? BlendMode.PLUS : null);
            fill.setColor(alpha(color, a * show));
            c.drawCircle(x, y, r, fill);
            fill.setBlendMode(null);
        }

        private void text(Canvas c, FoxVolume.Row row, boolean live, float X, float my) {
            float x = left ? X + CARD + 22 : X - CARD - 22;
            Paint.Align side = left ? Paint.Align.LEFT : Paint.Align.RIGHT;
            String s = live ? percent(row) : mutedText;
            words(big, side, 1);
            words(small, side, 0.85f);
            float room = W - EDGE - CARD - 40;
            big.setTextSize(30);
            float w = big.measureText(s);
            if (w > room) big.setTextSize(30 * room / w);
            float wide = Math.max(big.measureText(s), Math.min(room, small.measureText(row.label)));
            box.set(left ? x - 14 : x - wide - 14, my - 36, left ? x + wide + 14 : x + 14, my + 26);
            card(c, 20);
            c.drawText(s, x, my + 14, big);
            c.drawText(TextUtils.ellipsize(row.label, small, room, TextUtils.TruncateAt.END).toString(), x, my - 17, small);
        }

        private void button(Canvas c, float x, float y) {
            fill.setColor(alpha(look.light ? 0xFFFCF5 : 0x0A080C, 0.84f * show));
            c.drawCircle(x, y, BUTTON_R, fill);
            line.setColor(alpha(look.ring, 0.75f * show));
            line.setStrokeWidth(1.4f);
            c.drawCircle(x, y, BUTTON_R, line);
        }

        private void speaker(Canvas c, float x, float y, boolean live) {
            int color = alpha(look.icon, show);
            fill.setColor(color);
            path.rewind();
            path.moveTo(x - 9, y - 4); path.lineTo(x - 5, y - 4); path.lineTo(x, y - 9);
            path.lineTo(x, y + 9); path.lineTo(x - 5, y + 4); path.lineTo(x - 9, y + 4);
            path.close();
            c.drawPath(path, fill);
            line.setColor(color);
            line.setStrokeWidth(2);
            if (live) {
                box.set(x - 5, y - 6, x + 7, y + 6);
                c.drawArc(box, -52, 104, false, line);
            } else {
                c.drawLine(x + 4, y - 4, x + 11, y + 4, line);
                c.drawLine(x + 11, y - 4, x + 4, y + 4, line);
            }
        }

        // The design's own effect around the handle; e: how strong (0 = muted).
        private void effect(Canvas c, float t, float f, float my, float e) {
            float X = x0, side = left ? -1 : 1;
            int A = look.accent, B = look.soft;
            switch (look.effect) {
                case "sakura":
                    for (int i = 0; i < 18 && i / 18f < e; i++) {
                        float[] k = seeds[i];
                        float p = loop(t, 0.09f + k[1] * 0.08f, k[2]), w = 4 + k[3] * 4.5f;
                        float x = X + side * (-10 + (k[0] - 0.62f) * 70 - p * 95 * k[4] + sin(p * TAU * (1 + k[4])) * 14);
                        float y = my - 20 + p * (H - my + 10) * 0.95f, a = sin(p * TAU / 2) * e;
                        c.save();
                        c.rotate((float) Math.toDegrees(t * (0.7f + k[5]) * (k[4] > 0.5f ? 1 : -1)), x, y);
                        fill.setColor(alpha(B, a * show));
                        for (int j = 0; j < 5; j++) {
                            c.rotate(72, x, y);
                            box.set(x - w * 0.34f, y - w * 1.1f, x + w * 0.34f, y);
                            c.drawOval(box, fill);
                        }
                        dot(c, x, y, w * 0.22f, A, a);
                        c.restore();
                    }
                    break;
                case "sparkle":
                    for (int i = 0; i < 26 && i / 26f < e; i++) {
                        float[] k = seeds[i];
                        float tw = Math.max(0, sin(t * (1.6f + k[1] * 2.2f) + k[2] * TAU));
                        if (tw < 0.02f) continue;
                        float x = X + cos(k[0] * TAU) * (34 + k[3] * 52), y = TOP - 20 + k[4] * (BOT - TOP + 50), r = (4 + k[4] * 8) * tw;
                        path.rewind();
                        for (int j = 0; j < 8; j++) {
                            float rr = j % 2 == 1 ? r * 0.26f : r, px = x + sin(j * TAU / 8) * rr, py = y - cos(j * TAU / 8) * rr;
                            if (j == 0) path.moveTo(px, py); else path.lineTo(px, py);
                        }
                        path.close();
                        fill.setColor(alpha(k[5] > 0.5f ? B : 0xFFFFFF, tw * show));
                        c.drawPath(path, fill);
                        glow(c, x, y, r * 1.6f, A, 0.3f * tw);
                    }
                    break;
                case "smoke":
                    if (e > 0) for (int i = 0; i < 9; i++) {
                        float[] k = seeds[i];
                        float p = loop(t, 0.06f + k[1] * 0.05f, k[2]);
                        glow(c, X + side * (-8 - p * 34 * k[0]) + sin(t * 0.4f + k[4] * TAU) * 24, my - 10 - p * (my + 10) * 0.8f,
                                (20 + k[3] * 22) * (0.6f + p), 0x9A7B62, 0.2f * sin(p * TAU / 2) * e);
                    }
                    embers(c, t, f, my, e, 10, 0.1f);
                    break;
                case "rays":
                    if (e <= 0) break;
                    for (int i = 0; i < 11; i++) {
                        float an = i / 11f * TAU + t * 0.1f, len = (70 + 90 * f) * (0.8f + 0.2f * sin(t * 0.9f + i * 2));
                        c.save();
                        path.rewind();
                        path.moveTo(X, my);
                        path.lineTo(X + cos(an - 0.09f) * len, my + sin(an - 0.09f) * len);
                        path.lineTo(X + cos(an + 0.09f) * len, my + sin(an + 0.09f) * len);
                        path.close();
                        c.clipPath(path);
                        glow(c, X, my, len, look.ring, 0.7f * e);
                        c.restore();
                    }
                    for (int i = 0; i < 20; i++) {
                        float[] k = seeds[i + 20];
                        float s = sin(t * (1 + k[4]) + k[0] * 6);
                        dot(c, X + side * (-70 + k[0] * 130) + sin(t * 0.4f + k[2] * TAU) * 14,
                                TOP - 30 + k[3] * 290 + cos(t * 0.35f + k[5] * TAU) * 14, 1.1f + k[5] * 1.5f, A, (0.25f + 0.4f * s * s) * e);
                    }
                    break;
                case "aurora":
                    for (int i = 0; i < 24; i++) {
                        float[] k = seeds[i];
                        dot(c, X + side * (-120 + k[0] * 170), k[4] * H, 0.6f + k[3], 0xFFFFFF,
                                0.1f + 0.45f * Math.max(0, sin(t * (0.7f + k[1]) + k[2] * TAU)));
                    }
                    if (e > 0) for (int j = 0; j < 3; j++) {
                        ribbon.setShader(ribbons[j]);
                        ribbon.setBlendMode(BlendMode.PLUS);
                        for (int n = 0; n < 46; n++) {
                            float w = n / 45f, x = X + side * (-104 + w * 165);
                            float b = my - 16 + j * 17 + sin(w * 5 + t * (0.7f + j * 0.2f) + j * 2) * 17;
                            float h = 34 + 50 * f + sin(w * 9 - t * 0.8f + j) * 12;
                            matrix.setScale(1, h);
                            matrix.postTranslate(0, b - h);
                            ribbons[j].setLocalMatrix(matrix);
                            ribbon.setAlpha(Math.round(255 * Math.max(0, 0.3f * e * sin(w * TAU / 2) * show)));
                            c.drawRect(x - 1.9f, b - h, x + 1.9f, b, ribbon);
                        }
                    }
                    break;
                default:
                    embers(c, t, f, my, e, 34, 0.16f);
            }
        }

        private void embers(Canvas c, float t, float f, float my, float e, int count, float speed) {
            for (int i = 0; i < count && i / (float) count < e; i++) {
                float[] k = seeds[i + 10];
                float p = loop(t, speed + k[1] * 0.16f, k[2]);
                float y = my + 14 - p * (120 + 90 * f);
                float x = x0 + (k[0] - 0.5f) * 62 * (1 + p * 0.7f) + sin(t * (1 + k[4] * 2) + k[3] * TAU) * 9;
                float a = (1 - p) * (0.6f + 0.4f * sin(t * (7 + k[5] * 6) + k[3] * TAU)), r = 1 + k[3] * 1.9f;
                // Fade before the board's top edge instead of being cut there.
                a *= Math.max(0, Math.min(1, (y + PAD) / 24));
                boolean hot = k[5] > 0.5f;
                glow(c, x, y, r * 4, hot ? look.accent : look.soft, 0.4f * a);
                dot(c, x, y, r, hot ? look.accent : look.soft, a);
            }
        }
    }
}
