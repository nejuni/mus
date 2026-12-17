package com.nejuni.mus;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** Lightweight SQLite-backed playlist storage + M3U import/export. */
final class PlaylistStore {
    static final class Entry {
        final long rowId;
        final Player.Track track;

        Entry(long rowId, Player.Track track) {
            this.rowId = rowId;
            this.track = track;
        }
    }

    private PlaylistStore() {
    }

    static long create(SQLiteDatabase db, String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) clean = "Untitled playlist";
        ContentValues cv = new ContentValues();
        cv.put("name", clean);
        cv.put("created_at", System.currentTimeMillis());
        return db.insert("playlists", null, cv);
    }

    static void rename(SQLiteDatabase db, long pid, String newName) {
        String clean = newName == null ? "" : newName.trim();
        if (clean.isEmpty()) return;
        ContentValues cv = new ContentValues();
        cv.put("name", clean);
        db.update("playlists", cv, "_id=?", new String[]{Long.toString(pid)});
    }

    static void delete(SQLiteDatabase db, long pid) {
        db.beginTransaction();
        try {
            db.delete("playlist_songs", "pid=?", new String[]{Long.toString(pid)});
            db.delete("playlists", "_id=?", new String[]{Long.toString(pid)});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static int addDocs(SQLiteDatabase db, long pid, List<String> docs) {
        if (docs.isEmpty()) return 0;
        db.beginTransaction();
        int added = 0;
        try {
            HashSet<String> existing = new HashSet<>();
            int maxPos = -1;
            Cursor c = db.rawQuery("SELECT doc,pos FROM playlist_songs WHERE pid=?", new String[]{Long.toString(pid)});
            try {
                while (c.moveToNext()) {
                    existing.add(c.getString(0));
                    int p = c.getInt(1);
                    if (p > maxPos) maxPos = p;
                }
            } finally {
                c.close();
            }
            ContentValues cv = new ContentValues();
            for (String doc : docs) {
                if (doc == null || existing.contains(doc)) continue;
                existing.add(doc);
                maxPos++;
                cv.clear();
                cv.put("pid", pid);
                cv.put("doc", doc);
                cv.put("pos", maxPos);
                if (db.insert("playlist_songs", null, cv) > 0) added++;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return added;
    }

    static void removeRow(SQLiteDatabase db, long pid, long psRowId) {
        db.beginTransaction();
        try {
            db.delete("playlist_songs", "_id=? AND pid=?", new String[]{Long.toString(psRowId), Long.toString(pid)});
            reindex(db, pid);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    static void move(SQLiteDatabase db, long pid, int fromPos, int toPos) {
        if (fromPos == toPos) return;
        db.beginTransaction();
        try {
            ArrayList<Long> rowIds = new ArrayList<>();
            Cursor c = db.rawQuery("SELECT _id FROM playlist_songs WHERE pid=? ORDER BY pos ASC, _id ASC",
                    new String[]{Long.toString(pid)});
            try {
                while (c.moveToNext()) rowIds.add(c.getLong(0));
            } finally {
                c.close();
            }
            if (fromPos < 0 || toPos < 0 || fromPos >= rowIds.size() || toPos >= rowIds.size()) return;
            long moved = rowIds.remove(fromPos);
            rowIds.add(toPos, moved);
            for (int i = 0; i < rowIds.size(); i++) {
                db.execSQL("UPDATE playlist_songs SET pos=? WHERE _id=?", new Object[]{i, rowIds.get(i)});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static void reindex(SQLiteDatabase db, long pid) {
        ArrayList<Long> ids = new ArrayList<>();
        Cursor c = db.rawQuery("SELECT _id FROM playlist_songs WHERE pid=? ORDER BY pos ASC, _id ASC",
                new String[]{Long.toString(pid)});
        try {
            while (c.moveToNext()) ids.add(c.getLong(0));
        } finally {
            c.close();
        }
        for (int i = 0; i < ids.size(); i++) {
            db.execSQL("UPDATE playlist_songs SET pos=? WHERE _id=?", new Object[]{i, ids.get(i)});
        }
    }

    static final long FAV_PID = -100L;

    static ArrayList<Player.Track> tracks(SQLiteDatabase db, Uri tree, long pid) {
        ArrayList<Player.Track> out = new ArrayList<>();
        if (tree == null) return out;
        Cursor c = pid == FAV_PID
                ? db.rawQuery("SELECT doc,title,artist,album,akey,dur,lrc_doc FROM songs WHERE fav=1 ORDER BY title COLLATE NOCASE", null)
                : db.rawQuery(
                        "SELECT s.doc,s.title,s.artist,s.album,s.akey,s.dur,s.lrc_doc "
                                + "FROM playlist_songs ps JOIN songs s ON s.doc=ps.doc "
                                + "WHERE ps.pid=? ORDER BY ps.pos ASC, ps._id ASC",
                        new String[]{Long.toString(pid)});
        try {
            while (c.moveToNext()) {
                String doc = c.getString(0);
                if (doc == null) continue;
                String lrc = c.getString(6);
                String lrcUri = lrc == null ? null : DocumentsContract.buildDocumentUriUsingTree(tree, lrc).toString();
                out.add(new Player.Track(
                        doc,
                        DocumentsContract.buildDocumentUriUsingTree(tree, doc).toString(),
                        lrcUri,
                        MainActivity.nz(c.getString(1)),
                        MainActivity.nz(c.getString(2)),
                        MainActivity.nz(c.getString(3)),
                        c.getString(4),
                        c.getLong(5)));
            }
        } finally {
            c.close();
        }
        return out;
    }

    static boolean exportM3u(Context ctx, SQLiteDatabase db, Uri tree, long pid, Uri targetUri) {
        List<Player.Track> list = tracks(db, tree, pid);
        if (list.isEmpty()) return false;
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        for (Player.Track t : list) {
            long sec = Math.max(0L, t.dur / 1000L);
            sb.append("#EXTINF:").append(sec).append(',').append(t.artist).append(" - ").append(t.title).append('\n');
            String leaf = leafName(t.doc);
            sb.append(leaf).append('\n');
        }
        try (OutputStream out = ctx.getContentResolver().openOutputStream(targetUri, "wt")) {
            if (out == null) return false;
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean exportTracksM3u(Context ctx, List<Player.Track> list, Uri targetUri) {
        if (list.isEmpty()) return false;
        StringBuilder sb = new StringBuilder("#EXTM3U\n");
        for (Player.Track t : list) {
            long sec = Math.max(0L, t.dur / 1000L);
            sb.append("#EXTINF:").append(sec).append(',').append(t.artist).append(" - ").append(t.title).append('\n');
            sb.append(t.doc != null ? leafName(t.doc) : t.title).append('\n');
        }
        try (OutputStream out = ctx.getContentResolver().openOutputStream(targetUri, "wt")) {
            if (out == null) return false;
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static int importM3u(Context ctx, SQLiteDatabase db, Uri m3uUri, String playlistName) {
        ArrayList<String> lines = new ArrayList<>();
        try (InputStream in = ctx.getContentResolver().openInputStream(m3uUri)) {
            if (in == null) return -1;
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (!line.isEmpty() && !line.startsWith("#")) lines.add(line);
            }
        } catch (Exception e) {
            return -1;
        }
        if (lines.isEmpty()) return 0;

        HashMap<String, String> byFileLower = new HashMap<>();
        HashMap<String, String> byTitleLower = new HashMap<>();
        Cursor c = db.rawQuery("SELECT doc,title,artist FROM songs", null);
        try {
            while (c.moveToNext()) {
                String doc = c.getString(0);
                if (doc == null) continue;
                byFileLower.put(leafName(doc).toLowerCase(Locale.ROOT), doc);
                String t = MainActivity.nz(c.getString(1)).toLowerCase(Locale.ROOT);
                String a = MainActivity.nz(c.getString(2)).toLowerCase(Locale.ROOT);
                byTitleLower.put(a + " - " + t, doc);
                byTitleLower.put(t, doc);
            }
        } finally {
            c.close();
        }

        ArrayList<String> matched = new ArrayList<>();
        for (String entry : lines) {
            String f = leafName(entry.replace('\\', '/')).toLowerCase(Locale.ROOT);
            String doc = byFileLower.get(f);
            if (doc == null) {
                int dot = f.lastIndexOf('.');
                String stem = dot > 0 ? f.substring(0, dot) : f;
                doc = byTitleLower.get(stem);
            }
            if (doc != null) matched.add(doc);
        }
        if (matched.isEmpty()) return 0;
        long pid = create(db, playlistName);
        return addDocs(db, pid, matched);
    }

    private static String leafName(String docOrPath) {
        if (docOrPath == null) return "";
        int s = Math.max(docOrPath.lastIndexOf('/'), docOrPath.lastIndexOf(':'));
        return s >= 0 && s < docOrPath.length() - 1 ? docOrPath.substring(s + 1) : docOrPath;
    }
}
