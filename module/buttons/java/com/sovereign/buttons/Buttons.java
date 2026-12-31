package com.sovereign.buttons;

/*
 * Buttons — gives a long press or a double press of the volume buttons another job.
 * Runs as root on its own (app_process), started by Sovereign's boot script.
 *
 * It only listens: the kernel's key events are read without taking them away from
 * Android, so the buttons keep working whatever happens to this program. A press counts
 * as long after LONG_MS; two short ones within GAP_MS count as double.
 *
 * So that a long press doesn't also change the volume, it registers Android's own
 * volume-key long-press listener (Android then waits for the button to come up before it
 * changes the volume, and drops the listener when this program ends). What still moved,
 * a double press or a press with the screen off, is put back.
 *
 * Nothing happens during calls, while an alarm rings, or when another button is held
 * (screenshot, restart, accessibility shortcut).
 *
 * Arguments: the folder with keys.conf. Lines: "up_long torch", "down_double app:<package>",
 * "screen_off 0".
 */

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.app.KeyguardManager;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.KeyEvent;

import java.io.BufferedReader;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class Buttons {
    private static final String TAG = "SovereignButtons";
    private static final int DOWN = 114, UP = 115, POWER = 116, LETTER_A = 30;   // Linux key codes
    private static final long LONG_MS = 450, GAP_MS = 250;
    private static final int[] STREAMS = {AudioManager.STREAM_MUSIC, AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_ALARM, AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_SYSTEM};

    private static Context context;
    private static AudioManager audio;
    private static PowerManager power;
    private static Handler keys, work;
    private static File dir;
    private static final Map<String, String> conf = new HashMap<>();
    private static final Key up = new Key("up"), down = new Key("down");
    private static boolean otherHeld;
    private static PowerManager.WakeLock awake;
    private static volatile String torchId;
    private static volatile boolean torchOn;

    private static final class Key {
        final String name;
        boolean held, second, fired, spoilt;
        long lastUp;
        int[] before;
        Key(String name) { this.name = name; }
        String job(String how) { String j = conf.get(name + "_" + how); return j == null || j.equals("none") ? null : j; }
        final Runnable whenLong = () -> {
            String job = job("long");
            if (held && !spoilt && job != null && allowed()) { fired = true; run(job); }
        };
    }

    public static void main(String[] args) {
        try {
            dir = new File(args[0]);
            read(new File(dir, "keys.conf"));
            Looper.prepareMainLooper();
            Class<?> at = Class.forName("android.app.ActivityThread");
            // Media sessions live in an updatable part of Android that apps get set up for them.
            try { at.getMethod("initializeMainlineModules").invoke(null); } catch (ReflectiveOperationException before12) { Log.i(TAG, "no mainline set-up"); }
            Object thread = at.getMethod("systemMain").invoke(null);
            context = (Context) at.getMethod("getSystemContext").invoke(thread);
            audio = context.getSystemService(AudioManager.class);
            power = context.getSystemService(PowerManager.class);
            keys = thread("sov-keys");
            work = thread("sov-work");
            try {
                awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sovereign:buttons");
                awake.setReferenceCounted(false);
            } catch (RuntimeException e) { Log.w(TAG, "no wake lock", e); }

            List<File> devices = devices();
            if (devices.isEmpty()) { say("nobuttons"); System.exit(3); }
            boolean quiet = holdVolume();
            watchTorch();
            for (File f : devices) listen(f);
            // When Android itself restarts, everything above is cut off: end, and be started anew.
            Object activity = Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "activity");
            ((android.os.IBinder) activity).linkToDeath(() -> Runtime.getRuntime().halt(5), 0);
            write("pid", String.valueOf(Process.myPid()));
            say(quiet ? "ok" : "ok noquiet");
            Log.i(TAG, "listening on " + devices + (quiet ? "" : ", without Android's long-press listener"));
            Looper.loop();
        } catch (Throwable t) {
            Log.e(TAG, "can't start", t);
            say("failed " + t);
            System.exit(4);
        }
    }

    private static Handler thread(String name) {
        HandlerThread t = new HandlerThread(name);
        t.start();
        return new Handler(t.getLooper());
    }

    private static void read(File f) throws Exception {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            for (String l; (l = r.readLine()) != null; ) {
                int s = l.indexOf(' ');
                if (s > 0) conf.put(l.substring(0, s), l.substring(s + 1).trim());
            }
        }
    }

    private static void write(String name, String text) {
        try (FileWriter w = new FileWriter(new File(dir, name))) { w.write(text + "\n"); } catch (Exception e) { Log.w(TAG, name, e); }
    }

    private static void say(String state) { if (dir != null) write("state", state); }

    // ---- the buttons ----

    /** Input devices with a volume button, keyboards left out. */
    private static List<File> devices() throws Exception {
        List<File> out = new ArrayList<>();
        String event = null;
        try (BufferedReader r = new BufferedReader(new FileReader("/proc/bus/input/devices"))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.startsWith("I:")) event = null;
                if (l.startsWith("H:")) for (String h : l.substring(l.indexOf('=') + 1).trim().split(" ")) if (h.startsWith("event")) event = h;
                if (l.startsWith("B: KEY=") && event != null) {
                    String[] w = l.substring(7).trim().split(" ");
                    if ((bit(w, UP) || bit(w, DOWN)) && !bit(w, LETTER_A)) out.add(new File("/dev/input", event));
                }
            }
        }
        return out;
    }

    /** The kernel prints the key bits as words, the highest first. */
    private static boolean bit(String[] words, int key) {
        int size = Process.is64Bit() ? 64 : 32, i = words.length - 1 - key / size;
        return i >= 0 && (Long.parseUnsignedLong(words[i], 16) >>> (key % size) & 1) == 1;
    }

    private static void listen(File f) {
        Thread t = new Thread(() -> {
            int head = Process.is64Bit() ? 16 : 8;   // struct timeval, then type, code, value
            byte[] b = new byte[head + 8];
            ByteBuffer e = ByteBuffer.wrap(b).order(ByteOrder.nativeOrder());
            try (DataInputStream in = new DataInputStream(new FileInputStream(f))) {
                while (true) {
                    in.readFully(b);
                    int type = e.getShort(head), code = e.getShort(head + 2), value = e.getInt(head + 4);
                    if (type != 1 || value == 2) continue;   // keys only, no repeats
                    long at = SystemClock.uptimeMillis();
                    boolean pressed = value == 1;
                    if (code == UP || code == DOWN) keys.post(() -> guard(() -> pressed(code == UP ? up : down, pressed, at)));
                    else if (code == POWER) keys.post(() -> { otherHeld = pressed; if (pressed) { spoil(up); spoil(down); } });
                }
            } catch (Exception gone) {
                Log.w(TAG, f + " is gone", gone);
            }
        }, "sov-" + f.getName());
        t.start();
    }

    private static void spoil(Key k) { k.spoilt = true; k.lastUp = 0; }

    private static void pressed(Key k, boolean isDown, long at) {
        Key other = k == up ? down : up;
        if (isDown) {
            k.held = true;
            k.fired = false;
            k.spoilt = otherHeld || other.held;
            if (other.held) spoil(other);
            k.second = !k.spoilt && k.lastUp > 0 && at - k.lastUp <= GAP_MS;
            if (!k.second) k.before = volumes();
            if (awake != null) try { awake.acquire(3000); } catch (RuntimeException ignored) {}
            keys.postAtTime(k.whenLong, at + LONG_MS);
            return;
        }
        k.held = false;
        keys.removeCallbacks(k.whenLong);
        String twice = k.job("double");
        if (k.fired) {
            k.lastUp = 0;
            putBack(k);
        } else if (k.second && !k.spoilt && twice != null && allowed()) {
            k.lastUp = 0;
            run(twice);
            putBack(k);
        } else {
            k.lastUp = k.spoilt ? 0 : at;
        }
    }

    private static boolean allowed() {
        if (audio.getMode() != AudioManager.MODE_NORMAL) return false;
        if ("0".equals(conf.get("screen_off")) && !power.isInteractive()) return false;
        for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations())
            if (c.getAudioAttributes().getUsage() == AudioAttributes.USAGE_ALARM) return false;
        return true;
    }

    // ---- the volume stays where it was ----

    private static int[] volumes() {
        int[] v = new int[STREAMS.length];
        for (int i = 0; i < v.length; i++) try { v[i] = audio.getStreamVolume(STREAMS[i]); } catch (RuntimeException e) { v[i] = -1; }
        return v;
    }

    private static void putBack(Key k) {
        int[] was = k.before;
        if (was == null) return;
        // Android changes the volume when the button comes up; let it finish first.
        for (long wait : new long[]{80, 350}) keys.postDelayed(() -> guard(() -> {
            if (up.held || down.held) return;
            int[] now = volumes();
            for (int i = 0; i < was.length; i++)
                if (was[i] >= 0 && now[i] != was[i]) audio.setStreamVolume(STREAMS[i], was[i], 0);
        }), wait);
    }

    /** Android's own long-press listener; true when Android took it. */
    private static boolean holdVolume() {
        try {
            Object sessions = context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            Class<?> type = Class.forName("android.media.session.MediaSessionManager$OnVolumeKeyLongPressListener");
            Object listener = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
                switch (m.getName()) {
                    case "equals": return a[0] == p;
                    case "hashCode": return System.identityHashCode(p);
                    case "toString": return TAG;
                    default: guard(() -> held((KeyEvent) a[0])); return null;
                }
            });
            Class.forName("android.media.session.MediaSessionManager")
                    .getMethod("setOnVolumeKeyLongPressListener", type, Handler.class).invoke(sessions, listener, work);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Android didn't take the long-press listener", t);
            return false;
        }
    }

    /** A held button without a long-press job changes the volume step by step, as always. */
    private static void held(KeyEvent e) {
        boolean isUp = e.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP;
        if (e.getAction() != KeyEvent.ACTION_DOWN || (isUp ? up : down).job("long") != null) return;
        audio.adjustSuggestedStreamVolume(isUp ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER,
                AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI);
    }

    // ---- the jobs ----

    private static void run(String job) {
        Log.i(TAG, "job: " + job);
        work.post(() -> {
            guard(() -> { Vibrator v = context.getSystemService(Vibrator.class); if (v != null) v.vibrate(VibrationEffect.createOneShot(25, 160)); });
            guard(() -> {
                int colon = job.indexOf(':');
                String what = colon < 0 ? job : job.substring(0, colon), of = colon < 0 ? "" : job.substring(colon + 1);
                switch (what) {
                    case "torch": torch(); break;
                    case "next": media(KeyEvent.KEYCODE_MEDIA_NEXT); break;
                    case "previous": media(KeyEvent.KEYCODE_MEDIA_PREVIOUS); break;
                    case "play": media(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); break;
                    case "ringer": audio.setRingerMode(audio.getRingerMode() == AudioManager.RINGER_MODE_NORMAL
                            ? AudioManager.RINGER_MODE_VIBRATE : AudioManager.RINGER_MODE_NORMAL); break;
                    case "screenshot": sh("input", "keyevent", "120"); break;
                    case "camera": sh("am", "start", "-a", context.getSystemService(KeyguardManager.class).isKeyguardLocked()
                            ? "android.media.action.STILL_IMAGE_CAMERA_SECURE" : "android.media.action.STILL_IMAGE_CAMERA"); break;
                    case "app": app(of); break;
                    case "script": sh("sh", "/data/adb/sovereign/scripts/.run.sh", of); break;
                    default: Log.w(TAG, "unknown job " + job);
                }
            });
        });
    }

    private static void media(int code) {
        long now = SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0));
    }

    private static void app(String pkg) throws Exception {
        Intent i = context.getPackageManager().getLaunchIntentForPackage(pkg);
        ComponentName c = i == null ? null : i.getComponent();
        if (c == null) { Log.w(TAG, pkg + " can't be opened"); return; }
        sh("am", "start", "--user", "current", "-a", Intent.ACTION_MAIN, "-c", Intent.CATEGORY_LAUNCHER, "-n", c.flattenToString());
    }

    private static void sh(String... command) throws Exception {
        new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(new File("/dev/null")).start();
    }

    private static void watchTorch() {
        guard(() -> {
            CameraManager cm = context.getSystemService(CameraManager.class);
            for (String id : cm.getCameraIdList()) {
                CameraCharacteristics c = cm.getCameraCharacteristics(id);
                Integer facing = c.get(CameraCharacteristics.LENS_FACING);
                if (!Boolean.TRUE.equals(c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) continue;
                if (torchId == null || facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) torchId = id;
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_BACK) break;
            }
            cm.registerTorchCallback(new CameraManager.TorchCallback() {
                @Override public void onTorchModeChanged(String id, boolean on) { if (id.equals(torchId)) torchOn = on; }
            }, work);
        });
    }

    private static void torch() throws Exception {
        if (torchId == null) watchTorch();   // the camera service may not have been up yet
        if (torchId == null) { Log.w(TAG, "no flashlight"); return; }
        context.getSystemService(CameraManager.class).setTorchMode(torchId, !torchOn);
    }

    private interface Step { void go() throws Exception; }

    private static void guard(Step s) {
        try { s.go(); } catch (Throwable t) { Log.w(TAG, "skipped", t); }
    }
}
