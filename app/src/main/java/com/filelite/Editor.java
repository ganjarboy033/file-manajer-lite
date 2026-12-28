package com.filelite;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.*;
import java.util.*;

public class Editor extends Activity {
    static class Edit { int at; String before, after; }
    static class Tab {
        File file; String text; Charset cs; boolean crlf, dirty, ro; int cursor;
        final ArrayDeque<Edit> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    }
    // tetap di memori saat diperkecil
    static final List<Tab> tabs = new ArrayList<>();
    static int current;

    static final String[] CHARSETS = {"UTF-8", "UTF-16LE", "UTF-16BE", "ISO-8859-1", "windows-1252", "US-ASCII"};
    EditText edit, find, replace;
    TextView status;
    LinearLayout drawer, findBar;
    boolean loading, replaying, wrap = true;
    int size = 13;

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = box(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        root.setBackgroundColor(0xFF222222);

        LinearLayout bar = box(LinearLayout.HORIZONTAL);
        add(bar, "☰", v -> drawerToggle());
        add(bar, "↶", v -> undo(false));
        add(bar, "↷", v -> undo(true));
        add(bar, "💾", v -> save(tab()));
        add(bar, "✎", v -> lineMenu());
        add(bar, "⋮", v -> menu());
        root.addView(bar);

        status = new TextView(this);
        status.setTextColor(Color.LTGRAY);
        status.setPadding(20, 6, 20, 6);
        root.addView(status);

        drawer = box(LinearLayout.VERTICAL);
        drawer.setVisibility(View.GONE);
        root.addView(drawer);

        edit = new EditText(this) {
            @Override protected void onSelectionChanged(int s, int e) { super.onSelectionChanged(s, e); showStatus(); }
        };
        edit.setGravity(Gravity.TOP | Gravity.START);
        edit.setTypeface(Typeface.MONOSPACE);
        edit.setTextSize(size);
        edit.setTextColor(0xFFDDDDDD);
        edit.setBackgroundColor(0);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.addTextChangedListener(new TextWatcher() {
            Edit pending;
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                if (loading || replaying) return;
                pending = new Edit();
                pending.at = start;
                pending.before = s.subSequence(start, start + count).toString();
            }
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (loading || tab() == null) return;
                if (!replaying && pending != null) {
                    pending.after = s.subSequence(start, start + count).toString();
                    if (!pending.after.equals(pending.before)) {
                        Tab t = tab();
                        t.undo.push(pending);
                        if (t.undo.size() > 200) t.undo.removeLast();
                        t.redo.clear();
                        t.dirty = true;
                    }
                }
                showStatus();
            }
            public void afterTextChanged(Editable s) {}
        });
        root.addView(edit, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout symbols = box(LinearLayout.HORIZONTAL);
        for (String s : new String[]{"TAB", "->", "/", "+", "-", "*", "=", "<", ">"})
            add(symbols, s, v -> insert(s.equals("TAB") ? "\t" : s));
        root.addView(symbols);

        findBar = box(LinearLayout.VERTICAL);
        find = field("Menemukan");
        replace = field("Ganti dengan");
        findBar.addView(find);
        findBar.addView(replace);
        LinearLayout fb = box(LinearLayout.HORIZONTAL);
        add(fb, "SEBELUMNYA", v -> search(false));
        add(fb, "LANJUT", v -> search(true));
        add(fb, "MENGGANTI", v -> replaceOne());
        add(fb, "SEMUA", v -> replaceAll());
        add(fb, "✕", v -> findBar.setVisibility(View.GONE));
        findBar.addView(fb);
        findBar.setVisibility(View.GONE);
        root.addView(findBar);
        setContentView(root);

        String path = getIntent().getStringExtra("path");
        int found = -1;
        for (int i = 0; i < tabs.size(); i++) if (tabs.get(i).file.getPath().equals(path)) found = i;
        if (found >= 0) current = found;
        else if (path != null) {
            Tab t = new Tab();
            t.file = new File(path);
            if (read(t, null)) { tabs.add(t); current = tabs.size() - 1; }
        }
        if (tabs.isEmpty()) finish(); else show();
    }

    @Override protected void onPause() { keep(); super.onPause(); }
    @Override public void onBackPressed() {
        if (findBar.getVisibility() == View.VISIBLE) findBar.setVisibility(View.GONE);
        else finish(); // diperkecil: tab dan perubahan tetap disimpan di memori
    }

    Tab tab() { return current < tabs.size() ? tabs.get(current) : null; }
    LinearLayout box(int o) { LinearLayout l = new LinearLayout(this); l.setOrientation(o); return l; }
    void add(LinearLayout l, String s, View.OnClickListener c) {
        Button b = new Button(this, null, android.R.attr.borderlessButtonStyle);
        b.setText(s); b.setAllCaps(false); b.setMinWidth(0); b.setMinimumWidth(0); b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(c);
        l.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    }
    EditText field(String hint) { EditText e = new EditText(this); e.setHint(hint); e.setSingleLine(); return e; }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    boolean read(Tab t, Charset forced) {
        try {
            if (t.file.length() > 1048576) { toast("File di atas 1 MB, terlalu berat untuk editor ini"); return false; }
            byte[] data = new byte[(int) t.file.length()];
            try (DataInputStream in = new DataInputStream(new FileInputStream(t.file))) { in.readFully(data); }
            t.cs = forced != null ? forced : StandardCharsets.UTF_8;
            t.ro = t.file.getPath().startsWith(getCacheDir().getPath()); // hasil dari ZIP
            String s;
            try {
                s = t.cs.newDecoder().decode(ByteBuffer.wrap(data)).toString();
                if (s.indexOf('\0') >= 0) t.ro = true;
            } catch (CharacterCodingException e) {
                s = new String(data, t.cs);
                t.ro = true;
                toast("Encoding tidak cocok, dibuka hanya baca. Coba muat ulang dengan charset lain");
            }
            t.crlf = s.contains("\r\n");
            t.text = s.replace("\r\n", "\n");
            t.cursor = 0; t.dirty = false;
            t.undo.clear(); t.redo.clear();
            return true;
        } catch (IOException e) { toast("Gagal membaca: " + e.getMessage()); return false; }
    }

    void keep() {
        Tab t = tab();
        if (t == null || edit.length() == 0 && t.text == null) return;
        t.text = edit.getText().toString();
        t.cursor = Math.max(0, edit.getSelectionStart());
    }
    void show() {
        Tab t = tab();
        loading = true;
        edit.setText(t.text);
        edit.setSelection(Math.min(t.cursor, edit.length()));
        readOnly(t.ro);
        loading = false;
        showStatus();
    }
    void readOnly(boolean ro) {
        edit.setKeyListener(ro ? null : android.text.method.TextKeyListener.getInstance());
        if (!ro) edit.setRawInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setTextIsSelectable(ro);
    }
    void showStatus() {
        Tab t = edit == null ? null : tab();
        if (t == null || status == null) return;
        String s = edit.getText().toString();
        int at = Math.max(0, Math.min(edit.getSelectionStart(), s.length())), line = 1, start = 0;
        for (int i = 0; i < at; i++) if (s.charAt(i) == '\n') { line++; start = i + 1; }
        status.setText((t.dirty ? "*" : "") + t.file.getName() + "   " + line + ":" + (at - start + 1) + "   " + t.cs.name()
            + (t.crlf ? "  CRLF" : "  LF") + (t.ro ? "  (hanya baca)" : ""));
    }

    void drawerToggle() {
        if (drawer.getVisibility() == View.VISIBLE) { drawer.setVisibility(View.GONE); return; }
        keep();
        drawer.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            int n = i;
            Tab t = tabs.get(i);
            LinearLayout row = box(LinearLayout.HORIZONTAL);
            add(row, (t.dirty ? "*" : "") + t.file.getName(), v -> { keep(); current = n; drawer.setVisibility(View.GONE); show(); });
            add(row, "✕", v -> close(n));
            drawer.addView(row);
        }
        LinearLayout row = box(LinearLayout.HORIZONTAL);
        add(row, "MEMPERKECIL", v -> finish());
        drawer.addView(row);
        drawer.setVisibility(View.VISIBLE);
    }
    void close(int n) {
        Runnable go = () -> {
            Tab keepTab = tab();
            Tab gone = tabs.remove(n);
            drawer.setVisibility(View.GONE);
            if (tabs.isEmpty()) { current = 0; finish(); return; }
            current = keepTab == gone ? Math.min(n, tabs.size() - 1) : tabs.indexOf(keepTab);
            show();
        };
        keep();
        if (!tabs.get(n).dirty) go.run();
        else confirm("Tutup tanpa menyimpan perubahan?", go);
    }
    void confirm(String msg, Runnable r) {
        new AlertDialog.Builder(this).setMessage(msg).setNegativeButton("Batal", null)
            .setPositiveButton("Ya", (d, w) -> r.run()).show();
    }

    void save(Tab t) {
        if (t.ro) { toast("Mode hanya baca"); return; }
        keep();
        if (write(t, t.file)) { t.dirty = false; showStatus(); toast("Tersimpan"); }
    }
    boolean write(Tab t, File to) {
        File tmp = new File(to.getPath() + ".tmp~");
        try {
            String s = t.crlf ? t.text.replace("\n", "\r\n") : t.text;
            ByteBuffer data = t.cs.newEncoder().encode(CharBuffer.wrap(s));
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(data.array(), 0, data.limit()); }
            if (!tmp.renameTo(to)) throw new IOException("tidak bisa mengganti file");
            return true;
        } catch (CharacterCodingException e) { toast("Ada karakter yang tidak didukung " + t.cs.name()); }
        catch (IOException e) { toast("Gagal menyimpan: " + e.getMessage()); }
        tmp.delete();
        return false;
    }

    void insert(String s) {
        if (tab().ro) return;
        int a = Math.max(0, edit.getSelectionStart()), z = Math.max(0, edit.getSelectionEnd());
        edit.getText().replace(Math.min(a, z), Math.max(a, z), s);
    }
    void undo(boolean redo) {
        Tab t = tab();
        ArrayDeque<Edit> from = redo ? t.redo : t.undo, to = redo ? t.undo : t.redo;
        if (t.ro || from.isEmpty()) return;
        Edit e = from.pop();
        String old = redo ? e.before : e.after, neu = redo ? e.after : e.before;
        replaying = true;
        edit.getText().replace(e.at, e.at + old.length(), neu);
        edit.setSelection(e.at + neu.length());
        replaying = false;
        to.push(e);
        t.dirty = true;
        showStatus();
    }

    void lineMenu() {
        String[] m = {"Salin baris", "Garis potong", "Hapus baris", "Baris kosong", "Ganti baris", "Garis duplikat",
            "Ubah ke huruf besar", "Ubah ke huruf kecil", "Tingkatkan Indentasi", "Kurangi Indentasi"};
        new AlertDialog.Builder(this).setItems(m, (d, w) -> {
            if (tab().ro && w != 0) { toast("Mode hanya baca"); return; }
            Editable t = edit.getText();
            String s = t.toString();
            int a = Math.max(0, edit.getSelectionStart()), z = Math.max(0, edit.getSelectionEnd());
            int lo = Math.min(a, z), hi = Math.max(a, z);
            if (hi > lo && s.charAt(hi - 1) == '\n') hi--;
            int from = s.lastIndexOf('\n', lo - 1) + 1, to = s.indexOf('\n', hi);
            if (lo == 0) from = 0;
            if (to < 0) to = s.length();
            String line = s.substring(from, to);
            android.content.ClipboardManager clip = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (w <= 1) clip.setPrimaryClip(ClipData.newPlainText("baris", line));
            if (w == 1 || w == 2) {
                if (to < s.length()) t.delete(from, to + 1);
                else t.delete(Math.max(0, from - 1), to);
            }
            if (w == 3) t.replace(from, to, "");
            if (w == 4) { // ganti baris dengan isi clipboard
                ClipData c = clip.getPrimaryClip();
                if (c != null && c.getItemCount() > 0) t.replace(from, to, c.getItemAt(0).coerceToText(this));
            }
            if (w == 5) t.insert(to, "\n" + line);
            if (w == 6) t.replace(from, to, line.toUpperCase());
            if (w == 7) t.replace(from, to, line.toLowerCase());
            if (w == 8) t.replace(from, to, "    " + line.replace("\n", "\n    "));
            if (w == 9) t.replace(from, to, line.replaceAll("(?m)^( {1,4}|\t)", ""));
        }).show();
    }

    void search(boolean forward) {
        String s = edit.getText().toString(), q = find.getText().toString();
        if (q.isEmpty()) return;
        int i;
        if (forward) {
            i = s.indexOf(q, Math.max(0, edit.getSelectionEnd()));
            if (i < 0) i = s.indexOf(q);
        } else {
            int before = edit.getSelectionStart() - 1;
            i = before < 0 ? -1 : s.lastIndexOf(q, before);
            if (i < 0) i = s.lastIndexOf(q);
        }
        if (i < 0) toast("Tidak ditemukan");
        else { edit.requestFocus(); edit.setSelection(i, i + q.length()); }
    }
    void replaceOne() {
        if (tab().ro) return;
        int a = edit.getSelectionStart(), z = edit.getSelectionEnd();
        String q = find.getText().toString();
        if (a >= 0 && z > a && edit.getText().subSequence(a, z).toString().equals(q))
            edit.getText().replace(a, z, replace.getText().toString());
        search(true);
    }
    void replaceAll() {
        String s = edit.getText().toString(), q = find.getText().toString();
        if (tab().ro || q.isEmpty() || !s.contains(q)) return;
        edit.getText().replace(0, s.length(), s.replace(q, replace.getText().toString()));
    }

    interface Input { void ok(String s); }
    void ask(String label, String value, Input in) {
        EditText e = field(label);
        e.setText(value);
        new AlertDialog.Builder(this).setTitle(label).setView(e).setNegativeButton("Batal", null)
            .setPositiveButton("OK", (d, w) -> in.ok(e.getText().toString().trim())).show();
    }
    void choose(String title, String[] items, java.util.function.IntConsumer c) {
        new AlertDialog.Builder(this).setTitle(title).setItems(items, (d, w) -> c.accept(w)).show();
    }

    void menu() {
        String[] m = {"File", "Mencari", "Langsung ke baris", (wrap ? "☑" : "☐") + " Bungkus kata",
            (tab().ro ? "☑" : "☐") + " Mode hanya baca", "Ukuran huruf", "Tutup file"};
        choose(null, m, w -> {
            if (w == 0) fileMenu();
            if (w == 1) { findBar.setVisibility(View.VISIBLE); find.requestFocus(); }
            if (w == 2) ask("Nomor baris", "", v -> {
                if (!v.matches("\\d{1,7}")) return;
                String s = edit.getText().toString();
                int at = 0;
                for (int i = 1; i < Integer.parseInt(v) && s.indexOf('\n', at) >= 0; i++) at = s.indexOf('\n', at) + 1;
                edit.requestFocus(); edit.setSelection(at);
            });
            if (w == 3) { wrap = !wrap; edit.setHorizontallyScrolling(!wrap); keep(); show(); }
            if (w == 4) { keep(); tab().ro = !tab().ro; show(); }
            if (w == 5) choose("Ukuran huruf", new String[]{"11", "13", "15", "18"}, i -> {
                size = new int[]{11, 13, 15, 18}[i]; edit.setTextSize(size); });
            if (w == 6) close(current);
        });
    }
    void fileMenu() {
        Tab t = tab();
        String[] m = {"Simpan sebagai", "Muat ulang file", "Muat ulang dengan charset", "Setel penyandian disimpan", "Linebreak", "Statistik"};
        choose("File", m, w -> {
            if (w == 0) ask("Simpan sebagai", t.file.getPath(), path -> {
                if (path.isEmpty()) return;
                File to = new File(path);
                Runnable go = () -> {
                    keep();
                    if (write(t, to)) { t.file = to; t.dirty = false; t.ro = false; show(); toast("Tersimpan"); }
                };
                if (to.exists()) confirm("Timpa " + to.getName() + "?", go); else go.run();
            });
            if (w == 1) reload(t, t.cs);
            if (w == 2) choose("Charset", CHARSETS, i -> reload(t, Charset.forName(CHARSETS[i])));
            if (w == 3) choose("Simpan sebagai charset", CHARSETS, i -> { t.cs = Charset.forName(CHARSETS[i]); t.dirty = true; showStatus(); });
            if (w == 4) choose("Linebreak", new String[]{"LF (Unix)", "CRLF (Windows)"}, i -> { t.crlf = i == 1; t.dirty = true; showStatus(); });
            if (w == 5) {
                String s = edit.getText().toString();
                String words = s.trim();
                new AlertDialog.Builder(this).setTitle("Statistik").setMessage("Baris: " + (s.length() - s.replace("\n", "").length() + 1)
                    + "\nKata: " + (words.isEmpty() ? 0 : words.split("\\s+").length) + "\nKarakter: " + s.length()).show();
            }
        });
    }
    void reload(Tab t, Charset cs) {
        Runnable go = () -> { if (read(t, cs)) show(); };
        if (t.dirty) confirm("Buang perubahan dan muat ulang?", go); else go.run();
    }
}
