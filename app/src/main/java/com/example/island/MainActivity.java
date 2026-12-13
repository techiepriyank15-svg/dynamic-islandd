package com.example.island;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private TextView status;
    private LinearLayout themeBox;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        int p = dp(20);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(p, p * 2, p, p);

        TextView title = new TextView(this);
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setText("Dynamic Island");
        l.addView(title);

        TextView intro = new TextView(this);
        intro.setTextSize(14);
        intro.setPadding(0, dp(6), 0, dp(6));
        intro.setText("Grant the permissions below. Turn on step 4 if you also want the island on the lock screen.");
        l.addView(intro);

        status = new TextView(this);
        status.setTextSize(14);
        status.setPadding(0, dp(4), 0, dp(8));
        l.addView(status);

        l.addView(section("Setup"));
        l.addView(btn("1. Grant notification access", () ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        l.addView(btn("2. Allow display over other apps", () ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())))));
        l.addView(btn("3. Battery: set to no restrictions", () ->
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))));
        l.addView(btn("4. Lock screen: turn on Accessibility service", () ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));

        l.addView(section("Test"));
        l.addView(btn("Test notification", this::test));
        l.addView(btn("Test in 10 sec (lock the phone and watch)", () ->
                new Handler(Looper.getMainLooper()).postDelayed(this::test, 10000)));
        l.addView(btn("Preview: incoming call", () -> {
            IslandService s = IslandService.instance;
            if (s == null) needAccess();
            else s.demoCall(true);
        }));
        l.addView(btn("Preview: ongoing call", () -> {
            IslandService s = IslandService.instance;
            if (s == null) needAccess();
            else s.demoCall(false);
        }));
        l.addView(btn("Preview: charging", () -> {
            IslandService s = IslandService.instance;
            if (s == null) needAccess();
            else s.demoCharging();
        }));

        l.addView(section("Color theme"));
        TextView hint = new TextView(this);
        hint.setTextSize(13);
        hint.setText("Tap a theme to select it. \"Auto\" changes the color on every notification.");
        l.addView(hint);
        themeBox = new LinearLayout(this);
        themeBox.setOrientation(LinearLayout.VERTICAL);
        l.addView(themeBox);
        buildThemes();

        ScrollView sv = new ScrollView(this);
        sv.addView(l);
        setContentView(sv);
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            NotificationListenerService.requestRebind(
                    new ComponentName(this, IslandService.class));
        } catch (Exception ignored) { }
        refreshStatus();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView section(String text) {
        TextView t = new TextView(this);
        t.setTextSize(16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, dp(6));
        t.setText(text);
        return t;
    }

    private void needAccess() {
        Toast.makeText(this, "Turn on notification access first", Toast.LENGTH_SHORT).show();
    }

    private void refreshStatus() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean nl = enabled != null && enabled.contains(getPackageName());
        boolean ov = Settings.canDrawOverlays(this);
        boolean ac = IslandAccess.instance != null;
        status.setText("Notification access: " + (nl ? "ON" : "OFF")
                + "\nDisplay over other apps: " + (ov ? "ON" : "OFF")
                + "\nLock screen service: " + (ac ? "CONNECTED" : "OFF (use step 4)"));
    }

    private void buildThemes() {
        themeBox.removeAllViews();
        SharedPreferences sp = getSharedPreferences(IslandService.PREFS, MODE_PRIVATE);
        int sel = sp.getInt(IslandService.KEY_THEME, 0);
        int n = IslandService.SKINS.length;
        for (int i = 0; i < n; i++) {
            IslandService.Skin sk = IslandService.SKINS[i];
            themeBox.addView(themeBtn(sk.name, sk.colors, i, sel == i));
        }
        themeBox.addView(themeBtn("Auto: change on every notification",
                new int[]{0xFF111111, 0xFF444444}, n, sel >= n));
    }

    private Button themeBtn(String name, int[] colors, final int index, boolean selected) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setText(selected ? "Selected: " + name : name);
        GradientDrawable g = new GradientDrawable();
        g.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
        g.setColors(colors);
        g.setCornerRadius(dp(14));
        g.setStroke(selected ? dp(3) : dp(1), selected ? Color.WHITE : 0x55FFFFFF);
        b.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(52));
        lp.topMargin = dp(8);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            getSharedPreferences(IslandService.PREFS, MODE_PRIVATE)
                    .edit().putInt(IslandService.KEY_THEME, index).apply();
            buildThemes();
            test();
        });
        return b;
    }

    private Button btn(String text, Runnable r) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void test() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
                new NotificationChannel("test", "Test", NotificationManager.IMPORTANCE_DEFAULT));
        Notification n = new Notification.Builder(this, "test")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Test")
                .setContentText("Dynamic Island is working!")
                .build();
        nm.notify(1, n);
    }
}
