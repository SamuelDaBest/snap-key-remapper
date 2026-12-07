package com.snapremap;

/**
 * Debug helper for trying the service's building blocks from adb:
 * <pre>
 * adb shell 'CLASSPATH=$(pm path com.snapremap | cut -d: -f2) app_process /system/bin com.snapremap.Tool key 782'
 * adb shell 'CLASSPATH=$(pm path com.snapremap | cut -d: -f2) app_process /system/bin com.snapremap.Tool locked'
 * adb shell 'CLASSPATH=$(pm path com.snapremap | cut -d: -f2) app_process /system/bin com.snapremap.Tool wakelock'
 * </pre>
 * The key event log is at /data/local/tmp/snapremap/events.log.
 */
public final class Tool {

    private Tool() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("key")) {
            System.out.println(RemapService.injectKey(Integer.parseInt(args[1])));
        } else if (args.length == 1 && args[0].equals("locked")) {
            System.out.println(RemapService.isKeyguardLocked());
        } else if (args.length == 1 && args[0].equals("screenshot")) {
            System.out.println(RemapService.takeScreenshot());
        } else if (args.length == 1 && args[0].equals("wakelock")) {
            // Holds the wake lock for 3 s; check it with `dumpsys power | grep SnapRemap` meanwhile.
            RemapService.WakeLock lock = new RemapService.WakeLock();
            System.out.println("acquired: " + lock.acquire());
            Thread.sleep(3000);
            lock.release();
            System.out.println("released");
        } else {
            System.out.println("usage: Tool key <keycode> | Tool locked | Tool screenshot | Tool wakelock");
        }
    }
}
