package com.snapremap;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private static final String[] GESTURE_TITLES = {"Click", "Double click", "Hold"};
    private static final int[] HOLD_CHOICES = {250, 300, 350, 400, 500, 600, 800, 1000};
    private static final int[] DOUBLE_CHOICES = {150, 200, 250, 300, 350, 400, 500};

    // By weight, so ColorOS's variable system font picks it up; "sans-serif-medium" doesn't.
    private static final Typeface MEDIUM = Typeface.create(Typeface.DEFAULT, 500, false);
    private static final Typeface SEMIBOLD = Typeface.create(Typeface.DEFAULT, 600, false);

    private float density;
    private boolean dark;
    private int bgColor, cardColor, bubbleColor, textColor, subColor, dividerColor;
    private int accentColor, onAccentColor, errorColor;

    private GradientDrawable statusDot;
    private TextView statusText, errorText;
    private LinearLayout problemCard;
    private TextView problemText;
    private Button problemButton;
    private GradientDrawable mainBarBackground;
    private Switch mainSwitch;
    private final TextView[] actionValues = new TextView[3];
    private final GradientDrawable[] bubbles = new GradientDrawable[3];
    private final GestureGlyph[] glyphs = new GestureGlyph[3];
    private TextView holdValue, doubleValue;
    private long lastSeenGestureAt = -1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 200);
        }
    };
    private final Map<String, Switch> switches = new HashMap<>();
    private final Runnable onAppChanged = () -> handler.post(() -> {
        refreshValues();
        refreshStatus();
    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        density = getResources().getDisplayMetrics().density;
        dark = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        bgColor = dark ? 0xFF000000 : 0xFFF2F2F7;
        cardColor = dark ? 0xFF1C1C1E : 0xFFFFFFFF;
        bubbleColor = dark ? 0xFF2C2C2E : 0xFFEFEFF4;
        textColor = dark ? 0xFFF2F2F7 : 0xFF111114;
        subColor = dark ? 0xFF8E8E93 : 0xFF6C6C72;
        dividerColor = dark ? 0xFF2C2C2E : 0xFFE5E5EA;
        accentColor = getColor(R.color.accent);
        onAccentColor = dark ? 0xFF1A1A1A : 0xFFFFFFFF;
        errorColor = dark ? 0xFFFF6B5E : 0xFFD93025;

        setContentView(buildUi());
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets != null) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            insets.setSystemBarsAppearance(dark ? 0 : light, light);
        }
        refreshValues();
    }

    @Override
    protected void onResume() {
        super.onResume();
        App.get().addListener(onAppChanged);
        App.get().ensureBound();
        handler.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        App.get().removeListener(onAppChanged);
        handler.removeCallbacks(poll);
    }

    // ---- Layout -------------------------------------------------------------------------

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(bgColor);
        scroll.setFillViewport(true);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(col);
        scroll.setOnApplyWindowInsetsListener((v, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            col.setPadding(px(16) + bars.left, bars.top + px(36), px(16) + bars.right, bars.bottom + px(24));
            return WindowInsets.CONSUMED;
        });

        // Header: name and a one-line status.
        TextView title = text("Snap Key", 34, textColor);
        title.setTypeface(SEMIBOLD);
        title.setPadding(px(8), 0, 0, 0);
        col.addView(title);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(px(8), px(6), 0, 0);
        View dot = new View(this);
        statusDot = new GradientDrawable();
        statusDot.setShape(GradientDrawable.OVAL);
        dot.setBackground(statusDot);
        statusRow.addView(dot, new LinearLayout.LayoutParams(px(8), px(8)));
        statusText = text("", 15, subColor);
        statusText.setPadding(px(8), 0, 0, 0);
        statusRow.addView(statusText);
        col.addView(statusRow);

        errorText = text("", 13, errorColor);
        errorText.setPadding(px(8), px(4), px(8), 0);
        errorText.setVisibility(View.GONE);
        col.addView(errorText);

        // Shown only when Shizuku needs attention.
        problemCard = card(col);
        problemCard.setPadding(px(18), px(16), px(18), px(16));
        problemText = text("", 15, textColor);
        problemCard.addView(problemText);
        problemButton = new Button(this);
        problemButton.setAllCaps(false);
        problemButton.setTypeface(MEDIUM);
        problemButton.setTextColor(onAccentColor);
        problemButton.setBackground(rounded(accentColor, 20));
        problemButton.setPadding(px(20), 0, px(20), 0);
        problemButton.setStateListAnimator(null);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(40));
        blp.topMargin = px(12);
        problemCard.addView(problemButton, blp);
        ((LinearLayout.LayoutParams) problemCard.getLayoutParams()).topMargin = px(16);
        problemCard.setVisibility(View.GONE);

        // Main switch.
        LinearLayout mainBar = new LinearLayout(this);
        mainBar.setGravity(Gravity.CENTER_VERTICAL);
        mainBar.setPadding(px(22), 0, px(16), 0);
        mainBarBackground = rounded(cardColor, 28);
        mainBar.setBackground(new RippleDrawable(ColorStateList.valueOf(dividerColor), mainBarBackground, null));
        TextView mainLabel = text("Remap the key", 18, textColor);
        mainLabel.setTypeface(MEDIUM);
        mainBar.addView(mainLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        mainSwitch = styledSwitch(Prefs.flag(this, "enabled"));
        mainSwitch.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setFlag(this, "enabled", checked);
            App.get().pushConfig();
            updateMainBar();
            refreshStatus();
        });
        mainBar.addView(mainSwitch);
        switches.put("enabled", mainSwitch);
        mainBar.setOnClickListener(v -> mainSwitch.toggle());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(68));
        mlp.topMargin = px(24);
        col.addView(mainBar, mlp);
        updateMainBar();

        sectionLabel(col, "Gestures");
        LinearLayout gestures = card(col);
        for (int i = 0; i < 3; i++) {
            if (i > 0) divider(gestures, 74);
            gestureRow(gestures, i);
        }

        sectionLabel(col, "Options");
        LinearLayout options = card(col);
        switchRow(options, "Block the stock action", "block");
        divider(options, 18);
        switchRow(options, "Vibrate on press", "haptic");
        divider(options, 18);
        holdValue = valueRow(options, "Hold after", v -> pickTime(true));
        divider(options, 18);
        doubleValue = valueRow(options, "Double-click window", v -> pickTime(false));
        return scroll;
    }

    private void gestureRow(LinearLayout parent, int index) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(16), px(14), px(14), px(14));
        row.setBackground(ripple());

        FrameLayout bubble = new FrameLayout(this);
        bubbles[index] = new GradientDrawable();
        bubbles[index].setShape(GradientDrawable.OVAL);
        bubbles[index].setColor(bubbleColor);
        bubble.setBackground(bubbles[index]);
        glyphs[index] = new GestureGlyph(this, index);
        glyphs[index].setColor(subColor);
        bubble.addView(glyphs[index]);
        row.addView(bubble, new LinearLayout.LayoutParams(px(42), px(42)));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(px(16), 0, px(8), 0);
        texts.addView(text(GESTURE_TITLES[index], 13, subColor));
        actionValues[index] = text("", 17, textColor);
        actionValues[index].setTypeface(MEDIUM);
        actionValues[index].setSingleLine(true);
        actionValues[index].setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(actionValues[index]);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        row.addView(text("›", 24, subColor));
        row.setOnClickListener(v -> pickAction(index));
        parent.addView(row);
    }

    private void switchRow(LinearLayout parent, String title, String key) {
        Switch sw = styledSwitch(Prefs.flag(this, key));
        sw.setOnCheckedChangeListener((b, checked) -> {
            Prefs.setFlag(this, key, checked);
            App.get().pushConfig();
            refreshStatus();
        });
        switches.put(key, sw);
        LinearLayout row = row(parent, title, sw);
        row.setOnClickListener(v -> sw.toggle());
    }

    private TextView valueRow(LinearLayout parent, String title, View.OnClickListener onClick) {
        TextView value = text("", 16, subColor);
        row(parent, title, value).setOnClickListener(onClick);
        return value;
    }

    private LinearLayout row(LinearLayout parent, String title, View trailing) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(18), 0, px(16), 0);
        row.setMinimumHeight(px(58));
        row.setBackground(ripple());
        row.addView(text(title, 16, textColor), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(trailing);
        parent.addView(row);
        return row;
    }

    private Switch styledSwitch(boolean checked) {
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setTrackTintList(new ColorStateList(states, new int[]{accentColor, dark ? 0xFF3A3A3C : 0xFFD1D1D6}));
        sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        return sw;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(cardColor, 22));
        card.setClipToOutline(true);
        parent.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private void sectionLabel(LinearLayout parent, String label) {
        TextView t = text(label, 14, subColor);
        t.setTypeface(MEDIUM);
        t.setPadding(px(8), px(28), 0, px(10));
        parent.addView(t);
    }

    private void divider(LinearLayout parent, int insetDp) {
        View d = new View(this);
        d.setBackgroundColor(dividerColor);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = px(insetDp);
        parent.addView(d, lp);
    }

    private RippleDrawable ripple() {
        return new RippleDrawable(ColorStateList.valueOf(dividerColor), null, new ColorDrawable(Color.WHITE));
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(px(radiusDp));
        return d;
    }

    private int px(float dp) {
        return Math.round(dp * density);
    }

    /** Draws a gesture the way the app icon does: one dot, two dots, or a bar. */
    private static final class GestureGlyph extends View {
        private final int kind;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GestureGlyph(Context context, int kind) {
            super(context);
            this.kind = kind;
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float r = getHeight() * 0.085f;
            if (kind == 0) {
                canvas.drawCircle(cx, cy, r, paint);
            } else if (kind == 1) {
                canvas.drawCircle(cx - r * 1.7f, cy, r, paint);
                canvas.drawCircle(cx + r * 1.7f, cy, r, paint);
            } else {
                canvas.drawRoundRect(cx - r * 3.2f, cy - r, cx + r * 3.2f, cy + r, r, r, paint);
            }
        }
    }

    // ---- State --------------------------------------------------------------------------

    private void refreshValues() {
        for (int i = 0; i < 3; i++) {
            String g = Prefs.GESTURES[i];
            actionValues[i].setText(Actions.describe(Prefs.action(this, g), Prefs.param(this, g), Prefs.label(this, g)));
        }
        holdValue.setText(Prefs.holdMs(this) + " ms");
        doubleValue.setText(Prefs.doubleMs(this) + " ms");
        for (Map.Entry<String, Switch> e : switches.entrySet()) {
            e.getValue().setChecked(Prefs.flag(this, e.getKey()));
        }
        updateMainBar();
    }

    private void updateMainBar() {
        boolean on = mainSwitch.isChecked();
        mainBarBackground.setColor(on ? blend(cardColor, accentColor, dark ? 0.14f : 0.10f) : cardColor);
    }

    private void refreshStatus() {
        App app = App.get();
        problemCard.setVisibility(View.GONE);
        errorText.setVisibility(View.GONE);
        if (!app.shizukuRunning()) {
            setStatus(errorColor, "Shizuku isn't running");
            showProblem("Start Shizuku, then come back. Until then the key does its stock action.",
                    "Open Shizuku", v -> {
                        Intent i = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                        if (i != null) startActivity(i);
                    });
            return;
        }
        if (!app.hasPermission()) {
            setStatus(errorColor, "Needs Shizuku access");
            showProblem("Snap Key reads the key through Shizuku.", "Allow", v -> app.requestPermission());
            return;
        }
        JSONObject s = app.status();
        if (s == null) {
            setStatus(subColor, "Connecting…");
            app.ensureBound();
            return;
        }
        if (!s.optBoolean("enabled")) {
            setStatus(subColor, "Off · the key does its stock action");
        } else if (!s.optString("deviceError").isEmpty()) {
            setStatus(errorColor, "Can't read the key");
            showError(s.optString("deviceError"));
        } else if (s.optBoolean("grabbed")) {
            setStatus(accentColor, "Active");
        } else if (s.optBoolean("block")) {
            setStatus(errorColor, "Active · couldn't block the stock action");
            showError(s.optString("grabError"));
        } else {
            setStatus(accentColor, "Active · stock action also runs");
        }
        if (!s.optString("lastError").isEmpty()) showError(s.optString("lastError"));

        long at = s.optLong("lastGestureAt");
        if (lastSeenGestureAt >= 0 && at > lastSeenGestureAt) {
            pulse(indexOfGesture(s.optString("lastGesture")));
        }
        lastSeenGestureAt = at;
    }

    private void setStatus(int dotColor, String text) {
        statusDot.setColor(dotColor);
        statusText.setText(text);
    }

    private void showError(String message) {
        errorText.setText(message);
        errorText.setVisibility(View.VISIBLE);
    }

    private void showProblem(String message, String button, View.OnClickListener onClick) {
        problemText.setText(message);
        problemButton.setText(button);
        problemButton.setOnClickListener(onClick);
        problemCard.setVisibility(View.VISIBLE);
    }

    /** Lights up a gesture's glyph when the key fires it, so you can see what was recognized. */
    private void pulse(int index) {
        ValueAnimator anim = ValueAnimator.ofFloat(1f, 0f).setDuration(900);
        anim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            bubbles[index].setColor(blend(bubbleColor, accentColor, f));
            glyphs[index].setColor(blend(subColor, onAccentColor, f));
        });
        anim.start();
    }

    /** Plain sRGB mix. ArgbEvaluator mixes in linear light, which makes small tints far too strong. */
    private static int blend(int from, int to, float fraction) {
        return Color.rgb(
                Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * fraction),
                Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * fraction),
                Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * fraction));
    }

    private static int indexOfGesture(String g) {
        for (int i = 0; i < Prefs.GESTURES.length; i++) {
            if (Prefs.GESTURES[i].equals(g)) return i;
        }
        return 0;
    }

    private void saved() {
        refreshValues();
        App.get().pushConfig();
    }

    // ---- Pickers ------------------------------------------------------------------------

    private void pickAction(int index) {
        String gesture = Prefs.GESTURES[index];
        int current = Actions.indexOf(Prefs.action(this, gesture));
        new AlertDialog.Builder(this)
                .setTitle(GESTURE_TITLES[index])
                .setSingleChoiceItems(Actions.LABELS, current, (d, which) -> {
                    d.dismiss();
                    String id = Actions.IDS[which];
                    switch (id) {
                        case "app":
                            pickApp(gesture);
                            break;
                        case "url":
                            askText(gesture, id, "Open a link", "https://", InputType.TYPE_TEXT_VARIATION_URI);
                            break;
                        case "shell":
                            askText(gesture, id, "Shell command (runs as shell)", "input keyevent 85",
                                    InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
                            break;
                        default:
                            Prefs.setAction(this, gesture, id, "", "");
                            saved();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void askText(String gesture, String id, String title, String hint, int inputFlags) {
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | inputFlags);
        input.setHint(hint);
        if (id.equals(Prefs.action(this, gesture))) input.setText(Prefs.param(this, gesture));
        FrameLayout box = new FrameLayout(this);
        box.setPadding(px(22), px(8), px(22), 0);
        box.addView(input);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String value = input.getText().toString().trim();
                    if (value.isEmpty()) return;
                    Prefs.setAction(this, gesture, id, value, "");
                    saved();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static final class AppEntry {
        final ResolveInfo info;
        final String label;
        final String component;
        Drawable icon;

        AppEntry(ResolveInfo info, String label) {
            this.info = info;
            this.label = label;
            this.component = info.activityInfo.packageName + "/" + info.activityInfo.name;
        }
    }

    private void pickApp(String gesture) {
        PackageManager pm = getPackageManager();
        new Thread(() -> {
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<AppEntry> apps = new ArrayList<>();
            for (ResolveInfo ri : pm.queryIntentActivities(launcher, 0)) {
                apps.add(new AppEntry(ri, ri.loadLabel(pm).toString()));
            }
            apps.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
            handler.post(() -> showAppPicker(gesture, apps));
        }).start();
    }

    private void showAppPicker(String gesture, List<AppEntry> apps) {
        PackageManager pm = getPackageManager();
        ArrayAdapter<AppEntry> adapter = new ArrayAdapter<AppEntry>(this, 0, apps) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row = (LinearLayout) convertView;
                if (row == null) {
                    row = new LinearLayout(MainActivity.this);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(px(22), px(10), px(22), px(10));
                    row.addView(new ImageView(MainActivity.this), new LinearLayout.LayoutParams(px(36), px(36)));
                    TextView label = text("", 16, textColor);
                    label.setPadding(px(16), 0, 0, 0);
                    row.addView(label);
                }
                AppEntry e = getItem(position);
                if (e.icon == null) e.icon = e.info.loadIcon(pm);
                ((ImageView) row.getChildAt(0)).setImageDrawable(e.icon);
                ((TextView) row.getChildAt(1)).setText(e.label);
                return row;
            }
        };
        new AlertDialog.Builder(this)
                .setTitle("Choose an app")
                .setAdapter(adapter, (d, which) -> {
                    AppEntry e = apps.get(which);
                    Prefs.setAction(this, gesture, "app", e.component, e.label);
                    saved();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void pickTime(boolean hold) {
        int[] choices = hold ? HOLD_CHOICES : DOUBLE_CHOICES;
        int current = hold ? Prefs.holdMs(this) : Prefs.doubleMs(this);
        String[] labels = new String[choices.length];
        int checked = -1;
        for (int i = 0; i < choices.length; i++) {
            labels[i] = choices[i] + " ms";
            if (choices[i] == current) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle(hold ? "Hold after" : "Double-click window")
                .setSingleChoiceItems(labels, checked, (d, which) -> {
                    d.dismiss();
                    Prefs.setInt(this, hold ? "hold_ms" : "double_ms", choices[which]);
                    saved();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }
}
