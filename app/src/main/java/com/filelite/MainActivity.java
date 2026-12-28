package com.filelite;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    static class Item {
        String name, entry; File file; boolean dir; long size, time;
    }
    class Pane {
        File dir = Environment.getExternalStorageDirectory();
        File zip;               // tidak null = sedang menjelajah isi ZIP
        String prefix = "", filter = "";
        List<ZipEntry> index;   // hanya daftar isi, belum diekstrak
        final List<Item> items = new ArrayList<>();
        ListView view;
        BaseAdapter adapter;
        int generation;
    }
    interface Job { void run() throws Exception; }

    final Pane[] panes = {new Pane(), new Pane()};
    Pane active;
    TextView title;
    boolean hidden;
    int sort;
    volatile boolean cancel;
    final ExecutorService lister = Executors.newSingleThreadExecutor();
    final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = col(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(Color.BLACK);
        LinearLayout top = col(LinearLayout.HORIZONTAL);
        title = text(15);
        title.setPadding(24, 24, 24, 24);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(button("⋮", v -> menu()), new LinearLayout.LayoutParams(140, -2));
        root.addView(top);
        LinearLayout mid = col(LinearLayout.HORIZONTAL);
        for (Pane p : panes) {
            setup(p);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
            lp.setMargins(1, 0, 1, 0);
            mid.addView(p.view, lp);
        }
        root.addView(mid, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bottom = col(LinearLayout.HORIZONTAL);
        bottom.addView(button("+", v -> create()), new LinearLayout.LayoutParams(0, -2, 1));
        bottom.addView(button("⇄", v -> sync()), new LinearLayout.LayoutParams(0, -2, 1));
        bottom.addView(button("↑", v -> up()), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(bottom);
        setContentView(root);
        remove(new File(getCacheDir(), "open"));
        active = panes[0];
        permission();
    }

    @Override protected void onResume() { super.onResume(); refresh(); }
    @Override public void onBackPressed() {
        if (active.zip == null && active.dir.equals(Environment.getExternalStorageDirectory())) super.onBackPressed();
        else up();
    }

    void permission() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager())
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
        } else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
    }
    @Override public void onRequestPermissionsResult(int r, String[] p, int[] g) { refresh(); }

    LinearLayout col(int o) { LinearLayout l = new LinearLayout(this); l.setOrientation(o); return l; }
    TextView text(int size) { TextView t = new TextView(this); t.setTextSize(size); t.setTextColor(0xFFDDDDDD); return t; }
    Button button(String s, View.OnClickListener c) {
        Button b = new Button(this); b.setText(s); b.setTextSize(20); b.setOnClickListener(c); return b;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    void setup(Pane p) {
        p.view = new ListView(this);
        p.view.setFastScrollEnabled(true);
        p.adapter = new BaseAdapter() {
            public int getCount() { return p.items.size(); }
            public Object getItem(int i) { return p.items.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View v, ViewGroup g) {
                TextView t = v == null ? text(13) : (TextView) v;
                t.setPadding(12, 18, 8, 18);
                Item it = p.items.get(i);
                String info = it.time > 0 ? new SimpleDateFormat("yy-MM-dd HH:mm", Locale.US).format(new Date(it.time)) : "";
                if (!it.dir) info += "  " + Formatter.formatShortFileSize(MainActivity.this, Math.max(0, it.size));
                t.setText((it.dir ? "📁 " : isZip(it.name) ? "🗜 " : "📄 ") + it.name + "\n" + info);
                return t;
            }
        };
        p.view.setAdapter(p.adapter);
        p.view.setOnTouchListener((v, e) -> { select(p); return false; });
        p.view.setOnItemClickListener((a, v, i, id) -> open(p, p.items.get(i)));
        p.view.setOnItemLongClickListener((a, v, i, id) -> { actions(p, p.items.get(i)); return true; });
    }

    void select(Pane p) {
        active = p;
        for (Pane x : panes) x.view.setBackgroundColor(x == p ? 0xFF2B2B2B : 0xFF151515);
        title.setText(p.zip == null ? p.dir.getPath() : "🗜 " + p.zip.getName() + "/" + p.prefix);
    }
    void refresh() { for (Pane p : panes) load(p); }

    void load(Pane p) {
        final int gen = ++p.generation;
        final File dir = p.dir, zip = p.zip;
        final String prefix = p.prefix, filter = p.filter.toLowerCase();
        final List<ZipEntry> cached = p.index;
        lister.execute(() -> {
            List<Item> out = new ArrayList<>();
            List<ZipEntry> index = cached;
            String error = null;
            try {
                if (zip == null) {
                    File[] fs = dir.listFiles();
                    if (fs != null) for (File f : fs) {
                        if (!hidden && f.getName().startsWith(".")) continue;
                        Item it = new Item();
                        it.name = f.getName(); it.file = f; it.dir = f.isDirectory();
                        it.size = f.length(); it.time = f.lastModified();
                        out.add(it);
                    }
                } else {
                    if (index == null) try (ZipFile z = new ZipFile(zip)) { index = new ArrayList<>(Collections.list(z.entries())); }
                    Map<String, Item> map = new LinkedHashMap<>();
                    for (ZipEntry e : index) {
                        String n = e.getName();
                        if (!n.startsWith(prefix) || n.length() == prefix.length()) continue;
                        String rest = n.substring(prefix.length());
                        int s = rest.indexOf('/');
                        Item it = new Item();
                        it.name = s < 0 ? rest : rest.substring(0, s);
                        if (it.name.isEmpty()) continue;
                        it.dir = s >= 0;
                        it.entry = prefix + it.name + (it.dir ? "/" : "");
                        it.size = e.getSize(); it.time = e.getTime();
                        map.put(it.entry, it);
                    }
                    out.addAll(map.values());
                }
                out.removeIf(x -> !x.name.toLowerCase().contains(filter));
                Comparator<Item> c = (a, b) -> a.name.compareToIgnoreCase(b.name);
                if (sort == 1) c = (a, b) -> Long.compare(b.size, a.size);
                if (sort == 2) c = (a, b) -> Long.compare(b.time, a.time);
                final Comparator<Item> by = c;
                out.sort((a, b) -> a.dir != b.dir ? (a.dir ? -1 : 1) : by.compare(a, b));
            } catch (Exception e) { error = e.getMessage(); }
            final List<ZipEntry> idx = index;
            final String err = error;
            runOnUiThread(() -> {
                if (gen != p.generation) return;
                p.index = idx;
                p.items.clear(); p.items.addAll(out);
                p.adapter.notifyDataSetChanged();
                select(active);
                if (err != null) toast("Gagal membaca: " + err);
            });
        });
    }

    void go(Pane p) { p.filter = ""; p.view.setSelection(0); select(p); load(p); }
    void up() {
        Pane p = active;
        if (p.zip != null) {
            if (p.prefix.isEmpty()) { p.zip = null; p.index = null; }
            else p.prefix = p.prefix.substring(0, p.prefix.lastIndexOf('/', p.prefix.length() - 2) + 1);
        } else if (p.dir.getParentFile() != null && p.dir.getParentFile().canRead()) p.dir = p.dir.getParentFile();
        go(p);
    }
    void sync() {
        Pane o = other(active);
        o.dir = active.dir; o.zip = active.zip; o.prefix = active.prefix; o.index = active.index; o.filter = "";
        load(o);
    }
    Pane other(Pane p) { return p == panes[0] ? panes[1] : panes[0]; }

    static boolean isZip(String n) {
        String s = n.toLowerCase();
        return s.endsWith(".zip") || s.endsWith(".jar") || s.endsWith(".apk") || s.endsWith(".zip.mp4");
    }
    void browse(Pane p, File f) { p.zip = f; p.prefix = ""; p.index = null; go(p); }

    void open(Pane p, Item it) {
        select(p);
        if (p.zip == null) {
            if (it.dir) { p.dir = it.file; go(p); }
            else if (it.name.toLowerCase().endsWith(".apk"))
                new AlertDialog.Builder(this).setTitle(it.name).setItems(new String[]{"Lihat isi", "Pasang"},
                    (d, w) -> { if (w == 0) browse(p, it.file); else view(it.file); }).show();
            else if (isZip(it.name)) browse(p, it.file);
            else view(it.file);
        } else if (it.dir) { p.prefix = it.entry; go(p); }
        else {
            File zip = p.zip;
            File out = new File(getCacheDir(), "open/" + System.currentTimeMillis() + "/" + it.name);
            run("Membuka " + it.name, () -> {
                out.getParentFile().mkdirs();
                try (ZipFile z = new ZipFile(zip); InputStream in = z.getInputStream(z.getEntry(it.entry))) { write(in, out); }
                runOnUiThread(() -> view(out));
            });
        }
    }

    void view(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Files.uri(f), Files.mime(f.getName()))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); } catch (Exception e) { toast("Tidak ada aplikasi untuk membuka file ini"); }
    }

    void actions(Pane p, Item it) {
        select(p);
        Pane o = other(p);
        File target = o.dir;
        if (p.zip != null) {
            new AlertDialog.Builder(this).setTitle(it.name)
                .setItems(new String[]{"Ekstrak ke panel sebelah →"}, (d, w) -> {
                    File zip = p.zip;
                    File out = unique(new File(target, it.name));
                    run("Mengekstrak", () -> extract(zip, it.entry, out));
                }).show();
            return;
        }
        List<String> m = new ArrayList<>(Arrays.asList("Salin →", "Pindah →", "Ganti nama", "Hapus", "Kompres ZIP →", "Properti"));
        if (!it.dir) m.add("Bagikan");
        if (!it.dir && isZip(it.name)) { m.add("Ekstrak semua →"); m.add("Lazy unzip (lihat isi)"); }
        new AlertDialog.Builder(this).setTitle(it.name).setItems(m.toArray(new String[0]), (d, w) -> {
            File f = it.file;
            switch (m.get(w)) {
                case "Salin →": transfer(f, target, false); break;
                case "Pindah →": transfer(f, target, true); break;
                case "Ganti nama": ask("Ganti nama", f.getName(), n -> {
                    File to = new File(f.getParentFile(), n);
                    if (to.exists() || !f.renameTo(to)) toast("Gagal, nama mungkin sudah ada");
                    refresh();
                }); break;
                case "Hapus": new AlertDialog.Builder(this).setMessage("Hapus permanen " + it.name + "?")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Hapus", (x, y) -> run("Menghapus", () -> {
                        if (!remove(f)) throw new IOException("Sebagian file tidak bisa dihapus");
                    })).show(); break;
                case "Kompres ZIP →": compress(f, target); break;
                case "Properti": new AlertDialog.Builder(this).setTitle(it.name).setMessage(f.getPath()
                    + (it.dir ? "" : "\n" + f.length() + " byte") + "\n" + new Date(f.lastModified())).show(); break;
                case "Bagikan": startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                    .setType(Files.mime(f.getName())).putExtra(Intent.EXTRA_STREAM, Files.uri(f))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Bagikan")); break;
                case "Ekstrak semua →": {
                    String n = f.getName();
                    File out = unique(new File(target, n.substring(0, n.indexOf('.') > 0 ? n.lastIndexOf('.') : n.length()) + "_extract"));
                    run("Mengekstrak", () -> extract(f, "", out));
                } break;
                default: browse(p, f);
            }
        }).show();
    }

    interface Input { void ok(String s); }
    void ask(String label, String value, Input in) {
        EditText e = new EditText(this);
        e.setSingleLine(); e.setText(value);
        new AlertDialog.Builder(this).setTitle(label).setView(e).setNegativeButton("Batal", null)
            .setPositiveButton("OK", (d, w) -> {
                String s = e.getText().toString().trim();
                if (s.contains("/") || s.equals("..") || s.equals(".")) toast("Nama tidak valid");
                else in.ok(s);
            }).show();
    }

    void create() {
        if (active.zip != null) { toast("Isi ZIP hanya bisa dibaca"); return; }
        File dir = active.dir;
        new AlertDialog.Builder(this).setItems(new String[]{"Folder baru", "File baru"}, (d, w) ->
            ask("Nama", "", n -> {
                try {
                    File f = new File(dir, n);
                    if (n.isEmpty() || !(w == 0 ? f.mkdir() : f.createNewFile())) toast("Gagal membuat");
                } catch (IOException e) { toast(e.getMessage()); }
                refresh();
            })).show();
    }

    void menu() {
        new AlertDialog.Builder(this).setItems(new String[]{"Segarkan", "Cari di folder ini",
                "Urutkan: nama", "Urutkan: ukuran", "Urutkan: terbaru", (hidden ? "Sembunyikan" : "Tampilkan") + " file tersembunyi"},
            (d, w) -> {
                if (w == 1) { ask("Cari", active.filter, s -> { active.filter = s; load(active); }); return; }
                if (w >= 2 && w <= 4) sort = w - 2;
                if (w == 5) hidden = !hidden;
                refresh();
            }).show();
    }

    // ---------- operasi file (berjalan di latar belakang) ----------
    void run(String label, Job job) {
        cancel = false;
        ProgressDialog d = new ProgressDialog(this);
        d.setMessage(label + "…");
        d.setCancelable(false);
        d.setButton(DialogInterface.BUTTON_NEGATIVE, "Batal", (x, y) -> cancel = true);
        d.show();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        worker.execute(() -> {
            String error = null;
            try { job.run(); } catch (Exception e) { error = cancel ? "Dibatalkan" : e.getMessage(); }
            final String err = error;
            runOnUiThread(() -> {
                if (!isDestroyed()) d.dismiss();
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                if (err != null) toast(err);
                refresh();
            });
        });
    }

    void write(InputStream in, File out) throws IOException {
        boolean done = false;
        try (OutputStream os = new FileOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancel) throw new IOException("Dibatalkan");
                os.write(buf, 0, n);
            }
            done = true;
        } finally { if (!done) out.delete(); }
    }

    static File unique(File f) {
        String n = f.getName();
        int dot = n.lastIndexOf('.');
        if (dot <= 0 || f.isDirectory()) dot = n.length();
        File r = f;
        for (int i = 1; r.exists(); i++) r = new File(f.getParentFile(), n.substring(0, dot) + " (" + i + ")" + n.substring(dot));
        return r;
    }

    static boolean inside(File child, File parent) throws IOException {
        return (child.getCanonicalPath() + "/").startsWith(parent.getCanonicalPath() + "/");
    }

    void transfer(File src, File dirTo, boolean move) {
        if (move && dirTo.equals(src.getParentFile())) { toast("Folder asal dan tujuan sama"); return; }
        run(move ? "Memindahkan" : "Menyalin", () -> {
            if (src.isDirectory() && inside(dirTo, src)) throw new IOException("Tidak bisa ke dalam folder itu sendiri");
            File out = unique(new File(dirTo, src.getName()));
            if (move && src.renameTo(out)) return;
            copy(src, out);
            if (move) remove(src);
        });
    }
    void copy(File src, File out) throws IOException {
        if (src.isDirectory()) {
            File[] fs = src.listFiles();
            if (fs == null || !(out.mkdirs() || out.isDirectory())) throw new IOException("Tidak bisa menyalin " + src.getName());
            for (File f : fs) copy(f, new File(out, f.getName()));
        } else try (InputStream in = new FileInputStream(src)) { write(in, out); }
    }
    static boolean remove(File f) {
        File[] fs = f.listFiles();
        if (fs != null && f.getAbsolutePath().equals(canonical(f))) for (File c : fs) remove(c);
        return f.delete();
    }
    // mencegah hapus menembus symlink
    static String canonical(File f) {
        try { return new File(f.getParentFile().getCanonicalFile(), f.getName()).equals(f.getCanonicalFile()) ? f.getAbsolutePath() : ""; }
        catch (IOException e) { return ""; }
    }

    void extract(File zip, String base, File out) throws IOException {
        try (ZipFile z = new ZipFile(zip)) {
            boolean single = !base.isEmpty() && !base.endsWith("/");
            for (ZipEntry e : Collections.list(z.entries())) {
                if (cancel) throw new IOException("Dibatalkan");
                String n = e.getName();
                if (single ? !n.equals(base) : !n.startsWith(base)) continue;
                File f = single ? out : new File(out, n.substring(base.length()));
                if (!single && !inside(f, out)) throw new IOException("ZIP berbahaya: path keluar folder");
                if (e.isDirectory()) f.mkdirs();
                else {
                    f.getParentFile().mkdirs();
                    try (InputStream in = z.getInputStream(e)) { write(in, f); }
                }
            }
        }
    }

    void compress(File src, File dirTo) {
        run("Mengompres", () -> {
            if (src.isDirectory() && inside(dirTo, src)) throw new IOException("Pilih tujuan di luar folder ini");
            File out = unique(new File(dirTo, src.getName() + ".zip"));
            boolean done = false;
            try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
                add(z, src, src.getName());
                done = true;
            } finally { if (!done) out.delete(); }
        });
    }
    void add(ZipOutputStream z, File f, String name) throws IOException {
        if (cancel) throw new IOException("Dibatalkan");
        if (f.isDirectory()) {
            File[] fs = f.listFiles();
            if (fs == null) throw new IOException("Tidak bisa membaca " + name);
            z.putNextEntry(new ZipEntry(name + "/"));
            for (File c : fs) add(z, c, name + "/" + c.getName());
        } else {
            z.putNextEntry(new ZipEntry(name));
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (cancel) throw new IOException("Dibatalkan");
                    z.write(buf, 0, n);
                }
            }
        }
    }
}
