package com.filelite;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.text.format.Formatter;
import android.widget.*;
import java.io.*;
import java.util.*;

/** Tempat sampah, recent files, analisis ukuran, pencari sampah. */
class Tools {
    static final String TRASH = ".FileLiteTrash";
    final MainActivity m;
    Tools(MainActivity m) { this.m = m; }

    void menu() {
        String[] a = {"Tempat sampah", "File terbaru", "Ukuran isi folder ini", "Cari duplikat & sampah"};
        dialog("Alat").setItems(a, (d, w) -> {
            if (w == 0) bin(); else if (w == 1) recent();
            else if (m.active.zip != null) m.toast("Keluar dari ZIP dulu");
            else if (w == 2) sizes(m.active.dir); else junk(m.active.dir);
        }).show();
    }
    AlertDialog.Builder dialog(String title) { return new AlertDialog.Builder(m).setTitle(title); }
    void confirm(String msg, Runnable yes) {
        new AlertDialog.Builder(m).setMessage(msg).setNegativeButton("Batal", null)
            .setPositiveButton("Ya", (d, w) -> yes.run()).show();
    }
    String fmt(long n) { return Formatter.formatShortFileSize(m, n); }

    // ---------- tempat sampah: satu per volume, agar cukup rename ----------
    List<File> volumes() {
        List<File> r = new ArrayList<>();
        for (File f : m.getExternalFilesDirs(null)) {
            if (f == null) continue;
            int i = f.getPath().indexOf("/Android/data");
            if (i > 0) r.add(new File(f.getPath().substring(0, i)));
        }
        return r;
    }
    void delete(List<File> files) {
        boolean inBin = false;
        for (File f : files) inBin |= (f.getPath() + "/").contains("/" + TRASH + "/");
        AlertDialog.Builder b = dialog("Hapus " + files.size() + " item")
            .setMessage(inBin ? "Hapus permanen?" : "Pindahkan ke tempat sampah atau hapus permanen?")
            .setNegativeButton("Batal", null)
            .setNeutralButton("Permanen", (d, w) -> confirm("Hapus permanen " + files.size() + " item?", () -> erase(files)));
        if (!inBin) b.setPositiveButton("Ke sampah", (d, w) -> m.run("Memindahkan ke sampah", () -> toBin(files)));
        b.show();
    }
    void erase(List<File> files) {
        m.run("Menghapus", () -> {
            int fail = 0;
            for (File f : files) { if (m.cancel) break; if (!MainActivity.remove(f)) fail++; }
            if (fail > 0) throw new IOException(fail + " item gagal dihapus");
        });
    }
    void toBin(List<File> files) throws IOException {
        List<File> vols = volumes();
        int fail = 0, n = 0;
        for (File f : files) {
            if (m.cancel) break;
            File vol = null;
            for (File v : vols) if (f.getPath().startsWith(v.getPath() + "/")) vol = v;
            if (vol == null) { fail++; continue; }
            File slot = new File(vol, TRASH + "/" + System.currentTimeMillis() + "-" + n++);
            File data = new File(slot, "d"), info = new File(slot, "asal");
            if (!data.mkdirs()) { fail++; continue; }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(info), "UTF-8")) { w.write(f.getPath()); }
            if (!f.renameTo(new File(data, f.getName()))) { info.delete(); data.delete(); slot.delete(); fail++; }
        }
        if (fail > 0) throw new IOException(fail + " item tidak bisa dipindah ke sampah (tidak dihapus)");
    }
    void bin() {
        List<File> slots = new ArrayList<>(), data = new ArrayList<>();
        List<String> origin = new ArrayList<>();
        for (File v : volumes()) {
            File[] s = new File(v, TRASH).listFiles();
            if (s == null) continue;
            for (File slot : s) {
                File[] d = new File(slot, "d").listFiles();
                if (d == null || d.length == 0) continue;
                try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(new File(slot, "asal")), "UTF-8"))) {
                    origin.add(in.readLine()); slots.add(slot); data.add(d[0]);
                } catch (IOException ignored) { }
            }
        }
        if (slots.isEmpty()) { m.toast("Tempat sampah kosong"); return; }
        dialog("Tempat sampah").setItems(origin.toArray(new String[0]), (d, i) ->
            dialog(data.get(i).getName()).setMessage(origin.get(i))
                .setPositiveButton("Pulihkan", (x, y) -> m.run("Memulihkan", () -> {
                    File to = new File(origin.get(i));
                    to.getParentFile().mkdirs();
                    if (!data.get(i).renameTo(MainActivity.unique(to))) throw new IOException("Gagal memulihkan");
                    MainActivity.remove(slots.get(i));
                }))
                .setNeutralButton("Hapus permanen", (x, y) -> confirm("Hapus permanen?", () -> erase(Collections.singletonList(slots.get(i)))))
                .show())
            .setNeutralButton("Kosongkan", (d, w) -> confirm("Hapus permanen " + slots.size() + " item?", () -> erase(slots)))
            .show();
    }

    // ---------- file terbaru ----------
    void remember(File f) {
        if (f.getPath().startsWith(m.getCacheDir().getPath())) return;
        List<String> l = history();
        l.remove(f.getPath()); l.add(0, f.getPath());
        m.prefs.edit().putString("recent", String.join("\n", l.subList(0, Math.min(30, l.size())))).apply();
    }
    List<String> history() {
        List<String> l = new ArrayList<>(Arrays.asList(m.prefs.getString("recent", "").split("\n")));
        l.remove("");
        return l;
    }
    void recent() {
        List<String> l = history();
        l.removeIf(p -> !new File(p).isFile());
        if (l.isEmpty()) { m.toast("Belum ada riwayat"); return; }
        dialog("File terbaru").setItems(l.toArray(new String[0]), (d, i) -> m.openFile(new File(l.get(i))))
            .setNeutralButton("Bersihkan riwayat", (d, w) -> m.prefs.edit().remove("recent").apply()).show();
    }

    // ---------- cari sampai ke subfolder ----------
    void search(File root) {
        LinearLayout box = m.col(LinearLayout.VERTICAL);
        EditText e = new EditText(m);
        e.setSingleLine(); e.setHint("Nama atau .ekstensi");
        CheckBox isi = new CheckBox(m);
        isi.setText("Cari juga di isi file teks (maks. 1 MB)");
        box.addView(e); box.addView(isi);
        dialog("Cari di " + root.getName() + " + subfolder").setView(box).setNegativeButton("Batal", null)
            .setPositiveButton("Cari", (d, w) -> {
                String q = e.getText().toString().trim().toLowerCase();
                boolean content = isi.isChecked();
                if (q.isEmpty()) return;
                m.run("Mencari (Batal = tampilkan hasil sementara)", () -> {
                    List<File> found = new ArrayList<>();
                    find(root, q, content, found);
                    m.runOnUiThread(() -> hits(root, found));
                });
            }).show();
    }
    void find(File dir, String q, boolean content, List<File> found) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        Arrays.sort(fs);
        for (File f : fs) {
            if (m.cancel || found.size() >= 500) return;
            String n = f.getName();
            if (n.equals(TRASH) || (!m.hidden && n.startsWith("."))) continue;
            if (n.toLowerCase().contains(q) || (content && f.isFile() && has(f, q))) found.add(f);
            if (f.isDirectory() && !MainActivity.canonical(f).isEmpty()) find(f, q, content, found);
        }
    }
    boolean has(File f, String q) {
        if (f.length() > 1048576 || !f.getName().toLowerCase().matches(".*\\.(txt|md|json|xml|yml|yaml|java|kt|js|ts|html|css|py|c|cpp|h|sh|gradle|properties|ini|conf|log|csv)")) return false;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            for (String line; !m.cancel && (line = in.readLine()) != null; )
                if (line.toLowerCase().contains(q)) return true;
        } catch (IOException ignored) { }
        return false;
    }
    void hits(File root, List<File> found) {
        if (found.isEmpty()) { m.toast("Tidak ditemukan"); return; }
        String[] a = new String[found.size()];
        for (int i = 0; i < a.length; i++)
            a[i] = (found.get(i).isDirectory() ? "📁 " : "📄 ") + found.get(i).getPath().substring(root.getPath().length() + 1);
        AlertDialog dlg = dialog(a.length + (a.length >= 500 ? "+" : "") + " hasil · tekan lama: ke lokasi")
            .setItems(a, (d, i) -> {
                File f = found.get(i);
                if (f.isDirectory()) show(f); else m.openFile(f);
            }).setNegativeButton("Tutup", null).show();
        dlg.getListView().setOnItemLongClickListener((x, v, i, id) -> {
            dlg.dismiss();
            show(found.get(i).getParentFile());
            return true;
        });
    }
    void show(File dir) { m.active.dir = dir; m.active.zip = null; m.active.index = null; m.active.prefix = ""; m.go(m.active); }

    // ---------- ukuran folder ----------
    void sizes(File dir) {
        m.run("Menghitung ukuran", () -> {
            File[] fs = dir.listFiles();
            if (fs == null) throw new IOException("Tidak bisa membaca folder");
            Map<File, Long> map = new HashMap<>();
            for (File f : fs) map.put(f, m.size(f));
            List<File> l = new ArrayList<>(map.keySet());
            l.sort((a, b) -> Long.compare(map.get(b), map.get(a)));
            String[] a = new String[l.size()];
            for (int i = 0; i < a.length; i++)
                a[i] = fmt(map.get(l.get(i))) + "  " + (l.get(i).isDirectory() ? "📁 " : "") + l.get(i).getName();
            m.runOnUiThread(() -> dialog(dir.getName()).setItems(a, (d, i) -> {
                File f = l.get(i);
                if (!f.isDirectory()) return;
                m.active.dir = f;
                m.go(m.active);
                sizes(f);
            }).setNegativeButton("Tutup", null).show());
        });
    }

    // ---------- duplikat, folder kosong, .tmp/.log, cache ----------
    void junk(File root) {
        m.run("Memindai", () -> {
            Map<File, String> found = new LinkedHashMap<>();
            Map<Long, List<File>> bySize = new HashMap<>();
            walk(root, false, found, bySize);
            for (List<File> same : bySize.values()) {
                if (same.size() < 2) continue;
                Map<String, File> first = new HashMap<>();
                Collections.sort(same);
                for (File f : same) {
                    String h = md5(f);
                    if (h == null) continue;
                    File o = first.putIfAbsent(h, f);
                    if (o != null) found.put(f, "Duplikat dari " + o.getName());
                }
            }
            m.runOnUiThread(() -> results(root, found));
        });
    }
    void walk(File dir, boolean cache, Map<File, String> found, Map<Long, List<File>> bySize) throws IOException {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (m.cancel) throw new IOException("Dibatalkan");
            String n = f.getName().toLowerCase();
            if (n.equals(TRASH.toLowerCase()) || MainActivity.canonical(f).isEmpty()) continue;
            if (f.isDirectory()) {
                if (f.getPath().endsWith("/Android")) continue;
                String[] c = f.list();
                if (c != null && c.length == 0) found.put(f, "Folder kosong");
                else walk(f, cache || n.equals("cache") || n.equals(".cache") || n.equals(".thumbnails"), found, bySize);
            } else if (n.endsWith(".tmp") || n.endsWith(".log")) found.put(f, "File ." + MainActivity.ext(n));
            else if (cache) found.put(f, "Cache");
            else if (f.length() > 0) bySize.computeIfAbsent(f.length(), k -> new ArrayList<>()).add(f);
        }
    }
    String md5(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (m.cancel) throw new IOException("Dibatalkan");
                md.update(buf, 0, n);
            }
            return Arrays.toString(md.digest());
        } catch (java.security.NoSuchAlgorithmException | FileNotFoundException e) { return null; }
    }
    void results(File root, Map<File, String> found) {
        if (found.isEmpty()) { m.toast("Tidak ada temuan"); return; }
        List<File> l = new ArrayList<>(found.keySet());
        String[] a = new String[l.size()];
        for (int i = 0; i < a.length; i++) {
            File f = l.get(i);
            a[i] = f.getPath().substring(root.getPath().length() + 1) + "\n" + found.get(f) + (f.isFile() ? " · " + fmt(f.length()) : "");
        }
        boolean[] on = new boolean[a.length];
        dialog(a.length + " temuan").setMultiChoiceItems(a, on, (d, i, v) -> on[i] = v)
            .setNegativeButton("Tutup", null)
            .setNeutralButton("Bersihkan semua", (d, w) -> confirm("Pindahkan " + l.size() + " item ke sampah?",
                () -> m.run("Membersihkan", () -> toBin(l))))
            .setPositiveButton("Hapus dipilih", (d, w) -> {
                List<File> pick = new ArrayList<>();
                for (int i = 0; i < on.length; i++) if (on[i]) pick.add(l.get(i));
                if (!pick.isEmpty()) delete(pick);
            }).show();
    }
}
