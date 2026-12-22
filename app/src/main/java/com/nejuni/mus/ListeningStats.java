package com.nejuni.mus;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Local on-device listening history, play counts, and Replay summary (never leaves the device). */
final class ListeningStats {
    private static final int MAX_HISTORY_ROWS = 500;
    private static final ExecutorService EX = Executors.newSingleThreadExecutor();

    private static Player.Track activeTrack;
    private static long activeStartedElapsed;
    private static boolean activePlayLogged;

    static final class Entry {
        final String doc, uri, title, artist, album, akey;
        final long dur, timestampMs, listenMs;
        final int playCount;

        Entry(String doc, String uri, String title, String artist, String album, String akey,
              long dur, long timestampMs, long listenMs, int playCount) {
            this.doc = doc;
            this.uri = uri;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.akey = akey;
            this.dur = dur;
            this.timestampMs = timestampMs;
            this.listenMs = listenMs;
            this.playCount = playCount;
        }

        Player.Track toTrack() {
            return new Player.Track(doc, uri, null, title, artist, album, akey, dur);
        }
    }

    static final class ReplaySummary {
        final long totalListenMs;
        final int totalPlays, uniqueSongs, uniqueArtists;
        final String topSong, topSongSub, topArtist, topArtistSub, topAlbum, topAlbumSub, biggestDay, biggestDaySub;
        final List<Entry> recent;
        final List<Entry> mostPlayed;

        ReplaySummary(long totalListenMs, int totalPlays, int uniqueSongs, int uniqueArtists,
                      String topSong, String topSongSub, String topArtist, String topArtistSub,
                      String topAlbum, String topAlbumSub, String biggestDay, String biggestDaySub,
                      List<Entry> recent, List<Entry> mostPlayed) {
            this.totalListenMs = totalListenMs;
            this.totalPlays = totalPlays;
            this.uniqueSongs = uniqueSongs;
            this.uniqueArtists = uniqueArtists;
            this.topSong = topSong;
            this.topSongSub = topSongSub;
            this.topArtist = topArtist;
            this.topArtistSub = topArtistSub;
            this.topAlbum = topAlbum;
            this.topAlbumSub = topAlbumSub;
            this.biggestDay = biggestDay;
            this.biggestDaySub = biggestDaySub;
            this.recent = recent;
            this.mostPlayed = mostPlayed;
        }
    }

    private ListeningStats() {
    }

    private static String keyFor(Player.Track t) {
        if (t == null) return "";
        if (t.doc != null && !t.doc.isEmpty()) return "doc:" + t.doc;
        return "uri:" + (t.uri == null ? "" : t.uri);
    }

    private static String dayStr(long nowMs) {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date(nowMs));
    }

    static synchronized void onTrackStart(Context c, Player.Track t) {
        flushActive(c, false);
        activeTrack = t;
        activeStartedElapsed = SystemClock.elapsedRealtime();
        activePlayLogged = false;
    }

    static synchronized void onPlaybackState(Context c, boolean playing, Player.Track t) {
        if (t == null) {
            flushActive(c, false);
            activeTrack = null;
            activeStartedElapsed = 0L;
            activePlayLogged = false;
            return;
        }
        if (activeTrack == null || !keyFor(activeTrack).equals(keyFor(t))) {
            if (playing) {
                flushActive(c, false);
                activeTrack = t;
                activeStartedElapsed = SystemClock.elapsedRealtime();
                activePlayLogged = false;
            }
            return;
        }
        if (playing) {
            if (activeStartedElapsed == 0L) activeStartedElapsed = SystemClock.elapsedRealtime();
        } else {
            flushActive(c, true);
        }
    }

    static synchronized void onStop(Context c) {
        flushActive(c, true);
        activeTrack = null;
        activeStartedElapsed = 0L;
        activePlayLogged = false;
    }

    static synchronized void tick(Context c) {
        if (activeTrack != null && activeStartedElapsed > 0L) {
            long now = SystemClock.elapsedRealtime();
            if (now - activeStartedElapsed >= 15_000L) {
                flushActive(c, false);
                activeStartedElapsed = now;
            }
        }
    }

    private static void flushActive(Context c, boolean stopping) {
        if (c == null || activeTrack == null || activeStartedElapsed <= 0L) {
            if (stopping) activeStartedElapsed = 0L;
            return;
        }
        final long nowElapsed = SystemClock.elapsedRealtime();
        final long deltaMs = Math.max(0L, Math.min(30L * 60_000L, nowElapsed - activeStartedElapsed));
        if (deltaMs < 2500L && activePlayLogged) {
            if (stopping) activeStartedElapsed = 0L;
            return;
        }
        final Player.Track t = activeTrack;
        final boolean countPlay = !activePlayLogged && deltaMs >= 2500L;
        if (countPlay) activePlayLogged = true;
        if (stopping) activeStartedElapsed = 0L;
        else activeStartedElapsed = nowElapsed;
        if (deltaMs < 1500L && !countPlay) return;

        final Context app = c.getApplicationContext();
        final long wallMs = System.currentTimeMillis();
        final String day = dayStr(wallMs);
        EX.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    SQLiteDatabase db = Db.get(app);
                    String skey = keyFor(t);
                    if (skey.isEmpty()) return;
                    db.beginTransaction();
                    try {
                        if (countPlay) {
                            db.execSQL("INSERT INTO history(doc,uri,title,artist,album,akey,dur,played_at) VALUES(?,?,?,?,?,?,?,?)",
                                    new Object[]{
                                            t.doc == null ? "" : t.doc,
                                            t.uri == null ? "" : t.uri,
                                            t.title == null ? "" : t.title,
                                            t.artist == null ? "" : t.artist,
                                            t.album == null ? "" : t.album,
                                            t.akey == null ? "" : t.akey,
                                            t.dur,
                                            wallMs
                                    });
                            db.execSQL("DELETE FROM history WHERE _id NOT IN (SELECT _id FROM history ORDER BY played_at DESC LIMIT " + MAX_HISTORY_ROWS + ")");
                        }
                        int addPlay = countPlay ? 1 : 0;
                        db.execSQL("INSERT INTO play_stats(skey,doc,uri,title,artist,album,akey,dur,play_count,listen_ms,last_played) VALUES(?,?,?,?,?,?,?,?,?,?,?) "
                                        + "ON CONFLICT(skey) DO UPDATE SET "
                                        + "title=excluded.title, artist=excluded.artist, album=excluded.album, akey=excluded.akey, "
                                        + "dur=excluded.dur, play_count=play_stats.play_count+excluded.play_count, "
                                        + "listen_ms=play_stats.listen_ms+excluded.listen_ms, last_played=excluded.last_played",
                                new Object[]{
                                        skey,
                                        t.doc == null ? "" : t.doc,
                                        t.uri == null ? "" : t.uri,
                                        t.title == null ? "" : t.title,
                                        t.artist == null ? "" : t.artist,
                                        t.album == null ? "" : t.album,
                                        t.akey == null ? "" : t.akey,
                                        t.dur,
                                        addPlay,
                                        deltaMs,
                                        wallMs
                                });
                        db.execSQL("INSERT INTO daily_listen(day,listen_ms,plays) VALUES(?,?,?) "
                                        + "ON CONFLICT(day) DO UPDATE SET "
                                        + "listen_ms=daily_listen.listen_ms+excluded.listen_ms, plays=daily_listen.plays+excluded.plays",
                                new Object[]{day, deltaMs, addPlay});
                        db.setTransactionSuccessful();
                    } finally {
                        db.endTransaction();
                    }
                } catch (Exception ignored) {
                }
            }
        });
    }

    static ReplaySummary querySummary(SQLiteDatabase db) {
        long totalMs = 0L;
        int totalPlays = 0, uniqueSongs = 0, uniqueArtists = 0;
        String topSong = "No plays yet", topSongSub = "Start listening to build your Replay";
        String topArtist = "No data yet", topArtistSub = "";
        String topAlbum = "No data yet", topAlbumSub = "";
        String biggestDay = "No data yet", biggestDaySub = "";
        ArrayList<Entry> recent = new ArrayList<>();
        ArrayList<Entry> mostPlayed = new ArrayList<>();
        if (db == null) {
            return new ReplaySummary(0, 0, 0, 0, topSong, topSongSub, topArtist, topArtistSub,
                    topAlbum, topAlbumSub, biggestDay, biggestDaySub, recent, mostPlayed);
        }

        Cursor c = db.rawQuery("SELECT COALESCE(SUM(listen_ms),0), COALESCE(SUM(play_count),0), COUNT(*), COUNT(DISTINCT NULLIF(artist,'')) FROM play_stats", null);
        try {
            if (c.moveToFirst()) {
                totalMs = c.getLong(0);
                totalPlays = c.getInt(1);
                uniqueSongs = c.getInt(2);
                uniqueArtists = c.getInt(3);
            }
        } finally {
            c.close();
        }

        c = db.rawQuery("SELECT doc,uri,title,artist,album,akey,dur,last_played,listen_ms,play_count FROM play_stats ORDER BY listen_ms DESC, play_count DESC LIMIT 50", null);
        try {
            while (c.moveToNext()) {
                Entry e = new Entry(emptyToNull(c.getString(0)), c.getString(1), c.getString(2), c.getString(3),
                        c.getString(4), emptyToNull(c.getString(5)), c.getLong(6), c.getLong(7), c.getLong(8), c.getInt(9));
                mostPlayed.add(e);
            }
        } finally {
            c.close();
        }
        if (!mostPlayed.isEmpty()) {
            Entry e = mostPlayed.get(0);
            topSong = e.title;
            topSongSub = e.artist + " \u00B7 " + e.playCount + (e.playCount == 1 ? " play" : " plays") + " \u00B7 " + fmtDuration(e.listenMs);
        }

        c = db.rawQuery("SELECT artist, SUM(listen_ms) AS lm, SUM(play_count) AS pc FROM play_stats WHERE artist!='' GROUP BY artist COLLATE NOCASE ORDER BY lm DESC, pc DESC LIMIT 1", null);
        try {
            if (c.moveToFirst()) {
                topArtist = c.getString(0);
                int pc = c.getInt(2);
                topArtistSub = pc + (pc == 1 ? " play" : " plays") + " \u00B7 " + fmtDuration(c.getLong(1));
            }
        } finally {
            c.close();
        }

        c = db.rawQuery("SELECT album, artist, SUM(listen_ms) AS lm, SUM(play_count) AS pc FROM play_stats WHERE album!='' GROUP BY album COLLATE NOCASE ORDER BY lm DESC, pc DESC LIMIT 1", null);
        try {
            if (c.moveToFirst()) {
                topAlbum = c.getString(0);
                int pc = c.getInt(3);
                topAlbumSub = c.getString(1) + " \u00B7 " + pc + (pc == 1 ? " play" : " plays") + " \u00B7 " + fmtDuration(c.getLong(2));
            }
        } finally {
            c.close();
        }

        c = db.rawQuery("SELECT day, listen_ms, plays FROM daily_listen ORDER BY listen_ms DESC LIMIT 1", null);
        try {
            if (c.moveToFirst()) {
                biggestDay = c.getString(0);
                int pc = c.getInt(2);
                biggestDaySub = fmtDuration(c.getLong(1)) + " \u00B7 " + pc + (pc == 1 ? " play" : " plays");
            }
        } finally {
            c.close();
        }

        c = db.rawQuery("SELECT doc,uri,title,artist,album,akey,dur,played_at FROM history ORDER BY played_at DESC LIMIT 80", null);
        try {
            while (c.moveToNext()) {
                recent.add(new Entry(emptyToNull(c.getString(0)), c.getString(1), c.getString(2), c.getString(3),
                        c.getString(4), emptyToNull(c.getString(5)), c.getLong(6), c.getLong(7), 0L, 1));
            }
        } finally {
            c.close();
        }

        return new ReplaySummary(totalMs, totalPlays, uniqueSongs, uniqueArtists,
                topSong, topSongSub, topArtist, topArtistSub, topAlbum, topAlbumSub,
                biggestDay, biggestDaySub, recent, mostPlayed);
    }

    static void clearAll(SQLiteDatabase db) {
        if (db == null) return;
        db.beginTransaction();
        try {
            db.delete("history", null, null);
            db.delete("play_stats", null, null);
            db.delete("daily_listen", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static JSONObject exportJson(SQLiteDatabase db) {
        JSONObject out = new JSONObject();
        try {
            JSONArray hist = new JSONArray();
            Cursor c = db.rawQuery("SELECT doc,uri,title,artist,album,akey,dur,played_at FROM history ORDER BY played_at DESC LIMIT " + MAX_HISTORY_ROWS, null);
            try {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("doc", c.getString(0));
                    o.put("uri", c.getString(1));
                    o.put("t", c.getString(2));
                    o.put("a", c.getString(3));
                    o.put("al", c.getString(4));
                    o.put("k", c.getString(5));
                    o.put("d", c.getLong(6));
                    o.put("at", c.getLong(7));
                    hist.put(o);
                }
            } finally {
                c.close();
            }
            out.put("history", hist);

            JSONArray stats = new JSONArray();
            c = db.rawQuery("SELECT skey,doc,uri,title,artist,album,akey,dur,play_count,listen_ms,last_played FROM play_stats", null);
            try {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("sk", c.getString(0));
                    o.put("doc", c.getString(1));
                    o.put("uri", c.getString(2));
                    o.put("t", c.getString(3));
                    o.put("a", c.getString(4));
                    o.put("al", c.getString(5));
                    o.put("k", c.getString(6));
                    o.put("d", c.getLong(7));
                    o.put("pc", c.getInt(8));
                    o.put("lm", c.getLong(9));
                    o.put("lp", c.getLong(10));
                    stats.put(o);
                }
            } finally {
                c.close();
            }
            out.put("play_stats", stats);

            JSONArray daily = new JSONArray();
            c = db.rawQuery("SELECT day,listen_ms,plays FROM daily_listen", null);
            try {
                while (c.moveToNext()) {
                    JSONObject o = new JSONObject();
                    o.put("day", c.getString(0));
                    o.put("lm", c.getLong(1));
                    o.put("p", c.getInt(2));
                    daily.put(o);
                }
            } finally {
                c.close();
            }
            out.put("daily_listen", daily);
        } catch (Exception ignored) {
        }
        return out;
    }

    static void importJson(SQLiteDatabase db, JSONObject in) {
        if (db == null || in == null) return;
        db.beginTransaction();
        try {
            JSONArray hist = in.optJSONArray("history");
            if (hist != null) {
                db.delete("history", null, null);
                for (int i = 0; i < hist.length(); i++) {
                    JSONObject o = hist.optJSONObject(i);
                    if (o == null) continue;
                    db.execSQL("INSERT INTO history(doc,uri,title,artist,album,akey,dur,played_at) VALUES(?,?,?,?,?,?,?,?)",
                            new Object[]{o.optString("doc", ""), o.optString("uri", ""), o.optString("t", ""),
                                    o.optString("a", ""), o.optString("al", ""), o.optString("k", ""),
                                    o.optLong("d", 0L), o.optLong("at", 0L)});
                }
            }
            JSONArray stats = in.optJSONArray("play_stats");
            if (stats != null) {
                db.delete("play_stats", null, null);
                for (int i = 0; i < stats.length(); i++) {
                    JSONObject o = stats.optJSONObject(i);
                    if (o == null) continue;
                    db.execSQL("INSERT OR REPLACE INTO play_stats(skey,doc,uri,title,artist,album,akey,dur,play_count,listen_ms,last_played) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                            new Object[]{o.optString("sk", ""), o.optString("doc", ""), o.optString("uri", ""),
                                    o.optString("t", ""), o.optString("a", ""), o.optString("al", ""),
                                    o.optString("k", ""), o.optLong("d", 0L), o.optInt("pc", 0),
                                    o.optLong("lm", 0L), o.optLong("lp", 0L)});
                }
            }
            JSONArray daily = in.optJSONArray("daily_listen");
            if (daily != null) {
                db.delete("daily_listen", null, null);
                for (int i = 0; i < daily.length(); i++) {
                    JSONObject o = daily.optJSONObject(i);
                    if (o == null) continue;
                    db.execSQL("INSERT OR REPLACE INTO daily_listen(day,listen_ms,plays) VALUES(?,?,?)",
                            new Object[]{o.optString("day", ""), o.optLong("lm", 0L), o.optInt("p", 0)});
                }
            }
            db.setTransactionSuccessful();
        } catch (Exception ignored) {
        } finally {
            db.endTransaction();
        }
    }

    static String fmtDuration(long ms) {
        long totalMin = Math.max(0L, ms / 60_000L);
        long h = totalMin / 60L;
        long m = totalMin % 60L;
        if (h > 0) return h + "h " + m + "m";
        if (m > 0) return m + "m";
        return Math.max(0L, ms / 1000L) + "s";
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }
}
