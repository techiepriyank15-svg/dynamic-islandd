package com.example.island;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;                       // [NEW]
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.database.Cursor;                               // [NEW]
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.net.Uri;                                       // [NEW]
import android.os.BatteryManager;
import android.os.Build;                                      // [NEW]
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.ContactsContract;                     // [NEW]
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.telecom.TelecomManager;                        // [NEW]
import android.telephony.TelephonyManager;                    // [NEW]
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.Chronometer;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class IslandService extends NotificationListenerService {

    private static final int NONE = 0, NOTIF = 1, MUSIC = 2, CALL = 3;
    private static final long NOTIF_MS = 4000;
    private static final long EXPAND_MS = 4000;
    private static final long PAUSE_KEEP_MS = 8000;

    static final String PREFS = "island";
    static final String KEY_THEME = "theme";

    static class Skin {
        final String name;
        final int[] colors;
        final int accent;

        Skin(String name, int[] colors, int accent) {
            this.name = name;
            this.colors = colors;
            this.accent = accent;
        }
    }

    static final Skin[] SKINS = {
            new Skin("Black \u2192 Blue (default)", new int[]{0xFF000000, 0xFF0A1A3A, 0xFF1D4FD7}, 0xFF5AB0FF),
            new Skin("Midnight \u2192 Electric Cyan", new int[]{0xFF050B1F, 0xFF0A3350, 0xFF00B8D4}, 0xFF00E5FF),
            new Skin("Charcoal \u2192 Royal Purple", new int[]{0xFF16161A, 0xFF2D1B4E, 0xFF6D28D9}, 0xFFA78BFA),
            new Skin("Jet Black \u2192 Neon Teal", new int[]{0xFF000000, 0xFF053B3A, 0xFF00C9A7}, 0xFF2DF5D5),
            new Skin("Deep Indigo \u2192 Hot Pink", new int[]{0xFF1A1050, 0xFF6B1B7A, 0xFFFF2D87}, 0xFFFF6FB1),
            new Skin("Dark Slate \u2192 Emerald", new int[]{0xFF1E293B, 0xFF0F4D3A, 0xFF10B981}, 0xFF34D399),
            new Skin("Black \u2192 Sunset Orange", new int[]{0xFF000000, 0xFF5A1E0A, 0xFFFF6A1A}, 0xFFFF9F5A),
            new Skin("Dark Plum \u2192 Lavender Blue", new int[]{0xFF2A0F2E, 0xFF4A3A8A, 0xFF8FA8FF}, 0xFFB6C4FF),
    };

    private static final int GREEN = 0xFF00C853;
    private static final int RED = 0xFFF44336;
    private static final int SUB_TEXT = 0xCCFFFFFF;

    private static final String[] ANSWER_WORDS = {"answer", "accept", "pick up", "receive"};
    private static final String[] DECLINE_WORDS = {"decline", "reject", "dismiss", "hang up", "hangup", "end call", "ignore", "disconnect"};
    private static final String[] MUTE_WORDS = {"mute", "unmute", "mic"};
    private static final String[] SPEAKER_WORDS = {"speaker", "bluetooth", "audio", "headset"};
    private static final String[] DIALPAD_WORDS = {"dialpad", "keypad"};
    private static final String[] DIALER_PKGS = {"com.android.incallui", "com.google.android.dialer",
            "com.android.dialer", "com.samsung.android.incallui", "com.coloros.phone",
            "com.oplus.phone", "com.android.phone", "com.android.server.telecom",
            "com.oplus.dialer", "com.oplus.incallui", "com.coloros.dialer"};   // [CHANGED] Oppo packages added

    static volatile IslandService instance;

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private int autoIdx = -1;
    private Skin curSkin = SKINS[0];

    private WindowManager wm;
    private WindowManager curWm;
    private MediaSessionManager msm;

    private View island;
    private LinearLayout pill;
    private Glow glow;
    private int mode = NONE;
    private boolean expanded = false;

    private MediaController mc;
    private boolean musicActive = false;
    private String lastExpandedKey = "";
    private final ArrayList<Watch> watches = new ArrayList<>();

    private GradientDrawable bgDrawable;
    private LinearLayout compactRow, expandedBox;
    private ImageView artSmall, artBig;
    private TextView tvTitle, tvArtist, tvPos, tvTotal, compactTitle;
    private ProgBar progress;
    private Bars barsSmall, barsBig;
    private Ctl btnPrev, btnPlay, btnNext;
    private ObjectAnimator glowPulse;
    private Chronometer chrono;

    private ScaleGestureDetector scaleDetector;
    private int compactWidth = -1;
    private int expandedWidth = -1;

    private boolean callActive, callIncoming, callDemo;
    private String callKey;
    private CharSequence callTitle, callText;
    private PendingIntent callOpenPi, callAnswerPi, callDeclinePi;
    private PendingIntent callMutePi, callSpeakerPi, callDialpadPi;
    private long callWhen;
    private int callSerial;

    private boolean isMuted = false;
    private boolean isSpeakerOn = false;

    private boolean powerRegistered;
    private boolean phoneRegistered;                          // [NEW]

    private final Runnable notifHide = this::collapseNotif;
    private final Runnable collapseR = () -> setExpanded(false);
    private final Runnable pauseHide = () -> {
        musicActive = false;
        if (mode == MUSIC) removeNow();
    };
    private final Runnable callTimeout = () -> {
        callActive = false;
        callDemo = false;
        callKey = null;
        if (mode == CALL) removeNow();
        restoreBase();
    };
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if (mode == MUSIC && expanded && isPlaying()) h.postDelayed(this, 1000);
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessL = this::onSessions;

    private final SharedPreferences.OnSharedPreferenceChangeListener prefL = (sp, key) -> {
        if (KEY_THEME.equals(key)) {
            h.post(() -> {
                if (mode == MUSIC) {
                    removeNow();
                    restoreBase();
                }
            });
        }
    };

    private final BroadcastReceiver powerRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String a = intent.getAction();
            if (Intent.ACTION_POWER_CONNECTED.equals(a)) {
                h.postDelayed(() -> showCharging(true), 600);
            } else if (Intent.ACTION_POWER_DISCONNECTED.equals(a)) {
                h.postDelayed(() -> showCharging(false), 300);
            }
        }
    };

    // ======================= [NEW] PHONE STATE (ring pe popup ke liye) =======================

    private final BroadcastReceiver phoneRx = new BroadcastReceiver() {
        @Override
        @SuppressWarnings("deprecation")
        public void onReceive(Context context, Intent intent) {
            if (!TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(intent.getAction())) return;
            final String st = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
            final String num = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
            if (TelephonyManager.EXTRA_STATE_RINGING.equals(st)) {
                h.post(() -> onPhoneRinging(num));
            } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(st)) {
                h.post(() -> onPhoneOffhook());
            } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(st)) {
                h.post(() -> onPhoneIdle());
            }
        }
    };

    private String displayName(String num) {
        if (TextUtils.isEmpty(num)) return "Private Number";
        try (Cursor c = getContentResolver().query(
                Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(num)),
                new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) { }
        return num;
    }

    private void onPhoneRinging(String num) {
        if (callDemo) return;
        String name = displayName(num);
        if (callActive && callIncoming && mode == CALL) {
            // 2nd broadcast me number aata hai -> title update
            if ("phone".equals(callKey) && !TextUtils.isEmpty(num)) {
                callTitle = name;
                showCall();
            }
            return;
        }
        callActive = true;
        callDemo = false;
        callKey = "phone";
        callIncoming = true;
        callTitle = name;
        callText = "Incoming call";
        callOpenPi = null; callAnswerPi = null; callDeclinePi = null;
        callMutePi = null; callSpeakerPi = null; callDialpadPi = null;
        callWhen = System.currentTimeMillis();
        isMuted = false;
        isSpeakerOn = false;
        showCall();
    }

    private void onPhoneOffhook() {
        if (callDemo) return;
        if (callActive && callIncoming) {
            // call pick ho gayi
            callIncoming = false;
            callWhen = System.currentTimeMillis();
            showCall();
        } else if (!callActive) {
            // outgoing call
            callActive = true;
            callKey = "phone";
            callIncoming = false;
            callTitle = "On call";
            callText = "Ongoing call";
            callWhen = System.currentTimeMillis();
            isMuted = false;
            isSpeakerOn = false;
            showCall();
        }
    }

    private void onPhoneIdle() {
        if (callDemo || !callActive) return;
        callActive = false;
        callKey = null;
        h.removeCallbacks(callTimeout);
        resetCallAudio();
        if (mode == CALL) removeNow();
        restoreBase();
    }

    private void resetCallAudio() {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null) {
                am.setMicrophoneMute(false);
                am.setSpeakerphoneOn(false);
            }
        } catch (Exception ignored) { }
        isMuted = false;
        isSpeakerOn = false;
    }

    // ======================= [NEW] CALL CONTROL HELPERS =======================

    private TelecomManager telecom() {
        return (TelecomManager) getSystemService(Context.TELECOM_SERVICE);
    }

    @SuppressLint({"MissingPermission", "NewApi"})
    private void answerCall() {
        if (callAnswerPi != null) { fire(callAnswerPi); return; }
        try { telecom().acceptRingingCall(); } catch (Exception ignored) { }
    }

    @SuppressLint({"MissingPermission", "NewApi"})
    private void endCall() {
        if (callDeclinePi != null) { fire(callDeclinePi); return; }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) telecom().endCall();
        } catch (Exception ignored) { }
    }

    @SuppressLint("MissingPermission")
    private void openInCallScreen(boolean dialpad) {
        try {
            telecom().showInCallScreen(dialpad);
            return;
        } catch (Exception ignored) { }
        fire(callOpenPi);
    }

    private void toggleMuteAudio() {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (am != null) {
            isMuted = !isMuted;
            am.setMicrophoneMute(isMuted);
        }
    }

    private void onSpeakerClick(CallActionBtn btn) {
        AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        boolean want = !isSpeakerOn;
        boolean ok = false;
        if (am != null) {
            try {
                am.setSpeakerphoneOn(want);
                ok = am.isSpeakerphoneOn() == want;
            } catch (Exception ignored) { }
        }
        if (ok) {
            isSpeakerOn = want;
            btn.setActive(want);
        } else if (callSpeakerPi != null) {
            fire(callSpeakerPi);
            isSpeakerOn = want;
            btn.setActive(want);
        } else {
            openInCallScreen(false);
        }
    }

    // ==========================================================================================

    @Override
    public void onListenerConnected() {
        instance = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        prefs.registerOnSharedPreferenceChangeListener(prefL);

        if (!powerRegistered) {
            IntentFilter f = new IntentFilter();
            f.addAction(Intent.ACTION_POWER_CONNECTED);
            f.addAction(Intent.ACTION_POWER_DISCONNECTED);
            registerReceiver(powerRx, f);
            powerRegistered = true;
        }

        // [NEW] phone state receiver
        if (!phoneRegistered) {
            try {
                registerReceiver(phoneRx, new IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED));
                phoneRegistered = true;
            } catch (Exception ignored) { }
        }

        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (mode != MUSIC || island == null || curWm == null) return false;
                WindowManager.LayoutParams lp = (WindowManager.LayoutParams) island.getLayoutParams();
                int screenW = getResources().getDisplayMetrics().widthPixels;

                if (expanded) {
                    if (expandedWidth <= 0) expandedWidth = lp.width > 0 ? lp.width : dp(360);
                    int newWidth = (int) (expandedWidth * detector.getScaleFactor());
                    if (newWidth > dp(250) && newWidth < screenW) {
                        expandedWidth = newWidth;
                        lp.width = expandedWidth;
                        curWm.updateViewLayout(island, lp);
                    }
                } else {
                    if (compactWidth <= 0) compactWidth = lp.width > 0 ? lp.width : dp(240);
                    int newWidth = (int) (compactWidth * detector.getScaleFactor());
                    if (newWidth > dp(180) && newWidth < screenW) {
                        compactWidth = newWidth;
                        lp.width = compactWidth;
                        curWm.updateViewLayout(island, lp);
                    }
                }
                return true;
            }
        });

        try {
            ComponentName cn = new ComponentName(this, IslandService.class);
            msm.addOnActiveSessionsChangedListener(sessL, cn, h);
            onSessions(msm.getActiveSessions(cn));
        } catch (Exception ignored) { }
    }

    @Override
    public void onListenerDisconnected() { cleanup(); }
    @Override
    public void onDestroy() { cleanup(); super.onDestroy(); }

    private void cleanup() {
        instance = null;
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessL); } catch (Exception ignored) { }
        for (Watch w : watches) {
            try { w.c.unregisterCallback(w); } catch (Exception ignored) { }
        }
        watches.clear();
        if (prefs != null) prefs.unregisterOnSharedPreferenceChangeListener(prefL);
        if (powerRegistered) {
            try { unregisterReceiver(powerRx); } catch (Exception ignored) { }
            powerRegistered = false;
        }
        // [NEW]
        if (phoneRegistered) {
            try { unregisterReceiver(phoneRx); } catch (Exception ignored) { }
            phoneRegistered = false;
        }
        h.post(this::removeNow);
    }

    private Skin pickSkin() {
        if (prefs == null) prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        int sel = prefs.getInt(KEY_THEME, 0);
        if (sel >= SKINS.length) {
            autoIdx = (autoIdx + 1) % SKINS.length;
            return SKINS[autoIdx];
        }
        return SKINS[Math.max(0, sel)];
    }

    private GradientDrawable skinBg(Skin sk, int cornerPx, GradientDrawable.Orientation o) {
        GradientDrawable bg = new GradientDrawable();
        bg.setOrientation(o);
        bg.setColors(sk.colors);
        bg.setCornerRadius(cornerPx);
        bg.setStroke(dp(1), (sk.accent & 0x00FFFFFF) | 0x66000000);
        return bg;
    }

    private LinearLayout card(Skin sk, int cornerDp) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setBackground(skinBg(sk, dp(cornerDp), GradientDrawable.Orientation.LEFT_RIGHT));
        return root;
    }

    private void presentCard(View root, int cornerDp, int maxWidthDp, int glowColor) {
        int g = glowPx();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int windowW = Math.min(screenW - dp(16), dp(maxWidthDp) + 2 * g);
        FrameLayout outer = wrapGlow(root, true, dp(cornerDp), glowColor);
        outer.setAlpha(0f);
        if (!addWindow(outer, windowW)) return;
        island = outer;
        mode = NOTIF;
        popIn(outer);
        h.postDelayed(notifHide, NOTIF_MS);
    }

    private boolean isMedia(Notification n) {
        return Notification.CATEGORY_TRANSPORT.equals(n.category)
                || (n.extras != null && n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION));
    }

    private boolean isDialerPkg(String pkg) {
        for (String p : DIALER_PKGS) {
            if (p.equals(pkg)) return true;
        }
        return false;
    }

    private boolean isCall(StatusBarNotification sbn, Notification n) {
        if (Notification.CATEGORY_CALL.equals(n.category)) return true;
        return isDialerPkg(sbn.getPackageName()) && (n.fullScreenIntent != null || sbn.isOngoing());
    }

    private boolean hasWord(String text, String[] words) {
        for (String w : words) {
            if (text.contains(w)) return true;
        }
        return false;
    }

    private boolean hasAction(Notification n, String[] words) {
        if (n.actions == null) return false;
        for (Notification.Action a : n.actions) {
            if (a != null && a.title != null
                    && hasWord(a.title.toString().toLowerCase(Locale.ROOT), words)) return true;
        }
        return false;
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null) return;

        if (isCall(sbn, n)) {
            handleCall(sbn, n);
            return;
        }

        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
        if (sbn.isOngoing() || isMedia(n)) return;
        if (!canShow()) return;

        Bundle e = n.extras;
        CharSequence title = e.getCharSequence(Notification.EXTRA_TITLE);
        CharSequence text = e.getCharSequence(Notification.EXTRA_TEXT);
        if (title == null && text == null) return;

        Drawable icon = null;
        try {
            icon = getPackageManager().getApplicationIcon(sbn.getPackageName());
        } catch (Exception ignored) { }

        final Drawable ic = icon;
        final PendingIntent pi = n.contentIntent;
        h.post(() -> showNotif(title, text, ic, pi));
    }

    @Override
    public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn == null) return;
        final String k = sbn.getKey();
        h.post(() -> {
            if (callActive && !callDemo && k != null && k.equals(callKey)) {
                callActive = false;
                callKey = null;
                h.removeCallbacks(callTimeout);
                if (mode == CALL) removeNow();
                restoreBase();
            }
        });
    }

    private void showNotif(CharSequence title, CharSequence text, Drawable icon, PendingIntent pi) {
        if (mode == CALL && callIncoming) return;
        removeNow();
        if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        Skin sk = pickSkin();
        LinearLayout root = card(sk, 28);
        root.setPadding(dp(16), dp(12), dp(20), dp(12));

        ImageView iv = new ImageView(this);
        if (icon != null) iv.setImageDrawable(icon);
        root.addView(iv, new LinearLayout.LayoutParams(dp(36), dp(36)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, 0, 0);

        TextView tt = new TextView(this);
        tt.setTextColor(Color.WHITE);
        tt.setTextSize(15);
        tt.setTypeface(Typeface.DEFAULT_BOLD);
        tt.setSingleLine(true);
        tt.setEllipsize(TextUtils.TruncateAt.END);
        tt.setText(title == null ? "" : title);
        col.addView(tt);

        TextView tx = new TextView(this);
        tx.setTextColor(SUB_TEXT);
        tx.setTextSize(13);
        tx.setMaxLines(2);
        tx.setEllipsize(TextUtils.TruncateAt.END);
        tx.setText(text == null ? "" : text);
        col.addView(tx);

        root.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        attachTap(root, null, () -> {
            fire(pi);
            removeNow();
            restoreBase();
        });

        presentCard(root, 28, 400, sk.accent);
    }

    private void collapseNotif() {
        if (mode != NOTIF || island == null) return;
        final View v = island;
        v.animate().scaleX(0.3f).scaleY(0.5f).alpha(0f)
                .setDuration(250)
                .withEndAction(() -> {
                    if (island == v) {
                        removeNow();
                        restoreBase();
                    }
                })
                .start();
    }

    private void fire(PendingIntent pi) {
        if (pi == null) return;
        try { pi.send(); } catch (Exception ignored) { }
    }

    private void showCharging(boolean plugged) {
        if (!canShow()) return;
        if (mode == CALL && callIncoming) return;
        if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        Intent bi = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int level = bi == null ? -1 : bi.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = bi == null ? 100 : bi.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int plug = bi == null ? 0 : bi.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int pct = level < 0 || scale <= 0 ? 0 : Math.round(level * 100f / scale);
        String how = (plug & BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 ? "Wireless charger"
                : (plug & BatteryManager.BATTERY_PLUGGED_AC) != 0 ? "AC charger"
                : (plug & BatteryManager.BATTERY_PLUGGED_USB) != 0 ? "USB" : "Plugged in";

        removeNow();
        Skin sk = pickSkin();
        LinearLayout root = card(sk, 28);
        root.setPadding(dp(16), dp(12), dp(20), dp(12));

        root.addView(new BatteryView(this, pct, plugged), new LinearLayout.LayoutParams(dp(54), dp(28)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(8), 0);
        TextView t1 = new TextView(this);
        t1.setTextColor(Color.WHITE);
        t1.setTextSize(15);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        t1.setText(plugged ? "Charging" : "Unplugged");
        col.addView(t1);
        TextView t2 = new TextView(this);
        t2.setTextColor(SUB_TEXT);
        t2.setTextSize(12);
        t2.setText(plugged ? how : "Charger disconnected");
        col.addView(t2);
        root.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView t3 = new TextView(this);
        t3.setTextColor(Color.WHITE);
        t3.setTextSize(20);
        t3.setTypeface(Typeface.DEFAULT_BOLD);
        t3.setText(pct + "%");
        root.addView(t3);

        presentCard(root, 28, 330, plugged ? 0xFF34D399 : sk.accent);
    }

    void demoCharging() {
        h.post(() -> showCharging(true));
    }

    private void handleCall(StatusBarNotification sbn, Notification n) {
        if (!canShow()) return;
        final boolean incoming = n.fullScreenIntent != null || hasAction(n, ANSWER_WORDS);
        final String key = sbn.getKey();
        final CharSequence title = n.extras.getCharSequence(Notification.EXTRA_TITLE);
        final CharSequence text = n.extras.getCharSequence(Notification.EXTRA_TEXT);

        PendingIntent answer = null, decline = null, mute = null, speaker = null, dialpad = null;
        if (n.actions != null) {
            for (Notification.Action a : n.actions) {
                if (a == null || a.actionIntent == null || a.title == null) continue;
                String t = a.title.toString().toLowerCase(Locale.ROOT);
                if (hasWord(t, ANSWER_WORDS)) answer = a.actionIntent;
                else if (hasWord(t, DECLINE_WORDS)) decline = a.actionIntent;
                else if (hasWord(t, MUTE_WORDS)) mute = a.actionIntent;
                else if (hasWord(t, SPEAKER_WORDS)) speaker = a.actionIntent;
                else if (hasWord(t, DIALPAD_WORDS)) dialpad = a.actionIntent;
            }
        }
        final PendingIntent fAnswer = answer, fDecline = decline;
        final PendingIntent fMute = mute, fSpeaker = speaker, fDialpad = dialpad;
        final PendingIntent open = n.fullScreenIntent != null ? n.fullScreenIntent : n.contentIntent;
        final long when = n.when;

        h.post(() -> {
            // [CHANGED] phone-state se bana popup ho to usi ko adopt karo, dobara mat dikhao
            boolean sameCall = callActive && !callDemo && incoming == callIncoming && mode == CALL
                    && ((key != null && key.equals(callKey)) || "phone".equals(callKey));
            if (sameCall) {
                callKey = key;
                callOpenPi = open;
                callAnswerPi = fAnswer;
                callDeclinePi = fDecline;
                callMutePi = fMute;
                callSpeakerPi = fSpeaker;
                callDialpadPi = fDialpad;
                return;
            }
            callActive = true;
            callDemo = false;
            callKey = key;
            callIncoming = incoming;
            callTitle = title;
            callText = text;
            callOpenPi = open;
            callAnswerPi = fAnswer;
            callDeclinePi = fDecline;
            callMutePi = fMute;
            callSpeakerPi = fSpeaker;
            callDialpadPi = fDialpad;
            callWhen = when;
            isMuted = false;
            isSpeakerOn = false;
            showCall();
        });
    }

    void demoCall(final boolean incoming) {
        h.post(() -> {
            callActive = true;
            callDemo = true;
            callKey = "demo";
            callIncoming = incoming;
            callTitle = incoming ? "Private Number" : "Rahul Sharma";
            callText = incoming ? "Incoming call" : "Ongoing call";
            callOpenPi = null;
            callAnswerPi = null;
            callDeclinePi = null;
            callMutePi = null; callSpeakerPi = null; callDialpadPi = null;
            callWhen = System.currentTimeMillis();
            isMuted = false; isSpeakerOn = false;
            showCall();
        });
    }

    private void showCall() {
        if (!canShow()) return;
        if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        removeNow();
        callSerial++;
        final int serial = callSerial;
        Skin sk = pickSkin();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(callIncoming ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        root.setGravity(callIncoming ? Gravity.CENTER_VERTICAL : Gravity.CENTER_HORIZONTAL);
        root.setBackground(skinBg(sk, dp(callIncoming ? 28 : 32), GradientDrawable.Orientation.TL_BR));

        Runnable openCall = () -> fire(callOpenPi);

        if (callIncoming) {
            root.setPadding(dp(16), dp(12), dp(16), dp(12));

            boolean isUnknown = TextUtils.isEmpty(callTitle) || "Private Number".contentEquals(callTitle);
            ContactAvatarView avatar = new ContactAvatarView(this, sk.accent, isUnknown);
            root.addView(avatar, new LinearLayout.LayoutParams(dp(54), dp(54)));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(14), 0, dp(8), 0);
            TextView t1 = new TextView(this);
            t1.setTextColor(Color.WHITE);
            t1.setTextSize(17);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);                // [CHANGED] naam clip na ho
            t1.setText(TextUtils.isEmpty(callTitle) ? "Unknown" : callTitle);
            col.addView(t1);
            TextView t2 = new TextView(this);
            t2.setTextColor(0xFF86EFAC);
            t2.setTextSize(13);
            t2.setSingleLine(true);
            t2.setText(TextUtils.isEmpty(callText) ? "Incoming call" : callText);
            col.addView(t2);
            root.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            boolean showBtns = true;                                   // [CHANGED] buttons hamesha dikhao
            if (showBtns) {
                CallActionBtn dec = new CallActionBtn(this, CallActionBtn.TYPE_END);
                CallActionBtn acc = new CallActionBtn(this, CallActionBtn.TYPE_ANSWER);
                LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(dp(50), dp(50));
                bl.leftMargin = dp(4);

                root.addView(acc, bl);
                root.addView(dec, new LinearLayout.LayoutParams(bl));

                acc.setScaleX(0f); acc.setScaleY(0f); acc.setAlpha(0f);
                dec.setScaleX(0f); dec.setScaleY(0f); dec.setAlpha(0f);

                acc.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).setStartDelay(100).start();
                dec.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(300).setStartDelay(250).start();

                // [CHANGED] decline / answer ab TelecomManager fallback ke saath
                dec.setOnClickListener(v -> {
                    endCall();
                    endCallSoon(serial, 700);
                });
                acc.setOnClickListener(v -> {
                    answerCall();
                    h.postDelayed(() -> {
                        if (serial == callSerial) {
                            callIncoming = false;
                            callWhen = System.currentTimeMillis();
                            showCall();
                        }
                    }, 800);
                });

                ObjectAnimator pulse = ObjectAnimator.ofPropertyValuesHolder(acc,
                        PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.1f),
                        PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.1f));
                pulse.setDuration(800);
                pulse.setStartDelay(500);
                pulse.setRepeatMode(ObjectAnimator.REVERSE);
                pulse.setRepeatCount(ObjectAnimator.INFINITE);
                pulse.start();
            }
        } else {
            root.setPadding(dp(18), dp(16), dp(18), dp(16));

            LinearLayout topRow = new LinearLayout(this);
            topRow.setOrientation(LinearLayout.HORIZONTAL);
            topRow.setGravity(Gravity.CENTER_VERTICAL);

            ContactAvatarView avatar = new ContactAvatarView(this, sk.accent, false);
            topRow.addView(avatar, new LinearLayout.LayoutParams(dp(44), dp(44)));

            LinearLayout infoCol = new LinearLayout(this);
            infoCol.setOrientation(LinearLayout.VERTICAL);
            infoCol.setPadding(dp(12), 0, dp(8), 0);

            TextView t1 = new TextView(this);
            t1.setTextColor(Color.WHITE);
            t1.setTextSize(16);
            t1.setTypeface(Typeface.DEFAULT_BOLD);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            t1.setText(TextUtils.isEmpty(callTitle) ? "On call" : callTitle);
            infoCol.addView(t1);

            chrono = new Chronometer(this);
            chrono.setTextColor(0xFF4ADE80);
            chrono.setTextSize(14);
            chrono.setTypeface(Typeface.DEFAULT_BOLD);
            long now = System.currentTimeMillis();
            long age = (callWhen > 0 && callWhen <= now) ? now - callWhen : 0;
            chrono.setBase(SystemClock.elapsedRealtime() - age);
            chrono.start();
            infoCol.addView(chrono);

            topRow.addView(infoCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            WaveView wave = new WaveView(this, sk.accent);
            topRow.addView(wave, new LinearLayout.LayoutParams(dp(30), dp(30)));

            root.addView(topRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            LinearLayout btnRow = new LinearLayout(this);
            btnRow.setOrientation(LinearLayout.HORIZONTAL);
            btnRow.setGravity(Gravity.CENTER);
            btnRow.setPadding(0, dp(16), 0, 0);

            CallActionBtn muteBtn = new CallActionBtn(this, CallActionBtn.TYPE_MUTE);
            CallActionBtn dialpadBtn = new CallActionBtn(this, CallActionBtn.TYPE_DIALPAD);
            CallActionBtn speakerBtn = new CallActionBtn(this, CallActionBtn.TYPE_SPEAKER);
            CallActionBtn endBtn = new CallActionBtn(this, CallActionBtn.TYPE_END);

            if (isMuted) muteBtn.toggle();
            if (isSpeakerOn) speakerBtn.toggle();

            LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(dp(50), dp(50));
            btnLp.leftMargin = dp(4);
            btnLp.rightMargin = dp(4);

            btnRow.addView(muteBtn, btnLp);
            btnRow.addView(dialpadBtn, new LinearLayout.LayoutParams(btnLp));
            btnRow.addView(speakerBtn, new LinearLayout.LayoutParams(btnLp));

            LinearLayout.LayoutParams endLp = new LinearLayout.LayoutParams(btnLp);
            endLp.leftMargin = dp(8);
            btnRow.addView(endBtn, endLp);

            root.addView(btnRow);

            // mute (pehle jaisa, ye chal raha tha)
            muteBtn.setOnClickListener(v -> {
                muteBtn.toggle();
                if (callMutePi != null) fire(callMutePi);
                else toggleMuteAudio();
            });

            // [CHANGED] speaker
            speakerBtn.setOnClickListener(v -> onSpeakerClick(speakerBtn));

            // [CHANGED] dialpad -> in-call keypad khulega
            dialpadBtn.setOnClickListener(v -> {
                if (callDialpadPi != null) fire(callDialpadPi);
                else openInCallScreen(true);
            });

            // [CHANGED] end call
            endBtn.setOnClickListener(v -> {
                endCall();
                endCallSoon(serial, 500);
            });
        }

        attachTap(root, null, openCall);

        int g = glowPx();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int windowW = Math.min(screenW - dp(16), dp(callIncoming ? 380 : 360) + 2 * g);
        FrameLayout outer = wrapGlow(root, true, dp(callIncoming ? 28 : 32), GREEN);
        outer.setAlpha(0f);
        if (!addWindow(outer, windowW)) return;
        island = outer;
        mode = CALL;
        popIn(outer);

        if (callIncoming) {
            glowPulse = ObjectAnimator.ofFloat(glow, View.ALPHA, 0.3f, 1f);
            glowPulse.setDuration(800);
            glowPulse.setRepeatMode(ObjectAnimator.REVERSE);
            glowPulse.setRepeatCount(ObjectAnimator.INFINITE);
            glowPulse.setInterpolator(new LinearInterpolator());
            glowPulse.start();
        }

        h.removeCallbacks(callTimeout);
        if (callDemo) h.postDelayed(callTimeout, 15000);
    }

    private void endCallSoon(final int serial, long delayMs) {
        h.postDelayed(() -> {
            if (serial == callSerial && mode == CALL) {
                callActive = false;
                callDemo = false;
                callKey = null;
                removeNow();
                restoreBase();
            }
        }, delayMs);
    }

    private void restoreBase() {
        if (callActive) {
            if (mode == NONE) showCall();
            return;
        }
        if (musicActive) ensureMusic();
    }

    private class Watch extends MediaController.Callback {
        final MediaController c;
        Watch(MediaController c) { this.c = c; }
        @Override public void onPlaybackStateChanged(PlaybackState s) { onState(c); }
        @Override public void onMetadataChanged(MediaMetadata m) { onMeta(c); }
        @Override public void onSessionDestroyed() { onGone(c); }
    }

    private boolean same(MediaController a, MediaController b) {
        return a != null && b != null && a.getSessionToken().equals(b.getSessionToken());
    }

    private void onSessions(List<MediaController> list) {
        for (Watch w : watches) {
            try { w.c.unregisterCallback(w); } catch (Exception ignored) { }
        }
        watches.clear();
        if (list == null) list = new ArrayList<>();

        MediaController playing = null;
        boolean stillThere = false;
        for (MediaController c : list) {
            Watch w = new Watch(c);
            c.registerCallback(w, h);
            watches.add(w);
            PlaybackState s = c.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING && playing == null) playing = c;
            if (same(c, mc)) stillThere = true;
        }

        if (playing != null) {
            onState(playing);
        } else if (!stillThere && mc != null) {
            mc = null;
            musicActive = false;
            if (mode == MUSIC) removeNow();
        }
    }

    private void onState(MediaController c) {
        PlaybackState s = c.getPlaybackState();
        int st = s == null ? PlaybackState.STATE_NONE : s.getState();

        if (st == PlaybackState.STATE_PLAYING) {
            mc = c;
            musicActive = true;
            h.removeCallbacks(pauseHide);
            ensureMusic();
            updateMusicUi();
            if (mode == MUSIC && expanded) {
                h.removeCallbacks(tick);
                h.post(tick);
            }
            return;
        }

        if (!same(c, mc)) return;

        if (st == PlaybackState.STATE_PAUSED) {
            h.removeCallbacks(pauseHide);
            h.postDelayed(pauseHide, PAUSE_KEEP_MS);
            updateMusicUi();
        } else if (st == PlaybackState.STATE_STOPPED || st == PlaybackState.STATE_NONE
                || st == PlaybackState.STATE_ERROR) {
            musicActive = false;
            h.removeCallbacks(pauseHide);
            if (mode == MUSIC) removeNow();
        } else {
            updateMusicUi();
        }
    }

    private void onMeta(MediaController c) {
        if (!same(c, mc)) return;
        String key = currentKey();
        if (mode == MUSIC) {
            updateMusicUi();
            if (!key.isEmpty() && !key.equals(lastExpandedKey)) {
                lastExpandedKey = key;
                expandTemp();
            }
        } else if (musicActive) {
            ensureMusic();
        }
    }

    private void onGone(MediaController c) {
        if (same(c, mc)) {
            mc = null;
            musicActive = false;
            if (mode == MUSIC) removeNow();
        }
    }

    private boolean isPlaying() {
        if (mc == null) return false;
        PlaybackState s = mc.getPlaybackState();
        return s != null && s.getState() == PlaybackState.STATE_PLAYING;
    }

    private String currentKey() {
        if (mc == null) return "";
        MediaMetadata m = mc.getMetadata();
        if (m == null) return "";
        String t = m.getString(MediaMetadata.METADATA_KEY_TITLE);
        String a = m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (t == null) return "";
        return t + "|" + (a == null ? "" : a);
    }

    private void openMusicApp() {
        if (mc == null) return;
        try {
            PendingIntent sa = mc.getSessionActivity();
            if (sa != null) {
                sa.send();
                return;
            }
        } catch (Exception ignored) { }
        try {
            Intent i = getPackageManager().getLaunchIntentForPackage(mc.getPackageName());
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            }
        } catch (Exception ignored) { }
    }

    private void ensureMusic() {
        if (mode == NOTIF || mode == CALL) return;
        if (!canShow()) return;
        if (mc == null) return;
        if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        if (mode == MUSIC && island != null) {
            updateMusicUi();
            return;
        }

        curSkin = pickSkin();
        LinearLayout p = buildMusicPill(curSkin);
        FrameLayout outer = wrapGlow(p, true, dp(22), curSkin.accent);
        glowPulse = ObjectAnimator.ofFloat(glow, View.ALPHA, 0.45f, 1f);
        glowPulse.setDuration(1400);
        glowPulse.setRepeatMode(ObjectAnimator.REVERSE);
        glowPulse.setRepeatCount(ObjectAnimator.INFINITE);
        glowPulse.setInterpolator(new LinearInterpolator());

        outer.setAlpha(0f);

        int screenW = getResources().getDisplayMetrics().widthPixels;
        if (expandedWidth <= 0) expandedWidth = Math.min(screenW - dp(16), dp(380));
        if (compactWidth <= 0) compactWidth = dp(240);

        if (!addWindow(outer, compactWidth)) return;
        island = outer;
        pill = p;
        mode = MUSIC;
        expanded = false;
        popIn(outer);
        updateMusicUi();

        String key = currentKey();
        if (!key.isEmpty() && !key.equals(lastExpandedKey)) {
            lastExpandedKey = key;
            expandTemp();
        }
    }

    private LinearLayout buildMusicPill(Skin sk) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));
        bgDrawable = skinBg(sk, dp(22), GradientDrawable.Orientation.LEFT_RIGHT);
        root.setBackground(bgDrawable);

        compactRow = new LinearLayout(this);
        compactRow.setOrientation(LinearLayout.HORIZONTAL);
        compactRow.setGravity(Gravity.CENTER_VERTICAL);
        artSmall = roundImage(dp(13));
        compactRow.addView(artSmall, new LinearLayout.LayoutParams(dp(30), dp(30)));

        compactTitle = new TextView(this);
        compactTitle.setTextColor(Color.WHITE);
        compactTitle.setTextSize(13);
        compactTitle.setTypeface(Typeface.DEFAULT_BOLD);
        compactTitle.setSingleLine(true);
        compactTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams ctlp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        ctlp.leftMargin = dp(10);
        ctlp.rightMargin = dp(10);
        compactRow.addView(compactTitle, ctlp);

        barsSmall = new Bars(this, sk.accent);
        compactRow.addView(barsSmall, new LinearLayout.LayoutParams(dp(20), dp(18)));
        root.addView(compactRow);

        expandedBox = new LinearLayout(this);
        expandedBox.setOrientation(LinearLayout.VERTICAL);
        expandedBox.setVisibility(View.GONE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        artBig = roundImage(dp(28));
        head.addView(artBig, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(14), 0, dp(8), 0);
        tvTitle = new TextView(this);
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(16);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setSingleLine(true);
        tvTitle.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(tvTitle);
        tvArtist = new TextView(this);
        tvArtist.setTextColor(SUB_TEXT);
        tvArtist.setTextSize(13);
        tvArtist.setSingleLine(true);
        tvArtist.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(tvArtist);
        head.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        barsBig = new Bars(this, sk.accent);
        head.addView(barsBig, new LinearLayout.LayoutParams(dp(22), dp(18)));
        expandedBox.addView(head);

        progress = new ProgBar(this, sk.accent);
        progress.setSeekCb(new ProgBar.SeekCb() {
            @Override
            public void onScrub(long ms) {
                if (tvPos != null) tvPos.setText(fmt(ms));
                bump();
            }

            @Override
            public void onSeek(long ms) {
                if (mc != null) mc.getTransportControls().seekTo(ms);
                bump();
            }
        });
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(26));
        plp.topMargin = dp(6);
        expandedBox.addView(progress, plp);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        tvPos = new TextView(this);
        tvPos.setTextColor(SUB_TEXT);
        tvPos.setTextSize(11);
        tvTotal = new TextView(this);
        tvTotal.setTextColor(SUB_TEXT);
        tvTotal.setTextSize(11);
        tvTotal.setGravity(Gravity.END);
        times.addView(tvPos, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(tvTotal, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        expandedBox.addView(times);

        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER);
        btnPrev = new Ctl(this, 0, sk.accent);
        btnPlay = new Ctl(this, 2, sk.accent);
        btnNext = new Ctl(this, 3, sk.accent);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(60), dp(46));
        LinearLayout.LayoutParams plp2 = new LinearLayout.LayoutParams(dp(60), dp(60));
        plp2.leftMargin = dp(10);
        plp2.rightMargin = dp(10);
        ctl.addView(btnPrev, slp);
        ctl.addView(btnPlay, plp2);
        ctl.addView(btnNext, slp);
        LinearLayout.LayoutParams ctlp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ctlp2.topMargin = dp(4);
        expandedBox.addView(ctl, ctlp2);
        root.addView(expandedBox);

        btnPrev.setOnClickListener(v -> {
            if (mc != null) mc.getTransportControls().skipToPrevious();
            bump();
        });
        btnNext.setOnClickListener(v -> {
            if (mc != null) mc.getTransportControls().skipToNext();
            bump();
        });
        btnPlay.setOnClickListener(v -> {
            if (mc != null) {
                if (isPlaying()) mc.getTransportControls().pause();
                else mc.getTransportControls().play();
            }
            bump();
        });

        attachTap(root, () -> {
            if (expanded) setExpanded(false);
            else expandTemp();
        }, this::openMusicApp);
        return root;
    }

    private void bump() {
        h.removeCallbacks(collapseR);
        h.postDelayed(collapseR, EXPAND_MS + 2000);
    }

    private void expandTemp() {
        setExpanded(true);
        h.removeCallbacks(collapseR);
        h.postDelayed(collapseR, EXPAND_MS);
    }

    private void setExpanded(boolean e) {
        if (mode != MUSIC || island == null || compactRow == null || pill == null) return;
        expanded = e;
        compactRow.setVisibility(e ? View.GONE : View.VISIBLE);
        expandedBox.setVisibility(e ? View.VISIBLE : View.GONE);

        WindowManager.LayoutParams lp = (WindowManager.LayoutParams) island.getLayoutParams();
        int screenW = getResources().getDisplayMetrics().widthPixels;

        if (e) {
            if (expandedWidth <= 0) expandedWidth = Math.min(screenW - dp(16), dp(380));
            lp.width = expandedWidth;
            pill.setPadding(dp(18), dp(16), dp(18), dp(10));
            bgDrawable.setOrientation(GradientDrawable.Orientation.TL_BR);
            bgDrawable.setCornerRadius(dp(34));
            if (glow != null) glow.setCorner(dp(34));
            h.removeCallbacks(tick);
            h.post(tick);
        } else {
            if (compactWidth <= 0) compactWidth = dp(240);
            lp.width = compactWidth;
            pill.setPadding(dp(12), dp(8), dp(12), dp(8));
            bgDrawable.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
            bgDrawable.setCornerRadius(dp(22));
            if (glow != null) glow.setCorner(dp(22));
            h.removeCallbacks(tick);
            h.removeCallbacks(collapseR);
        }

        try { curWm.updateViewLayout(island, lp); } catch (Exception ignored) { }
        applyAnim();
        popIn(island);
    }

    private void updateMusicUi() {
        if (mode != MUSIC || island == null || mc == null || tvTitle == null) return;
        MediaMetadata m = mc.getMetadata();
        String title = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null && m != null) artist = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);

        if (compactTitle != null) compactTitle.setText(title == null ? "Playing" : title);
        tvTitle.setText(title == null ? "Playing" : title);
        tvArtist.setText(artist == null ? "" : artist);

        Bitmap bmp = null;
        if (m != null) {
            bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (bmp == null) bmp = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            if (bmp == null) bmp = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
        }
        if (bmp != null) {
            artSmall.setImageBitmap(bmp);
            artBig.setImageBitmap(bmp);
        } else {
            try {
                Drawable d = getPackageManager().getApplicationIcon(mc.getPackageName());
                artSmall.setImageDrawable(d);
                artBig.setImageDrawable(d);
            } catch (Exception ignored) { }
        }
        btnPlay.setKind(isPlaying() ? 2 : 1);
        updateProgress();
        applyAnim();
    }

    private void updateProgress() {
        if (progress == null || mc == null) return;
        PlaybackState s = mc.getPlaybackState();
        MediaMetadata m = mc.getMetadata();

        long dur = 0;
        if (m != null) dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION);

        long pos = 0;
        if (s != null) {
            pos = Math.max(0, s.getPosition());
            if (s.getState() == PlaybackState.STATE_PLAYING) {
                long dt = SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime();
                pos += (long) (dt * s.getPlaybackSpeed());
            }
        }

        if (dur > 0) {
            pos = Math.max(0, Math.min(pos, dur));
            progress.setProgress(pos, dur, isPlaying());
            tvTotal.setText(fmt(dur));
        } else {
            progress.setProgress(0, 0, false);
            tvTotal.setText("--:--");
        }
        if (!progress.isDragging()) tvPos.setText(fmt(pos));
    }

    private String fmt(long ms) {
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void applyAnim() {
        if (mode != MUSIC) return;
        boolean pl = isPlaying();
        setSpin(glowPulse, pl);
        if (barsSmall != null) barsSmall.setPlaying(pl);
        if (barsBig != null) barsBig.setPlaying(pl);
    }

    private void setSpin(ObjectAnimator a, boolean run) {
        if (a == null) return;
        if (run) {
            if (!a.isStarted()) a.start();
            else if (a.isPaused()) a.resume();
        } else if (a.isStarted() && !a.isPaused()) {
            a.pause();
        }
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private int glowPx() { return dp(12); }

    private boolean canShow() {
        return IslandAccess.instance != null || Settings.canDrawOverlays(this);
    }

    private FrameLayout wrapGlow(final View pillView, final boolean fillWidth, float corner, int color) {
        int g = glowPx();
        final Glow gv = new Glow(this, g, corner, color);
        FrameLayout f = new FrameLayout(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                measureChildWithMargins(pillView, widthMeasureSpec, 0, heightMeasureSpec, 0);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pillView.getLayoutParams();

                int width;
                if (fillWidth) {
                    width = MeasureSpec.getSize(widthMeasureSpec);
                } else {
                    width = pillView.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
                }
                int height = pillView.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;

                setMeasuredDimension(
                        resolveSize(width, widthMeasureSpec),
                        resolveSize(height, heightMeasureSpec));

                gv.measure(
                        MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY));
            }
        };
        glow = gv;
        f.addView(gv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                fillWidth ? FrameLayout.LayoutParams.MATCH_PARENT : FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(g, g, g, g);
        lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;

        f.addView(pillView, lp);
        return f;
    }

    @SuppressWarnings("deprecation")
    private boolean addWindow(View v, int width) {
        IslandAccess acc = IslandAccess.instance;
        WindowManager useWm = acc != null
                ? (WindowManager) acc.getSystemService(WINDOW_SERVICE) : wm;
        int type = acc != null
                ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
                : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                width,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT);

        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = dp(8) - glowPx();
        try {
            useWm.addView(v, lp);
            curWm = useWm;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void popIn(final View v) {
        v.post(() -> {
            v.setPivotX(v.getWidth() / 2f);
            v.setPivotY(0f);
            v.setScaleX(0.3f);
            v.setScaleY(0.5f);
            v.setAlpha(0f);
            v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(380)
                    .setInterpolator(new OvershootInterpolator(0.9f))
                    .start();
        });
    }

    private void attachTap(View v, final Runnable single, final Runnable dbl) {
        final GestureDetector gd = new GestureDetector(this,
                new GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onDown(MotionEvent e) {
                        return true;
                    }

                    @Override
                    public boolean onSingleTapConfirmed(MotionEvent e) {
                        if (single != null) single.run();
                        return true;
                    }

                    @Override
                    public boolean onDoubleTap(MotionEvent e) {
                        if (dbl != null) dbl.run();
                        return true;
                    }
                });
        v.setOnTouchListener((view, ev) -> {
            if (scaleDetector != null) scaleDetector.onTouchEvent(ev);
            gd.onTouchEvent(ev);
            return true;
        });
    }

    private void removeNow() {
        h.removeCallbacks(notifHide);
        h.removeCallbacks(collapseR);
        h.removeCallbacks(tick);
        if (island != null) {
            island.animate().cancel();
            try { (curWm != null ? curWm : wm).removeView(island); } catch (Exception ignored) { }
            island = null;
        }
        if (glowPulse != null) glowPulse.cancel();
        if (chrono != null) chrono.stop();
        glowPulse = null;
        chrono = null;
        glow = null;
        pill = null;
        barsSmall = null;
        barsBig = null;
        mode = NONE;
        expanded = false;
        compactRow = null;
        expandedBox = null;
        progress = null;
        tvTitle = null;
        compactTitle = null;
    }

    private ImageView roundImage(final int radius) {
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        return iv;
    }

    // ---------- DRAWN VIEWS ----------

    static class ContactAvatarView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean isUnknown;

        ContactAvatarView(Context c, int themeColor, boolean isUnknown) {
            super(c);
            this.isUnknown = isUnknown;
            bgPaint.setColor(themeColor);
            bgPaint.setStyle(Paint.Style.FILL);

            iconPaint.setColor(Color.WHITE);
            iconPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight();
            float cx = w / 2f, cy = hh / 2f;
            float r = Math.min(w, hh) / 2f;
            float d = getResources().getDisplayMetrics().density;

            cv.drawCircle(cx, cy, r, bgPaint);

            float headR = r * 0.25f;
            float bodyY = cy + r * 0.1f;
            cv.drawCircle(cx, cy - r * 0.25f, headR, iconPaint);
            cv.drawArc(new RectF(cx - r * 0.45f, bodyY, cx + r * 0.45f, bodyY + r * 0.6f), 180, 180, true, iconPaint);

            float brCx = cx + r * 0.55f;
            float brCy = cy + r * 0.55f;
            float brR = r * 0.45f;

            Paint miniBg = new Paint(Paint.ANTI_ALIAS_FLAG);
            Paint miniBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
            Paint miniIcon = new Paint(Paint.ANTI_ALIAS_FLAG);

            if (isUnknown) {
                miniBg.setColor(0xFF1A1A1A);
                miniBorder.setColor(0x66FFFFFF);
            } else {
                miniBg.setColor(bgPaint.getColor());
                miniBorder.setColor(Color.WHITE);
            }

            miniBorder.setStyle(Paint.Style.STROKE);
            miniBorder.setStrokeWidth(2f * d);

            cv.drawCircle(brCx, brCy, brR, miniBg);
            cv.drawCircle(brCx, brCy, brR, miniBorder);

            miniIcon.setColor(Color.WHITE);
            miniIcon.setStyle(Paint.Style.STROKE);
            miniIcon.setStrokeWidth(1.5f * d);
            miniIcon.setStrokeCap(Paint.Cap.ROUND);
            miniIcon.setStrokeJoin(Paint.Join.ROUND);

            if (isUnknown) {
                cv.drawLine(brCx - brR * 0.4f, brCy, brCx + brR * 0.4f, brCy, miniIcon);
                cv.drawLine(brCx, brCy - brR * 0.4f, brCx, brCy + brR * 0.4f, miniIcon);
            } else {
                cv.save();
                cv.translate(brCx, brCy);
                cv.rotate(-45f);
                cv.drawArc(new RectF(-brR * 0.6f, -brR * 0.6f, brR * 0.6f, brR * 0.6f), 200, 140, false, miniIcon);
                float ex = (float) (brR * 0.6f * Math.cos(Math.toRadians(200)));
                float ey = (float) (brR * 0.6f * Math.sin(Math.toRadians(200)));
                cv.drawLine(ex, ey, ex, ey + brR * 0.4f, miniIcon);
                cv.drawLine(-ex, ey, -ex, ey + brR * 0.4f, miniIcon);
                cv.restore();
            }
        }
    }

    static class CallActionBtn extends View {
        static final int TYPE_MUTE = 0, TYPE_DIALPAD = 1, TYPE_SPEAKER = 2, TYPE_END = 3, TYPE_ANSWER = 4;
        private final int type;
        private boolean active = false;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint icon = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float scale = 1f;

        CallActionBtn(Context c, int type) {
            super(c);
            this.type = type;

            if (type == TYPE_END || type == TYPE_ANSWER) {
                bg.setColor(type == TYPE_END ? RED : GREEN);
            } else {
                bg.setColor(0x33FFFFFF);
            }

            icon.setColor(Color.WHITE);
            icon.setStyle(Paint.Style.STROKE);
            icon.setStrokeCap(Paint.Cap.ROUND);
            icon.setStrokeJoin(Paint.Join.ROUND);
        }

        public void toggle() {
            active = !active;
            bg.setColor(active ? Color.WHITE : 0x33FFFFFF);
            icon.setColor(active ? Color.BLACK : Color.WHITE);
            invalidate();
        }

        // [NEW]
        public void setActive(boolean a) {
            if (active != a) toggle();
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() == MotionEvent.ACTION_DOWN) {
                scale = 0.85f;
                invalidate();
            } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
                scale = 1f;
                invalidate();
                performClick();
            }
            return true;
        }

        @Override
        public boolean performClick() {
            return super.performClick();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight();
            float cx = w / 2f, cy = hh / 2f;
            float r = Math.min(w, hh) / 2f * scale;
            float d = getResources().getDisplayMetrics().density;

            cv.drawCircle(cx, cy, r * 0.95f, bg);

            icon.setColor(active && type != TYPE_END && type != TYPE_ANSWER ? Color.BLACK : Color.WHITE);
            icon.setStrokeWidth(2.0f * d);

            cv.save();
            cv.translate(cx, cy);
            float s = r * 0.45f;

            if (type == TYPE_END) {
                icon.setStyle(Paint.Style.FILL);
                Path p = new Path();
                p.moveTo(-s * 0.9f, -s * 0.15f);
                p.quadTo(0, -s * 0.65f, s * 0.9f, -s * 0.15f);
                p.lineTo(s * 0.7f, s * 0.35f);
                p.quadTo(0, -s * 0.15f, -s * 0.7f, s * 0.35f);
                p.close();
                cv.drawPath(p, icon);
            } else if (type == TYPE_ANSWER) {
                cv.rotate(-135f);
                icon.setStrokeWidth(2.5f * d);
                cv.drawArc(new RectF(-s, -s, s, s), 200, 140, false, icon);
                float ex = (float) (s * Math.cos(Math.toRadians(200)));
                float ey = (float) (s * Math.sin(Math.toRadians(200)));
                cv.drawLine(ex, ey, ex, ey + s * 0.6f, icon);
                cv.drawLine(-ex, ey, -ex, ey + s * 0.6f, icon);
            } else if (type == TYPE_MUTE) {
                icon.setStyle(Paint.Style.FILL_AND_STROKE);
                cv.drawRoundRect(new RectF(-s * 0.4f, -s * 0.8f, s * 0.4f, s * 0.8f), s * 0.4f, s * 0.4f, icon);
                cv.drawArc(new RectF(-s * 1.2f, -s * 1.2f, s * 1.2f, s * 1.2f), -45, 90, false, icon);
                cv.drawLine(0, s * 0.9f, 0, s * 1.4f, icon);
                cv.drawLine(-s * 0.6f, s * 1.4f, s * 0.6f, s * 1.4f, icon);
                if (active) {
                    icon.setStrokeWidth(2f * d);
                    cv.drawLine(-s * 1.2f, -s * 1.2f, s * 1.2f, s * 1.2f, icon);
                }
            } else if (type == TYPE_DIALPAD) {
                icon.setStyle(Paint.Style.FILL);
                float gap = s * 0.6f;
                for (int i = -1; i <= 1; i++) {
                    for (int j = -1; j <= 1; j++) {
                        cv.drawCircle(i * gap, j * gap, s * 0.18f, icon);
                    }
                }
            } else if (type == TYPE_SPEAKER) {
                icon.setStyle(Paint.Style.FILL);
                Path p = new Path();
                p.moveTo(-s * 0.8f, -s * 0.4f);
                p.lineTo(-s * 0.2f, -s * 0.4f);
                p.lineTo(s * 0.4f, -s * 0.9f);
                p.lineTo(s * 0.4f, s * 0.9f);
                p.lineTo(-s * 0.2f, s * 0.4f);
                p.lineTo(-s * 0.8f, s * 0.4f);
                p.close();
                cv.drawPath(p, icon);
                icon.setStyle(Paint.Style.STROKE);
                cv.drawArc(new RectF(s * 0.2f, -s * 0.8f, s * 1.6f, s * 0.8f), -60, 120, false, icon);
            }
            cv.restore();
        }
    }

    static class WaveView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;

        WaveView(Context c, int color) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            p.setColor(color);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas cv) {
            if (!isShown() || getWindowVisibility() != VISIBLE) return;

            float w = getWidth(), hh = getHeight();
            float cx = w / 2f, cy = hh / 2f;
            float t = SystemClock.uptimeMillis() / 200f;
            float bw = 2.5f * d;
            float gap = 2f * d;

            for (int i = 0; i < 4; i++) {
                float f = 0.3f + 0.7f * (0.5f + 0.5f * (float) Math.sin(t + i * 1.2f));
                float bh = hh * f * 0.7f;
                float x = cx - (4 * bw + 3 * gap) / 2f + i * (bw + gap);
                float top = cy - bh / 2f;
                cv.drawRoundRect(new RectF(x, top, x + bw, top + bh), bw / 2f, bw / 2f, p);
            }
            postInvalidateDelayed(60);
        }
    }

    static class Glow extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final int pad;
        private float corner;

        Glow(Context c, int pad, float corner, int color) {
            super(c);
            this.pad = pad;
            this.corner = corner;
            p.setColor(color);
        }

        void setCorner(float c) {
            corner = c;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight();
            if (w == 0 || hh == 0) return;
            int steps = 8;
            for (int i = steps; i >= 1; i--) {
                float t = i / (float) (steps + 1);
                float out = pad * i / (float) steps;
                p.setAlpha((int) (62 * (1 - t) * (1 - t)));
                r.set(pad - out, pad - out, w - pad + out, hh - pad + out);
                cv.drawRoundRect(r, corner + out, corner + out, p);
            }
        }
    }

    static class Bars extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean playing;

        Bars(Context c, int accent) {
            super(c);
            p.setColor(accent);
            halo.setColor(accent);
            halo.setAlpha(70);
        }

        void setPlaying(boolean b) {
            if (playing != b) {
                playing = b;
                invalidate();
            }
        }

        @Override
        public void onScreenStateChanged(int screenState) {
            super.onScreenStateChanged(screenState);
            if (screenState == View.SCREEN_STATE_ON && playing) invalidate();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == View.VISIBLE && playing) invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight(), bw = w / 5f;
            float t = SystemClock.uptimeMillis() / 1000f;
            float[] still = {0.4f, 0.8f, 0.55f};
            for (int i = 0; i < 3; i++) {
                float f = playing
                        ? 0.25f + 0.75f * (0.5f + 0.5f * (float) Math.sin(t * (5f + i * 1.9f) + i * 2.1f))
                        : still[i];
                float bh = hh * f;
                float x = i * bw * 2f;
                float top = (hh - bh) / 2f;
                cv.drawRoundRect(new RectF(x - bw * 0.4f, top - bw * 0.4f, x + bw * 1.4f, top + bh + bw * 0.4f),
                        bw, bw, halo);
                cv.drawRoundRect(new RectF(x, top, x + bw, top + bh), bw / 2f, bw / 2f, p);
            }
            if (playing) postInvalidateDelayed(40);
        }
    }

    static class ProgBar extends View {
        interface SeekCb {
            void onScrub(long ms);
            void onSeek(long ms);
        }

        private final Paint rest = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint played = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private long posMs, durMs, t0, dragMs;
        private boolean playing, dragging;
        private SeekCb cb;

        ProgBar(Context c, int accent) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            rest.setStyle(Paint.Style.STROKE);
            rest.setStrokeWidth(3f * d);
            rest.setStrokeCap(Paint.Cap.ROUND);
            rest.setColor(Color.parseColor("#44FFFFFF"));
            played.setStyle(Paint.Style.STROKE);
            played.setStrokeWidth(3f * d);
            played.setStrokeCap(Paint.Cap.ROUND);
            played.setColor(accent);
            glowP.setStyle(Paint.Style.STROKE);
            glowP.setStrokeWidth(8f * d);
            glowP.setStrokeCap(Paint.Cap.ROUND);
            glowP.setColor(accent);
            glowP.setAlpha(80);
            knob.setColor(Color.WHITE);
            halo.setColor(accent);
            halo.setAlpha(90);
        }

        void setSeekCb(SeekCb c) { cb = c; }
        boolean isDragging() { return dragging; }

        void setProgress(long pos, long dur, boolean isPlaying) {
            if (dragging) return;
            posMs = pos;
            durMs = dur;
            t0 = SystemClock.elapsedRealtime();
            playing = isPlaying;
            invalidate();
        }

        private long msFromX(float x) {
            float x0 = 8f * d, x1 = getWidth() - 8f * d;
            float f = (x - x0) / Math.max(1f, x1 - x0);
            f = Math.max(0f, Math.min(1f, f));
            return (long) (f * durMs);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (durMs <= 0) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    dragMs = msFromX(e.getX());
                    if (cb != null) cb.onScrub(dragMs);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (dragging) {
                        dragMs = msFromX(e.getX());
                        if (cb != null) cb.onScrub(dragMs);
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (dragging) {
                        dragging = false;
                        posMs = dragMs;
                        t0 = SystemClock.elapsedRealtime();
                        invalidate();
                        if (cb != null) cb.onSeek(posMs);
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    invalidate();
                    return true;
                default:
                    return super.onTouchEvent(e);
            }
        }

        @Override
        public void onScreenStateChanged(int screenState) {
            super.onScreenStateChanged(screenState);
            if (screenState == View.SCREEN_STATE_ON && playing) invalidate();
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == View.VISIBLE && playing) invalidate();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight(), cy = hh / 2f;
            float x0 = 8f * d, x1 = w - 8f * d, len = x1 - x0;
            long cur = dragging ? dragMs : posMs + (playing ? SystemClock.elapsedRealtime() - t0 : 0);
            float frac = durMs > 0 ? Math.max(0f, Math.min(1f, cur / (float) durMs)) : 0f;
            float px = x0 + len * frac;

            cv.drawLine(x0, cy, x1, cy, rest);
            if (px > x0) {
                cv.drawLine(x0, cy, px, cy, glowP);
                cv.drawLine(x0, cy, px, cy, played);
            }
            cv.drawCircle(px, cy, (dragging ? 12f : 9f) * d, halo);
            cv.drawCircle(px, cy, (dragging ? 7f : 5f) * d, knob);

            if (playing && !dragging) postInvalidateDelayed(250);
        }
    }

    static class Ctl extends View {
        private int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);

        Ctl(Context c, int kind, int accent) {
            super(c);
            this.kind = kind;
            float d = c.getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.FILL_AND_STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(2f * d);
            disc.setColor(Color.WHITE);
            halo.setColor(accent);
        }

        void setKind(int k) {
            if (k != kind) {
                kind = k;
                invalidate();
            }
        }

        private void tri(Canvas cv, float x, float cy, float s, int dir) {
            Path path = new Path();
            path.moveTo(x - dir * 0.8f * s, cy - s);
            path.lineTo(x - dir * 0.8f * s, cy + s);
            path.lineTo(x + dir * 0.9f * s, cy);
            path.close();
            cv.drawPath(path, p);
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight();
            float cx = w / 2f, cy = hh / 2f;
            float m = Math.min(w, hh);
            if (kind == 1 || kind == 2) {
                float r = m / 2f * 0.8f;
                int[] al = {26, 46, 70, 100};
                for (int i = 0; i < 4; i++) {
                    halo.setAlpha(al[i]);
                    cv.drawCircle(cx, cy, r + (m / 2f * 0.2f) * (4 - i) / 4f, halo);
                }
                cv.drawCircle(cx, cy, r, disc);
                p.setColor(Color.parseColor("#0B1B3F"));
                float s = m * 0.17f;
                if (kind == 1) {
                    tri(cv, cx + s * 0.15f, cy, s * 1.05f, 1);
                } else {
                    cv.drawRoundRect(new RectF(cx - s * 0.85f, cy - s * 0.95f, cx - s * 0.25f, cy + s * 0.95f),
                            s * 0.25f, s * 0.25f, p);
                    cv.drawRoundRect(new RectF(cx + s * 0.25f, cy - s * 0.95f, cx + s * 0.85f, cy + s * 0.95f),
                            s * 0.25f, s * 0.25f, p);
                }
            } else {
                p.setColor(Color.WHITE);
                float s = m * 0.27f;
                if (kind == 0) {
                    cv.drawRoundRect(new RectF(cx - s * 1.25f, cy - s, cx - s * 0.85f, cy + s),
                            s * 0.2f, s * 0.2f, p);
                    tri(cv, cx + s * 0.35f, cy, s, -1);
                } else {
                    cv.drawRoundRect(new RectF(cx + s * 0.85f, cy - s, cx + s * 1.25f, cy + s),
                            s * 0.2f, s * 0.2f, p);
                    tri(cv, cx - s * 0.35f, cy, s, 1);
                }
            }
        }
    }

    static class BatteryView extends View {
        private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint nub = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint boltFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint boltEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path bolt = new Path();
        private final int pct;
        private final boolean plugged;
        private final float d;
        private float shown;
        private ValueAnimator anim;

        BatteryView(Context c, int pct, boolean plugged) {
            super(c);
            this.pct = pct;
            this.plugged = plugged;
            d = c.getResources().getDisplayMetrics().density;
            body.setStyle(Paint.Style.STROKE);
            body.setStrokeWidth(2f * d);
            body.setColor(0xCCFFFFFF);
            nub.setColor(0xCCFFFFFF);
            fill.setColor(pct <= 20 ? RED : 0xFF34D399);
            boltFill.setColor(Color.WHITE);
            boltEdge.setStyle(Paint.Style.STROKE);
            boltEdge.setStrokeWidth(1.2f * d);
            boltEdge.setStrokeJoin(Paint.Join.ROUND);
            boltEdge.setColor(0xFF0B1B3F);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(900);
            anim.addUpdateListener(a -> {
                shown = (Float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas cv) {
            float w = getWidth(), hh = getHeight();
            float nubW = 3f * d;
            float bw = w - nubW;
            RectF r = new RectF(1.5f * d, 1.5f * d, bw - 1.5f * d, hh - 1.5f * d);
            cv.drawRoundRect(r, 6f * d, 6f * d, body);
            cv.drawRoundRect(new RectF(bw, hh * 0.32f, w, hh * 0.68f), 2f * d, 2f * d, nub);

            float left = r.left + 2.5f * d, right = r.right - 2.5f * d;
            float top = r.top + 2.5f * d, bottom = r.bottom - 2.5f * d;
            float frac = Math.max(0.04f, pct / 100f) * shown;
            cv.drawRoundRect(new RectF(left, top, left + (right - left) * frac, bottom),
                    3f * d, 3f * d, fill);

            if (plugged) {
                float cx = (r.left + r.right) / 2f, cy = (r.top + r.bottom) / 2f;
                float s = r.height() * 0.42f;
                bolt.reset();
                bolt.moveTo(cx + 0.15f * s, cy - 1.0f * s);
                bolt.lineTo(cx - 0.55f * s, cy + 0.1f * s);
                bolt.lineTo(cx - 0.05f * s, cy + 0.1f * s);
                bolt.lineTo(cx - 0.20f * s, cy + 1.0f * s);
                bolt.lineTo(cx + 0.55f * s, cy - 0.15f * s);
                bolt.lineTo(cx + 0.05f * s, cy - 0.15f * s);
                bolt.close();
                cv.drawPath(bolt, boltFill);
                cv.drawPath(bolt, boltEdge);
            }
        }
    }
}
