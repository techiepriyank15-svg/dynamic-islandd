package com.example.island;

import android.animation.ObjectAnimator;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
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
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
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
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class IslandService extends NotificationListenerService {

    private static final int NONE = 0, NOTIF = 1, MUSIC = 2;
    private static final long NOTIF_MS = 4000;
    private static final long EXPAND_MS = 4000;
    private static final long PAUSE_KEEP_MS = 8000;
    private static final int[] GRAD = {0xFF000000, 0xFF0A1A3A, 0xFF1D4FD7};

    private final Handler h = new Handler(Looper.getMainLooper());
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
    private TextView tvTitle, tvArtist, tvPos, tvTotal, compactTitle; // 🔴 compactTitle add kiya
    private ProgBar progress;
    private Bars barsSmall, barsBig;
    private Ctl btnPrev, btnPlay, btnNext;
    private ObjectAnimator glowPulse;

    private ScaleGestureDetector scaleDetector;
    
    // 🔴 Dono modes ke liye alag-alag width variables
    private int compactWidth = -1;
    private int expandedWidth = -1;

    private final Runnable notifHide = this::collapseNotif;
    private final Runnable collapseR = () -> setExpanded(false);
    private final Runnable pauseHide = () -> {
        musicActive = false;
        if (mode == MUSIC) removeNow();
    };
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateProgress();
            if (mode == MUSIC && expanded && isPlaying()) h.postDelayed(this, 1000);
        }
    };

    private final MediaSessionManager.OnActiveSessionsChangedListener sessL = this::onSessions;

    // ---------- lifecycle ----------

    @Override
    public void onListenerConnected() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        msm = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
        
        scaleDetector = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                if (island == null || curWm == null) return false;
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
    public void onListenerDisconnected() {
        try { if (msm != null) msm.removeOnActiveSessionsChangedListener(sessL); } catch (Exception ignored) { }
        for (Watch w : watches) {
            try { w.c.unregisterCallback(w); } catch (Exception ignored) { }
        }
        watches.clear();
        h.post(this::removeNow);
    }

    // ---------- notifications ----------

    private boolean isMedia(Notification n) {
        return Notification.CATEGORY_TRANSPORT.equals(n.category)
                || (n.extras != null && n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION));
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        Notification n = sbn.getNotification();
        if (n == null) return;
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

    private void showNotif(CharSequence title, CharSequence text, Drawable icon, PendingIntent pi) {
        removeNow();
        if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(dp(16), dp(12), dp(20), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
        bg.setColors(GRAD);
        bg.setCornerRadius(dp(28));
        bg.setStroke(dp(1), Color.parseColor("#665AB0FF"));
        root.setBackground(bg);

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
        tx.setTextColor(Color.parseColor("#A9C1F0"));
        tx.setTextSize(13);
        tx.setMaxLines(2);
        tx.setEllipsize(TextUtils.TruncateAt.END);
        tx.setText(text == null ? "" : text);
        col.addView(tx);

        root.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        attachTap(root, null, () -> {
            if (pi != null) {
                try { pi.send(); } catch (Exception ignored) { }
            }
            removeNow();
            restoreMusic();
        });

        int g = glowPx();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int windowW = Math.min(screenW - dp(16), dp(400) + 2 * g);

        FrameLayout outer = wrapGlow(root, true, dp(28));
        outer.setAlpha(0f);
        if (!addWindow(outer, windowW)) return;
        island = outer;
        mode = NOTIF;
        popIn(outer);

        h.postDelayed(notifHide, NOTIF_MS);
    }

    private void collapseNotif() {
        if (mode != NOTIF || island == null) return;
        final View v = island;
        v.animate().scaleX(0.3f).scaleY(0.5f).alpha(0f)
                .setDuration(250)
                .withEndAction(() -> {
                    if (island == v) {
                        removeNow();
                        restoreMusic();
                    }
                })
                .start();
    }

    // ---------- media sessions ----------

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

    private void restoreMusic() {
        if (musicActive) ensureMusic();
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

    // ---------- music island ----------

    private void ensureMusic() {
        if (mode == NOTIF) return;
        if (!canShow()) return;
        if (mc == null) return;
        if (wm == null) wm = (WindowManager) getSystemService(WINDOW_SERVICE);

        if (mode == MUSIC && island != null) {
            updateMusicUi();
            return;
        }

        LinearLayout p = buildMusicPill();
        FrameLayout outer = wrapGlow(p, true, dp(20)); // 🔴 fillWidth = true kiya gaya hai
        glowPulse = ObjectAnimator.ofFloat(glow, View.ALPHA, 0.45f, 1f);
        glowPulse.setDuration(1400);
        glowPulse.setRepeatMode(ObjectAnimator.REVERSE);
        glowPulse.setRepeatCount(ObjectAnimator.INFINITE);
        glowPulse.setInterpolator(new LinearInterpolator());

        outer.setAlpha(0f);
        
        int g = glowPx();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        
        // Default sizes set karna
        if (expandedWidth <= 0) expandedWidth = Math.min(screenW - dp(16), dp(380));
        if (compactWidth <= 0) compactWidth = dp(240);

        int initialW = expandedWidth;

        if (!addWindow(outer, initialW)) return;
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

    private LinearLayout buildMusicPill() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(8), dp(12), dp(8));
        bgDrawable = new GradientDrawable();
        bgDrawable.setOrientation(GradientDrawable.Orientation.LEFT_RIGHT);
        bgDrawable.setColors(GRAD);
        bgDrawable.setCornerRadius(dp(20));
        bgDrawable.setStroke(dp(1), Color.parseColor("#665AB0FF"));
        root.setBackground(bgDrawable);

        // chhota pill
        compactRow = new LinearLayout(this);
        compactRow.setOrientation(LinearLayout.HORIZONTAL);
        compactRow.setGravity(Gravity.CENTER_VERTICAL);
        artSmall = roundImage(dp(13));
        
        compactRow.addView(artSmall, new LinearLayout.LayoutParams(dp(30), dp(30)));

        // 🔴 Chhote pill me text add kiya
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

        barsSmall = new Bars(this);
        compactRow.addView(barsSmall, new LinearLayout.LayoutParams(dp(20), dp(18)));
        root.addView(compactRow);

        // bada player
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
        tvArtist.setTextColor(Color.parseColor("#9DB7E8"));
        tvArtist.setTextSize(13); 
        tvArtist.setSingleLine(true);
        tvArtist.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(tvArtist);
        head.addView(col, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        barsBig = new Bars(this);
        head.addView(barsBig, new LinearLayout.LayoutParams(dp(22), dp(18)));
        expandedBox.addView(head);

        progress = new ProgBar(this);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(18));
        plp.topMargin = dp(10);
        expandedBox.addView(progress, plp);

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        tvPos = new TextView(this);
        tvPos.setTextColor(Color.parseColor("#9DB7E8"));
        tvPos.setTextSize(11);
        tvTotal = new TextView(this);
        tvTotal.setTextColor(Color.parseColor("#9DB7E8"));
        tvTotal.setTextSize(11);
        tvTotal.setGravity(Gravity.END);
        times.addView(tvPos, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        times.addView(tvTotal, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        expandedBox.addView(times);

        LinearLayout ctl = new LinearLayout(this);
        ctl.setOrientation(LinearLayout.HORIZONTAL);
        ctl.setGravity(Gravity.CENTER);
        btnPrev = new Ctl(this, 0);
        btnPlay = new Ctl(this, 2);
        btnNext = new Ctl(this, 3);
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

        try { curWm.updateViewLayout(island, lp); } catch (Exception ignored) {}
        applyAnim();
        popIn(island);
    }

    private void updateMusicUi() {
        if (mode != MUSIC || island == null || mc == null || tvTitle == null) return;
        MediaMetadata m = mc.getMetadata();
        String title = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_TITLE);
        String artist = m == null ? null : m.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (artist == null && m != null) artist = m.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        
        // 🔴 Dono jagah text set kiya
        if (compactTitle != null) compactTitle.setText(title == null ? "Playing" : title);
        if (tvTitle != null) tvTitle.setText(title == null ? "Playing" : title);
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
        if (m != null) {
            dur = m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        }
        if (dur <= 0 && s != null && s.getExtras() != null) {
            dur = s.getExtras().getLong("android.media.metadata.DURATION", 0);
        }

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
        tvPos.setText(fmt(pos));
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

    private int glowPx() {
        return dp(12);
    }

    private boolean canShow() {
        return IslandAccess.instance != null || Settings.canDrawOverlays(this);
    }

    private FrameLayout wrapGlow(View pillView, boolean fillWidth, float corner) {
        int g = glowPx();
        FrameLayout f = new FrameLayout(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int width = 0;
                int height = 0;

                measureChildWithMargins(pillView, widthMeasureSpec, 0, heightMeasureSpec, 0);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pillView.getLayoutParams();

                if (fillWidth) {
                    width = MeasureSpec.getSize(widthMeasureSpec);
                } else {
                    width = pillView.getMeasuredWidth() + lp.leftMargin + lp.rightMargin;
                }
                height = pillView.getMeasuredHeight() + lp.topMargin + lp.bottomMargin;

                setMeasuredDimension(
                        resolveSize(width, widthMeasureSpec),
                        resolveSize(height, heightMeasureSpec)
                );

                if (glow != null) {
                    glow.measure(
                            MeasureSpec.makeMeasureSpec(getMeasuredWidth(), MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(getMeasuredHeight(), MeasureSpec.EXACTLY)
                    );
                }
            }
        };
        
        glow = new Glow(this, g, corner);
        f.addView(glow, new FrameLayout.LayoutParams(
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
        glowPulse = null;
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

    // ---------- drawn views ----------

    static class Glow extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final int pad;
        private float corner;

        Glow(Context c, int pad, float corner) {
            super(c);
            this.pad = pad;
            this.corner = corner;
            p.setColor(Color.parseColor("#2F80FF"));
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

        Bars(Context c) {
            super(c);
            p.setColor(Color.parseColor("#5AB0FF"));
            halo.setColor(Color.parseColor("#5AB0FF"));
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
        private final Paint rest = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint played = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowP = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private long posMs, durMs, t0;
        private boolean playing;

        ProgBar(Context c) {
            super(c);
            d = c.getResources().getDisplayMetrics().density;
            rest.setStyle(Paint.Style.STROKE);
            rest.setStrokeWidth(3f * d);
            rest.setStrokeCap(Paint.Cap.ROUND);
            rest.setColor(Color.parseColor("#44FFFFFF"));
            played.setStyle(Paint.Style.STROKE);
            played.setStrokeWidth(3f * d);
            played.setStrokeCap(Paint.Cap.ROUND);
            played.setColor(Color.parseColor("#6FB1FF"));
            glowP.setStyle(Paint.Style.STROKE);
            glowP.setStrokeWidth(8f * d);
            glowP.setStrokeCap(Paint.Cap.ROUND);
            glowP.setColor(Color.parseColor("#6FB1FF"));
            glowP.setAlpha(80);
            knob.setColor(Color.WHITE);
            halo.setColor(Color.parseColor("#6FB1FF"));
            halo.setAlpha(90);
        }

        void setProgress(long pos, long dur, boolean isPlaying) {
            posMs = pos;
            durMs = dur;
            t0 = SystemClock.elapsedRealtime();
            playing = isPlaying;
            invalidate();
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
            long cur = posMs + (playing ? SystemClock.elapsedRealtime() - t0 : 0);
            float frac = durMs > 0 ? Math.max(0f, Math.min(1f, cur / (float) durMs)) : 0f;
            float px = x0 + len * frac;

            cv.drawLine(x0, cy, x1, cy, rest);
            if (px > x0) {
                cv.drawLine(x0, cy, px, cy, glowP);
                cv.drawLine(x0, cy, px, cy, played);
            }
            cv.drawCircle(px, cy, 9f * d, halo);
            cv.drawCircle(px, cy, 5f * d, knob);

            if (playing) postInvalidateDelayed(250);
        }
    }

    static class Ctl extends View {
        private int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint disc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);

        Ctl(Context c, int kind) {
            super(c);
            this.kind = kind;
            float d = c.getResources().getDisplayMetrics().density;
            p.setStyle(Paint.Style.FILL_AND_STROKE);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(2f * d);
            disc.setColor(Color.WHITE);
            halo.setColor(Color.parseColor("#5AB0FF"));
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
}
