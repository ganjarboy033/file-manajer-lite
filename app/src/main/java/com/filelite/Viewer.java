package com.filelite;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;
import java.io.*;

public class Viewer extends Activity {
    static final String IMAGE = ".*\\.(jpg|jpeg|png|gif|webp|bmp|svg|heic|avif)";
    static final String MEDIA = ".*\\.(mp3|m4a|aac|ogg|opus|wav|flac|amr|mid|mp4|mkv|webm|3gp)";
    static final String FONT = ".*\\.(ttf|otf)";

    VideoView video;
    int position;
    Process process;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        File f = new File(getIntent().getStringExtra("path"));
        String n = f.getName().toLowerCase();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Color.BLACK);
        root.addView(text(f.getName(), 14));
        setContentView(root);
        try {
            if (n.matches(IMAGE)) image(root, f);
            else if (n.matches(MEDIA)) media(root, f);
            else if (n.matches(FONT)) font(root, f);
            else if (n.endsWith(".apk")) apk(root, f);
            else if (n.endsWith(".sh")) script(root, f);
        } catch (Exception e) { root.addView(text("Gagal membuka: " + e.getMessage(), 14)); }
    }

    TextView text(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(0xFFDDDDDD); t.setPadding(24, 20, 24, 20);
        return t;
    }
    void fill(LinearLayout root, android.view.View v) { root.addView(v, new LinearLayout.LayoutParams(-1, 0, 1)); }

    // WebView: zoom cubit, GIF bergerak, dan SVG tanpa library. JavaScript mati.
    void image(LinearLayout root, File f) {
        android.webkit.WebView w = new android.webkit.WebView(this);
        w.getSettings().setAllowFileAccess(true);
        w.getSettings().setBlockNetworkLoads(true);
        w.getSettings().setBuiltInZoomControls(true);
        w.getSettings().setDisplayZoomControls(false);
        w.getSettings().setUseWideViewPort(true);
        w.getSettings().setLoadWithOverviewMode(true);
        w.setBackgroundColor(Color.BLACK);
        String base = "file://" + Uri.encode(f.getParent(), "/") + "/";
        w.loadDataWithBaseURL(base, "<meta name='viewport' content='width=device-width'><body style='margin:0;background:#000'>"
            + "<img style='width:100%' src='" + Uri.encode(f.getName()).replace("'", "%27") + "'>", "text/html", "utf-8", null);
        fill(root, w);
    }

    void media(LinearLayout root, File f) {
        FrameLayout box = new FrameLayout(this);
        video = new VideoView(this);
        box.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        fill(root, box);
        MediaController c = new MediaController(this);
        c.setAnchorView(box);
        video.setMediaController(c);
        video.setOnPreparedListener(p -> { video.start(); c.show(0); });
        video.setVideoURI(Uri.fromFile(f));
    }
    @Override protected void onPause() {
        if (video != null) { position = video.getCurrentPosition(); video.pause(); }
        super.onPause();
    }
    @Override protected void onResume() {
        super.onResume();
        if (video != null && position > 0) video.seekTo(position);
    }

    void font(LinearLayout root, File f) {
        Typeface face = Typeface.createFromFile(f);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int size : new int[]{14, 20, 28, 40}) {
            TextView t = text("ABCDEFGHIJKLMNOPQRSTUVWXYZ\nabcdefghijklmnopqrstuvwxyz\n0123456789 !?@#&%\n" + size + " sp", size);
            t.setTypeface(face);
            list.addView(t);
        }
        scroll.addView(list);
        fill(root, scroll);
    }

    void apk(LinearLayout root, File f) throws Exception {
        PackageManager pm = getPackageManager();
        PackageInfo p = pm.getPackageArchiveInfo(f.getPath(), PackageManager.GET_PERMISSIONS);
        if (p == null) throw new IOException("APK tidak bisa dibaca");
        p.applicationInfo.sourceDir = p.applicationInfo.publicSourceDir = f.getPath();
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(p.applicationInfo.loadIcon(pm));
        root.addView(icon, new LinearLayout.LayoutParams(-1, 180));
        StringBuilder s = new StringBuilder();
        s.append(p.applicationInfo.loadLabel(pm)).append("\n\nPackage: ").append(p.packageName)
            .append("\nVersi: ").append(p.versionName).append(" (").append(p.versionCode).append(")")
            .append("\nMin SDK: ").append(p.applicationInfo.minSdkVersion)
            .append("\nTarget SDK: ").append(p.applicationInfo.targetSdkVersion)
            .append("\n\nIzin:\n");
        if (p.requestedPermissions == null) s.append("(tidak ada)");
        else for (String x : p.requestedPermissions) s.append("• ").append(x).append('\n');
        ScrollView scroll = new ScrollView(this);
        TextView t = text(s.toString(), 14);
        t.setTextIsSelectable(true);
        scroll.addView(t);
        fill(root, scroll);
    }

    void script(LinearLayout root, File f) {
        TextView out = text("", 12);
        out.setTypeface(Typeface.MONOSPACE);
        out.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(out);
        Button stop = new Button(this);
        stop.setText("Hentikan");
        stop.setOnClickListener(v -> { if (process != null) process.destroy(); });
        fill(root, scroll);
        root.addView(stop);
        new AlertDialog.Builder(this).setMessage("Jalankan " + f.getName() + "? Skrip bisa mengubah atau menghapus file.")
            .setCancelable(false)
            .setNegativeButton("Batal", (d, w) -> finish())
            .setPositiveButton("Jalankan", (d, w) -> new Thread(() -> {
                try {
                    process = new ProcessBuilder("sh", f.getPath()).directory(f.getParentFile()).redirectErrorStream(true).start();
                    process.getOutputStream().close();
                    try (Reader in = new InputStreamReader(process.getInputStream())) {
                        char[] buf = new char[2048];
                        int k, total = 0;
                        while ((k = in.read(buf)) > 0) {
                            if (total < 65536) { // sisanya dibuang agar RAM aman
                                String part = new String(buf, 0, k);
                                runOnUiThread(() -> out.append(part));
                            }
                            total += k;
                        }
                    }
                    int code = process.waitFor();
                    runOnUiThread(() -> out.append("\n[selesai, kode " + code + "]"));
                } catch (Exception e) {
                    runOnUiThread(() -> out.append("\n[berhenti: " + e.getMessage() + "]"));
                }
            }).start()).show();
    }

    @Override protected void onDestroy() {
        if (process != null) process.destroy();
        super.onDestroy();
    }
}
