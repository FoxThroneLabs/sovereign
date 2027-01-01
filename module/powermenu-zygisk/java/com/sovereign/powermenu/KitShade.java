package com.sovereign.powermenu;

/*
 * What the Kitsune set draws on System UI's shade window (quick settings, notifications
 * and the lock screen live in it): gold rims on the tiles that are on, a gold light on the
 * brightness slider's thumb, petals under a tapped tile and beside a new notification, and
 * the gold line under the lock screen's date.
 *
 * It is one view on top of that window's own content, and lets every touch through. The
 * tiles are drawn with Compose, so their places and states come from the description
 * Android keeps for screen readers. Looked up only when the window redraws itself; rims
 * show once the tiles stand still, and go at once when they move.
 */

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityNodeProvider;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

final class KitShade extends View implements ViewTreeObserver.OnPreDrawListener {
    private static final String COMPOSE = "androidx.compose.ui.platform.AndroidComposeView", ROW = "ExpandableNotificationRow";
    private static final String[] DATES = {"date_smartspace_view_large", "date_smartspace_view", "bc_smartspace_view", "keyguard_slice_view", "miui_date", "oos_date", "text_date"};

    private final ViewGroup root;
    private final KitPaint paint;
    private final Method childId;
    boolean tiles, lock;                // which parts are on
    KitFinger finger;                   // dims with the lock screen's own fingerprint icon

    private static final class Tile { final Rect at = new Rect(); boolean on, whole, bright; int icon = -9999; long since; }
    private List<Tile> shown = new ArrayList<>(), seen = new ArrayList<>();
    private final Rect box = new Rect(), thumb = new Rect(), thumbSeen = new Rect();
    private boolean still, waiting;     // the tiles stand where [shown] says; settle is on its way
    private long thumbMoved, scanned;
    private final List<View> composed = new ArrayList<>();

    private boolean locked, behindLock, awake = true;   // locked: show the lock screen's part; behindLock: the plain fact
    private boolean panel;   // quick settings are open
    private long wokeAt, raised;
    private View date, icon;
    private boolean iconHere;           // this System UI has that icon; gone means another page is open (PIN)
    private final int[] spot = new int[2];
    private float ruleX, ruleY, ruleW, ruleA;
    private boolean ruleMid;

    private final List<KitPaint.Act> acts = new ArrayList<>();
    private final List<Long> since = new ArrayList<>();
    private final Path path = new Path();

    private KitShade(Context c, ViewGroup root) throws NoSuchMethodException {
        super(c);
        this.root = root;
        paint = new KitPaint(getResources().getDisplayMetrics().density);
        childId = AccessibilityNodeInfo.class.getMethod("getChildId", int.class);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    /** Puts the view on the shade window; null while System UI hasn't made that yet. */
    static KitShade attach() throws Exception {
        for (View v : windows()) {
            if (!(v instanceof ViewGroup) || !String.valueOf(((android.view.WindowManager.LayoutParams) v.getLayoutParams()).getTitle()).equals("NotificationShade")) continue;
            KitShade s = new KitShade(v.getContext(), (ViewGroup) v);
            s.root.addView(s, new FrameLayout.LayoutParams(-1, -1));
            s.getViewTreeObserver().addOnPreDrawListener(s);
            s.locked = s.behindLock = v.getContext().getSystemService(android.app.KeyguardManager.class).isKeyguardLocked();
            s.wokeAt = SystemClock.uptimeMillis();
            return s;
        }
        return null;
    }

    void detach() {
        removeCallbacks(settle);
        if (getViewTreeObserver().isAlive()) getViewTreeObserver().removeOnPreDrawListener(this);
        root.removeView(this);
    }

    @SuppressWarnings("unchecked")
    static List<View> windows() throws Exception {
        Class<?> g = Class.forName("android.view.WindowManagerGlobal");
        return (List<View>) g.getMethod("getWindowViews").invoke(g.getMethod("getInstance").invoke(null));
    }

    void play(KitPaint.Act a) {
        acts.add(a);
        since.add(SystemClock.uptimeMillis());
        invalidate();
    }

    void wake(boolean on, boolean locked, boolean lively) {
        awake = on;
        behindLock = locked;
        this.locked = on && locked;
        date = icon = null;
        wokeAt = SystemClock.uptimeMillis();
        if (on && locked && lock && lively) play(KitPaint.drift(root.getWidth(), root.getHeight()));
        invalidate();
    }

    void unlocked() {
        locked = behindLock = false;
        invalidate();
    }

    /** A notification has dropped in at the top. */
    void dropped() {
        View row = row(root);
        if (row == null) return;
        row.getLocationInWindow(spot);
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        float top = Math.max(spot[1], id == 0 ? paint.dp * 28 : getResources().getDimension(id) * 0.8f);
        play(KitPaint.beside(spot[0], spot[0] + row.getWidth(), top, top + Math.min(row.getHeight(), paint.dp * 150)));
    }

    private static View row(View v) {
        if (v.getVisibility() != VISIBLE) return null;
        if (v.getClass().getName().endsWith(ROW)) return v.getHeight() > 0 ? v : null;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View r = row(((ViewGroup) v).getChildAt(i));
            if (r != null) return r;
        }
        return null;
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        if (tiles && e.getActionMasked() == MotionEvent.ACTION_DOWN) Kitsune.guard("tiles", () -> {
            for (Tile t : still ? shown : seen) if (t.at.contains((int) e.getX(), (int) e.getY())) {
                play(KitPaint.bloom(e.getX(), e.getY()));
                break;
            }
        });
        return false;
    }

    // ---- Watching the window

    @Override public boolean onPreDraw() {
        long now = SystemClock.uptimeMillis();
        if (root.getChildAt(root.getChildCount() - 1) != this && now - raised > 400) {   // System UI added its panel after this, as it does while starting
            raised = now;
            post(this::bringToFront);
        }
        boolean look = tiles || behindLock, soon = now - scanned < (now - thumbMoved < 300 ? 0 : 50);
        if (look && soon && !waiting) {   // this may be the last frame: what it changed is looked at a moment later
            waiting = true;
            postDelayed(settle, 110);
        }
        if (look && !soon) Kitsune.guard("tiles", () -> {
            scanned = now;
            scan();
            if (!thumbSeen.equals(thumb)) {
                if (!thumb.isEmpty() && !thumbSeen.isEmpty() && thumb.top == thumbSeen.top) thumbMoved = now;
                thumb.set(thumbSeen);
                invalidate();
            }
            if (still && (moved() || now - thumbMoved < 300)) {
                still = false;
                invalidate();
            } else if (still) adopt(now);
            if (!still && !seen.isEmpty() && !waiting) {
                waiting = true;
                postDelayed(settle, 110);
            }
        });
        if (panel == seen.isEmpty()) {
            panel = !panel;
            invalidate();
        }
        if (locked && lock) Kitsune.guard("lock", this::followDate);
        if (finger != null) finger.veil(!behindLock ? 1 : Kitsune.readerInUse() && !panel ? iconAlpha() : 0);   // not over quick settings
        return true;
    }

    private final Runnable settle = new Runnable() {
        @Override public void run() {
            waiting = false;
            Kitsune.guard("tiles", () -> {
                if (!tiles && !behindLock || !isShown()) return;
                List<Tile> before = seen;
                scan();
                if (same(before, seen) && SystemClock.uptimeMillis() - thumbMoved > 300) {
                    if (!still) {
                        still = true;
                        shown = new ArrayList<>();
                    }
                    adopt(SystemClock.uptimeMillis());
                } else {
                    still = false;
                    invalidate();
                    if (!seen.isEmpty()) {
                        waiting = true;
                        postDelayed(this, 110);
                    }
                }
            });
        }
    };

    private static boolean same(List<Tile> a, List<Tile> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).at.equals(b.get(i).at)) return false;
        return true;
    }

    private boolean moved() { return !same(shown, seen); }

    /** Takes over the tiles' states; one that has just been switched on gets its rim with a little light. */
    private void adopt(long now) {
        boolean changed = shown.size() != seen.size();
        for (int i = 0; i < seen.size(); i++) {
            Tile s = seen.get(i), old = changed ? null : shown.get(i);
            s.since = old != null && old.on == s.on ? old.since : now;
            if (old == null || old.on != s.on || old.whole != s.whole) changed = true;
        }
        shown = seen;
        if (changed) invalidate();
    }

    private void scan() throws Exception {
        seen = new ArrayList<>();
        thumbSeen.setEmpty();
        if (!root.isShown() || root.getWindowVisibility() != VISIBLE) return;
        composed.clear();
        compose(root);
        for (View v : composed) {
            int from = seen.size();
            AccessibilityNodeProvider p = v.getAccessibilityNodeProvider();
            AccessibilityNodeInfo n = p == null ? null : p.createAccessibilityNodeInfo(AccessibilityNodeProvider.HOST_VIEW_ID);
            if (n != null) walk(p, n, 0, null);
            for (Tile t : seen.subList(from, seen.size())) t.bright = alpha(v) > 0.9f;   // not while the panel fades
        }
        // One that slides under the notifications is reported cut off, and then its icon no longer sits in its
        // middle. Other ROMs leave it where it is and let the notifications lie over it.
        List<Rect> over = seen.isEmpty() ? null : notes();
        for (Tile t : seen) {
            t.whole = t.bright && Math.abs(t.at.centerY() - t.icon) <= 3 && t.at.height() >= 36 * getResources().getDisplayMetrics().density;
            for (Rect n : over) t.whole &= n.top >= t.at.bottom - 2 || n.bottom <= t.at.top + 2 || n.right <= t.at.left || n.left >= t.at.right;
        }
    }

    /** Where notifications show now, on the screen. */
    private List<Rect> notes() {
        List<Rect> l = new ArrayList<>();
        int id = getResources().getIdentifier("notification_stack_scroller", "id", "com.android.systemui");
        View v = id == 0 ? null : root.findViewById(id);
        if (!(v instanceof ViewGroup) || alpha(v) < 0.05f) return l;
        for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View n = ((ViewGroup) v).getChildAt(i);
            if (n.getVisibility() != VISIBLE || n.getAlpha() < 0.05f || n.getHeight() == 0) continue;
            n.getLocationOnScreen(spot);
            l.add(new Rect(spot[0], spot[1], spot[0] + n.getWidth(), spot[1] + n.getHeight()));
        }
        return l;
    }

    private void compose(View v) {
        if (v == this || v.getVisibility() != VISIBLE || v.getAlpha() < 0.02f) return;
        if (v.getClass().getName().equals(COMPOSE)) composed.add(v);
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) compose(((ViewGroup) v).getChildAt(i));
    }

    private void walk(AccessibilityNodeProvider p, AccessibilityNodeInfo n, int depth, Tile in) throws Exception {
        String id = String.valueOf(n.getViewIdResourceName());
        id = id.substring(id.indexOf('/') + 1);
        if (!n.isVisibleToUser()) return;
        if (id.equals("qs_tile_large") || id.equals("qs_tile_small")) {
            in = new Tile();
            n.getBoundsInScreen(in.at);
            in.on = n.isChecked();
            seen.add(in);
        } else if (in != null && id.equals("qs_tile_toggle_target")) {   // only this part of a wide tile lights up
            n.getBoundsInScreen(in.at);
            in.on = n.isChecked();
        }
        if (in != null && id.equals("qs_tile_icon")) {
            n.getBoundsInScreen(box);
            if (!box.isEmpty()) in.icon = box.centerY();
            return;
        }
        if (depth > 40) return;
        for (int i = 0; i < n.getChildCount(); i++) {
            int child = (int) ((long) childId.invoke(n, i) >> 32);
            if (child == AccessibilityNodeProvider.HOST_VIEW_ID) continue;   // a plain view inside
            AccessibilityNodeInfo c = p.createAccessibilityNodeInfo(child);
            if (c == null) continue;
            if (id.equals("slider") && i == 0) c.getBoundsInScreen(thumbSeen);
            walk(p, c, depth + 1, in);
        }
    }

    // ---- The lock screen's date

    private void followDate() {
        if (date == null || !date.isAttachedToWindow()) date = find(DATES);
        float a = 0, rx = ruleX, ry = ruleY, rw = ruleW;
        View text = date == null ? null : text(date);
        if (text != null) {
            a = alpha(text);
            text.getLocationInWindow(spot);
            float w = ((TextView) text).getLayout() != null ? ((TextView) text).getLayout().getLineWidth(0) : text.getWidth();
            rw = w + paint.dp * 36;
            rx = spot[0] + text.getPaddingLeft();
            ry = spot[1] + text.getHeight() + paint.dp * 5;
            ruleMid = Math.abs(spot[0] + text.getWidth() / 2f - root.getWidth() / 2f) < paint.dp * 12;
            if (ruleMid) rx = spot[0] + text.getWidth() / 2f - rw / 2;
        }
        if (a != ruleA || rx != ruleX || ry != ruleY || rw != ruleW) {
            ruleA = a;
            ruleX = rx;
            ruleY = ry;
            ruleW = rw;
            invalidate();
        }
    }

    private View find(String... names) {
        for (String n : names) {
            int id = getResources().getIdentifier(n, "id", "com.android.systemui");
            View v = id == 0 ? null : visible(root, id);
            if (v != null && text(v) != null) return v;
        }
        return null;
    }

    private static View visible(View v, int id) {
        if (v.getVisibility() != VISIBLE) return null;
        if (v.getId() == id) return v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View r = visible(((ViewGroup) v).getChildAt(i), id);
            if (r != null) return r;
        }
        return null;
    }

    private static View text(View v) {
        if (v.getVisibility() != VISIBLE) return null;
        if (v instanceof TextView) return v.getWidth() > 0 && ((TextView) v).getText().length() > 2 ? v : null;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            View r = text(((ViewGroup) v).getChildAt(i));
            if (r != null) return r;
        }
        return null;
    }

    private static float alpha(View v) {
        float a = 1;
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) {
            if (((View) p).getVisibility() != VISIBLE) return 0;
            a *= ((View) p).getAlpha() * ((View) p).getTransitionAlpha();
        }
        return a;
    }

    /** How much of the lock screen's own fingerprint icon shows; 1 where there is none. */
    private float iconAlpha() {
        if (icon == null || !icon.isAttachedToWindow()) {
            int id = getResources().getIdentifier("device_entry_icon_view", "id", "com.android.systemui");
            icon = id == 0 ? null : root.findViewById(id);
            iconHere |= icon != null;
        }
        return icon != null ? alpha(icon) : iconHere ? 0 : 1;
    }

    // ---- Drawing

    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        boolean more = false;
        try {
            if (tiles && still) for (Tile t : shown) if (t.whole) {
                if (!t.on || t.at.isEmpty()) continue;
                float v = KitPaint.part(now - t.since, 0, 260), e = paint.dp * 1.4f, r = Math.min(t.at.width(), t.at.height()) * 0.285f;
                more |= v < 1;
                path.rewind();
                path.addRoundRect(t.at.left + e, t.at.top + e, t.at.right - e, t.at.bottom - e, r, r, Path.Direction.CW);
                paint.glowing(c, path, paint.dp * 1.3f, KitPaint.GOLD, 0.95f * v, paint.dp * KitPaint.mix(9, 2.2f, v));
            }
            if (tiles && !thumb.isEmpty() && (still || now - thumbMoved < 600)) {
                more |= now - thumbMoved < 600;   // the line comes back once the thumb rests
                float x = thumb.exactCenterX(), y = thumb.exactCenterY(), h = thumb.height() * 0.44f;
                paint.light(c, x, y, h * 1.25f, KitPaint.GOLD, 0.55f);
                path.rewind();
                path.moveTo(x, y - h);
                path.lineTo(x, y + h);
                if (now - thumbMoved > 200) paint.glowing(c, path, paint.dp * 3.4f, 0xFFFFF1D2, 1, paint.dp * 4);
            }
            if (lock && locked && awake && !panel) {
                float v = KitPaint.inOut(KitPaint.part(now - wokeAt, 180, 500));
                more |= v < 1;
                paint.rule(c, ruleX, ruleY, ruleW, v, ruleMid, ruleA * 0.95f);
            }
            for (int i = acts.size() - 1; i >= 0; i--)
                if (!acts.get(i).draw(c, paint, now - since.get(i))) {
                    acts.remove(i);
                    since.remove(i);
                }
        } catch (Throwable t) {
            Log.w(Kitsune.TAG, "drawing on the shade failed", t);
            tiles = lock = false;
            acts.clear();
            since.clear();
        }
        if (more || !acts.isEmpty()) postInvalidateOnAnimation();
    }
}
