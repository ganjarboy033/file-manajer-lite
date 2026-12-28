package com.filelite;

import android.app.*;
import android.content.Context;
import android.media.*;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.util.*;

/** Musik + bar melayang di dalam aplikasi. */
class Music {
    static final String EXT = ".*\\.(mp3|m4a|aac|ogg|opus|wav|flac|amr|mid)";
    static MediaPlayer mp;
    static final List<File> list = new ArrayList<>();
    static int at, loop;            // 0 ulang folder, 1 ulang satu, 2 mati
    static float x, y;
    static Activity host;
    static View bar;
    static boolean registered;
    static final AudioManager.OnAudioFocusChangeListener focus = c -> { if (c < 0) pause(); };

    static void init(Activity a) {
        if (registered) return;
        registered = true;
        a.getApplication().registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            public void onActivityResumed(Activity v) { if (!(v instanceof Video)) { host = v; show(); } }
            public void onActivityDestroyed(Activity v) { if (v == host) { host = null; bar = null; } }
            public void onActivityCreated(Activity v, Bundle b) { }
            public void onActivityStarted(Activity v) { }
            public void onActivityPaused(Activity v) { }
            public void onActivityStopped(Activity v) { }
            public void onActivitySaveInstanceState(Activity v, Bundle b) { }
        });
    }
    static List<File> siblings(File f, String regex) {
        List<File> r = new ArrayList<>();
        File[] fs = f.getParentFile().listFiles();
        if (fs != null) for (File s : fs) if (s.getName().toLowerCase().matches(regex)) r.add(s);
        Collections.sort(r);
        if (!r.contains(f)) r.add(0, f);
        return r;
    }
    static void play(Activity a, File f) {
        host = a;
        list.clear(); list.addAll(siblings(f, EXT));
        at = list.indexOf(f);
        start();
    }
    static void start() {
        release();
        try {
            mp = new MediaPlayer();
            mp.setDataSource(list.get(at).getPath());
            mp.prepare();
            mp.setOnCompletionListener(m -> {
                if (loop == 1) resume();
                else if (loop == 0 || at + 1 < list.size()) skip(1);
                else show();
            });
            resume();
        } catch (Exception e) {
            release();
            if (host != null) Toast.makeText(host, "Tidak bisa memutar", Toast.LENGTH_SHORT).show();
            show();
        }
    }
    static void resume() {
        if (mp == null || host == null) return;
        AudioManager am = (AudioManager) host.getApplicationContext().getSystemService(Context.AUDIO_SERVICE);
        if (am.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) mp.start();
        show();
    }
    static void pause() { if (mp != null && mp.isPlaying()) mp.pause(); show(); }
    static void skip(int d) { if (list.isEmpty()) return; at = (at + d + list.size()) % list.size(); start(); }
    static void release() { if (mp != null) { mp.release(); mp = null; } }

    static TextView btn(LinearLayout row, String s, View.OnClickListener c) {
        TextView t = new TextView(host);
        t.setText(s); t.setTextSize(18); t.setTextColor(0xFFFFFFFF); t.setPadding(22, 22, 22, 22);
        t.setOnClickListener(c); row.addView(t);
        return t;
    }
    static void show() {
        if (bar != null && bar.getParent() != null) ((ViewGroup) bar.getParent()).removeView(bar);
        bar = null;
        if (host == null || mp == null) return;
        LinearLayout row = new LinearLayout(host);
        row.setBackgroundColor(0xF01E4A7A);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setElevation(20);
        TextView name = btn(row, "♪ " + list.get(at).getName(), null);
        name.setTextSize(12); name.setSingleLine(); name.setEllipsize(TextUtils.TruncateAt.END);
        name.setMaxWidth((int) (100 * host.getResources().getDisplayMetrics().density));
        btn(row, "⏮", v -> skip(-1));
        btn(row, mp.isPlaying() ? "⏸" : "▶", v -> { if (mp.isPlaying()) pause(); else resume(); });
        btn(row, "⏭", v -> skip(1));
        btn(row, loop == 0 ? "🔁" : loop == 1 ? "🔂" : "➡", v -> { loop = (loop + 1) % 3; show(); });
        btn(row, "✕", v -> { release(); show(); });
        final float[] d = new float[2];
        name.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) { d[0] = e.getRawX() - x; d[1] = e.getRawY() - y; }
            else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                row.setTranslationX(x = e.getRawX() - d[0]);
                row.setTranslationY(y = e.getRawY() - d[1]);
            }
            return true;
        });
        row.setTranslationX(x); row.setTranslationY(y);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = 200;
        ((ViewGroup) host.findViewById(android.R.id.content)).addView(row, lp);
        bar = row;
    }
}
