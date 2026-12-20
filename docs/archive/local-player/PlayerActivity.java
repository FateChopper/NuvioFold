// SPDX-License-Identifier: GPL-3.0-only
package com.nuviofold.lab;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.Locale;

/** One local player. Only the geometry changes when the user switches layouts. */
@SuppressWarnings("deprecation")
public final class PlayerActivity extends Activity implements TextureView.SurfaceTextureListener {
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int MINT = 0xff9ff2d9, TEXT = 0xfff3f8f7, DIM = 0xffb7cbcc;
    private static final String[] MODES = {"Open", "Tabletop", "Book"};
    private static final float[] SPEEDS = {1f, 1.25f, 1.5f, 2f, .75f};

    private Uri source;
    private MediaPlayer player;
    private AudioManager audio;
    private Surface surface;
    private boolean active, ready, playRequested = true, dragging, focus, failed;
    private int mode, rate, position, duration, videoW, videoH;
    private int safeLeft, safeTop, safeRight, safeBottom;
    private FrameLayout root, screen;
    private TextureView texture;
    private ScrollView panel;
    private LinearLayout controls, layouts, transport;
    private final TextView[] tabs = new TextView[3];
    private TextView elapsed, length, speed, close;
    private Toggle toggle;
    private SeekBar timeline;
    private ProgressBar loading;
    private AlertDialog errorDialog;

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        source = getIntent().getData();
        if (source == null || !"content".equals(source.getScheme())) {
            Toast.makeText(this, "Choose a video from your device.", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        String layout = getIntent().getStringExtra("mode");
        mode = "book".equals(layout) ? 2 : "table".equals(layout) ? 1 : 0;
        if (saved != null) {
            mode = saved.getInt("layout", mode);
            rate = saved.getInt("rate", 0);
            position = saved.getInt("position", 0);
            playRequested = saved.getBoolean("play", true);
        }
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        getWindow().setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets pad = insets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                safeLeft = pad.left;
                safeRight = pad.right;
                safeTop = pad.top;
                safeBottom = pad.bottom;
            } else {
                safeLeft = insets.getStableInsetLeft();
                safeRight = insets.getStableInsetRight();
                safeTop = insets.getStableInsetTop();
                safeBottom = insets.getStableInsetBottom();
            }
            arrange();
            return insets;
        });
        screen = new FrameLayout(this);
        root.addView(screen, new FrameLayout.LayoutParams(MATCH, MATCH));
        texture = new TextureView(this);
        texture.setOpaque(false);
        texture.setSurfaceTextureListener(this);
        screen.addView(texture, new FrameLayout.LayoutParams(MATCH, MATCH));
        screen.setOnClickListener(v -> {
            if (mode == 0) showControls(panel.getVisibility() != View.VISIBLE);
            else changePlayback();
        });
        loading = new ProgressBar(this);
        loading.setIndeterminateTintList(ColorStateList.valueOf(MINT));
        screen.addView(loading, new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
        buildControls();
        close = button("×", "Close video", v -> finish());
        close.setTextSize(26);
        close.setBackground(pill(0xcc132326, 24));
        root.addView(close, new FrameLayout.LayoutParams(dp(48), dp(48)));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r-l != or-ol || b-t != ob-ot) arrange();
        });
        setContentView(root);
        showControls(true);
    }

    private GradientDrawable rounded(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private RippleDrawable pill(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x44ffffff),
                rounded(color, radius), rounded(Color.WHITE, radius));
    }

    private TextView label(String value, int sp, int ink) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(ink);
        v.setTextSize(sp);
        v.setGravity(Gravity.CENTER);
        v.setSingleLine(true);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setIncludeFontPadding(false);
        return v;
    }

    private TextView button(String text, String description, View.OnClickListener action) {
        TextView v = label(text, 15, TEXT);
        v.setContentDescription(description);
        v.setBackground(pill(0xff213438, 24));
        v.setFocusable(true);
        v.setOnClickListener(view -> { action.onClick(view); deferHide(); });
        return v;
    }

    private LinearLayout row() {
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER);
        line.setOrientation(LinearLayout.HORIZONTAL);
        return line;
    }

    private LinearLayout.LayoutParams share(int height) {
        return new LinearLayout.LayoutParams(0, dp(height), 1f);
    }

    private void buildControls() {
        panel = new ScrollView(this);
        panel.setFillViewport(true);
        panel.setVerticalScrollBarEnabled(false);
        panel.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setGravity(Gravity.CENTER);
        controls.setOnClickListener(v -> deferHide());
        panel.addView(controls, new FrameLayout.LayoutParams(MATCH, WRAP));
        root.addView(panel, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM));

        LinearLayout times = row();
        elapsed = label("0:00", 12, MINT);
        length = label("0:00", 12, DIM);
        speed = button("1×", "Playback speed", v -> {
            rate = (rate + 1) % SPEEDS.length;
            applyRate();
        });
        elapsed.setGravity(Gravity.LEFT | Gravity.CENTER_VERTICAL);
        length.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        times.addView(elapsed, share(48));
        times.addView(speed, new LinearLayout.LayoutParams(dp(64), dp(48)));
        times.addView(length, share(48));
        controls.addView(times, new LinearLayout.LayoutParams(MATCH, WRAP));

        timeline = new SeekBar(this);
        timeline.setContentDescription("Video position");
        timeline.setProgressTintList(ColorStateList.valueOf(MINT));
        timeline.setThumbTintList(ColorStateList.valueOf(MINT));
        timeline.setProgressBackgroundTintList(ColorStateList.valueOf(0xff496367));
        timeline.setEnabled(false);
        timeline.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (!fromUser) return;
                elapsed.setText(clock(value));
                if (!dragging) seek(value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {
                dragging = true;
                root.removeCallbacks(hide);
            }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                dragging = false;
                seek(bar.getProgress());
                deferHide();
            }
        });
        controls.addView(timeline, new LinearLayout.LayoutParams(MATCH, dp(48)));

        transport = row();
        TextView less = button("−10s", "Back ten seconds", v -> skip(-10000));
        TextView more = button("+10s", "Forward ten seconds", v -> skip(10000));
        toggle = new Toggle();
        toggle.setOnClickListener(v -> changePlayback());
        toggle.setFocusable(true);
        toggle.setBackground(pill(MINT, 36));
        transport.addView(less, share(48));
        transport.addView(toggle, new LinearLayout.LayoutParams(dp(64), dp(64)));
        transport.addView(more, share(48));
        controls.addView(transport, new LinearLayout.LayoutParams(MATCH, WRAP));

        layouts = row();
        layouts.setBackground(rounded(0xff102023, 26));
        layouts.setPadding(dp(3), dp(3), dp(3), dp(3));
        for (int i=0; i<tabs.length; ++i) {
            final int next = i;
            tabs[i] = button(MODES[i], MODES[i] + " layout", v -> {
                mode = next;
                arrange();
                showControls(true);
            });
            layouts.addView(tabs[i], share(48));
        }
        LinearLayout.LayoutParams modes = new LinearLayout.LayoutParams(MATCH, WRAP);
        modes.topMargin = dp(14);
        controls.addView(layouts, modes);
        updateSpeedLabel();
        refresh();
    }

    private final class Toggle extends View {
        Toggle() { super(PlayerActivity.this); }
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path triangle = new Path();
        @Override public CharSequence getAccessibilityClassName() { return "android.widget.Button"; }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            ink.setColor(0xff0c2825);
            float x = getWidth() / 2f, y = getHeight() / 2f, unit = getWidth() / 64f;
            c.save();
            c.translate(x,y);
            c.scale(unit, unit);
            if (playRequested) {
                c.drawRoundRect(-9,-11,-2,11,2,2,ink);
                c.drawRoundRect(2,-11,9,11,2,2,ink);
            } else {
                triangle.reset();
                triangle.moveTo(-7,-12);
                triangle.lineTo(12,0);
                triangle.lineTo(-7,12);
                triangle.close();
                c.drawPath(triangle, ink);
            }
            c.restore();
        }
    }

    private void arrange() {
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0 || panel == null) return;
        boolean book = mode == 2, table = mode == 1;
        int gap = dp(6);
        screen.setLayoutParams(new FrameLayout.LayoutParams(book ? w/2-gap : MATCH,
                table ? h/2-gap : MATCH, Gravity.TOP | Gravity.LEFT));
        int panelWidth = book ? w/2-gap : w;
        int panelHeight = table ? h/2-gap : (book ? h : WRAP);
        panel.setLayoutParams(new FrameLayout.LayoutParams(panelWidth, panelHeight,
                Gravity.RIGHT | Gravity.BOTTOM));
        int left = book ? gap : safeLeft;
        int top = table ? gap : safeTop;
        int effective = panelWidth - left - safeRight;
        int side = Math.max(dp(effective < dp(245) ? 6 : 18), (effective - dp(520))/2);
        panel.setPadding(left, top, safeRight, safeBottom);
        controls.setPadding(side, dp(8), side, dp(14));
        panel.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                mode == 0 ? new int[]{0x00091114,0xce091114,0xfa091114}
                          : new int[]{0xff142829,0xff091114}));
        boolean narrow = effective < dp(245);
        layouts.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        for (int i=0; i<tabs.length; ++i) {
            TextView tab = tabs[i];
            tab.setTextSize(13);
            tab.setLayoutParams(narrow ? new LinearLayout.LayoutParams(MATCH, dp(48)) : share(48));
            tab.setSelected(mode == i);
            tab.setTextColor(mode == i ? MINT : DIM);
            tab.setBackground(pill(mode == i ? 0xff294746 : Color.TRANSPARENT, 23));
        }
        int pad = dp(narrow ? 2 : 12);
        LinearLayout.LayoutParams playSize = new LinearLayout.LayoutParams(
                dp(narrow ? 48 : 64), dp(narrow ? 48 : 64));
        playSize.setMargins(pad,0,pad,0);
        toggle.setLayoutParams(playSize);
        FrameLayout.LayoutParams closeSize = new FrameLayout.LayoutParams(dp(48),dp(48));
        closeSize.leftMargin = safeLeft+dp(12);
        closeSize.topMargin = safeTop+dp(10);
        close.setLayoutParams(closeSize);
        fitVideo();
    }

    private void fitVideo() {
        int w = texture.getWidth(), h = texture.getHeight();
        if (w <= 0 || h <= 0 || videoW <= 0 || videoH <= 0) return;
        float scale = Math.min(w/(float)videoW, h/(float)videoH);
        Matrix m = new Matrix();
        m.setScale(scale*videoW/w, scale*videoH/h, w/2f, h/2f);
        texture.setTransform(m);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        root.post(this::arrange);
    }

    private final Runnable hide = () -> showControls(false);
    private void deferHide() {
        root.removeCallbacks(hide);
        AccessibilityManager accessibility = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        if (mode == 0 && ready && playRequested && !dragging &&
                (accessibility == null || !accessibility.isEnabled())) root.postDelayed(hide, 4400);
    }

    private void showControls(boolean show) {
        boolean visible = show || mode != 0;
        panel.setVisibility(visible ? View.VISIBLE : View.GONE);
        close.setVisibility(visible ? View.VISIBLE : View.GONE);
        screen.setContentDescription(mode == 0 ? (visible ? "Hide controls" : "Show controls") :
                (playRequested ? "Pause" : "Play"));
        int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (!visible) flags |= View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION;
        getWindow().getDecorView().setSystemUiVisibility(flags);
        if (visible) deferHide();
    }

    private String clock(int ms) {
        int seconds = Math.max(0, ms/1000);
        return seconds >= 3600 ? String.format(Locale.US,"%d:%02d:%02d",
                seconds/3600,seconds/60%60,seconds%60)
                : String.format(Locale.US,"%d:%02d",seconds/60,seconds%60);
    }

    private void updateSpeedLabel() {
        String value = Float.toString(SPEEDS[rate]).replace(".0", "");
        speed.setText(value + "×");
        speed.setContentDescription("Playback speed " + value + " times. Tap to change.");
    }

    private void applyRate() {
        if (ready && playRequested && active && focus) {
            try {
                player.setPlaybackParams(new PlaybackParams().setSpeed(SPEEDS[rate]));
            } catch (IllegalArgumentException | IllegalStateException unsupported) {
                rate = 0;
                Toast.makeText(this,"Speed control is unavailable for this video.",Toast.LENGTH_SHORT).show();
            }
        }
        updateSpeedLabel();
    }

    private void refresh() {
        toggle.setContentDescription(playRequested ? "Pause" : "Play");
        toggle.invalidate();
        if (!dragging) {
            elapsed.setText(clock(position));
            timeline.setProgress(position);
        }
        if (mode != 0) screen.setContentDescription(playRequested ? "Pause" : "Play");
        screen.setKeepScreenOn(active && playRequested && ready);
    }

    private void seek(long ms) {
        if (!ready || duration <= 0) return;
        position = (int)Math.min(duration, Math.max(ms, 0));
        try {
            if (Build.VERSION.SDK_INT >= 26) player.seekTo(position, MediaPlayer.SEEK_CLOSEST);
            else player.seekTo(position);
            refresh();
        } catch (IllegalStateException badState) {
            showFailure();
        }
    }

    private void skip(int delta) {
        if (ready) seek((long)position + delta);
        showControls(true);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!active || !ready || !playRequested) return;
            rememberPosition();
            refresh();
            root.postDelayed(this, 400);
        }
    };

    private void rememberPosition() {
        if (ready && !dragging) {
            try { position = Math.max(0, player.getCurrentPosition()); }
            catch (IllegalStateException ignored) { /* keep the last sample */ }
        }
    }

    private final AudioManager.OnAudioFocusChangeListener focusChange = change -> {
        if (change < 0 && focus) pauseByUser();
    };
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { pauseByUser(); }
    };

    private void changePlayback() {
        if (playRequested) pauseByUser();
        else {
            playRequested = true;
            if (duration > 0 && position >= duration) seek(0);
            playIfReady();
            showControls(true);
        }
    }

    private void pauseByUser() {
        playRequested = false;
        pause();
        showControls(true);
    }

    private void pause() {
        root.removeCallbacks(tick);
        root.removeCallbacks(hide);
        if (ready) {
            rememberPosition();
            try { if (player.isPlaying()) player.pause(); }
            catch (IllegalStateException ignored) { /* error callback handles decoder failure */ }
        }
        if (focus) {
            focus = false;
            audio.abandonAudioFocus(focusChange);
        }
        refresh();
    }

    private void playIfReady() {
        if (!active || !ready || !playRequested || surface == null) { refresh(); return; }
        if (!focus) focus = audio.requestAudioFocus(focusChange, AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (!focus) { pauseByUser(); return; }
        try {
            player.start();
            applyRate();
            root.removeCallbacks(tick);
            root.postDelayed(tick, 400);
            refresh();
            deferHide();
        } catch (IllegalStateException badState) {
            showFailure();
        }
    }

    private void prepare() {
        if (!active || surface == null || player != null || failed) return;
        loading.setVisibility(View.VISIBLE);
        MediaPlayer current = new MediaPlayer();
        player = current;
        current.setOnPreparedListener(mp -> {
            if (player != mp) return;
            loading.setVisibility(View.GONE);
            duration = Math.max(0, mp.getDuration());
            length.setText(clock(duration));
            timeline.setMax(duration);
            timeline.setEnabled(duration > 0);
            videoW = mp.getVideoWidth();
            videoH = mp.getVideoHeight();
            fitVideo();
            ready = true;
            if (position > 0) seek(position);
            playIfReady();
        });
        current.setOnVideoSizeChangedListener((mp,w,h) -> {
            if (mp == player) { videoW = w; videoH = h; fitVideo(); }
        });
        current.setOnCompletionListener(mp -> {
            if (mp != player) return;
            pauseByUser();
            position = duration;
            refresh();
        });
        current.setOnErrorListener((mp,what,extra) -> {
            if (mp == player) showFailure();
            return true;
        });
        try {
            current.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build());
            current.setSurface(surface);
            current.setDataSource(this, source);
            current.prepareAsync();
        } catch (IOException | RuntimeException cannotRead) {
            showFailure();
        }
    }

    private void releasePlayer() {
        if (player == null) return;
        pause();
        ready = false;
        timeline.setEnabled(false);
        MediaPlayer old = player;
        player = null;
        old.release();
        screen.setKeepScreenOn(false);
    }

    private void showFailure() {
        failed = true;
        releasePlayer();
        loading.setVisibility(View.GONE);
        if (isFinishing() || isDestroyed() || errorDialog != null) return;
        errorDialog = new AlertDialog.Builder(this)
                .setTitle("Couldn’t play this video")
                .setMessage("Check that the file is available on this device, or try an MP4 with H.264 video.")
                .setPositiveButton("Choose another", (d,which) -> finish())
                .setNegativeButton("Retry", (d,which) -> {
                    errorDialog = null;
                    failed = false;
                    playRequested = true;
                    prepare();
                })
                .setOnCancelListener(d -> finish())
                .create();
        errorDialog.show();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        surface = new Surface(st);
        fitVideo();
        prepare();
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { fitVideo(); }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        releasePlayer();
        if (surface != null) { surface.release(); surface = null; }
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }

    @Override protected void onStart() {
        super.onStart();
        if (source == null || isFinishing()) return;
        IntentFilter filter = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy,filter,Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisy,filter);
        noisyRegistered = true;
    }
    private boolean noisyRegistered;

    @Override protected void onResume() {
        super.onResume();
        if (root == null) return;
        active = true;
        prepare();
        playIfReady();
    }
    @Override protected void onPause() {
        active = false;
        if (root != null) pause();
        super.onPause();
    }
    @Override protected void onStop() {
        if (noisyRegistered) { unregisterReceiver(noisy); noisyRegistered = false; }
        releasePlayer();
        super.onStop();
    }
    @Override protected void onDestroy() {
        if (errorDialog != null) errorDialog.dismiss();
        releasePlayer();
        if (surface != null) { surface.release(); surface = null; }
        super.onDestroy();
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        rememberPosition();
        state.putInt("position", position);
        state.putInt("layout", mode);
        state.putInt("rate", rate);
        state.putBoolean("play", playRequested);
        super.onSaveInstanceState(state);
    }
    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (root != null) {
            switch (key) {
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                case KeyEvent.KEYCODE_SPACE:
                    if (event.getRepeatCount() == 0) changePlayback();
                    return true;
                case KeyEvent.KEYCODE_MEDIA_REWIND: skip(-10000); return true;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: skip(10000); return true;
            }
        }
        return super.onKeyDown(key,event);
    }
}
