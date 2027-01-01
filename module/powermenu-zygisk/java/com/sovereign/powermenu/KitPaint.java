package com.sovereign.powermenu;

/*
 * The brush of the Kitsune set: its colours, the petal, and the effects ("acts") that are
 * drawn on a stage (KitStage, a window of its own) or on the notification shade (KitShade).
 * Everything is a shape or a gradient; nothing is loaded.
 */

import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import java.util.Random;

final class KitPaint {
    static final int RED = 0xFFD92338, PINK = 0xFFF2A7C3, GOLD = 0xFFE8B34B, GOLD_DEEP = 0xFFC08A1E, INK = 0xFF0B0B10;
    static final int RED_DAY = 0xFFB91C2E;

    /** Something that plays for a while; [t] is the time since it started, sizes are in px. */
    interface Act {
        /** False: over, take it off the stage. */
        boolean draw(Canvas c, KitPaint p, long t);
    }

    final float dp;
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    final RectF box = new RectF();
    final Path path = new Path();
    private final Path petal = new Path(), vein = new Path();

    KitPaint(float dp) {
        this.dp = dp;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        // A cherry petal, one unit long, tip notched, its middle on 0,0.
        petal.moveTo(0, 0.5f);
        petal.cubicTo(-0.42f, 0.22f, -0.40f, -0.32f, -0.12f, -0.5f);
        petal.lineTo(0, -0.37f);
        petal.lineTo(0.12f, -0.5f);
        petal.cubicTo(0.40f, -0.32f, 0.42f, 0.22f, 0, 0.5f);
        petal.close();
        vein.moveTo(0, 0.36f);
        vein.quadTo(0.05f, 0.05f, 0, -0.2f);
    }

    /** [turn] in degrees, [tilt] 0..1: how far it is seen from its side. */
    void petal(Canvas c, float x, float y, float size, float turn, float tilt, int color, float alpha) {
        int a = Math.round(255 * clamp(alpha));
        if (a <= 0) return;
        c.save();
        c.translate(x, y);
        c.rotate(turn);
        c.scale(size * (1 - 0.62f * clamp(tilt)), size);
        fill.setShader(null);
        fill.setColor(color);
        fill.setAlpha(a);
        c.drawPath(petal, fill);
        line.setShader(null);
        line.setMaskFilter(null);
        line.setColor(Color.WHITE);
        line.setAlpha(a * 70 / 255);
        line.setStrokeWidth(0.05f);
        c.drawPath(vein, line);
        c.restore();
    }

    /** A line with a soft light around it. */
    void glowing(Canvas c, Path p, float width, int color, float alpha, float spread) {
        alpha = clamp(alpha);
        if (alpha <= 0) return;
        line.setShader(null);
        line.setColor(color);
        line.setMaskFilter(new BlurMaskFilter(Math.max(1, spread), BlurMaskFilter.Blur.NORMAL));
        line.setAlpha(Math.round(150 * alpha));
        line.setStrokeWidth(width + spread * 0.6f);
        c.drawPath(p, line);
        line.setMaskFilter(null);
        line.setAlpha(Math.round(255 * alpha));
        line.setStrokeWidth(width);
        c.drawPath(p, line);
    }

    void light(Canvas c, float x, float y, float r, int color, float alpha) {
        int a = Math.round(255 * clamp(alpha));
        if (a <= 0 || r <= 0) return;
        glow.setShader(new RadialGradient(x, y, r, color & 0xFFFFFF | a << 24, color & 0xFFFFFF, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, r, glow);
    }

    static float clamp(float v) { return v < 0 ? 0 : v > 1 ? 1 : v; }
    static float part(long t, long from, long length) { return clamp((t - from) / (float) length); }
    static float out(float v) { v = 1 - clamp(v); return 1 - v * v * v; }
    static float inOut(float v) { v = clamp(v); return v * v * (3 - 2 * v); }
    static float mix(float a, float b, float v) { return a + (b - a) * v; }
    static int mixColor(int a, int b, float v) {
        v = clamp(v);
        return Color.rgb(Math.round(mix(Color.red(a), Color.red(b), v)), Math.round(mix(Color.green(a), Color.green(b), v)),
                Math.round(mix(Color.blue(a), Color.blue(b), v)));
    }
    /** -1..1 */
    static float wave(float turns) { return (float) Math.sin(turns * Math.PI * 2); }

    /** Petals bursting softly from a point: under a tapped tile. */
    static Act bloom(float x, float y) {
        float[] r = random(8 * 3, (long) (x * 31 + y));
        return (c, p, t) -> {
            float v = out(part(t, 0, 420)), fade = 1 - part(t, 200, 260);
            p.light(c, x, y, p.dp * mix(10, 64, v), PINK, 0.34f * fade);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * 2 * (i + r[i * 3] * 0.7f) / 8;
                float d = p.dp * mix(6, 34 + 26 * r[i * 3 + 1], v);
                p.petal(c, x + (float) Math.cos(a) * d, y + (float) Math.sin(a) * d + p.dp * 10 * v * v, p.dp * (8 + 4 * r[i * 3 + 2]),
                        (float) Math.toDegrees(a) + 90 + 120 * v, 0.5f + 0.5f * wave(v + r[i * 3]), i % 3 == 0 ? RED : PINK, fade);
            }
            return fade > 0;
        };
    }

    /** Petals falling along both sides of a card that just dropped in at [top]..[bottom]. */
    static Act beside(float left, float right, float top, float bottom) {
        return (c, p, t) -> {
            float v = part(t, 0, 1100), fade = (1 - part(t, 750, 350)) * part(t, 0, 90), h = bottom - top;
            for (int i = 0; i < 4; i++) {
                float s = i % 2 == 0 ? left + p.dp * 7 : right - p.dp * 7, late = i < 2 ? 0 : 0.16f, w = out(clamp((v - late) / (1 - late)));
                p.petal(c, s + p.dp * 9 * wave(v * 0.9f + i * 0.3f), top - p.dp * 14 + (h + p.dp * 42) * w, p.dp * (i < 2 ? 15 : 10),
                        (i % 2 == 0 ? 1 : -1) * (30 + 210 * v), 0.5f + 0.5f * wave(v * 1.3f + i * 0.2f), i % 3 == 0 ? RED : PINK, v < late ? 0 : fade);
            }
            return v < 1;
        };
    }

    /** One petal let go by the swipe pill at [x],[y]. */
    static Act lift(float x, float y) {
        return (c, p, t) -> {
            float v = out(part(t, 0, 620)), fade = 1 - part(t, 300, 320);
            p.light(c, x, y, p.dp * 46, GOLD, 0.30f * fade);
            p.petal(c, x + p.dp * 16 * wave(v * 0.55f), y - p.dp * 84 * v, p.dp * 16, -24 + 150 * v, 0.5f + 0.5f * wave(v * 0.8f), PINK, fade);
            return fade > 0;
        };
    }

    /** The screen going out: petals fall while the picture closes to its middle. */
    static Act close(int w, int h, boolean stay) {
        float[] r = random(26 * 4, 7);
        return (c, p, t) -> {
            float v = part(t, 0, 400), s = v * v * (3 - 2 * v), hw = w / 2f * (1 - s), hh = h / 2f * (1 - s), round = Math.min(hw, hh) * Math.min(1, s * 1.5f);
            p.path.rewind();
            p.path.setFillType(Path.FillType.EVEN_ODD);
            p.path.addRect(-2, -2, w + 2, h + 2, Path.Direction.CW);
            p.box.set(w / 2f - hw, h / 2f - hh, w / 2f + hw, h / 2f + hh);
            if (hw > 1) p.path.addRoundRect(p.box, round, round, Path.Direction.CW);
            p.fill.setShader(null);
            p.fill.setColor(Color.BLACK);
            c.drawPath(p.path, p.fill);
            p.path.setFillType(Path.FillType.WINDING);
            if (v > 0 && v < 1) {
                p.path.rewind();
                p.path.addRoundRect(p.box, round, round, Path.Direction.CW);
                p.glowing(c, p.path, p.dp * 2, mixColor(GOLD, RED, s), 1, p.dp * 10);
            }
            for (int i = 0; i < 26; i++) {
                float x = w * r[i * 4], from = h * (r[i * 4 + 1] * 0.9f - 0.1f), size = p.dp * (11 + 11 * r[i * 4 + 2]);
                p.petal(c, mix(x, w / 2f, s * 0.35f) + p.dp * 12 * wave(v + r[i * 4 + 3]), from + h * 0.34f * v * v + p.dp * 30 * v, size,
                        360 * r[i * 4 + 3] + 220 * v, 0.5f + 0.5f * wave(v * 1.4f + r[i * 4 + 2]), i % 3 == 0 ? RED : PINK,
                        part(t, 0, 60) * (1 - part(t, 300, 100)));
            }
            return stay || t < 520;
        };
    }

    /** A few petals drifting down the edges of the lock screen, once. */
    static Act drift(int w, int h) {
        float[] r = random(10 * 4, 21);
        return (c, p, t) -> {
            float v = part(t, 0, 3200), fade = part(t, 0, 300) * (1 - part(t, 2300, 900));
            for (int i = 0; i < 10; i++) {
                float side = p.dp * (10 + 40 * r[i * 4]), x = i % 2 == 0 ? side : w - side;
                p.petal(c, x + p.dp * 10 * wave(v * 0.8f + r[i * 4 + 1]), h * (0.06f + 0.085f * i) + h * 0.10f * inOut(v), p.dp * (11 + 6 * r[i * 4 + 2]),
                        360 * r[i * 4 + 3] + 90 * v, 0.5f + 0.5f * wave(v + r[i * 4 + 2]), i % 3 == 0 ? RED : PINK, 0.72f * fade);
            }
            return v < 1;
        };
    }

    static float[] random(int n, long seed) {
        Random r = new Random(seed);
        float[] a = new float[n];
        for (int i = 0; i < n; i++) a[i] = r.nextFloat();
        return a;
    }

    /** A thin gold line, bright in its middle. */
    void rule(Canvas c, float x, float y, float w, float grown, boolean centred, float alpha) {
        float half = w * grown;
        if (half < 1 || alpha <= 0.01f) return;
        float l = centred ? x + (w - half) / 2 : x;
        fill.setShader(new LinearGradient(l, 0, l + half, 0, centred ? new int[]{GOLD & 0xFFFFFF, GOLD, GOLD & 0xFFFFFF} : new int[]{GOLD, GOLD, GOLD & 0xFFFFFF}, null, Shader.TileMode.CLAMP));
        fill.setColor(Color.BLACK);
        fill.setAlpha(Math.round(255 * clamp(alpha)));
        box.set(l, y, l + half, y + dp * 1.6f);
        c.drawRoundRect(box, dp, dp, fill);
        fill.setShader(null);
        if (grown < 1) light(c, l + half, y + dp * 0.8f, dp * 9, GOLD, alpha * 0.9f);
    }
}
