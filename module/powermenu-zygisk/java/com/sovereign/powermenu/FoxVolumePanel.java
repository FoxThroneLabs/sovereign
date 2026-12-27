package com.sovereign.powermenu;

/*
 * The fox volume panel: draws and handles one volume bar at the edge of the screen,
 * in the look of the Foxgate design picked in Sovereign. The handle is the fox in the
 * burning portal ring; it turns to stone when muted.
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
import java.util.Map;
import java.util.Random;

final class FoxVolumePanel {
    private static final float W = 300, H = 462, PAD = 95, EDGE = 62, TOP = 78, BOT = 318, HW = 21, MR = 39;
    private static final float MUTE_Y = BOT + 70, MORE_Y = BOT + 116, BUTTON_R = 19, TOUCH_W = 104, CARD = 52;
    private static final float TAU = (float) (Math.PI * 2);
    private static final int WINDOW_TYPE = 2020;   // TYPE_VOLUME_OVERLAY
    private static final int SHOW_MS = 3000;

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

    final Look look;
    private final Context context;
    private final WindowManager wm;
    private final Board board;
    private final Grip grip;
    private final float[][] seeds = new float[60][6];

    private boolean on, leaving, left;
    private float u = 1, x0 = W - EDGE;        // px per board unit, the bar's centre
    private float shown, appear;               // what is drawn now, 0..1
    private boolean dragging;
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
            u = dm.density * Math.min(1f, dm.heightPixels / dm.density / (H + 20));
            left = FoxVolume.onLeft(context);
            x0 = left ? EDGE : W - EDGE;
            mutedText = FoxVolume.mutedText(context);
            appear = 0;
            shown = target();
            sentLevel = -1;
            dragging = false;
            born = lastFrame = SystemClock.uptimeMillis();
            wm.addView(board, window(W, H + 2 * PAD, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, "SovereignVolume"));
            on = true;
            wm.addView(grip, window(TOUCH_W, H, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, "SovereignVolumeTouch"));
            FoxVolume.visible(true);
        }
        stay();
        board.invalidate();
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
        int ms = SHOW_MS;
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
        try { wm.removeViewImmediate(board); } catch (RuntimeException ignored) {}
        try { wm.removeViewImmediate(grip); } catch (RuntimeException ignored) {}
        FoxVolume.visible(false);
    }

    /** System UI reported a new volume. */
    void changed() { if (on) board.invalidate(); }

    private float target() {
        if (dragging) return finger;
        if (FoxVolume.isSilent()) return 0;
        return (FoxVolume.level - FoxVolume.min) / (float) (FoxVolume.max - FoxVolume.min);
    }

    // ---- touch ----

    private final class Grip extends View {
        private int button;   // 1 mute, 2 more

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
            float y = e.getY() / u;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_OUTSIDE:
                    hide(true);
                    return true;
                case MotionEvent.ACTION_DOWN:
                    if (leaving) show();
                    button = y > (MUTE_Y + MORE_Y) / 2 ? 2 : y > MUTE_Y - BUTTON_R - 5 ? 1 : 0;
                    dragging = button == 0;
                    if (dragging) slide(y);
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
                        FoxVolume.showStock();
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
            int want = FoxVolume.min + Math.round(finger * (FoxVolume.max - FoxVolume.min));
            if (want == sentLevel) return;
            if (sentLevel != -1) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            sentLevel = want;
            FoxVolume.setLevel(want);
        }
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
                float want = target();
                shown = moving ? shown + (want - shown) * (1 - (float) Math.exp(-dt * 16)) : want;
                if (Math.abs(want - shown) < 0.003f) shown = want;
                appear = moving ? Math.max(0, Math.min(1, appear + (leaving ? -dt : dt) / 0.2f)) : (leaving ? 0 : 1);
                paint(c, moving ? (now - born) / 1000f + 3 : 7.3f);
                if (moving) postInvalidateOnAnimation();
            } catch (Throwable t) {
                post(() -> FoxVolume.fail("draw", t));
            }
        }

        private void paint(Canvas c, float t) {
            show = appear * appear * (3 - 2 * appear);
            if (show <= 0) return;
            c.scale(u, u);
            c.translate((left ? -1 : 1) * (1 - show) * 40, PAD);
            float f = shown, X = x0, my = BOT - (BOT - TOP) * f;
            boolean live = !FoxVolume.isSilent() || dragging && f > 0;
            boolean behind = look.effect.equals("aurora") || look.effect.equals("rays") || look.effect.equals("smoke");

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

            // The bar and what fills it.
            add = false;
            fill.setBlendMode(null);
            fill.setColor(alpha(look.light ? 0xFFFCF5 : 0x0A080C, 0.84f * show));
            pill(X, TOP - HW, BOT + HW, HW);
            c.drawRoundRect(box, HW, HW, fill);
            line.setColor(alpha(look.ring, 0.75f * show));
            line.setStrokeWidth(1.4f);
            c.drawRoundRect(box, HW, HW, line);
            if (live) {
                c.save();
                pill(X, TOP - HW + 4, BOT + HW - 4, HW - 4);
                path.rewind();
                path.addRoundRect(box, HW - 4, HW - 4, Path.Direction.CW);
                c.clipPath(path);
                matrix.setScale(1, BOT + HW - my);
                matrix.postTranslate(0, my);
                liquidShade.setLocalMatrix(matrix);
                liquid.setAlpha(Math.round(255 * show));
                c.drawRect(X - HW, my, X + HW, BOT + HW, liquid);
                for (int i = 0; i < 16; i++) {
                    float[] k = seeds[i + 30];
                    float p = loop(t, 0.22f + k[1] * 0.25f, k[2]);
                    glow(c, X + (k[0] - 0.5f) * 32, BOT + HW - p * (BOT + HW - my), 7 + k[3] * 10,
                            k[5] > 0.5f ? 0xFFFFFF : look.soft, 0.34f * sin(p * TAU / 2));
                }
                c.restore();
            }

            // The handle: flames, the portal ring, the fox.
            add = !look.light;
            if (live) for (int i = 0; i < 22; i++) {
                float an = i / 22f * TAU, n = 0.5f + 0.5f * sin(t * (5 + i % 4) + i * 2.1f);
                float len = MR - 1 + (5 + 15 * f) * n;
                glow(c, X + cos(an) * len, my + sin(an) * len - 3 * f, 7 + 8 * f, i % 2 == 1 ? look.accent : look.soft,
                        0.32f * (0.4f + f * 0.6f));
            }
            add = false;
            fill.setColor(alpha(0x08070A, show));
            c.drawCircle(X, my, MR * 0.86f, fill);
            c.save();
            if (live) c.rotate((float) Math.toDegrees(t * 0.4f), X, my);
            picture(c, live ? look.ringLive : look.ringStone, X, my, MR * 1.13f, MR * 1.13f, 1);
            c.restore();
            picture(c, live ? look.foxLive : look.foxStone, X, my, MR * 0.79f, MR * 0.79f, 1);

            add = !look.light && !look.effect.equals("sakura");
            if (!behind) effect(c, t, f, my, e);
            add = false;

            text(c, live, X, my);
            button(c, X, MUTE_Y);
            speaker(c, X, MUTE_Y, live);
            button(c, X, MORE_Y);
            fill.setColor(alpha(look.icon, show));
            for (int i = -1; i < 2; i++) c.drawCircle(X + i * 6.5f, MORE_Y, 2, fill);
        }

        private void pill(float x, float top, float bottom, float half) { box.set(x - half, top, x + half, bottom); }

        /** Fills [box] as a card in the design's background colour. */
        private void card(Canvas c, float corner) {
            fill.setColor(alpha(look.bg, 0.9f * show));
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

        private void text(Canvas c, boolean live, float X, float my) {
            float x = left ? X + CARD + 22 : X - CARD - 22;
            Paint.Align side = left ? Paint.Align.LEFT : Paint.Align.RIGHT;
            String s = live ? Math.round(100f * (dragging ? Math.round(shown * FoxVolume.max) : FoxVolume.level) / FoxVolume.max) + "%" : mutedText;
            for (TextPaint p : new TextPaint[]{big, small}) {
                p.setTextAlign(side);
                p.setColor(alpha(ink, (p == big ? 1 : 0.85f) * show));
                p.setShadowLayer(5, 0, 0, alpha(look.light ? 0xFFF8E8 : 0, 0.9f * show));
            }
            float room = W - EDGE - CARD - 40;
            big.setTextSize(30);
            float w = big.measureText(s);
            if (w > room) big.setTextSize(30 * room / w);
            float wide = Math.max(big.measureText(s), Math.min(room, small.measureText(FoxVolume.label)));
            box.set(left ? x - 14 : x - wide - 14, my - 36, left ? x + wide + 14 : x + 14, my + 26);
            card(c, 20);
            c.drawText(s, x, my + 14, big);
            c.drawText(TextUtils.ellipsize(FoxVolume.label, small, room, TextUtils.TruncateAt.END).toString(), x, my - 17, small);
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
