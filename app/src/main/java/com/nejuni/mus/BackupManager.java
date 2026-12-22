package com.nejuni.mus;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Map;

/** Single-file JSON backup & restore for playlists, favourites, queue, settings, EQ, and listening stats. */
final class BackupManager {
    private static final int BACKUP_VERSION = 1;

    private BackupManager() {
    }

    static String exportToUri(Context ctx, SQLiteDatabase db, Uri uri) throws Exception {
        JSONObject root = new JSONObject();
        root.put("version", BACKUP_VERSION);
        root.put("app", "mus");
        root.put("exportedAt", System.currentTimeMillis());

        // App & EQ preferences
        root.put("prefs", prefsToJson(ctx.getSharedPreferences("p", Context.MODE_PRIVATE)));
        root.put("eqPrefs", prefsToJson(ctx.getSharedPreferences("mus_eq", Context.MODE_PRIVATE)));

        // Saved queue
        Player.saveState();
        String qRaw = ctx.getSharedPreferences("mus_queue", Context.MODE_PRIVATE).getString("q", null);
        if (qRaw != null) {
            JSONObject qo = new JSONObject();
            qo.put("q", qRaw);
            qo.put("idx", ctx.getSharedPreferences("mus_queue", Context.MODE_PRIVATE).getInt("idx", 0));
            qo.put("pos", ctx.getSharedPreferences("mus_queue", Context.MODE_PRIVATE).getInt("pos", 0));
            qo.put("shuffle", ctx.getSharedPreferences("mus_queue", Context.MODE_PRIVATE).getBoolean("shuffle", false));
            qo.put("repeat", ctx.getSharedPreferences("mus_queue", Context.MODE_PRIVATE).getInt("repeat", 0));
            root.put("queue", qo);
        }

        // Favourites (doc URIs)
        JSONArray favs = new JSONArray();
        Cursor c = db.rawQuery("SELECT doc FROM songs WHERE fav=1", null);
        try {
            while (c.moveToNext()) {
                String d = c.getString(0);
                if (d != null && !d.isEmpty()) favs.put(d);
            }
        } finally {
            c.close();
        }
        root.put("favourites", favs);

        // Playlists
        JSONArray pls = new JSONArray();
        c = db.rawQuery("SELECT _id, name, created_at FROM playlists ORDER BY _id", null);
        try {
            while (c.moveToNext()) {
                long pid = c.getLong(0);
                JSONObject po = new JSONObject();
                po.put("name", c.getString(1));
                po.put("createdAt", c.getLong(2));
                JSONArray items = new JSONArray();
                Cursor c2 = db.rawQuery("SELECT doc FROM playlist_songs WHERE pid=? ORDER BY pos, _id",
                        new String[]{Long.toString(pid)});
                try {
                    while (c2.moveToNext()) {
                        items.put(c2.getString(0));
                    }
                } finally {
                    c2.close();
                }
                po.put("docs", items);
                pls.put(po);
            }
        } finally {
            c.close();
        }
        root.put("playlists", pls);

        // Listening history & Replay stats
        root.put("stats", ListeningStats.exportJson(db));

        byte[] data = root.toString(2).getBytes(StandardCharsets.UTF_8);
        try (OutputStream out = ctx.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) throw new IllegalStateException("Cannot write file");
            out.write(data);
        }
        return "Exported " + pls.length() + " playlists, " + favs.length() + " favourites & history";
    }

    static String importFromUri(Context ctx, SQLiteDatabase db, Uri uri) throws Exception {
        byte[] bytes;
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IllegalStateException("Cannot open file");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            bytes = bos.toByteArray();
        }
        JSONObject root = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
        if (!"mus".equals(root.optString("app")) && !root.has("playlists") && !root.has("prefs")) {
            throw new IllegalArgumentException("Not a mus backup file");
        }

        // Restore app & EQ settings (preserve current folder tree URI if none in backup or already granted)
        JSONObject po = root.optJSONObject("prefs");
        if (po != null) {
            SharedPreferences sp = ctx.getSharedPreferences("p", Context.MODE_PRIVATE);
            String curTree = sp.getString("tree", null);
            applyJsonToPrefs(sp, po, true);
            if (curTree != null) sp.edit().putString("tree", curTree).apply();
        }
        JSONObject eqo = root.optJSONObject("eqPrefs");
        if (eqo != null) {
            applyJsonToPrefs(ctx.getSharedPreferences("mus_eq", Context.MODE_PRIVATE), eqo, false);
        }

        // Restore queue
        JSONObject qo = root.optJSONObject("queue");
        if (qo != null && qo.has("q")) {
            ctx.getSharedPreferences("mus_queue", Context.MODE_PRIVATE).edit()
                    .putString("q", qo.optString("q", "[]"))
                    .putInt("idx", qo.optInt("idx", 0))
                    .putInt("pos", qo.optInt("pos", 0))
                    .putBoolean("shuffle", qo.optBoolean("shuffle", false))
                    .putInt("repeat", qo.optInt("repeat", 0))
                    .apply();
        }

        // Restore favourites
        JSONArray favs = root.optJSONArray("favourites");
        int favCount = 0;
        if (favs != null) {
            ArrayList<String> docs = new ArrayList<>(favs.length());
            for (int i = 0; i < favs.length(); i++) {
                String d = favs.optString(i, "");
                if (!d.isEmpty()) docs.add(d);
            }
            Db.setFavDocs(db, docs, true);
            favCount = docs.size();
        }

        // Restore playlists (create missing playlists or append docs safely)
        JSONArray pls = root.optJSONArray("playlists");
        int plCount = 0;
        if (pls != null) {
            for (int i = 0; i < pls.length(); i++) {
                JSONObject pObj = pls.optJSONObject(i);
                if (pObj == null) continue;
                String name = pObj.optString("name", "").trim();
                if (name.isEmpty()) continue;
                long pid = PlaylistStore.create(db, name);
                JSONArray docsArr = pObj.optJSONArray("docs");
                if (docsArr != null && docsArr.length() > 0) {
                    ArrayList<String> docs = new ArrayList<>(docsArr.length());
                    for (int j = 0; j < docsArr.length(); j++) {
                        String d = docsArr.optString(j, "");
                        if (!d.isEmpty()) docs.add(d);
                    }
                    PlaylistStore.addDocs(db, pid, docs);
                }
                plCount++;
            }
        }

        // Restore stats
        JSONObject stats = root.optJSONObject("stats");
        if (stats != null) {
            ListeningStats.importJson(db, stats);
        }

        return "Imported " + plCount + " playlists, " + favCount + " favourites & stats";
    }

    private static JSONObject prefsToJson(SharedPreferences p) {
        JSONObject o = new JSONObject();
        try {
            for (Map.Entry<String, ?> e : p.getAll().entrySet()) {
                String k = e.getKey();
                if ("tree".equals(k) || "reopenSettings".equals(k)) continue;
                Object v = e.getValue();
                if (v != null) o.put(k, v);
            }
        } catch (Exception ignored) {
        }
        return o;
    }

    private static void applyJsonToPrefs(SharedPreferences p, JSONObject o, boolean skipTree) {
        SharedPreferences.Editor ed = p.edit();
        Iterator<String> keys = o.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            if (skipTree && ("tree".equals(k) || "reopenSettings".equals(k))) continue;
            Object v = o.opt(k);
            if (v instanceof Boolean) ed.putBoolean(k, (Boolean) v);
            else if (v instanceof Integer) ed.putInt(k, (Integer) v);
            else if (v instanceof Long) ed.putLong(k, (Long) v);
            else if (v instanceof Double) ed.putFloat(k, ((Double) v).floatValue());
            else if (v instanceof Float) ed.putFloat(k, (Float) v);
            else if (v instanceof String) ed.putString(k, (String) v);
        }
        ed.apply();
    }
}
