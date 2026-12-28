package com.filelite;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.*;

public class Files extends ContentProvider {
    static Uri uri(File f) { return Uri.parse("content://com.filelite.files/" + Uri.encode(f.getAbsolutePath())); }
    static String mime(String n) {
        String ext = n.substring(n.lastIndexOf('.') + 1).toLowerCase();
        if (ext.equals("apk")) return "application/vnd.android.package-archive";
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m == null ? "*/*" : m;
    }
    private File file(Uri u) { return new File(u.getLastPathSegment()); }
    public boolean onCreate() { return true; }
    public String getType(Uri u) { return mime(file(u).getName()); }
    public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
        MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
        File f = file(u);
        c.addRow(new Object[]{f.getName(), f.length()});
        return c;
    }
    public Uri insert(Uri u, ContentValues v) { return null; }
    public int delete(Uri u, String s, String[] a) { return 0; }
    public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
