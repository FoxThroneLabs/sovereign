package com.sovereign.powermenu;

/*
 * What the Sovereign Island can show besides the clock and the battery (see FoxIsland):
 *
 *   song      what is playing, from Android's media sessions
 *   progress  the newest download, copy or upload with a real progress bar in its notification
 *   timer     a running countdown, from the clock app's notification
 *
 * It listens only while the island is on: Android calls when something changes. All of it
 * stays inside System UI, which has these notifications and songs anyway; nothing is kept.
 */

import android.app.Application;
import android.app.Notification;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Shader;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.RemoteViews;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class FoxIslandFeed extends NotificationListenerService {
    static final class Song {
        String title = "", artist = "", pkg = "";
        Bitmap art;               // round corners are the view's work; at most ART px wide
        long length, position, at;
        float speed;

        /** 0..1, or -1 when the player doesn't say. */
        float share() {
            if (length <= 0 || position < 0) return -1;
            float now = position + (SystemClock.elapsedRealtime() - at) * speed;
            return Math.max(0, Math.min(1, now / length));
        }
    }

    private static final class Item {
        float progress = -1;      // 0..1, or -1: no progress bar
        long end, total;          // a countdown's end (elapsedRealtime) and its length; end 0: no countdown
    }

    private static final int ART = 192, EVERYONE = -1 /* UserHandle.USER_ALL */;
    private static final long PAUSE_MS = 1500;    // between two songs a player is briefly silent

    private final Application app;
    private final Handler main, worker;
    private final boolean wantSong, wantItems;
    private boolean on;

    private MediaSessionManager sessions;
    private MediaSessionManager.OnActiveSessionsChangedListener changed;
    private final Map<MediaController, MediaController.Callback> players = new LinkedHashMap<>();
    private Song song;
    private String lastSong;      // null until the first look, so switching the island on opens no card
    private Object artOf;

    private final LinkedHashMap<String, Item> items = new LinkedHashMap<>();
    private boolean listening;

    FoxIslandFeed(Application app, Handler main, Handler worker, boolean wantSong, boolean wantItems) {
        this.app = app;
        this.main = main;
        this.worker = worker;
        this.wantSong = wantSong;
        this.wantItems = wantItems;
    }

    void start() {
        on = true;
        if (wantSong) soft("songs", () -> {
            sessions = app.getSystemService(MediaSessionManager.class);
            changed = this::players;
            sessions.addOnActiveSessionsChangedListener(changed, null, main);
            players(sessions.getActiveSessions(null));
        });
        if (wantItems) soft("notifications", () -> {
            NotificationListenerService.class.getMethod("registerAsSystemService", Context.class, ComponentName.class, int.class)
                    .invoke(this, app, new ComponentName(app.getPackageName(), FoxIslandFeed.class.getName()), EVERYONE);
            listening = true;
        });
    }

    void stop() {
        on = false;
        main.removeCallbacks(silent);
        if (changed != null) soft("songs off", () -> sessions.removeOnActiveSessionsChangedListener(changed));
        for (Map.Entry<MediaController, MediaController.Callback> p : players.entrySet()) p.getKey().unregisterCallback(p.getValue());
        players.clear();
        if (listening) soft("notifications off", () ->
                NotificationListenerService.class.getMethod("unregisterAsSystemService").invoke(this));
        listening = false;
        items.clear();
        song = null;
    }

    /** One source failing leaves the rest of the island alone. */
    private static void soft(String where, FoxIsland.Step step) {
        try { step.run(); } catch (Throwable t) { android.util.Log.w(FoxIsland.TAG, where + ": skipped", t); }
    }

    // ---- the song ----

    Song song() { return song; }

    private void players(List<MediaController> now) {
        if (!on) return;
        for (Map.Entry<MediaController, MediaController.Callback> p : players.entrySet()) p.getKey().unregisterCallback(p.getValue());
        players.clear();
        if (now != null) for (MediaController c : now) {
            MediaController.Callback cb = new MediaController.Callback() {
                @Override public void onPlaybackStateChanged(PlaybackState s) { soft("song", () -> look()); }
                @Override public void onMetadataChanged(MediaMetadata m) { soft("song", () -> look()); }
            };
            c.registerCallback(cb, main);
            players.put(c, cb);
        }
        soft("song", this::look);
    }

    private static boolean playing(PlaybackState s) {
        if (s == null) return false;
        switch (s.getState()) {
            case PlaybackState.STATE_PLAYING: case PlaybackState.STATE_BUFFERING:
            case PlaybackState.STATE_SKIPPING_TO_NEXT: case PlaybackState.STATE_SKIPPING_TO_PREVIOUS:
            case PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM: return true;
            default: return false;
        }
    }

    private final Runnable silent = () -> { song = null; artOf = null; FoxIsland.fed(false); };

    private void look() {
        if (!on) return;
        MediaController c = null;
        for (MediaController p : players.keySet()) if (playing(p.getPlaybackState()) && p.getMetadata() != null) { c = p; break; }
        boolean first = lastSong == null;
        if (c == null) {
            if (first) lastSong = "";
            if (song != null) { main.removeCallbacks(silent); main.postDelayed(silent, PAUSE_MS); }
            return;
        }
        main.removeCallbacks(silent);
        MediaMetadata m = c.getMetadata();
        PlaybackState s = c.getPlaybackState();
        Song n = new Song();
        n.title = text(m, MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE);
        n.artist = text(m, MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        n.pkg = c.getPackageName();
        n.length = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        n.position = s.getPosition();
        n.at = s.getLastPositionUpdateTime();
        n.speed = s.getState() == PlaybackState.STATE_PLAYING ? s.getPlaybackSpeed() : 0;
        String key = n.pkg + '\n' + n.title + '\n' + n.artist;
        boolean another = !key.equals(lastSong);
        if (!another && song != null) n.art = song.art;
        song = n;
        lastSong = key;
        art(m, key);
        FoxIsland.fed(another && !first && !n.title.isEmpty());
    }

    private static String text(MediaMetadata m, String... keys) {
        for (String k : keys) { CharSequence t = m.getText(k); if (t != null && t.toString().trim().length() > 0) return t.toString().trim(); }
        return "";
    }

    /** A small square copy of the cover, made away from the main thread. */
    private void art(MediaMetadata m, String key) {
        Bitmap b = null;
        for (String k : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON})
            if (b == null) b = m.getBitmap(k);
        Object of = b == null ? null : key + '\n' + b.getGenerationId() + ' ' + b.getWidth();
        if (b == null || of.equals(artOf)) return;
        artOf = of;
        Bitmap cover = b;
        worker.post(() -> soft("cover", () -> {
            Bitmap soft = cover.getConfig() == Bitmap.Config.HARDWARE ? cover.copy(Bitmap.Config.ARGB_8888, false) : cover;
            int side = Math.min(soft.getWidth(), soft.getHeight()), out = Math.min(ART, side);
            Bitmap small = Bitmap.createBitmap(out, out, Bitmap.Config.ARGB_8888);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            BitmapShader sh = new BitmapShader(soft, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix fit = new Matrix();
            fit.setTranslate(-(soft.getWidth() - side) / 2f, -(soft.getHeight() - side) / 2f);
            fit.postScale(out / (float) side, out / (float) side);
            sh.setLocalMatrix(fit);
            p.setShader(sh);
            new Canvas(small).drawRect(0, 0, out, out, p);
            main.post(() -> {
                if (!on || song == null || !key.equals(lastSong)) return;
                song.art = small;
                FoxIsland.fed(false);
            });
        }));
    }

    // ---- downloads and timers ----

    @Override public void onListenerConnected() {
        worker.post(() -> soft("first look", () -> {
            StatusBarNotification[] all = getActiveNotifications();
            main.post(() -> {
                if (!on || all == null) return;
                for (StatusBarNotification n : all) soft("notification", () -> read(n));
                FoxIsland.fed(false);
            });
        }));
    }

    @Override public void onNotificationPosted(StatusBarNotification n) {
        if (on) soft("notification", () -> { if (read(n)) FoxIsland.fed(false); });
    }

    @Override public void onNotificationRemoved(StatusBarNotification n) {
        if (on && n != null && items.remove(n.getKey()) != null) FoxIsland.fed(false);
    }

    /** True when the island may have to change. */
    private boolean read(StatusBarNotification n) {
        Item was = items.get(n.getKey()), now = new Item();
        now.progress = progress(n.getNotification());
        long left = countdown(n);
        if (left > 0) {
            now.end = SystemClock.elapsedRealtime() + left;
            now.total = was != null && was.end > 0 && now.end <= was.end + 1500 ? Math.max(was.total, left) : left;
        }
        if (now.progress < 0 && now.end == 0) return items.remove(n.getKey()) != null;
        items.put(n.getKey(), now);   // an update keeps its place: the newest one stays last
        return true;
    }

    private static float progress(Notification n) {
        Bundle x = n.extras;
        if (x == null || (n.flags & Notification.FLAG_GROUP_SUMMARY) != 0 || x.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)) return -1;
        int at = x.getInt(Notification.EXTRA_PROGRESS), max = x.getInt(Notification.EXTRA_PROGRESS_MAX);
        // Android 16's own progress look keeps its length in pieces.
        ArrayList<Bundle> parts = max > 0 ? null : x.getParcelableArrayList("android.progressSegments");
        if (parts != null) for (Bundle p : parts) max += p.getInt("length");
        return max <= 0 || at >= max ? -1 : Math.max(0, at) / (float) max;
    }

    /** Milliseconds a running countdown still has; 0 when there is none. */
    private long countdown(StatusBarNotification s) {
        Notification n = s.getNotification();
        Bundle x = n.extras;
        if (x != null && x.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && x.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
            return Math.max(0, n.when - System.currentTimeMillis());
        // Clock apps draw their own notification; the running clock is a view in it.
        RemoteViews own = n.contentView != null ? n.contentView : n.bigContentView;
        if (own == null || !s.getPackageName().contains("clock")) return 0;
        Chronometer c = find(own.apply(app, new FrameLayout(app)));
        if (c == null || !c.isCountDown() || !started(c)) return 0;
        return Math.max(0, c.getBase() - SystemClock.elapsedRealtime());
    }

    private static Chronometer find(View v) {
        if (v instanceof Chronometer) return (Chronometer) v;
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) {
            Chronometer c = find(((ViewGroup) v).getChildAt(i));
            if (c != null) return c;
        }
        return null;
    }

    private static boolean started(Chronometer c) {
        try {
            Field f = Chronometer.class.getDeclaredField("mStarted");
            f.setAccessible(true);
            return f.getBoolean(c);
        } catch (ReflectiveOperationException e) {
            return true;
        }
    }

    /** The newest progress, 0..1, or -1. */
    float progress() {
        float p = -1;
        for (Item i : items.values()) if (i.progress >= 0) p = i.progress;
        return p;
    }

    /** The countdown that ends first: {milliseconds left, length}; null when none runs. */
    long[] timer() {
        long now = SystemClock.elapsedRealtime();
        Item next = null;
        for (Item i : items.values()) if (i.end > now && (next == null || i.end < next.end)) next = i;
        return next == null ? null : new long[]{next.end - now, next.total};
    }
}
