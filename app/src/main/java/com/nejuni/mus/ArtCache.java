package com.nejuni.mus;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Tiny album-art cache: 160px JPEGs on disk, ~4 MB LRU in memory, decoded lazily off the UI thread. */
final class ArtCache {
    private static File dir;
    private static LruCache<String, Bitmap> cache;
    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static String heroUri;
    private static Bitmap heroBitmap;

    static synchronized void init(Context c) {
        if (dir != null) return;
        dir = new File(c.getApplicationContext().getFilesDir(), "art");
        dir.mkdirs();
        cache = new LruCache<String, Bitmap>(4 * 1024 * 1024) {
            @Override
            protected int sizeOf(String k, Bitmap b) {
                return b.getByteCount();
            }
        };
    }

    static File dir() {
        return dir;
    }

    static File file(String key) {
        return new File(dir, key + ".jpg");
    }

    static void clearDisk() {
        File[] fs = dir.listFiles();
        if (fs != null) for (File f : fs) f.delete();
        cache.evictAll();
        heroUri = null;
        heroBitmap = null;
    }

    static Bitmap cached(String key) {
        return key == null || key.isEmpty() || cache == null ? null : cache.get(key);
    }

    static void load(final ImageView iv, final String key) {
        Object prevTag = iv.getTag();
        iv.setTag(key);
        if (key == null || key.isEmpty()) {
            iv.setImageDrawable(null);
            return;
        }
        Bitmap hit = cache.get(key);
        if (hit != null) {
            iv.setImageBitmap(hit);
            return;
        }
        if (!key.equals(prevTag)) {
            iv.setImageDrawable(null);
        }
        EX.execute(new Runnable() {
            @Override
            public void run() {
                if (!key.equals(iv.getTag())) return; // row was recycled, skip
                File f = file(key);
                if (!f.exists()) return;
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                final Bitmap bm = BitmapFactory.decodeFile(f.getPath(), o);
                if (bm == null) return;
                cache.put(key, bm);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (key.equals(iv.getTag())) iv.setImageBitmap(bm);
                    }
                });
            }
        });
    }

    interface BitmapCb {
        void onReady(Bitmap b);
    }

    static Bitmap cachedHero(String uriString) {
        return uriString != null && uriString.equals(heroUri) && heroBitmap != null && !heroBitmap.isRecycled()
                ? heroBitmap : null;
    }

    /** Decodes sharp cover art (>=512px) synchronously from embedded tags, falling back to 160px disk cache. */
    private static Bitmap decodeHeroSync(Context ctx, String uriString, String fallbackKey) {
        Bitmap cached = cachedHero(uriString);
        if (cached != null) return cached;
        Bitmap decoded = null;
        if (uriString != null && !uriString.isEmpty()) {
            MediaMetadataRetriever mmr = new MediaMetadataRetriever();
            try {
                mmr.setDataSource(ctx.getApplicationContext(), Uri.parse(uriString));
                byte[] raw = mmr.getEmbeddedPicture();
                if (raw != null && raw.length > 0) {
                    BitmapFactory.Options o = new BitmapFactory.Options();
                    o.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                    int s = 1;
                    while (o.outWidth / (s * 2) >= 768 && o.outHeight / (s * 2) >= 768) s *= 2;
                    o = new BitmapFactory.Options();
                    o.inSampleSize = s;
                    o.inPreferredConfig = Bitmap.Config.ARGB_8888;
                    decoded = BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    mmr.release();
                } catch (Throwable ignored) {
                }
            }
        }
        if (decoded == null && fallbackKey != null && !fallbackKey.isEmpty()) {
            File f = file(fallbackKey);
            if (f.exists()) decoded = BitmapFactory.decodeFile(f.getPath());
        }
        return decoded;
    }

    /** Asynchronous high-res cover loader for Notification, Lock Screen, and Widgets. */
    static void loadHeroBitmap(final Context ctx, final String uriString, final String fallbackKey, final BitmapCb cb) {
        if (cb == null) return;
        Bitmap hit = cachedHero(uriString);
        if (hit != null) {
            cb.onReady(hit);
            return;
        }
        EX.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap result = decodeHeroSync(ctx, uriString, fallbackKey);
                if (result != null) {
                    MAIN.post(new Runnable() {
                        @Override
                        public void run() {
                            if (uriString != null) {
                                heroUri = uriString;
                                heroBitmap = result;
                            }
                            cb.onReady(result);
                        }
                    });
                }
            }
        });
    }

    /** Loads a sharper cover (up to ~768-1535px) only for the single active Now-Playing track, keeping RAM bounded. */
    static void loadHero(final Context ctx, final ImageView iv, final String uriString, final String fallbackKey) {
        final String tag = uriString != null ? uriString : (fallbackKey != null ? fallbackKey : "");
        iv.setTag(tag);
        if (tag.isEmpty()) {
            iv.setImageDrawable(null);
            return;
        }
        if (uriString != null && uriString.equals(heroUri) && heroBitmap != null && !heroBitmap.isRecycled()) {
            iv.setImageBitmap(heroBitmap);
            return;
        }
        Bitmap fallback = cached(fallbackKey);
        if (fallback != null) {
            iv.setImageBitmap(fallback);
        } else {
            iv.setImageDrawable(null);
        }
        if (uriString == null || uriString.isEmpty()) return;
        EX.execute(new Runnable() {
            @Override
            public void run() {
                if (!tag.equals(iv.getTag())) return;
                final Bitmap result = decodeHeroSync(ctx, uriString, fallbackKey);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        if (result != null) {
                            heroUri = uriString;
                            heroBitmap = result;
                            if (tag.equals(iv.getTag())) iv.setImageBitmap(result);
                        }
                    }
                });
            }
        });
    }
}
