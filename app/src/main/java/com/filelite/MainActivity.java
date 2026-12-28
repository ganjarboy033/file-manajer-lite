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
        final LinkedHashSet<String> sel = new LinkedHashSet<>();
        String anchor;
        TextView head;
        Loc last;
        final ArrayDeque<Loc> back = new ArrayDeque<>(), fwd = new ArrayDeque<>();
    }
    static class Loc {
        File dir, zip; String prefix;
        Loc(Pane p) { dir = p.dir; zip = p.zip; prefix = p.prefix; }
        boolean same(Pane p) { return dir.equals(p.dir) && Objects.equals(zip, p.zip) && prefix.equals(p.prefix); }
    }
    interface Job { void run() throws Exception; }

    final Pane[] panes = {new Pane(), new Pane()};
    Pane active;
    final Tools tools = new Tools(this);
    TextView title;
    boolean hidden;
    int sort;
    String saring = "";
    SharedPreferences prefs;
    volatile boolean cancel;
    final ExecutorService lister = Executors.newSingleThreadExecutor();
    final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        Music.init(this);
        prefs = getSharedPreferences("set", 0);
        hidden = prefs.getBoolean("hidden", false);
        sort = prefs.getInt("sort", 0);
        File home = new File(prefs.getString("home", Environment.getExternalStorageDirectory().getPath()));
        if (home.isDirectory()) for (Pane p : panes) p.dir = home;
        for (Pane p : panes) p.last = new Loc(p);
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
            LinearLayout box = col(LinearLayout.VERTICAL);
            p.head = text(10);
            p.head.setPadding(10, 6, 6, 6);
            box.addView(p.head);
            box.addView(p.view, new LinearLayout.LayoutParams(-1, 0, 1));
            mid.addView(box, lp);
        }
        root.addView(mid, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout bottom = col(LinearLayout.HORIZONTAL);
        bottom.addView(button("<", v -> history(false)), new LinearLayout.LayoutParams(0, -2, 1));
        bottom.addView(button(">", v -> history(true)), new LinearLayout.LayoutParams(0, -2, 1));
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
        if (!active.sel.isEmpty()) { clear(active); return; }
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
                t.setBackgroundColor(p.sel.contains(key(it)) ? 0xFF1E4A7A : 0);
                t.setText((it.dir ? "📁 " : isZip(it.name) ? "🗜 " : "📄 ") + it.name + "\n" + info);
                Thumbs.set(t, it.file);
                return t;
            }
        };
        p.view.setAdapter(p.adapter);
        final float[] down = new float[2];
        final boolean[] swiped = {false};
        p.view.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                down[0] = e.getX(); down[1] = e.getY(); swiped[0] = false; select(p);
            } else if (!swiped[0] && e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - down[0], dy = Math.abs(e.getY() - down[1]);
                if (dx > 48 * getResources().getDisplayMetrics().density && dx > 2 * dy) {
                    swiped[0] = true;
                    swipe(p, p.view.pointToPosition((int) down[0], (int) down[1]));
                    MotionEvent c = MotionEvent.obtain(e);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    p.view.onTouchEvent(c);
                    c.recycle();
                }
            }
            return swiped[0];
        });
        p.view.setOnItemClickListener((a, v, i, id) -> {
            Item it = p.items.get(i);
            if (p.sel.isEmpty()) open(p, it);
            else { // ketuk saat memilih: toggle satuan, anchor tidak berubah
                select(p);
                if (!p.sel.remove(key(it))) p.sel.add(key(it));
                else if (key(it).equals(p.anchor)) p.anchor = null;
                p.adapter.notifyDataSetChanged();
            }
        });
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
                if (saring.startsWith(">")) {
                    long min = Long.parseLong(saring.substring(1).trim()) * 1048576;
                    out.removeIf(x -> !x.dir && x.size < min);
                } else if (!saring.isEmpty()) out.removeIf(x -> !x.dir && !x.name.toLowerCase().endsWith(saring));
                Comparator<Item> c = (a, b) -> a.name.compareToIgnoreCase(b.name);
                if (sort == 1) c = (a, b) -> Long.compare(b.size, a.size);
                if (sort == 2) c = (a, b) -> Long.compare(b.time, a.time);
                if (sort == 3) c = (a, b) -> (ext(a.name) + a.name).compareToIgnoreCase(ext(b.name) + b.name);
                final Comparator<Item> by = c;
                out.sort((a, b) -> a.dir != b.dir ? (a.dir ? -1 : 1) : by.compare(a, b));
            } catch (Exception e) { error = e.getMessage(); }
            final List<ZipEntry> idx = index;
            final String err = error;
            runOnUiThread(() -> {
                if (gen != p.generation) return;
                p.index = idx;
                p.items.clear(); p.items.addAll(out);
                Set<String> keys = new HashSet<>();
                int folders = 0;
                for (Item x : out) { keys.add(key(x)); if (x.dir) folders++; }
                p.sel.retainAll(keys);
                if (!keys.contains(p.anchor)) p.anchor = null;
                p.head.setText(p.dir.getName() + "\nFolder: " + folders + "  File: " + (out.size() - folders)
                    + "\nKosong " + Formatter.formatShortFileSize(this, p.dir.getUsableSpace())
                    + " / " + Formatter.formatShortFileSize(this, p.dir.getTotalSpace()));
                p.adapter.notifyDataSetChanged();
                select(active);
                if (err != null) toast("Gagal membaca: " + err);
            });
        });
    }

    static String key(Item it) { return it.file != null ? it.file.getPath() : it.entry; }
    static String ext(String n) { int i = n.lastIndexOf('.'); return i < 0 ? "" : n.substring(i + 1); }
    void clear(Pane p) { p.sel.clear(); p.anchor = null; p.adapter.notifyDataSetChanged(); }

    void swipe(Pane p, int pos) {
        if (pos < 0 || pos >= p.items.size()) return;
        String k = key(p.items.get(pos));
        int from = -1;
        for (int i = 0; i < p.items.size(); i++) if (key(p.items.get(i)).equals(p.anchor)) from = i;
        if (from >= 0 && from != pos) {        // geser kedua: pilih seluruh rentang
            for (int i = Math.min(from, pos); i <= Math.max(from, pos); i++) p.sel.add(key(p.items.get(i)));
            p.anchor = null;
        } else if (p.sel.remove(k)) p.anchor = null;
        else { p.sel.add(k); p.anchor = k; }
        p.adapter.notifyDataSetChanged();
    }

    void go(Pane p) {
        if (!p.last.same(p)) { p.back.push(p.last); p.fwd.clear(); p.last = new Loc(p); }
        p.filter = ""; clear(p); p.view.setSelection(0); select(p); load(p);
    }
    void history(boolean forward) {
        Pane p = active;
        ArrayDeque<Loc> from = forward ? p.fwd : p.back, to = forward ? p.back : p.fwd;
        if (from.isEmpty()) return;
        to.push(p.last);
        Loc l = from.pop();
        p.dir = l.dir; p.zip = l.zip; p.prefix = l.prefix; p.index = null;
        p.last = l; p.filter = ""; clear(p); load(p);
    }
    void up() {
        Pane p = active;
        if (p.zip != null) {
            if (p.prefix.isEmpty()) { p.zip = null; p.index = null; }
            else p.prefix = p.prefix.substring(0, p.prefix.lastIndexOf('/', p.prefix.length() - 2) + 1);
        } else if (p.dir.getParentFile() != null && p.dir.getParentFile().canRead()) p.dir = p.dir.getParentFile();
        go(p);
    }
    void sync() {
        Pane src = active, o = other(src);
        o.dir = src.dir; o.zip = src.zip; o.prefix = src.prefix; o.index = active.index;
        go(o);
        select(src);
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
                new AlertDialog.Builder(this).setTitle(it.name).setItems(new String[]{"Info APK", "Lihat isi", "Pasang"},
                    (d, w) -> { if (w == 0) viewer(it.file); else if (w == 1) browse(p, it.file); else view(it.file); }).show();
            else if (isZip(it.name)) browse(p, it.file);
            else openFile(it.file);
        } else if (it.dir) { p.prefix = it.entry; go(p); }
        else {
            File zip = p.zip;
            File out = new File(getCacheDir(), "open/" + System.currentTimeMillis() + "/" + it.name);
            run("Membuka " + it.name, () -> {
                out.getParentFile().mkdirs();
                try (ZipFile z = new ZipFile(zip); InputStream in = z.getInputStream(z.getEntry(it.entry))) { write(in, out); }
                runOnUiThread(() -> openFile(out));
            });
        }
    }

    void editor(File f) { startActivity(new Intent(this, Editor.class).putExtra("path", f.getPath())); }

    void viewer(File f) { startActivity(new Intent(this, Viewer.class).putExtra("path", f.getPath())); }

    void openFile(File f) {
        tools.remember(f);
        String low = f.getName().toLowerCase();
        if (low.matches(Video.EXT)) { startActivity(new Intent(this, Video.class).putExtra("path", f.getPath())); return; }
        if (low.matches(Music.EXT)) { Music.play(this, f); return; }
        String n = f.getName().toLowerCase();
        if (n.endsWith(".sh"))
            new AlertDialog.Builder(this).setTitle(f.getName()).setItems(new String[]{"Edit", "Jalankan"},
                (d, w) -> { if (w == 0) editor(f); else viewer(f); }).show();
        else if (n.matches(Viewer.IMAGE) || n.matches(Viewer.MEDIA) || n.matches(Viewer.FONT) || n.endsWith(".apk")) viewer(f);
        else if (n.matches(".*\\.(txt|md|json|xml|yml|yaml|java|kt|js|ts|html|css|py|c|cpp|h|gradle|properties|ini|conf|log|csv|smali)")) editor(f);
        else view(f);
    }

    void view(File f) {
        Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Files.uri(f), Files.mime(f.getName()))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivity(i); } catch (Exception e) { toast("Tidak ada aplikasi untuk membuka file ini"); }
    }

    void actions(Pane p, Item pressed) {
        select(p);
        final List<Item> list = new ArrayList<>();
        if (p.sel.contains(key(pressed))) { for (Item x : p.items) if (p.sel.contains(key(x))) list.add(x); }
        else list.add(pressed);
        Item it = list.get(0);
        boolean one = list.size() == 1;
        File target = other(p).dir;
        if (p.zip != null) {
            new AlertDialog.Builder(this).setTitle(list.size() + " item")
                .setItems(new String[]{"Ekstrak ke panel sebelah →"}, (d, w) -> {
                    File zip = p.zip;
                    run("Mengekstrak", () -> { for (Item x : list) extract(zip, x.entry, unique(new File(target, x.name))); });
                }).show();
            return;
        }
        final List<File> files = new ArrayList<>();
        for (Item x : list) files.add(x.file);
        String[] m = {"Salinan ->", "Bergerak ->", "Tautan ->", "Ganti nama", "Menghapus", "Kompres",
            "Properti", "Membagikan", "Ekstrak ke...", "Tambah bookmark", "Buka dengan..."};
        GridView g = new GridView(this);
        g.setNumColumns(2);
        g.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, m));
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle(one ? it.name : list.size() + " item").setView(g).show();
        g.setOnItemClickListener((a, v, w, id) -> {
            dlg.dismiss();
            File f = it.file;
            if ((w == 8 && !(one && !it.dir && isZip(it.name))) || (w == 10 && !(one && !it.dir))) {
                toast("Hanya untuk satu file" + (w == 8 ? " ZIP/APK/JAR" : "")); return;
            }
            switch (w) {
                case 0: transfer(files, target, false); break;
                case 1: transfer(files, target, true); break;
                case 2: run("Membuat tautan", () -> {
                    for (File x : files) android.system.Os.symlink(x.getAbsolutePath(), unique(new File(target, x.getName())).getAbsolutePath());
                }); break;
                case 3: if (one) rename(f); else multiRename(files); break;
                case 4: tools.delete(files); break;
                case 5: compress(files, target); break;
                case 6: properties(files); break;
                case 7: share(files); break;
                case 8: ask("Ekstrak ke folder", new File(target, it.name + "_extract").getPath(), true,
                    path -> { File out = unique(new File(path)); run("Mengekstrak", () -> extract(f, "", out)); }); break;
                case 9: {
                    Set<String> marks = bookmarks();
                    for (File x : files) if (x.isDirectory()) marks.add(x.getPath());
                    prefs.edit().putStringSet("marks", marks).apply();
                    toast("Folder tersimpan di bookmark");
                } break;
                default: new AlertDialog.Builder(this).setItems(new String[]{"Editor teks", "Penampil internal", "Aplikasi lain"}, (x, y) -> { if (y == 0) editor(f); else if (y == 1) openFile(f); else startActivity(Intent.createChooser(new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(Files.uri(f), Files.mime(f.getName()))
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Buka dengan")); }).show();
            }
            clear(p);
        });
    }

    Set<String> bookmarks() { return new TreeSet<>(prefs.getStringSet("marks", new HashSet<>())); }

    void rename(File f) {
        ask("Ganti nama", f.getName(), false, n -> {
            File to = new File(f.getParentFile(), n);
            if (n.isEmpty() || to.exists() || !f.renameTo(to)) toast("Gagal, nama mungkin sudah ada");
            refresh();
        });
    }

    void multiRename(List<File> files) {
        LinearLayout box = col(LinearLayout.VERTICAL);
        String[] hint = {"Awalan", "Akhiran", "Cari kata", "Ganti dengan", "Nomor mulai (kosong = tanpa nomor)"};
        EditText[] e = new EditText[hint.length];
        for (int i = 0; i < e.length; i++) { e[i] = new EditText(this); e[i].setHint(hint[i]); e[i].setSingleLine(); box.addView(e[i]); }
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        new AlertDialog.Builder(this).setTitle("Multi-rename " + files.size() + " item").setView(sv)
            .setNegativeButton("Batal", null).setPositiveButton("OK", (d, w) -> {
                String[] v = new String[e.length];
                for (int i = 0; i < e.length; i++) v[i] = e[i].getText().toString();
                if ((v[0] + v[1] + v[3]).contains("/")) { toast("Nama tidak valid"); return; }
                int no = -1, fail = 0;
                try { if (!v[4].isEmpty()) no = Integer.parseInt(v[4].trim()); }
                catch (NumberFormatException x) { toast("Nomor tidak valid"); return; }
                for (File f : files) {
                    String n = f.getName();
                    int dot = f.isDirectory() ? -1 : n.lastIndexOf('.');
                    String base = dot > 0 ? n.substring(0, dot) : n, end = dot > 0 ? n.substring(dot) : "";
                    if (!v[2].isEmpty()) base = base.replace(v[2], v[3]);
                    String name = v[0] + base + v[1] + (no < 0 ? "" : "_" + no++) + end;
                    File to = new File(f.getParentFile(), name);
                    if (!name.equals(n) && (to.exists() || !f.renameTo(to))) fail++;
                }
                if (fail > 0) toast(fail + " item gagal (nama bentrok)");
                refresh();
            }).show();
    }

    void properties(List<File> files) {
        StringBuilder s = new StringBuilder();
        run("Menghitung", () -> {
            File f = files.get(0);
            if (files.size() > 1 || f.isDirectory()) {
                long total = 0;
                for (File x : files) total += size(x);
                s.append(files.size()).append(" item\nTotal ").append(total).append(" byte\n").append(f.getParent());
            } else {
                s.append(f.getPath()).append("\n").append(f.length()).append(" byte\n").append(new Date(f.lastModified()));
                for (String algo : new String[]{"MD5", "SHA-256"}) {
                    java.security.MessageDigest md = java.security.MessageDigest.getInstance(algo);
                    try (InputStream in = new FileInputStream(f)) {
                        byte[] buf = new byte[65536];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            if (cancel) throw new IOException("Dibatalkan");
                            md.update(buf, 0, n);
                        }
                    }
                    s.append("\n\n").append(algo).append(": ");
                    for (byte b : md.digest()) s.append(String.format("%02x", b & 255));
                }
            }
            runOnUiThread(() -> {
                TextView t = text(14);
                t.setPadding(40, 20, 40, 20);
                t.setTextIsSelectable(true);
                t.setText(s);
                new AlertDialog.Builder(this).setTitle("Properti").setView(t).show();
            });
        });
    }
    long size(File f) throws IOException {
        if (cancel) throw new IOException("Dibatalkan");
        if (!f.isDirectory()) return f.length();
        long t = 0;
        File[] fs = f.getAbsolutePath().equals(canonical(f)) ? f.listFiles() : null;
        if (fs != null) for (File c : fs) t += size(c);
        return t;
    }

    void share(List<File> files) {
        ArrayList<Uri> uris = new ArrayList<>();
        ClipData clip = null;
        for (File f : files) {
            if (f.isDirectory()) { toast("Folder tidak bisa dibagikan, kompres dulu"); return; }
            Uri u = Files.uri(f);
            uris.add(u);
            if (clip == null) clip = ClipData.newRawUri("", u); else clip.addItem(new ClipData.Item(u));
        }
        Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(clip);
        startActivity(Intent.createChooser(i, "Bagikan"));
    }

    interface Input { void ok(String s); }
    void ask(String label, String value, boolean path, Input in) {
        EditText e = new EditText(this);
        e.setSingleLine(); e.setText(value);
        new AlertDialog.Builder(this).setTitle(label).setView(e).setNegativeButton("Batal", null)
            .setPositiveButton("OK", (d, w) -> {
                String s = e.getText().toString().trim();
                if (!path && (s.contains("/") || s.equals("..") || s.equals("."))) toast("Nama tidak valid");
                else in.ok(s);
            }).show();
    }

    void create() {
        if (active.zip != null) { toast("Isi ZIP hanya bisa dibaca"); return; }
        File dir = active.dir;
        new AlertDialog.Builder(this).setItems(new String[]{"Folder baru", "File baru"}, (d, w) ->
            ask("Nama", "", false, n -> {
                try {
                    File f = new File(dir, n);
                    if (n.isEmpty() || !(w == 0 ? f.mkdir() : f.createNewFile())) toast("Gagal membuat");
                } catch (IOException e) { toast(e.getMessage()); }
                refresh();
            })).show();
    }

    void menu() {
        String[] m = {"Menyegarkan", "Mencari", "Saring", "Menyortir", "Bookmark & penyimpanan",
            "Tambahkan ke bookmark", "Setel sebagai homepage", (hidden ? "☑" : "☐") + " File tersembunyi", "Alat (sampah, terbaru, analisis)", "Keluar"};
        new AlertDialog.Builder(this).setItems(m, (d, w) -> {
            Pane p = active;
            switch (w) {
                case 1: if (p.zip == null) tools.search(p.dir); else ask("Cari di folder ini", p.filter, false, s -> { p.filter = s; load(p); }); return;
                case 2: ask("Saring: .jpg atau >10 (MB), kosong = semua", saring, false, s -> {
                    s = s.toLowerCase();
                    saring = s.startsWith(">") && !s.matches(">\\s*\\d{1,9}") ? "" : s;
                    refresh();
                }); return;
                case 3: new AlertDialog.Builder(this).setSingleChoiceItems(new String[]{"Nama", "Ukuran", "Tanggal", "Tipe"}, sort,
                    (x, i) -> { sort = i; prefs.edit().putInt("sort", i).apply(); x.dismiss(); refresh(); }).show(); return;
                case 4: places(); return;
                case 5: { Set<String> marks = bookmarks(); marks.add(p.dir.getPath()); prefs.edit().putStringSet("marks", marks).apply(); toast("Tersimpan"); } return;
                case 6: prefs.edit().putString("home", p.dir.getPath()).apply(); toast("Homepage disetel"); return;
                case 7: hidden = !hidden; prefs.edit().putBoolean("hidden", hidden).apply(); break;
                case 8: tools.menu(); return;
                case 9: finish(); return;
            }
            refresh();
        }).show();
    }

    void places() {
        Set<String> all = new LinkedHashSet<>();
        for (File f : getExternalFilesDirs(null)) {
            if (f == null) continue;
            String path = f.getPath();
            int i = path.indexOf("/Android/data");
            if (i > 0) all.add(path.substring(0, i)); // internal, SD card, OTG yang terbaca
        }
        Set<String> marks = bookmarks();
        all.addAll(marks);
        String[] a = all.toArray(new String[0]);
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("Tekan lama untuk hapus bookmark")
            .setItems(a, (d, w) -> { active.dir = new File(a[w]); active.zip = null; active.index = null; active.prefix = ""; go(active); }).show();
        dlg.getListView().setOnItemLongClickListener((x, v, i, id) -> {
            if (marks.remove(a[i])) { prefs.edit().putStringSet("marks", marks).apply(); dlg.dismiss(); toast("Bookmark dihapus"); }
            return true;
        });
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

    void transfer(List<File> srcs, File dirTo, boolean move) {
        run(move ? "Memindahkan" : "Menyalin", () -> {
            for (File src : srcs) {
                if (cancel) break;
                if (move && dirTo.equals(src.getParentFile())) continue;
                if (src.isDirectory() && inside(dirTo, src)) throw new IOException("Tidak bisa ke dalam folder itu sendiri");
                File out = unique(new File(dirTo, src.getName()));
                if (move && src.renameTo(out)) continue;
                copy(src, out);
                if (move) remove(src);
            }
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

    void compress(List<File> srcs, File dirTo) {
        run("Mengompres", () -> {
            for (File s : srcs) if (s.isDirectory() && inside(dirTo, s)) throw new IOException("Pilih tujuan di luar folder ini");
            File out = unique(new File(dirTo, (srcs.size() == 1 ? srcs.get(0).getName() : "arsip") + ".zip"));
            boolean done = false;
            try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(out)))) {
                for (File s : srcs) add(z, s, s.getName());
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
