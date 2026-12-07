package com.snapremap;

import android.hardware.input.InputManager;
import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Process;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Runs inside a Shizuku user service, i.e. as the shell user (uid 2000), which is in the
 * "input" group and may read /dev/input. ColorOS consumes the Snap Key in the window manager
 * policy before apps or accessibility services can see it, so the raw evdev device is the
 * only place a third-party app can catch it. With "block" on, the device is grabbed
 * (EVIOCGRAB) so the system stops receiving the key entirely.
 */
public class RemapService extends IRemapService.Stub {

    private static final String TAG = "SnapRemap";
    private static final String PKG = BuildConfig.APPLICATION_ID;

    private static final int EV_KEY = 0x01;
    private static final int BTN_TRIGGER_HAPPY32 = 0x2df;
    private static final int EVIOCGRAB = 0x40044590;
    private static final String FALLBACK_DEVICE = "/dev/input/event0";

    // struct input_event is { timeval; u16 type; u16 code; s32 value; }, timeval is 16 bytes on 64-bit.
    private static final int TIME_SIZE = Process.is64Bit() ? 16 : 8;
    private static final int EVENT_SIZE = TIME_SIZE + 8;

    private static final File CONFIG_FILE = new File("/data/local/tmp/snapremap/config.json");
    private static final File JOURNAL = new File("/data/local/tmp/snapremap/events.log");

    // A release followed by a press within this window is contact chatter, not a second tap.
    // Chatter of 33 ms has been seen; deliberate double clicks leave gaps of 100 ms and more.
    private static final long DEBOUNCE_MS = 60;

    // Actions that need the screen on. Apps and links also ask to unlock, the camera doesn't.
    private static final Set<String> WAKES_SCREEN = new HashSet<>(
            Arrays.asList("app", "url", "notifications", "quick_settings"));
    private static final String UNLOCK = "; cmd window dismiss-keyguard";

    private final ScheduledExecutorService gestures = Executors.newSingleThreadScheduledExecutor();
    private final ExecutorService runner = Executors.newCachedThreadPool();

    private static volatile Object windowManager;

    private volatile JSONObject config;
    private volatile String cameraComponent;
    private volatile boolean running = true;
    private volatile boolean reopen;
    private long lastInstallCheck; // reader thread only

    private volatile String device = "";
    private volatile boolean grabbed;
    private volatile String grabError = "";
    private volatile String deviceError = "";
    private volatile String lastGesture = "";
    private volatile String lastAction = "";
    private volatile long lastGestureAt;
    private volatile String lastError = "";
    private volatile int presses;

    // Gesture state, only touched on the gestures executor. Times are the kernel's event
    // timestamps (wall clock, ms), so a late wake-up doesn't change how a press is read.
    private boolean down;
    private long downAt;
    private long upAt; // a release still inside the bounce window, or 0
    private long lastReleaseAt;
    private boolean holdFired;
    private int taps;
    private ScheduledFuture<?> holdTask;
    private ScheduledFuture<?> clickTask;
    private ScheduledFuture<?> releaseTask;
    private ScheduledFuture<?> awakeTask;
    private final WakeLock wakeLock = new WakeLock();
    private final SimpleDateFormat journalTime = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    public RemapService() {
        config = loadConfig();
        runner.execute(() -> exec("cmd notification allow_dnd " + PKG));
        runner.execute(() -> {
            cameraComponent = resolveCamera();
            Log.i(TAG, "camera: " + cameraComponent + ", locked=" + isKeyguardLocked());
        });
        new Thread(this::readLoop, "snap-reader").start();
        Log.i(TAG, "service started, uid=" + Process.myUid());
    }

    @Override
    public void destroy() {
        running = false;
        System.exit(0);
    }

    @Override
    public void exit() {
        destroy();
    }

    @Override
    public void applyConfig(String json) {
        try {
            JSONObject next = new JSONObject(json);
            JSONObject prev = config;
            config = next;
            if (next.optBoolean("enabled", true) != prev.optBoolean("enabled", true)
                    || next.optBoolean("block", true) != prev.optBoolean("block", true)) {
                reopen = true;
            }
            saveConfig(json);
        } catch (JSONException e) {
            Log.w(TAG, "bad config", e);
        }
    }

    @Override
    public String getConfig() {
        return config.toString();
    }

    @Override
    public String getStatus() {
        try {
            return new JSONObject()
                    .put("enabled", config.optBoolean("enabled", true))
                    .put("block", config.optBoolean("block", true))
                    .put("device", device)
                    .put("grabbed", grabbed)
                    .put("grabError", grabError)
                    .put("deviceError", deviceError)
                    .put("lastGesture", lastGesture)
                    .put("lastAction", lastAction)
                    .put("lastGestureAt", lastGestureAt)
                    .put("lastError", lastError)
                    .put("presses", presses)
                    .put("uid", Process.myUid())
                    .toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    // ---- Reading the key ----------------------------------------------------------------

    private void readLoop() {
        while (running) {
            if (!config.optBoolean("enabled", true)) {
                device = "";
                reopen = false;
                exitIfUninstalled();
                sleep(500);
                continue;
            }
            FileDescriptor fd = null;
            try {
                String path = findDevice();
                fd = Os.open(path, OsConstants.O_RDONLY | OsConstants.O_CLOEXEC, 0);
                reopen = false;
                grabbed = false;
                grabError = "";
                if (config.optBoolean("block", true)) {
                    try {
                        grab(fd);
                        grabbed = true;
                    } catch (Throwable e) {
                        grabError = describe(e);
                        Log.w(TAG, "grab failed", e);
                    }
                }
                device = path;
                deviceError = "";
                String listening = "listening on " + path + ", grabbed=" + grabbed;
                Log.i(TAG, listening);
                gestures.execute(() -> journal(listening));

                byte[] buf = new byte[EVENT_SIZE * 32];
                StructPollfd pfd = new StructPollfd();
                pfd.fd = fd;
                pfd.events = (short) OsConstants.POLLIN;
                StructPollfd[] fds = {pfd};
                while (running && !reopen) {
                    int ready;
                    try {
                        ready = Os.poll(fds, 500);
                    } catch (ErrnoException e) {
                        if (e.errno == OsConstants.EINTR) continue;
                        throw e;
                    }
                    if (ready <= 0) {
                        exitIfUninstalled();
                        continue;
                    }
                    if ((pfd.revents & (OsConstants.POLLERR | OsConstants.POLLHUP | OsConstants.POLLNVAL)) != 0) {
                        throw new IllegalStateException("input device went away");
                    }
                    int n = Os.read(fd, buf, 0, buf.length);
                    for (int off = 0; off + EVENT_SIZE <= n; off += EVENT_SIZE) {
                        int p = off + TIME_SIZE;
                        int type = u16(buf, p);
                        int code = u16(buf, p + 2);
                        int value = s32(buf, p + 4);
                        if (type != EV_KEY || code != BTN_TRIGGER_HAPPY32 || value > 1) continue;
                        long at = TIME_SIZE == 16
                                ? s64(buf, off) * 1000 + s64(buf, off + 8) / 1000
                                : s32(buf, off) * 1000L + s32(buf, off + 4) / 1000;
                        gestures.execute(() -> onKey(value == 1, at));
                    }
                }
            } catch (Throwable e) {
                deviceError = describe(e);
                Log.w(TAG, "reader failed", e);
                sleep(2000);
            } finally {
                grabbed = false;
                if (fd != null) {
                    try {
                        Os.close(fd);
                    } catch (ErrnoException ignored) {
                    }
                }
            }
        }
    }

    /**
     * Quits once the app is uninstalled. Shizuku doesn't always stop the service then, and a
     * leftover service would keep the key grabbed, so it would do nothing until a restart.
     */
    private void exitIfUninstalled() {
        long now = SystemClock.elapsedRealtime();
        if (now - lastInstallCheck < 60_000) return;
        lastInstallCheck = now;
        // `pm path` prints nothing and exits with 1 for a package that isn't installed.
        if (exec("pm path " + PKG).trim().equals("exit 1:")) {
            Log.i(TAG, "app uninstalled, exiting");
            System.exit(0);
        }
    }

    /** Finds the evdev node that reports BTN_TRIGGER_HAPPY32 (the Snap Key). */
    private static String findDevice() {
        String current = null;
        for (String line : exec("getevent -lp").split("\n")) {
            line = line.trim();
            if (line.startsWith("add device")) {
                int i = line.indexOf("/dev/input/");
                current = i >= 0 ? line.substring(i).trim() : null;
            } else if (current != null && line.contains("BTN_TRIGGER_HAPPY32")) {
                return current;
            }
        }
        return FALLBACK_DEVICE;
    }

    /** EVIOCGRAB through libcore's ioctl, since there is no public ioctl API. */
    private static void grab(FileDescriptor fd) throws Exception {
        Object os = Class.forName("libcore.io.Libcore").getField("os").get(null);
        try {
            os.getClass().getMethod("ioctlInt", FileDescriptor.class, int.class).invoke(os, fd, EVIOCGRAB);
        } catch (NoSuchMethodException e) {
            Class<?> ref = Class.forName("android.system.Int32Ref");
            Object arg = ref.getConstructor(int.class).newInstance(1);
            os.getClass().getMethod("ioctlInt", FileDescriptor.class, int.class, ref).invoke(os, fd, EVIOCGRAB, arg);
        }
    }

    // ---- Gestures -----------------------------------------------------------------------

    private void onKey(boolean pressed, long at) {
        journal((pressed ? "down" : "up  ") + " (seen " + (System.currentTimeMillis() - at) + " ms late)");
        if (pressed) onDown(at);
        else onUp(at);
    }

    private void onDown(long at) {
        // Nothing holds the phone awake for us once the key is grabbed, so hold a wake lock
        // until the gesture is decided; otherwise the timers below stall while it sleeps.
        keepAwake(30_000);
        if (upAt != 0 && at - upAt < DEBOUNCE_MS) {
            // The key contact chattered: that release wasn't real and the key is still down.
            journal("bounce: ignored a " + (at - upAt) + " ms release");
            cancel(releaseTask);
            upAt = 0;
            scheduleHold();
            return;
        }
        if (upAt != 0) {
            // Release and press arrived together after a late wake-up; settle the release first.
            cancel(releaseTask);
            release(upAt);
        }
        if (down) return;
        if (clickTask != null && !clickTask.isDone()) {
            cancel(clickTask);
            if (at - lastReleaseAt > doubleMs()) {
                // The pause was long enough for a click; we only learn about it now.
                taps = 0;
                fire("click");
            }
        }
        presses++;
        down = true;
        downAt = at;
        holdFired = false;
        scheduleHold();
    }

    private void onUp(long at) {
        if (!down || upAt != 0) return;
        // Wait out the bounce window before treating this as a release.
        upAt = at;
        releaseTask = gestures.schedule(() -> release(at), delayUntil(at + DEBOUNCE_MS), TimeUnit.MILLISECONDS);
    }

    private void release(long at) {
        upAt = 0;
        down = false;
        cancel(holdTask);
        keepAwake(doubleMs() + 2000);
        if (holdFired) return;
        if (!isNone("hold") && at - downAt >= holdMs()) {
            // Held long enough, but the hold timer didn't get to run in time.
            journal("hold recognized on release (" + (at - downAt) + " ms)");
            holdFired = true;
            taps = 0;
            fire("hold");
            return;
        }
        taps++;
        lastReleaseAt = at;
        if (taps >= 2) {
            taps = 0;
            fire("double");
        } else if (isNone("double")) {
            taps = 0;
            fire("click");
        } else {
            clickTask = gestures.schedule(() -> {
                taps = 0;
                fire("click");
            }, delayUntil(at + doubleMs()), TimeUnit.MILLISECONDS);
        }
    }

    private void scheduleHold() {
        cancel(holdTask);
        if (holdFired || isNone("hold")) return;
        holdTask = gestures.schedule(() -> {
            if (!down || holdFired) return;
            // Released just before the threshold and waiting out the bounce window: not a hold.
            if (upAt != 0 && upAt - downAt < holdMs()) return;
            holdFired = true;
            taps = 0;
            fire("hold");
        }, delayUntil(downAt + holdMs()), TimeUnit.MILLISECONDS);
    }

    private int holdMs() {
        return config.optInt("holdMs", Prefs.DEFAULT_HOLD_MS);
    }

    private int doubleMs() {
        return config.optInt("doubleMs", Prefs.DEFAULT_DOUBLE_MS);
    }

    private static long delayUntil(long at) {
        return Math.max(0, at - System.currentTimeMillis());
    }

    private void keepAwake(long ms) {
        wakeLock.acquire();
        cancel(awakeTask);
        awakeTask = gestures.schedule(wakeLock::release, ms, TimeUnit.MILLISECONDS);
    }

    /** Appends to a small on-phone log of key events, for tracking down misread presses. */
    private void journal(String line) {
        try {
            if (JOURNAL.length() > 256 * 1024) JOURNAL.renameTo(new File(JOURNAL.getParent(), "events.old.log"));
            try (FileWriter w = new FileWriter(JOURNAL, true)) {
                w.write(journalTime.format(new Date()) + "  " + line + "\n");
            }
        } catch (IOException ignored) {
        }
    }

    private boolean isNone(String gesture) {
        JSONObject g = config.optJSONObject(gesture);
        return g == null || "none".equals(g.optString("action", "none"));
    }

    private void fire(String gesture) {
        JSONObject g = config.optJSONObject(gesture);
        String action = g == null ? "none" : g.optString("action", "none");
        String param = g == null ? "" : g.optString("param", "");
        String label = g == null ? "" : g.optString("label", "");
        lastGesture = gesture;
        lastAction = Actions.describe(action, param, label);
        lastGestureAt = System.currentTimeMillis();

        int key = keyFor(action);
        String cmd = key != 0 ? null : commandFor(action, param);
        Log.i(TAG, gesture + " -> " + action + (key != 0 ? ": key " + key : cmd == null ? "" : ": " + cmd));
        journal(gesture + " -> " + action);
        if (key == 0 && cmd == null) return;
        if (config.optBoolean("haptic", true)) {
            runner.execute(() -> exec("cmd vibrator_manager synced oneshot 25"));
        }
        runner.execute(() -> {
            if ("screenshot".equals(action) && takeScreenshot()) {
                lastError = "";
                return;
            }
            if (key != 0) {
                lastError = injectKey(key) ? "" : "Couldn't send key " + key;
                return;
            }
            boolean camera = "camera".equals(action);
            boolean wake = camera || WAKES_SCREEN.contains(action);
            // The camera shows over the lock screen, so start it before the screen comes on
            // instead of flashing the lock screen first.
            if (wake && !camera) injectKey(KeyEvent.KEYCODE_WAKEUP);
            String out = exec(cmd);
            if (camera) injectKey(KeyEvent.KEYCODE_WAKEUP);
            lastError = out.startsWith("exit ") ? out : "";
        });
    }

    private static int keyFor(String action) {
        switch (action) {
            case "stock_tap":
                return 781; // KEYCODE_ACTION_BUTTON_SINGLE_TAP, handled by com.oplus.gesture
            case "stock_hold":
                return 782; // KEYCODE_ACTION_BUTTON_LONG_PRESS
            case "screenshot":
                return KeyEvent.KEYCODE_SYSRQ; // only if takeScreenshot() isn't available
            case "play_pause":
                return KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
            case "next":
                return KeyEvent.KEYCODE_MEDIA_NEXT;
            case "prev":
                return KeyEvent.KEYCODE_MEDIA_PREVIOUS;
            case "assistant":
                return KeyEvent.KEYCODE_ASSIST;
            case "home":
                return KeyEvent.KEYCODE_HOME;
            case "back":
                return KeyEvent.KEYCODE_BACK;
            case "recents":
                return KeyEvent.KEYCODE_APP_SWITCH;
            case "screen_off":
                return KeyEvent.KEYCODE_SLEEP;
            default:
                return 0;
        }
    }

    /**
     * Takes a screenshot through the ColorOS screenshot service, like the volume-down + power
     * shortcut does. The screenshot key (SYSRQ) is offered to the app in front first and only
     * becomes a screenshot if the app ignores it, and some apps (Privat24) swallow every key.
     * Apps that forbid screenshots still get the system's usual refusal.
     */
    static boolean takeScreenshot() {
        try {
            Object binder = Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "color_screenshot");
            if (binder == null) return false;
            Object service = Class.forName("com.oplus.screenshot.IOplusScreenshotManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            service.getClass().getMethod("takeScreenshot", Bundle.class).invoke(service, (Object) null);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "ColorOS screenshot service unavailable", t);
            return false;
        }
    }

    /**
     * Injects a key press through the input manager. `input keyevent` can't be used for the
     * ColorOS Snap Key codes: it turns any code above KeyEvent.LAST_KEYCODE into KEYCODE_UNKNOWN.
     */
    static boolean injectKey(int keyCode) {
        try {
            Object im;
            try {
                im = Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null);
            } catch (ClassNotFoundException e) {
                im = InputManager.class.getMethod("getInstance").invoke(null);
            }
            Method inject = im.getClass().getMethod("injectInputEvent", InputEvent.class, int.class);
            long now = SystemClock.uptimeMillis();
            KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD);
            inject.invoke(im, down, 0);
            inject.invoke(im, KeyEvent.changeAction(down, KeyEvent.ACTION_UP), 0);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "key injection failed for " + keyCode, t);
            return false;
        }
    }

    /**
     * True while the lock screen is up, whether or not the screen is on. Talks to the window
     * service directly: WindowManagerGlobal isn't usable in a Shizuku service process.
     */
    static boolean isKeyguardLocked() {
        try {
            Object wm = windowManager;
            if (wm == null) {
                Object binder = Class.forName("android.os.ServiceManager")
                        .getMethod("getService", String.class).invoke(null, "window");
                wm = Class.forName("android.view.IWindowManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, binder);
                windowManager = wm;
            }
            return (Boolean) wm.getClass().getMethod("isKeyguardLocked").invoke(wm);
        } catch (Throwable t) {
            Log.w(TAG, "isKeyguardLocked failed", t);
            return exec("dumpsys window").contains("isKeyguardShowing=true");
        }
    }

    /** The camera app's main screen ("pkg/.Activity"), i.e. whatever handles the secure camera intent. */
    private static String resolveCamera() {
        String out = exec("cmd package resolve-activity --brief -a android.media.action.STILL_IMAGE_CAMERA_SECURE").trim();
        String last = out.substring(out.lastIndexOf('\n') + 1).trim();
        return last.contains("/") && !last.contains(" ") && !last.contains("ResolverActivity") ? last : null;
    }

    // `cmd activity` rather than `am`, which is a shell script that wraps it.
    private String commandFor(String action, String param) {
        switch (action) {
            case "app":
                return param.isEmpty() ? null : "cmd activity start -n " + quote(param)
                        + " -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f 0x10200000" + UNLOCK;
            case "torch":
            case "ringer":
                return "cmd activity broadcast -f 0x10000020 -n " + PKG + "/.ActionReceiver -a " + PKG
                        + ".RUN --es action " + action;
            case "camera":
                // The secure camera runs on top of the lock screen without asking to unlock.
                if (isKeyguardLocked()) {
                    return "cmd activity start -a android.media.action.STILL_IMAGE_CAMERA_SECURE";
                }
                // Unlocked, go straight to the camera's main screen: the generic photo intent
                // passes through a forwarding activity that shows about a second of black.
                String camera = cameraComponent;
                return camera == null ? "cmd activity start -a android.media.action.STILL_IMAGE_CAMERA"
                        : "cmd activity start -n " + camera + " -a android.media.action.STILL_IMAGE_CAMERA -f 0x10000000";
            case "dnd":
                return "if [ \"$(settings get global zen_mode)\" = 0 ]; then cmd notification set_dnd on;"
                        + " else cmd notification set_dnd off; fi";
            case "notifications":
                return "cmd statusbar expand-notifications";
            case "quick_settings":
                return "cmd statusbar expand-settings";
            case "url":
                return param.isEmpty() ? null
                        : "cmd activity start -a android.intent.action.VIEW -d " + quote(param) + UNLOCK;
            case "shell":
                return param.isEmpty() ? null : param;
            default:
                return null;
        }
    }

    // ---- Helpers ------------------------------------------------------------------------

    /** Runs a shell command and returns its output, or "exit N: output" if it failed. */
    private static String exec(String cmd) {
        try {
            java.lang.Process p = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
            String out = readAll(p.getInputStream());
            int code = p.waitFor();
            return code == 0 ? out : "exit " + code + ": " + out.trim();
        } catch (Exception e) {
            return "exit -1: " + describe(e);
        }
    }

    private static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) {
            if (out.size() < 64 * 1024) out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8.name());
    }

    private static JSONObject loadConfig() {
        try {
            return new JSONObject(new String(Files.readAllBytes(CONFIG_FILE.toPath()), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void saveConfig(String json) {
        File dir = CONFIG_FILE.getParentFile();
        if (dir != null) dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(CONFIG_FILE)) {
            out.write(json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.w(TAG, "could not save config", e);
        }
    }

    private static String quote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    private static int u16(byte[] b, int i) {
        return (b[i] & 0xff) | (b[i + 1] & 0xff) << 8;
    }

    private static int s32(byte[] b, int i) {
        return (b[i] & 0xff) | (b[i + 1] & 0xff) << 8 | (b[i + 2] & 0xff) << 16 | b[i + 3] << 24;
    }

    private static long s64(byte[] b, int i) {
        return (s32(b, i) & 0xffffffffL) | (long) s32(b, i + 4) << 32;
    }

    private static void cancel(ScheduledFuture<?> f) {
        if (f != null) f.cancel(false);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    /**
     * A partial wake lock taken from the power manager service as the shell user. The AIDL
     * signature of acquireWakeLock changes between Android versions, so arguments are filled
     * in by type: (IBinder lock, int flags, String tag, String packageName, WorkSource,
     * String historyTag, int displayId, callback).
     */
    static final class WakeLock {
        private final IBinder token = new Binder();
        private Object power;
        private Method acquire;
        private Method release;
        private boolean held;
        private boolean unavailable;

        boolean acquire() {
            if (held) return true;
            if (unavailable) return false;
            try {
                if (power == null) {
                    Object binder = Class.forName("android.os.ServiceManager")
                            .getMethod("getService", String.class).invoke(null, "power");
                    power = Class.forName("android.os.IPowerManager$Stub")
                            .getMethod("asInterface", IBinder.class).invoke(null, binder);
                    for (Method m : power.getClass().getMethods()) {
                        if (m.getName().equals("acquireWakeLock")) acquire = m;
                        else if (m.getName().equals("releaseWakeLock")) release = m;
                    }
                }
                Class<?>[] types = acquire.getParameterTypes();
                Object[] args = new Object[types.length];
                int ints = 0;
                int strings = 0;
                for (int i = 0; i < types.length; i++) {
                    if (types[i] == IBinder.class) args[i] = token;
                    else if (types[i] == int.class) args[i] = ints++ == 0 ? 1 /* PARTIAL_WAKE_LOCK */ : -1 /* no display */;
                    else if (types[i] == String.class) args[i] = strings++ == 1 ? "com.android.shell" : TAG;
                    else if (types[i] == boolean.class) args[i] = false;
                    else if (types[i] == long.class) args[i] = 0L;
                }
                acquire.invoke(power, args);
                held = true;
            } catch (Throwable t) {
                unavailable = true;
                Log.w(TAG, "wake lock unavailable", t);
            }
            return held;
        }

        void release() {
            if (!held) return;
            held = false;
            try {
                release.invoke(power, token, 0);
            } catch (Throwable t) {
                Log.w(TAG, "releaseWakeLock failed", t);
            }
        }
    }

    private static String describe(Throwable e) {
        while (e instanceof InvocationTargetException && e.getCause() != null) e = e.getCause();
        String msg = e.getMessage();
        return msg == null ? e.getClass().getSimpleName() : msg;
    }
}
