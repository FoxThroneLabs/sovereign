package com.sovereign.powermenu;

/*
 * Draws the Sovereign Island (see FoxIsland) in one window at the top of the screen,
 * just above the status bar and below the notification shade. The window takes no
 * touches, so the status bar underneath works as always.
 *
 * Sizes are in dp. The window has the size of the open card and never changes; the pill
 * grows and shrinks inside it. While the chip just sits there nothing is redrawn.
 */

import android.animation.ValueAnimator;
import android.app.Application;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;

final class FoxIslandView extends View {
    enum State { HIDDEN, CHIP, CARD, SONG }

    // Right above the status bar and under the shade; before Android 12 there is only the layer over both.
    private static final int WINDOW_TYPE = Build.VERSION.SDK_INT >= 31 ? 2041 /* TYPE_STATUS_BAR_ADDITIONAL */
            : 2017 /* TYPE_STATUS_BAR_SUB_PANEL */;
    private static final int ORANGE = 0xFFFF7A1A, EMBER = 0xFFFFB35C, WHITE = 0xFFFFFFFF, SOFT = 0xFFB9B4BE;
    private static final float CHIP_H = 32, CARD_H = 104, CARD_W = 356, CARD_R = 30, GLOW = 18, SIDE = 13, GAP = 8, BADGE = 20;

    private final Context context;
    private final WindowManager wm;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG),
            rim = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG),
            picture = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL),
            bold = Typeface.create("sans-serif", Typeface.BOLD);
    private final RectF pill = new RectF(), box = new RectF();
    private final Path bolt = new Path(), clip = new Path();

    private boolean attached;
    private float dp = 1, width;             // px per dp; the window's width in dp
    private float padLeft, padRight;         // from the chip's ends to its texts
    private float camX, camY, camR;          // the camera in the window, dp (camR 0: no camera there)
    private boolean topCamera = true, fullScreen;

    private String time = "", title = "", eta = "";
    private int level = -1;
    private boolean plugged;

    private Bitmap art;                      // the song's cover; null: none, or not loaded yet
    private boolean music, songShown;        // a song is playing; the open card is the song's
    private float progress = -1, timerShare; // a download 0..1 (-1: none); what the countdown has left
    private String timer = "", song = "", artist = "";
    private float songAt = -1;
    private final Path note = new Path();

    private State want = State.HIDDEN;
    private float shown, open, bar;          // 0..1: visible, opened to the card, the progress bar
    private float sweep;                     // the light running along the bar while the card is open
    private ValueAnimator showing, opening, sweeping;

    FoxIslandView(Application app) {
        super(windowContext(app));
        context = getContext();
        wm = context.getSystemService(WindowManager.class);
        rim.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);   // the status bar says the same
        // A lightning bolt on a 1 x 1 board.
        bolt.moveTo(0.60f, 0.04f);
        bolt.lineTo(0.18f, 0.57f);
        bolt.lineTo(0.46f, 0.57f);
        bolt.lineTo(0.40f, 0.96f);
        bolt.lineTo(0.82f, 0.41f);
        bolt.lineTo(0.54f, 0.41f);
        bolt.close();
        // Two notes under one beam, for a song without a cover.
        note.addOval(new RectF(0.08f, 0.66f, 0.40f, 0.92f), Path.Direction.CW);
        note.addOval(new RectF(0.56f, 0.56f, 0.88f, 0.82f), Path.Direction.CW);
        note.addRect(0.31f, 0.20f, 0.40f, 0.80f, Path.Direction.CW);
        note.addRect(0.79f, 0.10f, 0.88f, 0.70f, Path.Direction.CW);
        note.moveTo(0.31f, 0.18f);
        note.lineTo(0.88f, 0.06f);
        note.lineTo(0.88f, 0.26f);
        note.lineTo(0.31f, 0.38f);
        note.close();
    }

    private static Context windowContext(Application app) {
        try {
            return app.createWindowContext(app.getSystemService(android.hardware.display.DisplayManager.class)
                    .getDisplay(0), WINDOW_TYPE, null);
        } catch (Throwable before11) {
            return app;
        }
    }

    void attach() {
        wm.addView(this, window());
        attached = true;
        setVisibility(INVISIBLE);
    }

    void detach() {
        for (ValueAnimator a : new ValueAnimator[]{showing, opening, sweeping}) if (a != null) a.cancel();
        if (attached) wm.removeViewImmediate(this);
        attached = false;
    }

    private WindowManager.LayoutParams window() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        dp = dm.density;
        width = Math.min(dm.widthPixels, dm.heightPixels) / dp;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                Math.round(width * dp), Math.round((CARD_H + 2 * GLOW + 24) * dp), WINDOW_TYPE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0);
        p.setTitle("SovereignIsland");
        p.windowAnimations = 0;
        // This window sits above the status bar but still wants to hear when an app hides it.
        try { WindowManager.LayoutParams.class.getField("receiveInsetsIgnoringZOrder").setBoolean(p, true); } catch (Throwable ignored) {}
        try { WindowManager.LayoutParams.class.getMethod("setTrustedOverlay").invoke(p); } catch (Throwable ignored) {}
        return p;
    }

    /** The screen turned or changed its size. */
    void measureScreen() {
        if (!attached) return;
        wm.updateViewLayout(this, window());
        requestApplyInsets();
        move();
        invalidate();
    }

    @Override public WindowInsets onApplyWindowInsets(WindowInsets in) {
        FoxIsland.guard("insets", () -> {
            if (Build.VERSION.SDK_INT >= 30) fullScreen = !in.isVisible(WindowInsets.Type.statusBars());
            camera(in.getDisplayCutout());
            move();
            invalidate();
        });
        return in;
    }

    private void camera(DisplayCutout cut) {
        camX = width / 2;
        camY = 26;
        camR = 0;
        topCamera = true;
        if (cut == null) return;
        Rect top = Build.VERSION.SDK_INT >= 29 ? cut.getBoundingRectTop() : new Rect();
        topCamera = !top.isEmpty();
        if (!topCamera) return;
        RectF hole = new RectF(top);
        // The path is the hole itself; the rectangle is often wider than it.
        Path path = Build.VERSION.SDK_INT >= 31 ? cut.getCutoutPath() : null;
        if (path != null && !path.isEmpty()) {
            RectF b = new RectF();
            path.computeBounds(b, true);
            if (RectF.intersects(b, hole)) hole = b;
        }
        camX = hole.centerX() / dp;
        camY = hole.top <= 0 ? Math.max(20, hole.bottom / dp / 2) : hole.centerY() / dp;
        camR = hole.width() / dp / 2;
    }

    void text(String time, int level, boolean plugged, String title, String eta) {
        if (time.equals(this.time) && level == this.level && plugged == this.plugged
                && title.equals(this.title) && eta.equals(this.eta)) return;
        this.time = time;
        this.level = level;
        this.plugged = plugged;
        this.title = title;
        this.eta = eta;
        if (open == 1) bar = share();
        invalidate();
    }

    /** What the chip carries besides the time and the battery. */
    void extras(Bitmap art, boolean music, float progress, String timer, float timerShare) {
        if (art == this.art && music == this.music && progress == this.progress && timer.equals(this.timer)) return;
        this.art = art;
        this.music = music;
        this.progress = progress;
        this.timer = timer;
        this.timerShare = timerShare;
        invalidate();
    }

    void song(String title, String artist, float at) {
        song = title;
        this.artist = artist;
        songAt = at;
        invalidate();
    }

    void state(State s) {
        want = s;
        // Which card it is stays put while the card closes.
        if (s == State.CARD || s == State.SONG) songShown = s == State.SONG;
        move();
    }

    // ---- moving ----

    private State now() {
        boolean landscape = context.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        return landscape || !topCamera || fullScreen ? State.HIDDEN : want;
    }

    private void move() {
        if (!attached) return;
        State s = now();
        // A window that isn't visible never hears that a full-screen app has closed, so
        // only the screen going off or the lock screen takes it away; else it is just empty.
        if (want != State.HIDDEN) setVisibility(VISIBLE);
        showing = glide(showing, shown, s == State.HIDDEN ? 0 : 1, 260, v -> {
            shown = v;
            if (v == 0 && want == State.HIDDEN) setVisibility(INVISIBLE);
        });
        boolean card = s == State.CARD || s == State.SONG;
        opening = glide(opening, open, card ? 1 : 0, card ? 520 : 380, v -> {
            open = v;
            bar = share() * Math.min(1, Math.max(0, v));
        });
        if (card && sweeping == null) {
            sweeping = ValueAnimator.ofFloat(0, 1);
            sweeping.setDuration(1500);
            sweeping.setRepeatCount(ValueAnimator.INFINITE);
            sweeping.setInterpolator(new LinearInterpolator());
            sweeping.addUpdateListener(a -> { sweep = (float) a.getAnimatedValue(); invalidate(); });
            sweeping.start();
        } else if (!card && sweeping != null) {
            sweeping.cancel();
            sweeping = null;
        }
    }

    private interface Set { void to(float v); }

    private ValueAnimator glide(ValueAnimator old, float from, float to, long ms, Set set) {
        if (old != null) {
            if (old.isRunning() && goal(old) == to) return old;
            old.cancel();
        }
        if (from == to) { set.to(to); return null; }
        ValueAnimator a = ValueAnimator.ofFloat(from, to);
        a.setDuration(ms);
        a.setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.25f, 1f));
        a.addUpdateListener(v -> { set.to((float) v.getAnimatedValue()); invalidate(); });
        goals.put(a, to);
        a.start();
        return a;
    }

    private final java.util.WeakHashMap<ValueAnimator, Float> goals = new java.util.WeakHashMap<>();

    private float goal(ValueAnimator a) { Float g = goals.get(a); return g == null ? Float.NaN : g; }

    // ---- drawing ----

    private float share() { return Math.max(0, Math.min(100, level)) / 100f; }

    @Override protected void onDraw(Canvas c) {
        if (shown <= 0) return;
        int saved = c.save();
        FoxIsland.guard("draw", () -> paint(c));
        c.restoreToCount(saved);
    }

    private static float mix(float a, float b, float t) { return a + (b - a) * t; }

    private static int alpha(int color, float a) {
        return Math.round((color >>> 24) * Math.max(0, Math.min(1, a))) << 24 | color & 0xFFFFFF;
    }

    private void paint(Canvas c) {
        c.scale(dp, dp);
        text.setTypeface(medium);
        text.setTextSize(14.5f);
        String percent = level < 0 ? "" : level + "%";
        // A countdown takes the battery's place; digits all measured alike, or the chip would twitch.
        float battery = timer.isEmpty() ? 11 + 5 + text.measureText(percent)
                : 14 + 5 + text.measureText(timer.replaceAll("[0-9]", "0"));
        float clock = text.measureText(time) + (progress >= 0 || music ? BADGE + 6 : 0);
        float half = Math.max(camR, 10) + GAP + Math.max(clock, battery) + SIDE;
        float cardW = Math.min(CARD_W, width - 20), h = mix(CHIP_H, CARD_H, open), top = Math.max(4, camY - CHIP_H / 2);
        float from = camX - half, to = camX + half;
        padLeft = padRight = SIDE;
        // A camera in the corner: it takes one end of the chip, with both texts beside it.
        float both = clock + 16 + battery + SIDE, eye = camR + GAP;
        if (from < 4) {
            from = Math.max(4, camX - eye);
            padLeft = camX + eye - from;
            to = camX + eye + both;
        } else if (to > width - 4) {
            to = Math.min(width - 4, camX + eye);
            padRight = to - (camX - eye);
            from = camX - eye - both;
        }
        pill.set(mix(from, (width - cardW) / 2, open), top, mix(to, (width + cardW) / 2, open), top + h);
        float r = Math.min(h / 2, mix(CHIP_H / 2, CARD_R, open));

        // Coming and going, it grows out of the camera.
        c.scale(mix(0.35f, 1, shown), mix(0.6f, 1, shown), camX, camY);

        // The fox-orange light under it.
        float strength = shown * mix(0.42f, 0.75f, open);
        glow.setColor(alpha(ORANGE, strength));
        glow.setMaskFilter(new BlurMaskFilter(mix(6, 13, open), BlurMaskFilter.Blur.NORMAL));
        box.set(pill);
        box.offset(0, mix(2.5f, 5, open));
        box.inset(mix(5, 8, open), 1);
        c.drawRoundRect(box, r, r, glow);

        fill.setShader(new LinearGradient(0, pill.top, 0, pill.bottom, 0xFF0B0B0E, 0xFF1A1A20, Shader.TileMode.CLAMP));
        fill.setAlpha(Math.round(255 * shown));
        c.drawRoundRect(pill, r, r, fill);

        rim.setStrokeWidth(1.1f);
        rim.setShader(new LinearGradient(0, pill.top, 0, pill.bottom,
                new int[]{alpha(ORANGE, 0.10f * shown), alpha(ORANGE, 0.45f * shown), alpha(EMBER, 0.95f * shown)},
                new float[]{0, 0.6f, 1}, Shader.TileMode.CLAMP));
        box.set(pill);
        box.inset(0.55f, 0.55f);
        c.drawRoundRect(box, r, r, rim);

        clip.reset();
        clip.addRoundRect(pill, r, r, Path.Direction.CW);
        c.clipPath(clip);
        float chip = shown * Math.max(0, 1 - open * 2.4f), card = shown * Math.max(0, open * 1.8f - 0.8f);
        if (chip > 0) chip(c, percent, chip);
        if (card > 0) if (songShown) song(c, card); else card(c, percent, card);
    }

    private void chip(Canvas c, String percent, float a) {
        float y = pill.top + CHIP_H / 2;
        text.setTypeface(medium);
        text.setTextSize(14.5f);
        text.setColor(alpha(WHITE, a));
        float base = y - (text.ascent() + text.descent()) / 2;
        text.setTextAlign(Paint.Align.LEFT);
        float x = pill.left + padLeft;
        if (progress >= 0) {
            ring(c, x + BADGE / 2, y, 7.6f, 3, progress, a);
            x += BADGE + 6;
        } else if (music) {
            cover(c, x, y - BADGE / 2, BADGE, BADGE / 2, a);
            x += BADGE + 6;
        }
        c.drawText(time, x, base, text);
        if (!timer.isEmpty()) {
            float from = pill.right - padRight - text.measureText(timer.replaceAll("[0-9]", "0"));
            ring(c, from - 5 - 7, y, 5.8f, 2.4f, timerShare, a);
            text.setColor(alpha(EMBER, a));
            c.drawText(timer, from, base, text);
            return;
        }
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(percent, pill.right - padRight, base, text);
        if (level >= 0) battery(c, pill.right - padRight - text.measureText(percent) - 5 - 11, y - 8, a);
    }

    private void ring(Canvas c, float x, float y, float r, float thick, float share, float a) {
        mark.setShader(null);
        mark.setStyle(Paint.Style.STROKE);
        mark.setStrokeCap(Paint.Cap.ROUND);
        mark.setStrokeWidth(thick);
        mark.setColor(alpha(WHITE, a * 0.2f));
        c.drawCircle(x, y, r, mark);
        mark.setColor(alpha(ORANGE, a));
        box.set(x - r, y - r, x + r, y + r);
        c.drawArc(box, -90, 360 * Math.max(0.01f, Math.min(1, share)), false, mark);
        mark.setStyle(Paint.Style.FILL);
    }

    /** The song's cover, or a note while there is none. */
    private void cover(Canvas c, float x, float y, float size, float round, float a) {
        box.set(x, y, x + size, y + size);
        if (art != null) {
            BitmapShader sh = new BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix fit = new Matrix();
            fit.setScale(size / art.getWidth(), size / art.getHeight());
            fit.postTranslate(x, y);
            sh.setLocalMatrix(fit);
            picture.setShader(sh);
            picture.setAlpha(Math.round(255 * Math.max(0, Math.min(1, a))));
            c.drawRoundRect(box, round, round, picture);
            return;
        }
        mark.setColor(WHITE);
        mark.setShader(new LinearGradient(x, y, x + size, y + size, alpha(ORANGE, a), alpha(0xFFB5400A, a), Shader.TileMode.CLAMP));
        c.drawRoundRect(box, round, round, mark);
        mark.setShader(null);
        mark.setColor(alpha(WHITE, a));
        int saved = c.save();
        c.translate(x + size * 0.24f, y + size * 0.24f);
        c.scale(size * 0.5f, size * 0.5f);
        c.drawPath(note, mark);
        c.restoreToCount(saved);
    }

    private void song(Canvas c, float a) {
        float left = pill.left + 16, right = pill.right - 20, size = 56, y = pill.top + 34;   // clear of the camera
        float breath = 0.5f + 0.5f * (float) Math.sin(sweep * Math.PI * 2);
        glow.setColor(alpha(ORANGE, a * mix(0.25f, 0.6f, breath)));
        glow.setMaskFilter(new BlurMaskFilter(9, BlurMaskFilter.Blur.NORMAL));
        box.set(left + 4, y + 4, left + size - 4, y + size);
        c.drawRoundRect(box, 14, 14, glow);
        cover(c, left, y, size, 14, a);

        // Four bars that move with the light.
        for (int i = 0; i < 4; i++) {
            float up = 5 + 11 * Math.abs((float) Math.sin(sweep * Math.PI * 2 + i * 1.7f));
            box.set(right - 21 + i * 6, y + 19 - up, right - 21 + i * 6 + 3, y + 19);
            mark.setColor(alpha(i % 2 == 0 ? ORANGE : EMBER, a));
            c.drawRoundRect(box, 1.5f, 1.5f, mark);
        }

        float x = left + size + 14, room = right - 32 - x;
        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(medium);
        text.setTextSize(16);
        text.setColor(alpha(WHITE, a));
        c.drawText(TextUtils.ellipsize(song, text, room, TextUtils.TruncateAt.END).toString(), x, artist.isEmpty() ? y + 24 : y + 16, text);
        text.setTypeface(Typeface.DEFAULT);
        text.setTextSize(13);
        text.setColor(alpha(SOFT, a));
        c.drawText(TextUtils.ellipsize(artist, text, right - x, TextUtils.TruncateAt.END).toString(), x, y + 34, text);
        if (songAt < 0) return;
        box.set(x, y + 46, right, y + 50);
        mark.setColor(alpha(WHITE, a * 0.15f));
        c.drawRoundRect(box, 2, 2, mark);
        box.right = x + Math.max(4, (right - x) * songAt);
        mark.setColor(alpha(ORANGE, a));
        c.drawRoundRect(box, 2, 2, mark);
    }

    /** A standing battery, 11 x 16, filled as far as it is charged. */
    private void battery(Canvas c, float x, float y, float a) {
        mark.setShader(null);
        mark.setColor(alpha(WHITE, a * 0.35f));
        box.set(x + 3.2f, y, x + 7.8f, y + 3);
        c.drawRoundRect(box, 1, 1, mark);
        box.set(x, y + 1.8f, x + 11, y + 16);
        c.drawRoundRect(box, 2.6f, 2.6f, mark);
        mark.setColor(alpha(plugged ? ORANGE : WHITE, a));
        int saved = c.save();
        c.clipRect(x, y + 16 - 14.2f * share(), x + 11, y + 16);
        c.drawRoundRect(box, 2.6f, 2.6f, mark);
        c.restoreToCount(saved);
        if (plugged) bolt(c, x + 0.8f, y + 4.2f, 9.4f, alpha(WHITE, a));
    }

    private void bolt(Canvas c, float x, float y, float size, int color) {
        mark.setShader(null);
        mark.setColor(color);
        int saved = c.save();
        c.translate(x, y);
        c.scale(size, size);
        c.drawPath(bolt, mark);
        c.restoreToCount(saved);
    }

    private void card(Canvas c, String percent, float a) {
        float left = pill.left + 20, right = pill.right - 20, y = pill.top + 52;
        float breath = 0.5f + 0.5f * (float) Math.sin(sweep * Math.PI * 2);

        glow.setColor(alpha(ORANGE, a * mix(0.35f, 0.7f, breath)));
        glow.setMaskFilter(new BlurMaskFilter(9, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(left + 17, y, 13, glow);
        bolt(c, left - 2, y - 19, 38, alpha(ORANGE, a));

        text.setTypeface(bold);
        text.setTextSize(33);
        text.setColor(alpha(WHITE, a));
        text.setTextAlign(Paint.Align.RIGHT);
        c.drawText(percent, right, y + 12, text);
        float room = right - text.measureText(percent) - 12 - (left + 46);

        text.setTextAlign(Paint.Align.LEFT);
        text.setTypeface(medium);
        text.setTextSize(17);
        c.drawText(fit(title, room), left + 46, eta.isEmpty() ? y + 6 : y - 1, text);
        if (!eta.isEmpty()) {
            text.setTypeface(Typeface.DEFAULT);
            text.setTextSize(13);
            text.setColor(alpha(SOFT, a));
            c.drawText(fit(eta, room), left + 46, y + 17, text);
        }

        float barTop = pill.top + 82, barH = 7;
        mark.setShader(null);
        mark.setColor(alpha(WHITE, a * 0.13f));
        box.set(left, barTop, right, barTop + barH);
        c.drawRoundRect(box, barH / 2, barH / 2, mark);
        float end = left + Math.max(barH, (right - left) * bar);
        box.right = end;
        mark.setColor(WHITE);   // the track's transparency would dim the light too
        mark.setShader(new LinearGradient(left, 0, right, 0, alpha(ORANGE, a), alpha(EMBER, a), Shader.TileMode.CLAMP));
        c.drawRoundRect(box, barH / 2, barH / 2, mark);
        float at = mix(left - 40, end + 40, sweep);
        mark.setShader(new LinearGradient(at - 26, 0, at + 26, 0,
                new int[]{0x00FFFFFF, alpha(WHITE, a * 0.6f), 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
        c.drawRoundRect(box, barH / 2, barH / 2, mark);
        mark.setShader(null);
    }

    /** Long translations get a little smaller first, then an ellipsis. */
    private String fit(String s, float room) {
        while (text.measureText(s) > room && text.getTextSize() > 11) text.setTextSize(text.getTextSize() - 0.5f);
        return TextUtils.ellipsize(s, text, room, TextUtils.TruncateAt.END).toString();
    }
}
