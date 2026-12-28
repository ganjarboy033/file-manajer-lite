package com.filelite;

import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.*;
import android.provider.MediaStore;
import android.util.LruCache;
import android.widget.TextView;
import java.io.File;
import java.util.concurrent.*;

/** Thumbnail kecil, dimuat hanya untuk baris yang terlihat. */
class Thumbs {
    static final LruCache<String, Drawable> cache = new LruCache<>(120);
    static final ExecutorService pool = Executors.newSingleThreadExecutor();

    static void set(TextView t, File f) {
        String key = f == null || f.isDirectory() ? null : f.getPath() + f.lastModified();
        t.setTag(key);
        int px = (int) (36 * t.getResources().getDisplayMetrics().density);
        Drawable d = key == null ? null : cache.get(key);
        t.setCompoundDrawables(d, null, null, null);
        t.setCompoundDrawablePadding(10);
        if (key == null || d != null) return;
        String n = f.getName().toLowerCase();
        if (!(n.matches(".*\\.(jpg|jpeg|png|gif|webp|bmp|apk)") || n.matches(Music.EXT) || n.matches(Video.EXT))) return;
        pool.execute(() -> {
            if (!key.equals(t.getTag())) return;
            Drawable r = null;
            try {
                if (n.endsWith(".apk")) {
                    PackageManager pm = t.getContext().getPackageManager();
                    PackageInfo i = pm.getPackageArchiveInfo(f.getPath(), 0);
                    if (i != null) {
                        i.applicationInfo.sourceDir = i.applicationInfo.publicSourceDir = f.getPath();
                        r = i.applicationInfo.loadIcon(pm);
                    }
                } else {
                    Bitmap b = null;
                    if (n.matches(Video.EXT)) b = ThumbnailUtils.createVideoThumbnail(f.getPath(), MediaStore.Images.Thumbnails.MINI_KIND);
                    else if (n.matches(Music.EXT)) {
                        MediaMetadataRetriever m = new MediaMetadataRetriever();
                        try {
                            m.setDataSource(f.getPath());
                            byte[] a = m.getEmbeddedPicture();
                            if (a != null) b = decode(null, a, px);
                        } finally { m.release(); }
                    } else b = decode(f.getPath(), null, px);
                    if (b != null) r = new BitmapDrawable(t.getResources(), ThumbnailUtils.extractThumbnail(b, px, px));
                }
            } catch (Exception | OutOfMemoryError ignored) { }
            if (r == null) return;
            r.setBounds(0, 0, px, px);
            cache.put(key, r);
            Drawable done = r;
            t.post(() -> { if (key.equals(t.getTag())) t.setCompoundDrawables(done, null, null, null); });
        });
    }
    static Bitmap decode(String path, byte[] a, int px) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        if (path != null) BitmapFactory.decodeFile(path, o); else BitmapFactory.decodeByteArray(a, 0, a.length, o);
        o.inSampleSize = Math.max(1, Math.min(o.outWidth, o.outHeight) / px);
        o.inJustDecodeBounds = false;
        return path != null ? BitmapFactory.decodeFile(path, o) : BitmapFactory.decodeByteArray(a, 0, a.length, o);
    }
}
