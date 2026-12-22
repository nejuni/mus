package com.nejuni.mus;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.service.quicksettings.TileService;
import android.widget.RemoteViews;

import java.io.File;

/** Shared snapshot + RemoteViews renderer for home-screen widgets and the Quick Settings tile. */
final class MediaWidgetProvider {
    private static final String PREF = "mus_widget";

    static final class Snapshot {
        final boolean hasTrack, isPlaying, isFav;
        final String title, artist, akey, uri, doc;

        Snapshot(boolean hasTrack, boolean isPlaying, boolean isFav,
                 String title, String artist, String akey, String uri, String doc) {
            this.hasTrack = hasTrack;
            this.isPlaying = isPlaying;
            this.isFav = isFav;
            this.title = title;
            this.artist = artist;
            this.akey = akey;
            this.uri = uri;
            this.doc = doc;
        }
    }

    private MediaWidgetProvider() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static Snapshot loadSnapshot(Context c) {
        SharedPreferences p = prefs(c);
        return new Snapshot(
                p.getBoolean("has", false),
                p.getBoolean("play", false),
                p.getBoolean("fav", false),
                p.getString("t", "mus"),
                p.getString("a", "Tap to play"),
                p.getString("k", ""),
                p.getString("u", ""),
                p.getString("d", "")
        );
    }

    static void syncState(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        Player.Track t = Player.cur();
        boolean has = t != null;
        boolean playing = has && !Player.paused && !Player.restoredPending;
        boolean fav = false;
        if (has && t.doc != null && !t.doc.isEmpty()) {
            try {
                fav = Db.isFav(Db.get(app), t.doc);
            } catch (Exception ignored) {
            }
        }
        prefs(app).edit()
                .putBoolean("has", has)
                .putBoolean("play", playing)
                .putBoolean("fav", fav)
                .putString("t", has ? t.title : "mus")
                .putString("a", has ? t.artist : "Tap to play")
                .putString("k", has && t.akey != null ? t.akey : "")
                .putString("u", has && t.uri != null ? t.uri : "")
                .putString("d", has && t.doc != null ? t.doc : "")
                .apply();
        updateAll(app);
        try {
            TileService.requestListeningState(app, new ComponentName(app, PlaybackTile.class));
        } catch (Throwable ignored) {
        }
    }

    static void updateAll(Context c) {
        if (c == null) return;
        Context app = c.getApplicationContext();
        AppWidgetManager mgr = AppWidgetManager.getInstance(app);
        if (mgr == null) return;
        Snapshot snap = loadSnapshot(app);
        updateProvider(app, mgr, MediaWidgetWide.class, R.layout.widget_media_wide, snap);
        updateProvider(app, mgr, MediaWidgetSquare.class, R.layout.widget_media_square, snap);
    }

    static void updateProvider(Context c, AppWidgetManager mgr, Class<?> cls, int layoutId, Snapshot snap) {
        ComponentName cn = new ComponentName(c, cls);
        int[] ids = mgr.getAppWidgetIds(cn);
        if (ids == null || ids.length == 0) return;
        RemoteViews rv = buildViews(c, layoutId, snap);
        mgr.updateAppWidget(ids, rv);
    }

    private static PendingIntent actionPi(Context c, String action, int code) {
        Intent i = new Intent(c, MediaWidgetActions.class).setAction(action);
        return PendingIntent.getBroadcast(c, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static RemoteViews buildViews(Context c, int layoutId, Snapshot snap) {
        RemoteViews rv = new RemoteViews(c.getPackageName(), layoutId);
        rv.setTextViewText(R.id.widget_title, snap.hasTrack ? snap.title : "mus");
        rv.setTextViewText(R.id.widget_artist, snap.hasTrack ? snap.artist : "Tap to open player");
        rv.setImageViewResource(R.id.widget_play, snap.isPlaying ? R.drawable.ic_pause : R.drawable.ic_play);
        rv.setImageViewResource(R.id.widget_fav, snap.isFav ? R.drawable.ic_heart_filled : R.drawable.ic_heart_outline);

        Bitmap artBm = widgetArt(c, snap);
        if (artBm != null) {
            rv.setImageViewBitmap(R.id.widget_art, artBm);
        } else {
            rv.setImageViewResource(R.id.widget_art, R.drawable.ic_notif);
        }

        Intent open = new Intent(c, MainActivity.class)
                .putExtra("openNow", true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent openPi = PendingIntent.getActivity(c, 10, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        rv.setOnClickPendingIntent(R.id.widget_art, openPi);
        rv.setOnClickPendingIntent(R.id.widget_meta, openPi);

        rv.setOnClickPendingIntent(R.id.widget_play, actionPi(c, MediaWidgetActions.ACTION_TOGGLE, 11));
        rv.setOnClickPendingIntent(R.id.widget_next, actionPi(c, MediaWidgetActions.ACTION_NEXT, 12));
        rv.setOnClickPendingIntent(R.id.widget_prev, actionPi(c, MediaWidgetActions.ACTION_PREV, 13));
        rv.setOnClickPendingIntent(R.id.widget_fav, actionPi(c, MediaWidgetActions.ACTION_FAV, 14));
        return rv;
    }

    /** Keep widget bitmaps bounded <= 220px to stay comfortably under RemoteViews binder limits. */
    private static Bitmap widgetArt(Context c, Snapshot snap) {
        if (!snap.hasTrack) return null;
        try {
            Bitmap bm = ArtCache.cachedHero(snap.uri);
            if (bm != null && !bm.isRecycled()) {
                int w = bm.getWidth(), h = bm.getHeight();
                if (w > 220 || h > 220) {
                    float scale = 220f / Math.max(w, h);
                    return Bitmap.createScaledBitmap(bm, Math.max(1, Math.round(w * scale)),
                            Math.max(1, Math.round(h * scale)), true);
                }
                return bm;
            }
            if (!snap.akey.isEmpty()) {
                ArtCache.init(c);
                File f = ArtCache.file(snap.akey);
                if (f.exists()) return BitmapFactory.decodeFile(f.getPath());
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
