package com.example.island;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {

    private TextView status;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }

        int p = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(p, p * 2, p, p);

        TextView t = new TextView(this);
        t.setTextSize(18);
        t.setText("Dynamic Island setup\n\nNeeche ke permission do. Lock screen par chahiye to 4 bhi do.");
        l.addView(t);

        status = new TextView(this);
        status.setTextSize(14);
        status.setPadding(0, p / 2, 0, p / 2);
        l.addView(status);

        l.addView(btn("1. Notification access do", () ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))));
        l.addView(btn("2. Display over other apps do", () ->
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())))));
        l.addView(btn("3. Battery: No restrictions", () ->
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))));
        l.addView(btn("4. Lock screen ke liye: Accessibility ON", () ->
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        l.addView(btn("Test notification", this::test));
        l.addView(btn("Test 10 sec baad (phone lock karke dekho)", () ->
                new Handler(Looper.getMainLooper()).postDelayed(this::test, 10000)));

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

    private void refreshStatus() {
        String enabled = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        boolean nl = enabled != null && enabled.contains(getPackageName());
        boolean ov = Settings.canDrawOverlays(this);
        boolean ac = IslandAccess.instance != null;
        status.setText("Notification access: " + (nl ? "ON" : "OFF")
                + "\nDisplay over apps: " + (ov ? "ON" : "OFF")
                + "\nLock screen service: " + (ac ? "CONNECTED" : "OFF (button 4 se ON karo)"));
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
                .setContentText("Dynamic Island chal raha hai!")
                .build();
        nm.notify(1, n);
    }
}
