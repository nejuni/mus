package com.nejuni.mus;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.List;

/** Single SQLite file holds the whole library + playlists + favourites; lists are read straight from cursors (low RAM). */
final class Db extends SQLiteOpenHelper {
    private static SQLiteDatabase inst;

    static synchronized SQLiteDatabase get(Context c) {
        if (inst == null || !inst.isOpen()) {
            inst = new Db(c.getApplicationContext()).getWritableDatabase();
        }
        return inst;
    }

    private Db(Context c) {
        super(c, "lib.db", null, 5);
        setWriteAheadLoggingEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE songs(_id INTEGER PRIMARY KEY, doc TEXT UNIQUE, folder TEXT, cover TEXT, lrc_doc TEXT,"
                + " size INTEGER, mtime INTEGER, ext TEXT, meta INTEGER DEFAULT 0, seen INTEGER DEFAULT 1,"
                + " fav INTEGER DEFAULT 0,"
                + " title TEXT, artist TEXT, pa TEXT, aartist TEXT, album TEXT, akey TEXT,"
                + " year INTEGER DEFAULT 0, track INTEGER DEFAULT 0, dur INTEGER DEFAULT 0, bitrate INTEGER DEFAULT 0)");
        d.execSQL("CREATE INDEX i_ak ON songs(akey)");
        d.execSQL("CREATE INDEX i_ar ON songs(pa)");
        d.execSQL("CREATE INDEX i_fav ON songs(fav)");
        createPlaylistTables(d);
        createHistoryTables(d);
    }

    private static void createPlaylistTables(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS playlists(_id INTEGER PRIMARY KEY, name TEXT NOT NULL, created_at INTEGER DEFAULT 0)");
        d.execSQL("CREATE TABLE IF NOT EXISTS playlist_songs(_id INTEGER PRIMARY KEY, pid INTEGER NOT NULL, doc TEXT NOT NULL, pos INTEGER NOT NULL)");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_ps ON playlist_songs(pid, pos)");
    }

    private static void createHistoryTables(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE IF NOT EXISTS history("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "doc TEXT, uri TEXT, title TEXT, artist TEXT, album TEXT, akey TEXT,"
                + "dur INTEGER DEFAULT 0, played_at INTEGER DEFAULT 0)");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_hist_at ON history(played_at DESC)");
        d.execSQL("CREATE TABLE IF NOT EXISTS play_stats("
                + "skey TEXT PRIMARY KEY, doc TEXT, uri TEXT, title TEXT, artist TEXT, album TEXT, akey TEXT,"
                + "dur INTEGER DEFAULT 0, play_count INTEGER DEFAULT 0, listen_ms INTEGER DEFAULT 0, last_played INTEGER DEFAULT 0)");
        d.execSQL("CREATE INDEX IF NOT EXISTS i_ps_top ON play_stats(listen_ms DESC, play_count DESC)");
        d.execSQL("CREATE TABLE IF NOT EXISTS daily_listen("
                + "day TEXT PRIMARY KEY, listen_ms INTEGER DEFAULT 0, plays INTEGER DEFAULT 0)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase d, int o, int n) {
        if (o < 2) {
            d.execSQL("DROP TABLE IF EXISTS songs");
            onCreate(d);
            return;
        }
        if (o < 3) {
            d.execSQL("ALTER TABLE songs ADD COLUMN lrc_doc TEXT");
            createPlaylistTables(d);
        }
        if (o < 4) {
            d.execSQL("ALTER TABLE songs ADD COLUMN fav INTEGER DEFAULT 0");
            d.execSQL("CREATE INDEX IF NOT EXISTS i_fav ON songs(fav)");
        }
        if (o < 5) {
            createHistoryTables(d);
        }
    }

    static boolean isFav(SQLiteDatabase d, String doc) {
        if (d == null || doc == null || doc.isEmpty()) return false;
        Cursor c = d.rawQuery("SELECT fav FROM songs WHERE doc=? LIMIT 1", new String[]{doc});
        try {
            return c.moveToFirst() && c.getInt(0) != 0;
        } finally {
            c.close();
        }
    }

    static boolean toggleFav(SQLiteDatabase d, String doc) {
        if (d == null || doc == null || doc.isEmpty()) return false;
        boolean next = !isFav(d, doc);
        ContentValues cv = new ContentValues();
        cv.put("fav", next ? 1 : 0);
        d.update("songs", cv, "doc=?", new String[]{doc});
        return next;
    }

    static void setFavDocs(SQLiteDatabase d, List<String> docs, boolean fav) {
        if (d == null || docs == null || docs.isEmpty()) return;
        d.beginTransaction();
        try {
            ContentValues cv = new ContentValues();
            cv.put("fav", fav ? 1 : 0);
            for (String doc : docs) {
                if (doc != null) d.update("songs", cv, "doc=?", new String[]{doc});
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }
}
