package com.snapremap;

/** The actions a gesture can be mapped to. Shared by the settings UI and the shell-side service. */
final class Actions {

    static final String[] IDS = {
            "none",
            "stock_tap",
            "stock_hold",
            "app",
            "torch",
            "camera",
            "screenshot",
            "play_pause",
            "next",
            "prev",
            "ringer",
            "dnd",
            "notifications",
            "quick_settings",
            "assistant",
            "home",
            "back",
            "recents",
            "screen_off",
            "url",
            "shell",
    };

    static final String[] LABELS = {
            "Do nothing",
            "Original Snap Key tap action",
            "Original Snap Key hold action",
            "Open an app…",
            "Toggle flashlight",
            "Open camera",
            "Take a screenshot",
            "Play / pause media",
            "Next track",
            "Previous track",
            "Cycle ring → vibrate → silent",
            "Toggle Do Not Disturb",
            "Open notifications",
            "Open quick settings",
            "Open assistant",
            "Go home",
            "Go back",
            "Recent apps",
            "Turn screen off",
            "Open a link…",
            "Run a shell command…",
    };

    private Actions() {
    }

    static int indexOf(String id) {
        for (int i = 0; i < IDS.length; i++) {
            if (IDS[i].equals(id)) return i;
        }
        return 0;
    }

    static String describe(String id, String param, String label) {
        switch (id) {
            case "app":
                return label.isEmpty() ? "Open an app" : "Open " + label;
            case "url":
                return "Open " + param;
            case "shell":
                return "Run: " + param;
            default:
                return LABELS[indexOf(id)];
        }
    }
}
