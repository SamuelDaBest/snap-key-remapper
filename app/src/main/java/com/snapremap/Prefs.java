package com.snapremap;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

/** User settings, stored in the app and pushed to the service as JSON. */
final class Prefs {

    static final String[] GESTURES = {"click", "double", "hold"};
    private static final String[] DEFAULT_ACTIONS = {"stock_tap", "torch", "stock_hold"};

    static final int DEFAULT_HOLD_MS = 400;
    static final int DEFAULT_DOUBLE_MS = 250;

    private Prefs() {
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("snapkey", Context.MODE_PRIVATE);
    }

    static String action(Context c, String gesture) {
        int i = 0;
        while (!GESTURES[i].equals(gesture)) i++;
        return sp(c).getString("action_" + gesture, DEFAULT_ACTIONS[i]);
    }

    static String param(Context c, String gesture) {
        return sp(c).getString("param_" + gesture, "");
    }

    static String label(Context c, String gesture) {
        return sp(c).getString("label_" + gesture, "");
    }

    static void setAction(Context c, String gesture, String action, String param, String label) {
        sp(c).edit()
                .putString("action_" + gesture, action)
                .putString("param_" + gesture, param)
                .putString("label_" + gesture, label)
                .apply();
    }

    static boolean flag(Context c, String key) {
        return sp(c).getBoolean(key, true);
    }

    static void setFlag(Context c, String key, boolean value) {
        sp(c).edit().putBoolean(key, value).apply();
    }

    static int holdMs(Context c) {
        return sp(c).getInt("hold_ms", DEFAULT_HOLD_MS);
    }

    static int doubleMs(Context c) {
        return sp(c).getInt("double_ms", DEFAULT_DOUBLE_MS);
    }

    static void setInt(Context c, String key, int value) {
        sp(c).edit().putInt(key, value).apply();
    }

    static boolean isEmpty(Context c) {
        return sp(c).getAll().isEmpty();
    }

    /** Restores settings from the service's saved copy, e.g. after the app was reinstalled. */
    static void importJson(Context c, String json) {
        try {
            JSONObject o = new JSONObject(json);
            if (!o.has(GESTURES[0])) return;
            SharedPreferences.Editor e = sp(c).edit()
                    .putBoolean("enabled", o.optBoolean("enabled", true))
                    .putBoolean("block", o.optBoolean("block", true))
                    .putBoolean("haptic", o.optBoolean("haptic", true))
                    .putInt("hold_ms", o.optInt("holdMs", DEFAULT_HOLD_MS))
                    .putInt("double_ms", o.optInt("doubleMs", DEFAULT_DOUBLE_MS));
            for (String g : GESTURES) {
                JSONObject a = o.optJSONObject(g);
                if (a == null) continue;
                e.putString("action_" + g, a.optString("action", "none"))
                        .putString("param_" + g, a.optString("param"))
                        .putString("label_" + g, a.optString("label"));
            }
            e.commit();
        } catch (JSONException ignored) {
        }
    }

    static String toJson(Context c) {
        try {
            JSONObject json = new JSONObject()
                    .put("enabled", flag(c, "enabled"))
                    .put("block", flag(c, "block"))
                    .put("haptic", flag(c, "haptic"))
                    .put("holdMs", holdMs(c))
                    .put("doubleMs", doubleMs(c));
            for (String g : GESTURES) {
                json.put(g, new JSONObject()
                        .put("action", action(c, g))
                        .put("param", param(c, g))
                        .put("label", label(c, g)));
            }
            return json.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }
}
