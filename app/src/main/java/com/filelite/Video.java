package com.filelite;

import android.app.*;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.List;

public class Video extends Activity {
    static final String EXT = ".*\\.(mp4|mkv|webm|3gp|avi|mov|ts|m4v)";
    VideoView v;
    MediaPlayer mp;
    AudioManager am;
    List<File> list;
    int at, loop, pos;
    float speed = 1;
    boolean locked, fill;
    LinearLayout bar;
    SeekBar seek;
    TextView info, lock, play;
    SharedPreferences prefs;
    final Handler h = new Handler(Looper.getMainLooper());
    final AudioManager.OnAudioFocusChangeListener focus = c -> { if (c < 0) pause(); };
    final Runnable tick = new Runnable() {
        public void run() {
            seek.setMax(Math.max(0, v.getDuration()));
            seek.setProgress(v.getCurrentPosition());
            info.setText(time(v.getCurrentPosition()) + " / " + time(v.getDuration()) + "  " + list.get(at).getName());
            play.setText(v.isPlaying() ? "⏸" : "▶");
            h.postDelayed(this, 500);
        }
    };

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        Music.pause();
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        prefs = getSharedPreferences("video", 0);
        File f = new File(getIntent().getStringExtra("path"));
        list = Music.siblings(f, EXT);
        at = list.indexOf(f);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        v = new VideoView(this);
        if (Build.VERSION.SDK_INT >= 26) v.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE);
        root.addView(v, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        View touch = new View(this);
        root.addView(touch);
        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(0xAA000000);
        info = text("", null);
        info.setTextSize(12);
        bar.addView(info);
        seek = new SeekBar(this);
        bar.addView(seek);
        LinearLayout row = new LinearLayout(this);
        add(row, "⏮", x -> open(at - 1));
        play = add(row, "⏸", x -> { if (v.isPlaying()) pause(); else resume(); });
        add(row, "⏭", x -> open(at + 1));
        add(row, "1x", x -> {
            float[] s = {1, 1.25f, 1.5f, 2, 0.5f};
            int i = 0;
            while (s[i] != speed) i++;
            speed = s[(i + 1) % s.length];
            ((TextView) x).setText(speed + "x");
            applySpeed();
        });
        add(row, "🔁", x -> { loop = (loop + 1) % 3; ((TextView) x).setText(loop == 0 ? "🔁" : loop == 1 ? "🔂" : "➡"); });
        add(row, "⛶", x -> { fill = !fill; scale(); });
        add(row, "⟳", x -> setRequestedOrientation(getResources().getConfiguration().orientation == 1
            ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT));
        bar.addView(row);
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        lock = text("🔓", x -> {
            locked = !locked;
            lock.setText(locked ? "🔒" : "🔓");
            bar.setVisibility(locked ? View.GONE : View.VISIBLE);
        });
        root.addView(lock, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        setContentView(root);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) v.seekTo(p); }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        gestures(touch);
        v.setOnPreparedListener(m -> { mp = m; scale(); resume(); });
        v.setOnCompletionListener(m -> {
            prefs.edit().remove(list.get(at).getPath()).apply();
            if (loop == 1) resume();
            else if (loop == 0 || at + 1 < list.size()) { pos = 0; load((at + 1) % list.size()); }
        });
        load(at);
    }
    // geser mendatar: maju/mundur, tegak kiri: kecerahan, tegak kanan: volume, ketuk ganda: ±10 dtk
    void gestures(View t) {
        GestureDetector g = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            float sum;
            @Override public boolean onDown(MotionEvent e) { sum = 0; return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (!locked) bar.setVisibility(bar.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!locked) v.seekTo(v.getCurrentPosition() + (e.getX() < t.getWidth() / 2f ? -10000 : 10000));
                return true;
            }
            @Override public boolean onScroll(MotionEvent a, MotionEvent e, float dx, float dy) {
                if (locked || a == null) return true;
                if (Math.abs(dx) > Math.abs(dy)) v.seekTo(Math.max(0, v.getCurrentPosition() - (int) (dx * 100)));
                else if (a.getX() < t.getWidth() / 2f) {
                    WindowManager.LayoutParams p = getWindow().getAttributes();
                    p.screenBrightness = Math.max(0.01f, Math.min(1, (p.screenBrightness < 0 ? 0.5f : p.screenBrightness) + dy / t.getHeight()));
                    getWindow().setAttributes(p);
                } else {
                    sum += dy;
                    if (Math.abs(sum) > 40) {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, sum > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
                        sum = 0;
                    }
                }
                return true;
            }
        });
        t.setOnTouchListener((x, e) -> g.onTouchEvent(e));
    }
    TextView text(String s, View.OnClickListener c) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(20); t.setTextColor(0xFFFFFFFF); t.setPadding(24, 20, 24, 20);
        if (c != null) t.setOnClickListener(c);
        return t;
    }
    TextView add(LinearLayout row, String s, View.OnClickListener c) {
        TextView t = text(s, c);
        t.setGravity(Gravity.CENTER);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        return t;
    }
    static String time(int ms) { return android.text.format.DateUtils.formatElapsedTime(Math.max(0, ms) / 1000); }
    void open(int i) { save(); load((i + list.size()) % list.size()); }
    void load(int i) {
        at = i; mp = null;
        pos = prefs.getInt(list.get(at).getPath(), 0);   // lanjut dari posisi terakhir
        v.setVideoPath(list.get(at).getPath());
        v.seekTo(pos);
    }
    void save() { if (mp != null) prefs.edit().putInt(list.get(at).getPath(), v.getCurrentPosition()).apply(); }
    void resume() {
        if (am.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { v.start(); applySpeed(); }
    }
    void pause() { if (v.isPlaying()) v.pause(); }
    void applySpeed() {
        if (mp == null || !v.isPlaying()) return;
        try { mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed)); } catch (Exception ignored) { }
    }
    void scale() {
        v.post(() -> {
            View p = (View) v.getParent();
            float s = fill && v.getWidth() > 0 && v.getHeight() > 0
                ? Math.max((float) p.getWidth() / v.getWidth(), (float) p.getHeight() / v.getHeight()) : 1;
            v.setScaleX(s); v.setScaleY(s);
        });
    }
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); v.postDelayed(this::scale, 300); }
    @Override protected void onResume() { super.onResume(); h.post(tick); }
    @Override protected void onPause() { super.onPause(); save(); pos = v.getCurrentPosition(); pause(); v.seekTo(pos); h.removeCallbacks(tick); }
}
