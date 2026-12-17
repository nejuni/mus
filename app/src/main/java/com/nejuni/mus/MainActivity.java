package com.nejuni.mus;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final int REQ_TREE = 1;
    static final int REQ_CREATE_M3U = 2;
    static final int REQ_OPEN_M3U = 3;

    static final int BG = 0xFF121212, FG = 0xFFEEEEEE, DIM = 0xFF9E9E9E, ACC = 0xFF4FC3F7, CARD = 0xFF1E1E1E;
    static final String[] TABS = {"ALBUMS", "ARTISTS", "SONGS", "PLAYLISTS"};
    static final String[] UNIT = {"albums", "artists", "songs", "playlists"};

    static final String[][] SORT_NAMES = {
            {"Name A\u2013Z", "Artist A\u2013Z", "Year (newest)", "Year (oldest)", "Most songs", "Longest", "Recently added"},
            {"Name A\u2013Z", "Most songs", "Most albums", "Longest total"},
            {"Title A\u2013Z", "Artist A\u2013Z", "Album (track order)", "Longest", "Shortest", "Largest file", "Recently added", "Year (newest)"},
            {"Name A\u2013Z", "Newest", "Most songs", "Longest"}
    };
    static final String[][] SORT_SQL = {
            {"album COLLATE NOCASE",
                    "aartist COLLATE NOCASE, album COLLATE NOCASE",
                    "MAX(year) DESC, album COLLATE NOCASE",
                    "COALESCE(MIN(NULLIF(year,0)),9999), album COLLATE NOCASE",
                    "COUNT(*) DESC, album COLLATE NOCASE",
                    "SUM(dur) DESC",
                    "MAX(mtime) DESC"},
            {"pa COLLATE NOCASE",
                    "COUNT(*) DESC, pa COLLATE NOCASE",
                    "COUNT(DISTINCT akey) DESC, pa COLLATE NOCASE",
                    "SUM(dur) DESC"},
            {"title COLLATE NOCASE",
                    "artist COLLATE NOCASE, album COLLATE NOCASE, track",
                    "album COLLATE NOCASE, akey, track, title COLLATE NOCASE",
                    "dur DESC",
                    "dur ASC",
                    "size DESC",
                    "mtime DESC",
                    "year DESC, album COLLATE NOCASE, track"},
            {"p.name COLLATE NOCASE",
                    "p.created_at DESC",
                    "cnt DESC, p.name COLLATE NOCASE",
                    "dur DESC, p.name COLLATE NOCASE"}
    };
    static final String GROUP_ORDER = "album COLLATE NOCASE, akey, track, title COLLATE NOCASE";

    SQLiteDatabase db;
    SharedPreferences prefs;
    AudioManager am;
    Uri tree;
    int mode = 0;
    final int[] sortIdx = new int[4];
    String fArtist, fAlbum, fAlbumName, query = "";
    long fPlaylistId = -1;
    String fPlaylistName;
    int seq;

    static final class Nav {
        int mode, pos, off;
        int[] sorts;
        String artist, album, albumName, playlistName;
        long playlistId;
    }

    final ArrayList<Nav> navStack = new ArrayList<>();
    int pendPos = -1, pendOff;
    BackHelper backHelper;

    // selection mode
    boolean selecting;
    final HashSet<String> selectedKeys = new HashSet<>();
    LinearLayout selectBar;
    TextView selectCountTv;

    // export/import state
    long pendingExportPid = -1;
    List<Player.Track> pendingExportTracks;

    // mini + unified Queue/Lyrics player UI
    boolean started, queueOpen, playerLyricsTab, progTicking, showTotalDuration;
    int dragPos = -1;
    String miniKey, heroArtKey, lyricsLoadedUri;
    Lyrics.Result curLyrics = Lyrics.Result.EMPTY;
    LinearLayout mini, queueView, plActionRow, selectBarHost;
    FrameLayout playerBody;
    ImageView miniArt, pArt;
    TextView miniTitle, miniSub, playTv, qCount, qTimeLeft, qTimeRight, qTrackPos;
    TextView pTitle, pSub, pLyricPreview, tabQueueBtn, tabLyricsBtn, sleepBadgeTv;
    ProgressLine miniProg;
    SeekCapsule pSeek, pVolume;
    IconView miniToggleBtn, pPlayPauseBtn, pShuffleBtn, pRepeatBtn, pSleepBtn;
    DragList qList, list;
    LyricsView lyricsView;
    QAdapter qAdapter;
    Adapter adapter;
    boolean ticking, wasRunning, volReg;

    TextView statsTv, countTv, sortTv, chip, empty, clearBtn;
    final TextView[] tabs = new TextView[4];
    EditText search;
    RefreshView refresh;

    final Handler h = new Handler(Looper.getMainLooper());
    final ExecutorService ex = Executors.newSingleThreadExecutor();
    final ExecutorService lyricsEx = Executors.newSingleThreadExecutor();
    final NumberFormat nf = NumberFormat.getInstance();

    private final BroadcastReceiver volReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            updateVolumeSlider();
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ArtCache.init(this);
        db = Db.get(this);
        am = getSystemService(AudioManager.class);
        prefs = getSharedPreferences("p", MODE_PRIVATE);
        SleepTimer.fadeOutEnabled = prefs.getBoolean("sleepFade", true);
        showTotalDuration = prefs.getBoolean("showTotalDur", false);
        String s = prefs.getString("tree", null);
        if (s != null) {
            Uri u = Uri.parse(s);
            if (hasPerm(u)) tree = u;
        }
        buildUi();
        Player.restoreIfNeeded(this);
        refreshUi();
        reload();
        loadStats();
        if (tree == null) {
            pickFolder();
        } else if (!LibScanner.running()
                && (q1("SELECT COUNT(*) FROM songs") == 0 || q1("SELECT COUNT(*) FROM songs WHERE meta=0") > 0)) {
            startScan();
        }
        if (LibScanner.running()) startTick();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (LibScanner.running()) startTick();
        updateVolumeSlider();
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        Player.listener = uiRun;
        registerVolumeReceiver();
        updatePlayerUi();
        updateVolumeSlider();
    }

    @Override
    protected void onStop() {
        started = false;
        Player.listener = null;
        unregisterVolumeReceiver();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        Player.listener = null;
        h.removeCallbacksAndMessages(null);
        ticking = false;
        unregisterVolumeReceiver();
        if (adapter != null) adapter.swap(null, mode);
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (!goBack()) super.onBackPressed();
    }

    boolean goBack() {
        if (queueOpen) {
            closeQueue();
            return true;
        }
        if (selecting) {
            exitSelection();
            return true;
        }
        if (!navStack.isEmpty()) {
            restore(navStack.remove(navStack.size() - 1));
            updateBack();
            return true;
        }
        if (fArtist != null || fAlbum != null || fPlaylistId > 0) {
            clearFilters();
            return true;
        }
        return false;
    }

    void clearFilters() {
        fArtist = null;
        fAlbum = null;
        fAlbumName = null;
        fPlaylistId = -1;
        fPlaylistName = null;
        navStack.clear();
        exitSelection();
        updateBack();
        pendPos = 0;
        pendOff = 0;
        refreshUi();
        reload();
    }

    Nav snapshot() {
        Nav n = new Nav();
        n.mode = mode;
        n.artist = fArtist;
        n.album = fAlbum;
        n.albumName = fAlbumName;
        n.playlistId = fPlaylistId;
        n.playlistName = fPlaylistName;
        n.sorts = sortIdx.clone();
        n.pos = list.getFirstVisiblePosition();
        View v = list.getChildAt(0);
        n.off = v == null ? 0 : v.getTop() - list.getPaddingTop();
        return n;
    }

    void restore(Nav n) {
        mode = n.mode;
        fArtist = n.artist;
        fAlbum = n.album;
        fAlbumName = n.albumName;
        fPlaylistId = n.playlistId;
        fPlaylistName = n.playlistName;
        System.arraycopy(n.sorts, 0, sortIdx, 0, sortIdx.length);
        pendPos = n.pos;
        pendOff = n.off;
        exitSelection();
        refreshUi();
        reload();
    }

    void updateBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (backHelper == null) backHelper = new BackHelper();
            backHelper.set(this,
                    queueOpen || selecting || !navStack.isEmpty() || fArtist != null || fAlbum != null || fPlaylistId > 0,
                    new Runnable() {
                        @Override
                        public void run() {
                            goBack();
                        }
                    });
        }
    }

    boolean hasPerm(Uri u) {
        for (UriPermission p : getContentResolver().getPersistedUriPermissions()) {
            if (p.getUri().equals(u) && p.isReadPermission()) return true;
        }
        return false;
    }

    void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        if (tree != null) i.putExtra(DocumentsContract.EXTRA_INITIAL_URI, tree);
        try {
            startActivityForResult(i, REQ_TREE);
        } catch (Exception e) {
            Toast.makeText(this, "No folder picker available", Toast.LENGTH_LONG).show();
        }
    }

    void requestCreateM3u(String suggestedName, long pid, List<Player.Track> customTracks) {
        pendingExportPid = pid;
        pendingExportTracks = customTracks;
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("audio/x-mpegurl");
        i.putExtra(Intent.EXTRA_TITLE, (suggestedName == null || suggestedName.trim().isEmpty() ? "playlist" : suggestedName.trim()) + ".m3u");
        try {
            startActivityForResult(i, REQ_CREATE_M3U);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open file saver", Toast.LENGTH_SHORT).show();
        }
    }

    void requestOpenM3u() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/x-mpegurl", "audio/mpegurl", "application/vnd.apple.mpegurl", "text/plain"});
        try {
            startActivityForResult(i, REQ_OPEN_M3U);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open file picker", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null) return;
        final Uri u = data.getData();

        if (req == REQ_CREATE_M3U) {
            final long pid = pendingExportPid;
            final List<Player.Track> tracks = pendingExportTracks;
            pendingExportPid = -1;
            pendingExportTracks = null;
            ex.execute(new Runnable() {
                @Override
                public void run() {
                    final boolean ok = pid > 0
                            ? PlaylistStore.exportM3u(MainActivity.this, db, tree, pid, u)
                            : (tracks != null && PlaylistStore.exportTracksM3u(MainActivity.this, tracks, u));
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            Toast.makeText(MainActivity.this, ok ? "Playlist exported" : "Export failed", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });
            return;
        }

        if (req == REQ_OPEN_M3U) {
            String rawName = leafName(u.toString());
            int dot = rawName.lastIndexOf('.');
            final String plName = dot > 0 ? rawName.substring(0, dot) : "Imported playlist";
            ex.execute(new Runnable() {
                @Override
                public void run() {
                    final int added = PlaylistStore.importM3u(MainActivity.this, db, u, plName);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (added < 0) {
                                Toast.makeText(MainActivity.this, "Could not read M3U file", Toast.LENGTH_SHORT).show();
                            } else if (added == 0) {
                                Toast.makeText(MainActivity.this, "No matching library tracks found", Toast.LENGTH_SHORT).show();
                            } else {
                                Toast.makeText(MainActivity.this, "Imported " + added + " tracks", Toast.LENGTH_SHORT).show();
                                if (mode == 3) reload();
                            }
                        }
                    });
                }
            });
            return;
        }

        if (req != REQ_TREE) return;
        try {
            getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        boolean changed = tree == null || !tree.equals(u);
        tree = u;
        prefs.edit().putString("tree", u.toString()).apply();
        fArtist = null;
        fAlbum = null;
        fAlbumName = null;
        fPlaylistId = -1;
        fPlaylistName = null;
        navStack.clear();
        updateBack();
        pendPos = 0;
        pendOff = 0;
        refreshUi();
        LibScanner.start(this, tree, db, changed);
        startTick();
        reload();
        loadStats();
    }

    private static String leafName(String path) {
        int i = Math.max(path.lastIndexOf('/'), path.lastIndexOf(':'));
        return i >= 0 && i < path.length() - 1 ? path.substring(i + 1) : path;
    }

    void startScan() {
        if (tree == null) {
            pickFolder();
            return;
        }
        if (LibScanner.running()) return;
        LibScanner.start(this, tree, db, false);
        startTick();
    }

    // ------------------------------------------------------------------ progress ticker

    final Runnable tick = new Runnable() {
        int n;

        @Override
        public void run() {
            LibScanner s = LibScanner.cur;
            boolean run = LibScanner.running();
            if (run && s != null) {
                float p = (s.phase == 2 && s.total > 0) ? s.done.get() / (float) s.total : -1f;
                refresh.update(true, p);
                wasRunning = true;
                if ((n++ % 4) == 0) {
                    reload();
                    loadStats();
                }
                h.postDelayed(this, 500);
            } else {
                refresh.update(false, -1f);
                ticking = false;
                n = 0;
                if (wasRunning) {
                    wasRunning = false;
                    reload();
                    loadStats();
                }
            }
        }
    };

    void startTick() {
        if (!ticking) {
            ticking = true;
            h.post(tick);
        }
    }

    // ------------------------------------------------------------------ volume observer

    void registerVolumeReceiver() {
        if (volReg) return;
        IntentFilter f = new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(volReceiver, f, Context.RECEIVER_EXPORTED);
        } else {
            registerReceiver(volReceiver, f);
        }
        volReg = true;
    }

    void unregisterVolumeReceiver() {
        if (!volReg) return;
        volReg = false;
        try {
            unregisterReceiver(volReceiver);
        } catch (Exception ignored) {
        }
    }

    void updateVolumeSlider() {
        if (pVolume == null || am == null || pVolume.isDragging()) return;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (max <= 0) return;
        int cur = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        pVolume.setValue(cur / (float) max);
    }

    void setSystemVolumeFraction(float frac) {
        if (am == null) return;
        int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        if (max <= 0) return;
        int target = Math.max(0, Math.min(max, Math.round(frac * max)));
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) != target) {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0);
        }
    }

    // ------------------------------------------------------------------ data

    long q1(String sql) {
        Cursor c = db.rawQuery(sql, null);
        try {
            return c.moveToFirst() ? c.getLong(0) : 0;
        } finally {
            c.close();
        }
    }

    String where(ArrayList<String> a, String artist, String album, String q) {
        StringBuilder w = new StringBuilder("1=1");
        if (artist != null) {
            w.append(" AND pa=? COLLATE NOCASE");
            a.add(artist);
        }
        if (album != null) {
            w.append(" AND akey=?");
            a.add(album);
        }
        for (String t : q.trim().split("\\s+")) {
            if (t.isEmpty()) continue;
            w.append(" AND (title LIKE ? OR artist LIKE ? OR album LIKE ? OR aartist LIKE ?)");
            String p = "%" + t + "%";
            a.add(p);
            a.add(p);
            a.add(p);
            a.add(p);
        }
        return w.toString();
    }

    void reload() {
        final int s = ++seq;
        final int m = mode;
        final int sort = sortIdx[m];
        final String qa = fArtist, qb = fAlbum, qq = query;
        final long qPid = fPlaylistId;
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ArrayList<String> a = new ArrayList<>();
                    String sql;
                    if (m == 3 && qPid > 0) {
                        a.add(Long.toString(qPid));
                        StringBuilder pw = new StringBuilder("ps.pid=?");
                        for (String t : qq.trim().split("\\s+")) {
                            if (t.isEmpty()) continue;
                            pw.append(" AND (s.title LIKE ? OR s.artist LIKE ? OR s.album LIKE ?)");
                            String p = "%" + t + "%";
                            a.add(p);
                            a.add(p);
                            a.add(p);
                        }
                        sql = "SELECT s._id,s.title,s.artist,s.album,s.dur,s.akey,s.track,s.year,s.doc,ps._id "
                                + "FROM playlist_songs ps JOIN songs s ON s.doc=ps.doc "
                                + "WHERE " + pw + " ORDER BY ps.pos ASC, ps._id ASC";
                    } else if (m == 3) {
                        StringBuilder pw = new StringBuilder("1=1");
                        for (String t : qq.trim().split("\\s+")) {
                            if (t.isEmpty()) continue;
                            pw.append(" AND p.name LIKE ?");
                            a.add("%" + t + "%");
                        }
                        sql = "SELECT p._id,p.name,COUNT(ps._id) cnt,COALESCE(SUM(s.dur),0) dur,"
                                + "(SELECT s2.akey FROM playlist_songs ps2 JOIN songs s2 ON s2.doc=ps2.doc "
                                + "WHERE ps2.pid=p._id ORDER BY ps2.pos ASC, ps2._id ASC LIMIT 1) cover "
                                + "FROM playlists p LEFT JOIN playlist_songs ps ON ps.pid=p._id "
                                + "LEFT JOIN songs s ON s.doc=ps.doc "
                                + "WHERE " + pw + " GROUP BY p._id ORDER BY " + SORT_SQL[3][sort];
                    } else {
                        String w = where(a, qa, qb, qq);
                        if (m == 0) {
                            sql = "SELECT akey,album,aartist,COUNT(*),MAX(year),SUM(dur) FROM songs WHERE " + w
                                    + " GROUP BY akey ORDER BY " + SORT_SQL[0][sort];
                        } else if (m == 1) {
                            sql = "SELECT pa,COUNT(*),COUNT(DISTINCT akey),SUM(dur),MIN(akey) FROM songs WHERE " + w
                                    + " GROUP BY pa COLLATE NOCASE ORDER BY " + SORT_SQL[1][sort];
                        } else {
                            sql = "SELECT _id,title,artist,album,dur,akey,track,year,doc FROM songs WHERE " + w
                                    + " ORDER BY " + SORT_SQL[2][sort];
                        }
                    }
                    final Cursor c = db.rawQuery(sql, a.toArray(new String[0]));
                    c.getCount();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (s != seq || isDestroyed()) {
                                c.close();
                                return;
                            }
                            int viewMode = (m == 3 && qPid > 0) ? 4 : m;
                            adapter.swap(c, viewMode);
                            list.setCb(viewMode == 4 && query.trim().isEmpty() && !selecting ? playlistDragCb : null);
                            updateInfo();
                            if (pendPos >= 0) {
                                list.setSelectionFromTop(pendPos, pendOff);
                                pendPos = -1;
                            }
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }

    final DragList.Cb playlistDragCb = new DragList.Cb() {
        @Override
        public void onMove(int from, int to) {
            if (fPlaylistId <= 0) return;
            PlaylistStore.move(db, fPlaylistId, from, to);
            reload();
        }

        @Override
        public void onDrag(int pos) {
            // handled seamlessly on reload
        }
    };

    void loadStats() {
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    long songs = q1("SELECT COUNT(*) FROM songs");
                    long albums = q1("SELECT COUNT(DISTINCT akey) FROM songs");
                    long artists = q1("SELECT COUNT(*) FROM (SELECT 1 FROM songs GROUP BY pa COLLATE NOCASE)");
                    final String t = nf.format(songs) + " songs \u00B7 " + nf.format(albums) + " albums \u00B7 "
                            + nf.format(artists) + " artists";
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            statsTv.setText(t);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }

    void showStats() {
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    StringBuilder sb = new StringBuilder();
                    Cursor c = db.rawQuery("SELECT COUNT(*),COUNT(DISTINCT akey),SUM(dur),SUM(size),AVG(dur),"
                            + "MIN(NULLIF(year,0)),MAX(year),SUM(CASE WHEN meta=0 THEN 1 ELSE 0 END) FROM songs", null);
                    long songs = 0, albums = 0;
                    try {
                        if (c.moveToFirst()) {
                            songs = c.getLong(0);
                            albums = c.getLong(1);
                            sb.append("Songs: ").append(nf.format(songs)).append('\n');
                            sb.append("Albums: ").append(nf.format(albums)).append('\n');
                            long artists = q1("SELECT COUNT(*) FROM (SELECT 1 FROM songs GROUP BY pa COLLATE NOCASE)");
                            sb.append("Artists: ").append(nf.format(artists)).append('\n');
                            sb.append("Playlists: ").append(nf.format(q1("SELECT COUNT(*) FROM playlists"))).append('\n');
                            sb.append("Total time: ").append(fmtTotal(c.getLong(2))).append('\n');
                            sb.append("Total size: ").append(fmtSize(c.getLong(3))).append('\n');
                            sb.append("Average song: ").append(fmtDur(c.getLong(4))).append('\n');
                            if (albums > 0) {
                                sb.append("Songs per album: ").append(String.format(Locale.US, "%.1f", songs / (double) albums)).append('\n');
                            }
                            if (c.getLong(6) > 0) {
                                sb.append("Years: ").append(c.getLong(5)).append("\u2013").append(c.getLong(6)).append('\n');
                            }
                            if (c.getLong(7) > 0) {
                                sb.append("Tags still loading: ").append(nf.format(c.getLong(7))).append('\n');
                            }
                        }
                    } finally {
                        c.close();
                    }
                    sb.append("Single-song albums: ")
                            .append(nf.format(q1("SELECT COUNT(*) FROM (SELECT 1 FROM songs GROUP BY akey HAVING COUNT(*)=1)")))
                            .append('\n');
                    Cursor uc = db.rawQuery("SELECT COUNT(*) FROM songs WHERE artist=?", new String[]{LibScanner.UNKNOWN});
                    try {
                        if (uc.moveToFirst()) {
                            sb.append("Unknown artist songs: ").append(nf.format(uc.getLong(0))).append('\n');
                        }
                    } finally {
                        uc.close();
                    }
                    sb.append("\nTop artists\n");
                    c = db.rawQuery("SELECT pa,COUNT(*) n FROM songs GROUP BY pa COLLATE NOCASE ORDER BY n DESC LIMIT 5", null);
                    try {
                        while (c.moveToNext()) {
                            sb.append("  ").append(c.getString(0)).append(" \u2013 ").append(c.getLong(1)).append('\n');
                        }
                    } finally {
                        c.close();
                    }
                    sb.append("\nBiggest albums\n");
                    c = db.rawQuery("SELECT album,aartist,COUNT(*) n FROM songs GROUP BY akey ORDER BY n DESC LIMIT 5", null);
                    try {
                        while (c.moveToNext()) {
                            sb.append("  ").append(c.getString(0)).append(" (").append(c.getString(1)).append(") \u2013 ")
                                    .append(c.getLong(2)).append('\n');
                        }
                    } finally {
                        c.close();
                    }
                    sb.append("\nFormats\n");
                    c = db.rawQuery("SELECT ext,COUNT(*) n FROM songs GROUP BY ext ORDER BY n DESC LIMIT 8", null);
                    try {
                        while (c.moveToNext()) {
                            sb.append("  ").append(c.getString(0)).append(" \u2013 ").append(c.getLong(1)).append('\n');
                        }
                    } finally {
                        c.close();
                    }
                    final String msg = sb.toString();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isDestroyed()) return;
                            new AlertDialog.Builder(MainActivity.this).setTitle("Library stats")
                                    .setMessage(msg).setPositiveButton("OK", null).show();
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }

    void showSong(long id) {
        Cursor c = db.rawQuery("SELECT title,artist,aartist,album,year,track,dur,size,bitrate,ext,folder,lrc_doc FROM songs WHERE _id=?",
                new String[]{Long.toString(id)});
        try {
            if (!c.moveToFirst()) return;
            StringBuilder sb = new StringBuilder();
            sb.append("Artist: ").append(c.getString(1)).append('\n');
            sb.append("Album artist: ").append(c.getString(2)).append('\n');
            sb.append("Album: ").append(c.getString(3)).append('\n');
            if (c.getInt(4) > 0) sb.append("Year: ").append(c.getInt(4)).append('\n');
            if (c.getInt(5) > 0) sb.append("Track: ").append(c.getInt(5)).append('\n');
            sb.append("Length: ").append(fmtDur(c.getLong(6))).append('\n');
            sb.append("Size: ").append(fmtSize(c.getLong(7))).append('\n');
            if (c.getInt(8) > 0) sb.append("Bitrate: ").append(c.getInt(8) / 1000).append(" kbps\n");
            sb.append("Format: ").append(c.getString(9)).append('\n');
            sb.append("Folder: ").append(c.getString(10));
            if (c.getString(11) != null) sb.append("\nSidecar LRC: Yes");
            new AlertDialog.Builder(this).setTitle(c.getString(0)).setMessage(sb.toString())
                    .setPositiveButton("OK", null).show();
        } finally {
            c.close();
        }
    }

    // ------------------------------------------------------------------ player & playlist actions

    static String nz(String s) {
        return s == null ? "" : s;
    }

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    Player.Track trackFromCursor(Cursor c, int colDoc, int colTitle, int colArtist, int colAlbum, int colKey, int colDur, int colLrc) {
        String doc = c.getString(colDoc);
        if (doc == null || tree == null) return null;
        String lrc = c.getString(colLrc);
        String lrcUri = lrc == null ? null : DocumentsContract.buildDocumentUriUsingTree(tree, lrc).toString();
        return new Player.Track(
                doc,
                DocumentsContract.buildDocumentUriUsingTree(tree, doc).toString(),
                lrcUri,
                nz(c.getString(colTitle)),
                nz(c.getString(colArtist)),
                nz(c.getString(colAlbum)),
                c.getString(colKey),
                c.getLong(colDur));
    }

    void playSql(final String w, final String[] args, final String order, final int how, final int startAt) {
        final Uri tr = tree;
        if (tr == null) return;
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final ArrayList<Player.Track> out = new ArrayList<>();
                    Cursor c = db.rawQuery("SELECT doc,title,artist,album,akey,dur,lrc_doc FROM songs WHERE " + w
                            + " ORDER BY " + order, args);
                    try {
                        while (c.moveToNext()) {
                            Player.Track t = trackFromCursor(c, 0, 1, 2, 3, 4, 5, 6);
                            if (t != null) out.add(t);
                        }
                    } finally {
                        c.close();
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            deliver(out, how, startAt);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }

    void playPlaylist(final long pid, final int how, final int startAt) {
        final Uri tr = tree;
        if (tr == null || pid <= 0) return;
        ex.execute(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Player.Track> out = PlaylistStore.tracks(db, tr, pid);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        deliver(out, how, startAt);
                    }
                });
            }
        });
    }

    void deliver(ArrayList<Player.Track> l, int how, int startAt) {
        if (isDestroyed()) return;
        if (l.isEmpty()) {
            Toast.makeText(this, "Nothing to play", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean was = Player.active;
        if (how == 0) {
            Player.play(this, l, startAt);
        } else if (how == 1) {
            Player.playNext(this, l);
            if (was) Toast.makeText(this, "Playing next", Toast.LENGTH_SHORT).show();
        } else {
            Player.add(this, l);
            if (was) Toast.makeText(this, "Added to queue", Toast.LENGTH_SHORT).show();
        }
        askNotifications();
    }

    void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notifAsked", false)
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("notifAsked", true).apply();
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        }
    }

    /** "Play all": everything the current list shows (tab, playlist, filter, search), in list order. */
    void playShown() {
        if (adapter.getCount() == 0) return;
        if (mode == 3 && fPlaylistId > 0 && query.trim().isEmpty()) {
            playPlaylist(fPlaylistId, 0, 0);
            return;
        }
        if (mode == 3 && fPlaylistId <= 0) {
            // Plays first playlist? Actually hide/disable Play all on Playlist list view, show on songs/albums/artists/playlist-detail
            return;
        }
        ArrayList<String> a = new ArrayList<>();
        String w = where(a, fArtist, fAlbum, query);
        String order = mode == 2 ? SORT_SQL[2][sortIdx[2]] : GROUP_ORDER;
        playSql(w, a.toArray(new String[0]), order, 0, 0);
    }

    void resolveDocsFor(final String w, final String[] args, final String order, final DocsCallback cb) {
        ex.execute(new Runnable() {
            @Override
            public void run() {
                final ArrayList<String> docs = new ArrayList<>();
                Cursor c = db.rawQuery("SELECT doc FROM songs WHERE " + w + " ORDER BY " + order, args);
                try {
                    while (c.moveToNext()) {
                        String d = c.getString(0);
                        if (d != null) docs.add(d);
                    }
                } finally {
                    c.close();
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        cb.onDocs(docs);
                    }
                });
            }
        });
    }

    interface DocsCallback {
        void onDocs(List<String> docs);
    }

    void showCreatePlaylistDialog(final List<String> initialDocs) {
        final EditText input = new EditText(this);
        input.setHint("Playlist name");
        input.setSingleLine(true);
        input.setTextColor(FG);
        input.setHintTextColor(DIM);
        int pad = dp(18);
        input.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this)
                .setTitle("New playlist")
                .setView(input)
                .setPositiveButton("Create", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String name = input.getText().toString().trim();
                        if (name.isEmpty()) return;
                        long pid = PlaylistStore.create(db, name);
                        int added = 0;
                        if (initialDocs != null && !initialDocs.isEmpty()) {
                            added = PlaylistStore.addDocs(db, pid, initialDocs);
                        }
                        if (mode == 3) reload();
                        String msg = added > 0 ? "Added " + added + " to " + name : "Created " + name;
                        Toast.makeText(MainActivity.this, msg, Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    void showPlaylistPicker(final List<String> docs) {
        if (docs == null || docs.isEmpty()) {
            Toast.makeText(this, "No songs to add", Toast.LENGTH_SHORT).show();
            return;
        }
        final ArrayList<Long> pids = new ArrayList<>();
        final ArrayList<String> labels = new ArrayList<>();
        labels.add("+ Create new playlist");
        pids.add(-1L);
        Cursor c = db.rawQuery("SELECT _id,name FROM playlists ORDER BY name COLLATE NOCASE", null);
        try {
            while (c.moveToNext()) {
                pids.add(c.getLong(0));
                labels.add(c.getString(1));
            }
        } finally {
            c.close();
        }
        new AlertDialog.Builder(this)
                .setTitle("Add to playlist")
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        long pid = pids.get(which);
                        if (pid < 0) {
                            showCreatePlaylistDialog(docs);
                        } else {
                            int added = PlaylistStore.addDocs(db, pid, docs);
                            String name = labels.get(which);
                            Toast.makeText(MainActivity.this,
                                    added > 0 ? "Added " + added + " to " + name : "Already in " + name,
                                    Toast.LENGTH_SHORT).show();
                            if (mode == 3) reload();
                        }
                    }
                })
                .show();
    }

    void showPlayMenu(final int m, final String key, final String name, final long plRowId) {
        if (m == 3) { // playlist row
            final long pid = Long.parseLong(key);
            String[] items = new String[]{"Play", "Play next", "Add to queue", "Rename", "Export .m3u", "Delete"};
            new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    if (which <= 2) {
                        playPlaylist(pid, which, 0);
                    } else if (which == 3) {
                        final EditText in = new EditText(MainActivity.this);
                        in.setText(name);
                        in.setSingleLine(true);
                        in.setTextColor(FG);
                        in.setPadding(dp(18), dp(14), dp(18), dp(14));
                        new AlertDialog.Builder(MainActivity.this).setTitle("Rename playlist").setView(in)
                                .setPositiveButton("Save", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d2, int w2) {
                                        PlaylistStore.rename(db, pid, in.getText().toString());
                                        reload();
                                    }
                                }).setNegativeButton("Cancel", null).show();
                    } else if (which == 4) {
                        requestCreateM3u(name, pid, null);
                    } else if (which == 5) {
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("Delete playlist?")
                                .setMessage("Delete \"" + name + "\"?")
                                .setPositiveButton("Delete", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface d2, int w2) {
                                        PlaylistStore.delete(db, pid);
                                        reload();
                                    }
                                }).setNegativeButton("Cancel", null).show();
                    }
                }
            }).show();
            return;
        }

        if (m == 4) { // song inside playlist
            String[] items = new String[]{"Play", "Play next", "Add to queue", "Remove from playlist", "Details"};
            new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    if (which == 4) showSong(Long.parseLong(key));
                    else if (which == 3) {
                        PlaylistStore.removeRow(db, fPlaylistId, plRowId);
                        reload();
                    } else playSql("_id=?", new String[]{key}, "_id", which, 0);
                }
            }).show();
            return;
        }

        String[] items = m == 2
                ? new String[]{"Play", "Play next", "Add to queue", "Add to playlist", "Select items", "Details"}
                : new String[]{m == 0 ? "Play album" : "Play all songs", "Play next", "Add to queue", "Add to playlist", "Select items"};
        new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                if (m == 2 && which == 5) {
                    showSong(Long.parseLong(key));
                    return;
                }
                if (which == 4 && (m == 0 || m == 2)) {
                    enterSelection(key);
                    return;
                }
                if (which == 4 && m == 1) {
                    Toast.makeText(MainActivity.this, "Select items in Albums or Songs", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (which == 3) {
                    if (m == 0) resolveDocsFor("akey=?", new String[]{key}, GROUP_ORDER, MainActivity.this::showPlaylistPicker);
                    else if (m == 1) resolveDocsFor("pa=? COLLATE NOCASE", new String[]{key}, GROUP_ORDER, MainActivity.this::showPlaylistPicker);
                    else resolveDocsFor("_id=?", new String[]{key}, "_id", MainActivity.this::showPlaylistPicker);
                    return;
                }
                if (m == 0) playSql("akey=?", new String[]{key}, GROUP_ORDER, which, 0);
                else if (m == 1) playSql("pa=? COLLATE NOCASE", new String[]{key}, GROUP_ORDER, which, 0);
                else playSql("_id=?", new String[]{key}, "_id", which, 0);
            }
        }).show();
    }

    // ------------------------------------------------------------------ multi-select

    void enterSelection(String initialKey) {
        selecting = true;
        selectedKeys.clear();
        if (initialKey != null) selectedKeys.add(initialKey);
        updateSelectionUi();
        adapter.notifyDataSetChanged();
        list.setCb(null);
        updateBack();
    }

    void exitSelection() {
        if (!selecting) return;
        selecting = false;
        selectedKeys.clear();
        updateSelectionUi();
        adapter.notifyDataSetChanged();
        if (mode == 3 && fPlaylistId > 0 && query.trim().isEmpty()) {
            list.setCb(playlistDragCb);
        }
        updateBack();
    }

    void toggleSelection(String key) {
        if (selectedKeys.contains(key)) selectedKeys.remove(key);
        else selectedKeys.add(key);
        if (selectedKeys.isEmpty()) exitSelection();
        else {
            updateSelectionUi();
            adapter.notifyDataSetChanged();
        }
    }

    void selectAllVisible() {
        Cursor c = adapter.c;
        if (c == null) return;
        selectedKeys.clear();
        if (c.moveToFirst()) {
            do {
                selectedKeys.add(rowSelectionKey(c, adapter.m));
            } while (c.moveToNext());
        }
        updateSelectionUi();
        adapter.notifyDataSetChanged();
    }

    String rowSelectionKey(Cursor c, int viewMode) {
        return viewMode == 0 ? c.getString(0) : Long.toString(c.getLong(0));
    }

    void updateSelectionUi() {
        if (selectBarHost == null) return;
        selectBarHost.setVisibility(selecting ? View.VISIBLE : View.GONE);
        if (selecting) {
            selectCountTv.setText(selectedKeys.size() + " selected");
        }
    }

    void collectSelectedTracks(final int action) {
        // action: 0=play, 1=playNext, 2=addToQueue, 3=addToPlaylist, 4=exportM3u
        if (selectedKeys.isEmpty() || tree == null) return;
        final ArrayList<String> keys = new ArrayList<>(selectedKeys);
        final int viewMode = adapter.m;
        ex.execute(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Player.Track> tracks = new ArrayList<>();
                final ArrayList<String> docs = new ArrayList<>();
                StringBuilder ph = new StringBuilder();
                for (int i = 0; i < keys.size(); i++) {
                    if (i > 0) ph.append(',');
                    ph.append('?');
                }
                String col = viewMode == 0 ? "akey" : "_id";
                String order = viewMode == 0 ? GROUP_ORDER : "_id";
                Cursor c = db.rawQuery("SELECT doc,title,artist,album,akey,dur,lrc_doc FROM songs WHERE " + col
                        + " IN (" + ph + ") ORDER BY " + order, keys.toArray(new String[0]));
                try {
                    while (c.moveToNext()) {
                        Player.Track t = trackFromCursor(c, 0, 1, 2, 3, 4, 5, 6);
                        if (t != null) {
                            tracks.add(t);
                            docs.add(t.doc);
                        }
                    }
                } finally {
                    c.close();
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        exitSelection();
                        if (action == 3) {
                            showPlaylistPicker(docs);
                        } else if (action == 4) {
                            requestCreateM3u("selection", -1, tracks);
                        } else {
                            deliver(tracks, action, 0);
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ sleep timer dialog

    void showSleepTimerDialog() {
        ArrayList<String> items = new ArrayList<>();
        items.add("End of current song" + (SleepTimer.afterTrack ? " \u2713" : ""));
        for (int min : SleepTimer.PRESETS) {
            boolean active = !SleepTimer.afterTrack && SleepTimer.deadlineElapsedMs > 0 && SleepTimer.chosenMinutes == min;
            items.add(min + " minutes" + (active ? " \u2713" : ""));
        }
        items.add("Custom minutes\u2026");
        items.add("30s gradual fade-out: " + (SleepTimer.fadeOutEnabled ? "ON" : "OFF"));
        if (SleepTimer.isActive()) items.add("Turn off timer");

        String countdown = SleepTimer.statusText();
        String title = countdown == null ? "Sleep timer" : "Sleep timer (" + countdown + ")";
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(items.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            SleepTimer.startAfterTrack();
                        } else if (which <= SleepTimer.PRESETS.length) {
                            SleepTimer.startMinutes(SleepTimer.PRESETS[which - 1]);
                        } else if (which == SleepTimer.PRESETS.length + 1) {
                            showCustomSleepDialog();
                        } else if (which == SleepTimer.PRESETS.length + 2) {
                            SleepTimer.fadeOutEnabled = !SleepTimer.fadeOutEnabled;
                            prefs.edit().putBoolean("sleepFade", SleepTimer.fadeOutEnabled).apply();
                            Toast.makeText(MainActivity.this,
                                    "30s fade-out " + (SleepTimer.fadeOutEnabled ? "enabled" : "disabled"),
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            SleepTimer.cancel();
                        }
                        updatePlayerUi();
                    }
                })
                .show();
    }

    void showCustomSleepDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(14), dp(20), dp(6));
        final TextView valTv = tv(18, ACC, true);
        valTv.setGravity(Gravity.CENTER_HORIZONTAL);
        valTv.setText("20 minutes");
        box.addView(valTv);
        final SeekBar sb = new SeekBar(this);
        sb.setMax(SleepTimer.MAX_CUSTOM - SleepTimer.MIN_CUSTOM);
        sb.setProgress(19);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                valTv.setText((progress + SleepTimer.MIN_CUSTOM) + " minutes");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        box.addView(sb);
        new AlertDialog.Builder(this)
                .setTitle("Custom sleep timer")
                .setView(box)
                .setPositiveButton("Start", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        SleepTimer.startMinutes(sb.getProgress() + SleepTimer.MIN_CUSTOM);
                        updatePlayerUi();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ------------------------------------------------------------------ live player + lyrics

    void ensureLyricsLoaded(final Player.Track t) {
        if (t == null) {
            lyricsLoadedUri = null;
            curLyrics = Lyrics.Result.EMPTY;
            if (lyricsView != null) lyricsView.setLyrics(Lyrics.Result.EMPTY);
            return;
        }
        if (t.uri.equals(lyricsLoadedUri)) return;
        lyricsLoadedUri = t.uri;
        Lyrics.Result hit = Lyrics.cached(t.uri);
        if (hit != null) {
            curLyrics = hit;
            if (lyricsView != null) lyricsView.setLyrics(hit);
            return;
        }
        curLyrics = Lyrics.Result.EMPTY;
        if (lyricsView != null) lyricsView.setLyrics(Lyrics.Result.EMPTY);
        final String targetUri = t.uri;
        final String lrcUri = t.lrcUri;
        lyricsEx.execute(new Runnable() {
            @Override
            public void run() {
                final Lyrics.Result loaded = Lyrics.load(MainActivity.this, targetUri, lrcUri);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!targetUri.equals(lyricsLoadedUri) || isDestroyed()) return;
                        curLyrics = loaded;
                        if (lyricsView != null) {
                            lyricsView.setLyrics(loaded);
                            lyricsView.updatePlayback(Player.position(), !Player.paused);
                        }
                        updateLyricPreviewText(Player.position(), Player.cur());
                    }
                });
            }
        });
    }

    void updateLyricPreviewText(long posMs, Player.Track t) {
        if (t == null) return;
        String lyricLine = Lyrics.activePreview(curLyrics, posMs);
        if (lyricLine != null && !lyricLine.isEmpty()) {
            miniSub.setText("\u266A " + lyricLine);
            miniSub.setTextColor(ACC);
            if (pLyricPreview != null) {
                pLyricPreview.setText("\u266A " + lyricLine);
                pLyricPreview.setTextColor(ACC);
                pLyricPreview.setVisibility(playerLyricsTab ? View.GONE : View.VISIBLE);
            }
        } else {
            miniSub.setText(t.artist);
            miniSub.setTextColor(DIM);
            if (pLyricPreview != null) {
                pLyricPreview.setVisibility(View.GONE);
            }
        }
    }

    final Runnable uiRun = new Runnable() {
        @Override
        public void run() {
            updatePlayerUi();
        }
    };

    void updatePlayerUi() {
        if (mini == null) return;
        Player.Track t = Player.cur();
        boolean on = t != null;
        mini.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) {
            ensureLyricsLoaded(t);
            miniTitle.setText(t.title);
            miniToggleBtn.setType(Player.paused ? IconView.PLAY : IconView.PAUSE);
            String k = t.akey == null ? "" : t.akey;
            if (!k.equals(miniKey)) {
                miniKey = k;
                ArtCache.load(miniArt, t.akey);
            }
            if (pArt != null && !t.uri.equals(heroArtKey)) {
                heroArtKey = t.uri;
                ArtCache.loadHero(this, pArt, t.uri, t.akey);
            }
            if (pTitle != null) {
                pTitle.setText(t.title);
                pSub.setText(t.artist + (t.album.isEmpty() ? "" : " \u00B7 " + t.album));
            }
            if (pPlayPauseBtn != null) {
                pPlayPauseBtn.setType(Player.paused ? IconView.PLAY : IconView.PAUSE);
            }
            if (pShuffleBtn != null) {
                pShuffleBtn.setColor(Player.shuffle ? ACC : IconView.ICON);
            }
            if (pRepeatBtn != null) {
                pRepeatBtn.setType(Player.repeat == Player.REPEAT_ONE ? IconView.REPEAT_ONE : IconView.REPEAT);
                pRepeatBtn.setColor(Player.repeat == Player.REPEAT_OFF ? IconView.ICON : ACC);
            }
            if (sleepBadgeTv != null && pSleepBtn != null) {
                String st = SleepTimer.statusText();
                pSleepBtn.setColor(st != null ? ACC : IconView.ICON);
                if (st != null) {
                    sleepBadgeTv.setText(st);
                    sleepBadgeTv.setTextColor(ACC);
                    sleepBadgeTv.setVisibility(View.VISIBLE);
                } else {
                    sleepBadgeTv.setVisibility(View.GONE);
                }
            }
            updateLyricPreviewText(Player.position(), t);
            if (!progTicking) {
                progTicking = true;
                h.post(progRun);
            }
        } else {
            miniKey = null;
            heroArtKey = null;
            lyricsLoadedUri = null;
            curLyrics = Lyrics.Result.EMPTY;
        }
        if (queueOpen) {
            if (!on) {
                closeQueue();
            } else {
                qCount.setText(plural(Player.queue.size(), "song", "songs"));
                if (qTrackPos != null) {
                    qTrackPos.setText((Player.index + 1) + " / " + Player.queue.size());
                }
                qAdapter.notifyDataSetChanged();
                syncPlayerTabPills();
            }
        }
    }

    final Runnable progRun = new Runnable() {
        @Override
        public void run() {
            Player.Track t = Player.cur();
            if (t == null || !started) {
                progTicking = false;
                return;
            }
            int p = Player.position(), d = Player.duration();
            float f = d > 0 ? p / (float) d : 0f;
            miniProg.set(f);
            updateLyricPreviewText(p, t);
            if (queueOpen) {
                if (!pSeek.isDragging()) {
                    pSeek.setValue(f);
                    updateTimeLabels(p, d);
                }
                if (lyricsView != null && playerLyricsTab) {
                    lyricsView.updatePlayback(p, !Player.paused);
                }
                if (sleepBadgeTv != null) {
                    String st = SleepTimer.statusText();
                    if (st != null) sleepBadgeTv.setText(st);
                }
            }
            h.postDelayed(this, queueOpen && playerLyricsTab && !Player.paused ? 150L : 400L);
        }
    };

    void updateTimeLabels(int p, int d) {
        if (qTimeLeft == null || qTimeRight == null) return;
        qTimeLeft.setText(clock(p));
        if (showTotalDuration || d <= 0) {
            qTimeRight.setText(clock(d));
        } else {
            qTimeRight.setText("-" + clock(Math.max(0, d - p)));
        }
    }

    void syncPlayerTabPills() {
        if (tabQueueBtn == null || tabLyricsBtn == null) return;
        qList.setVisibility(playerLyricsTab ? View.GONE : View.VISIBLE);
        lyricsView.setVisibility(playerLyricsTab ? View.VISIBLE : View.GONE);

        GradientDrawable qBg = new GradientDrawable();
        qBg.setCornerRadius(dp(14));
        qBg.setColor(!playerLyricsTab ? 0xFF263238 : 0x00000000);
        tabQueueBtn.setBackground(qBg);
        tabQueueBtn.setTextColor(!playerLyricsTab ? ACC : DIM);

        GradientDrawable lBg = new GradientDrawable();
        lBg.setCornerRadius(dp(14));
        lBg.setColor(playerLyricsTab ? 0xFF263238 : 0x00000000);
        tabLyricsBtn.setBackground(lBg);
        tabLyricsBtn.setTextColor(playerLyricsTab ? ACC : DIM);

        if (pLyricPreview != null) {
            updateLyricPreviewText(Player.position(), Player.cur());
        }
        if (playerLyricsTab && lyricsView != null) {
            lyricsView.updatePlayback(Player.position(), !Player.paused);
        }
    }

    void openQueue(boolean openLyrics) {
        if (Player.cur() == null) return;
        queueOpen = true;
        playerLyricsTab = openLyrics;
        queueView.setVisibility(View.VISIBLE);
        int p = Player.position(), d = Player.duration();
        if (pSeek != null) pSeek.setValue(d > 0 ? p / (float) d : 0f);
        updateTimeLabels(p, d);
        updatePlayerUi();
        updateVolumeSlider();
        if (!openLyrics) {
            qList.setSelection(Math.max(0, Player.index));
        }
        updateBack();
    }

    void closeQueue() {
        queueOpen = false;
        queueView.setVisibility(View.GONE);
        updateBack();
    }

    IconView ctl(String desc, int type, float scale, View.OnClickListener l) {
        IconView v = new IconView(this, desc, type).setScale(scale);
        v.setOnClickListener(l);
        return v;
    }

    final View.OnClickListener onPrev = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            Player.prev();
        }
    };
    final View.OnClickListener onToggle = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            Player.toggle();
        }
    };
    final View.OnClickListener onStop = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            Player.stop();
        }
    };
    final View.OnClickListener onNext = new View.OnClickListener() {
        @Override
        public void onClick(View v) {
            Player.next();
        }
    };

    LinearLayout buildMini() {
        mini = new LinearLayout(this);
        mini.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable mg = new GradientDrawable();
        mg.setColor(CARD);
        mg.setCornerRadius(dp(14));
        mini.setBackground(mg);
        mini.setVisibility(View.GONE);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(8), dp(4), dp(4));
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openQueue(false);
            }
        });
        miniArt = new ImageView(this);
        miniArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniArt.setBackgroundColor(0xFF2A2A2A);
        row.addView(miniArt, new LinearLayout.LayoutParams(dp(42), dp(42)));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        miniTitle = tv(14, FG, false);
        miniSub = tv(12, DIM, false);
        for (TextView t : new TextView[]{miniTitle, miniSub}) {
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(t);
        }
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        cl.leftMargin = dp(10);
        row.addView(col, cl);
        row.addView(ctl("Previous", IconView.PREV, 0.95f, onPrev), new LinearLayout.LayoutParams(dp(36), dp(38)));
        miniToggleBtn = ctl("Play or pause", IconView.PAUSE, 1.0f, onToggle);
        row.addView(miniToggleBtn, new LinearLayout.LayoutParams(dp(36), dp(38)));
        row.addView(ctl("Next", IconView.NEXT, 0.95f, onNext), new LinearLayout.LayoutParams(dp(36), dp(38)));
        row.addView(ctl("Stop", IconView.STOP, 0.85f, onStop), new LinearLayout.LayoutParams(dp(36), dp(38)));
        mini.addView(row);

        miniProg = new ProgressLine(this);
        LinearLayout.LayoutParams pl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2));
        pl.setMargins(dp(14), 0, dp(14), dp(7));
        mini.addView(miniProg, pl);
        return mini;
    }

    LinearLayout buildQueue() {
        queueView = new LinearLayout(this);
        queueView.setOrientation(LinearLayout.VERTICAL);
        queueView.setBackgroundColor(BG);
        queueView.setClickable(true);
        queueView.setVisibility(View.GONE);

        // ---- Header: Back | Queue/Lyrics pill | Sleep timer + countdown | Stop ----
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(6), dp(8), dp(4));
        head.addView(ctl("Close player", IconView.BACK, 1f, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeQueue();
            }
        }), new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable pBg = new GradientDrawable();
        pBg.setColor(CARD);
        pBg.setCornerRadius(dp(18));
        pill.setBackground(pBg);

        tabQueueBtn = tv(12, ACC, true);
        tabQueueBtn.setText("Queue");
        tabQueueBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        tabQueueBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playerLyricsTab = false;
                syncPlayerTabPills();
                qList.setSelection(Math.max(0, Player.index));
            }
        });
        tabLyricsBtn = tv(12, DIM, true);
        tabLyricsBtn.setText("Lyrics");
        tabLyricsBtn.setPadding(dp(14), dp(6), dp(14), dp(6));
        tabLyricsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playerLyricsTab = true;
                syncPlayerTabPills();
            }
        });
        pill.addView(tabQueueBtn);
        pill.addView(tabLyricsBtn);
        LinearLayout.LayoutParams pillLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pillLp.leftMargin = dp(4);
        head.addView(pill, pillLp);

        head.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        sleepBadgeTv = tv(11, ACC, true);
        sleepBadgeTv.setPadding(dp(4), 0, dp(2), 0);
        sleepBadgeTv.setVisibility(View.GONE);
        sleepBadgeTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSleepTimerDialog();
            }
        });
        head.addView(sleepBadgeTv);

        pSleepBtn = ctl("Sleep timer", IconView.SLEEP, 0.95f, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSleepTimerDialog();
            }
        });
        head.addView(pSleepBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        head.addView(ctl("Stop playback", IconView.STOP, 0.9f, onStop), new LinearLayout.LayoutParams(dp(40), dp(40)));
        queueView.addView(head);

        // ---- Now playing header card ----
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(16), dp(6), dp(16), dp(8));
        pArt = new ImageView(this);
        pArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pArt.setBackgroundColor(0xFF2A2A2A);
        hero.addView(pArt, new LinearLayout.LayoutParams(dp(64), dp(64)));

        LinearLayout heroCol = new LinearLayout(this);
        heroCol.setOrientation(LinearLayout.VERTICAL);
        pTitle = tv(16, FG, true);
        pSub = tv(13, DIM, false);
        pLyricPreview = tv(12, ACC, false);
        pLyricPreview.setPadding(0, dp(2), 0, 0);
        pLyricPreview.setVisibility(View.GONE);
        pLyricPreview.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playerLyricsTab = true;
                syncPlayerTabPills();
            }
        });
        for (TextView t : new TextView[]{pTitle, pSub, pLyricPreview}) {
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            heroCol.addView(t);
        }
        LinearLayout.LayoutParams hcl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        hcl.leftMargin = dp(12);
        hero.addView(heroCol, hcl);
        queueView.addView(hero);

        // ---- Middle body: Queue list <-> Full Lyrics view ----
        playerBody = new FrameLayout(this);

        LinearLayout qPane = new LinearLayout(this);
        qPane.setOrientation(LinearLayout.VERTICAL);
        LinearLayout qSubHead = new LinearLayout(this);
        qSubHead.setOrientation(LinearLayout.HORIZONTAL);
        qSubHead.setGravity(Gravity.CENTER_VERTICAL);
        qSubHead.setPadding(dp(16), dp(2), dp(12), dp(2));
        qCount = tv(12, DIM, false);
        qSubHead.addView(qCount, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView savePlBtn = tv(12, ACC, false);
        savePlBtn.setText("Save playlist");
        savePlBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
        savePlBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ArrayList<String> docs = new ArrayList<>();
                for (Player.Track tr : Player.queue) {
                    if (tr.doc != null) docs.add(tr.doc);
                }
                showPlaylistPicker(docs);
            }
        });
        qSubHead.addView(savePlBtn);
        TextView clearQBtn = tv(12, DIM, false);
        clearQBtn.setText("Clear next");
        clearQBtn.setPadding(dp(8), dp(6), dp(8), dp(6));
        clearQBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.clearUpcoming();
            }
        });
        qSubHead.addView(clearQBtn);
        qPane.addView(qSubHead);

        qList = new DragList(this);
        qList.setDivider(null);
        qList.setDividerHeight(0);
        qAdapter = new QAdapter();
        qList.setAdapter(qAdapter);
        qList.setCb(new DragList.Cb() {
            @Override
            public void onMove(int from, int to) {
                Player.move(from, to);
            }

            @Override
            public void onDrag(int pos) {
                dragPos = pos;
                qAdapter.notifyDataSetChanged();
            }
        });
        qList.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Player.jump(pos);
            }
        });
        qPane.addView(qList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        playerBody.addView(qPane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        lyricsView = new LyricsView(this);
        lyricsView.setVisibility(View.GONE);
        lyricsView.setSeekListener(new LyricsView.SeekListener() {
            @Override
            public void onSeekToLine(long timeMs) {
                Player.seekTo((int) timeMs);
                if (Player.paused) Player.resume();
            }
        });
        playerBody.addView(lyricsView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        queueView.addView(playerBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // ---- Bottom Deck: Scrubber -> Times -> Transport -> Player Volume Bar IN LAST ----
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(20), dp(6), dp(20), dp(12));

        pSeek = new SeekCapsule(this, ACC, 0xFF37474F);
        pSeek.setListener(new SeekCapsule.Listener() {
            @Override
            public void onChanged(float fraction, boolean fromUser) {
                if (fromUser) {
                    int d = Player.duration();
                    updateTimeLabels(Math.round(d * fraction), d);
                }
            }

            @Override
            public void onStartTracking() {
            }

            @Override
            public void onStopTracking(float fraction) {
                int d = Player.duration();
                if (d > 0) Player.seekTo(Math.round(d * fraction));
            }
        });
        bottom.addView(pSeek, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)));

        LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        times.setGravity(Gravity.CENTER_VERTICAL);
        qTimeLeft = tv(11, DIM, false);
        qTrackPos = tv(11, DIM, false);
        qTrackPos.setGravity(Gravity.CENTER);
        qTimeRight = tv(11, DIM, false);
        qTimeRight.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTotalDuration = !showTotalDuration;
                prefs.edit().putBoolean("showTotalDur", showTotalDuration).apply();
                updateTimeLabels(Player.position(), Player.duration());
            }
        });
        times.addView(qTimeLeft, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        times.addView(qTrackPos, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        qTimeRight.setGravity(Gravity.END);
        times.addView(qTimeRight, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bottom.addView(times, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Transport: Shuffle | Prev | Play/Pause | Next | Repeat
        LinearLayout ctr = new LinearLayout(this);
        ctr.setOrientation(LinearLayout.HORIZONTAL);
        ctr.setGravity(Gravity.CENTER);
        ctr.setPadding(0, dp(4), 0, dp(4));
        pShuffleBtn = ctl("Shuffle", IconView.SHUFFLE, 1.0f, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.toggleShuffle();
            }
        });
        ctr.addView(pShuffleBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        ctr.addView(ctl("Previous", IconView.PREV, 1.3f, onPrev), new LinearLayout.LayoutParams(dp(56), dp(52)));

        pPlayPauseBtn = ctl("Play or pause", IconView.PAUSE, 1.55f, onToggle);
        pPlayPauseBtn.setColor(FG);
        GradientDrawable playBg = new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL);
        playBg.setColor(CARD);
        pPlayPauseBtn.setBackground(playBg);
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(dp(58), dp(58));
        ppLp.setMargins(dp(10), 0, dp(10), 0);
        ctr.addView(pPlayPauseBtn, ppLp);

        ctr.addView(ctl("Next", IconView.NEXT, 1.3f, onNext), new LinearLayout.LayoutParams(dp(56), dp(52)));
        pRepeatBtn = ctl("Repeat", IconView.REPEAT, 1.0f, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Player.cycleRepeat();
            }
        });
        ctr.addView(pRepeatBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));
        bottom.addView(ctr);

        // Volume Bar IN LAST (matches juni-font VolumeRow: low speaker | capsule slider | high speaker)
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.setPadding(0, dp(4), 0, 0);
        volRow.addView(new IconView(this, "Volume down", IconView.VOL_LOW).setScale(0.8f).decorative(),
                new LinearLayout.LayoutParams(dp(26), dp(28)));

        pVolume = new SeekCapsule(this, 0xFFE0E0E0, 0xFF37474F);
        pVolume.setListener(new SeekCapsule.Listener() {
            @Override
            public void onChanged(float fraction, boolean fromUser) {
                if (fromUser) setSystemVolumeFraction(fraction);
            }

            @Override
            public void onStartTracking() {
            }

            @Override
            public void onStopTracking(float fraction) {
                setSystemVolumeFraction(fraction);
            }
        });
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, dp(24), 1);
        vlp.setMargins(dp(8), 0, dp(8), 0);
        volRow.addView(pVolume, vlp);

        volRow.addView(new IconView(this, "Volume up", IconView.VOL_HIGH).setScale(0.8f).decorative(),
                new LinearLayout.LayoutParams(dp(26), dp(28)));
        bottom.addView(volRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        queueView.addView(bottom);
        return queueView;
    }

    // ------------------------------------------------------------------ formatting

    static String fmtDur(long ms) {
        if (ms <= 0) return "";
        long s = ms / 1000;
        return String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    static String fmtTotal(long ms) {
        long mins = ms / 60000, hrs = mins / 60, days = hrs / 24;
        if (days > 0) return days + "d " + (hrs % 24) + "h";
        if (hrs > 0) return hrs + "h " + String.format(Locale.US, "%02d", mins % 60) + "m";
        return mins + "m";
    }

    static String fmtSize(long b) {
        if (b >= (1L << 30)) return String.format(Locale.US, "%.2f GB", b / 1073741824.0);
        if (b >= (1L << 20)) return String.format(Locale.US, "%.1f MB", b / 1048576.0);
        return (b / 1024) + " KB";
    }

    static String plural(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    // ------------------------------------------------------------------ UI

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    TextView tv(float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView batchBtn(String label, final View.OnClickListener l) {
        TextView b = tv(12, ACC, true);
        b.setText(label);
        b.setPadding(dp(10), dp(8), dp(10), dp(8));
        b.setOnClickListener(l);
        return b;
    }

    void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        final FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(BG);
        frame.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            @SuppressWarnings("deprecation")
            public WindowInsets onApplyWindowInsets(View v, WindowInsets in) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                    v.setPadding(i.left, i.top, i.right, i.bottom);
                    return WindowInsets.CONSUMED;
                }
                v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                        in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
                return in.consumeSystemWindowInsets();
            }
        });

        // top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(16), dp(8), dp(12), dp(4));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        TextView title = tv(20, FG, true);
        title.setText("mus");
        statsTv = tv(12, DIM, false);
        statsTv.setText(" ");
        statsTv.setPadding(0, dp(2), 0, dp(2));
        statsTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showStats();
            }
        });
        titles.addView(title);
        titles.addView(statsTv);
        top.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        IconView folderBtn = new IconView(this, "Choose music folder", IconView.FOLDER);
        folderBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickFolder();
            }
        });
        top.addView(folderBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));

        refresh = new RefreshView(this);
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startScan();
            }
        });
        top.addView(refresh, new LinearLayout.LayoutParams(dp(44), dp(44)));
        root.addView(top);

        // tabs (tap active tab -> scroll smoothly to top)
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            TextView t = tv(12, DIM, true);
            t.setText(TABS[i]);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(10), 0, dp(10));
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (mode == idx) {
                        if (fPlaylistId > 0 || fArtist != null || fAlbum != null) {
                            clearFilters();
                        } else {
                            list.smoothScrollToPosition(0);
                        }
                        return;
                    }
                    if (fAlbum != null && (idx == 0 || idx == 1 || idx == 3)) {
                        fAlbum = null;
                        fAlbumName = null;
                    }
                    if (fPlaylistId > 0 && idx != 3) {
                        fPlaylistId = -1;
                        fPlaylistName = null;
                    }
                    if (idx == 2 && fAlbum == null && sortIdx[2] == 2 && !navStack.isEmpty()) {
                        sortIdx[2] = 0;
                    }
                    exitSelection();
                    mode = idx;
                    pendPos = 0;
                    pendOff = 0;
                    refreshUi();
                    reload();
                }
            });
            tabs[i] = t;
            tabRow.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        root.addView(tabRow);

        // multi-select batch action bar
        selectBarHost = new LinearLayout(this);
        selectBarHost.setOrientation(LinearLayout.HORIZONTAL);
        selectBarHost.setGravity(Gravity.CENTER_VERTICAL);
        selectBarHost.setBackgroundColor(CARD);
        selectBarHost.setPadding(dp(14), dp(4), dp(8), dp(4));
        selectBarHost.setVisibility(View.GONE);
        selectCountTv = tv(13, FG, true);
        selectBarHost.addView(selectCountTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        selectBarHost.addView(batchBtn("Play", v -> collectSelectedTracks(0)));
        selectBarHost.addView(batchBtn("Queue", v -> collectSelectedTracks(2)));
        selectBarHost.addView(batchBtn("+ List", v -> collectSelectedTracks(3)));
        selectBarHost.addView(batchBtn("All", v -> selectAllVisible()));
        selectBarHost.addView(ctl("Cancel selection", IconView.CLOSE, 0.8f, v -> exitSelection()),
                new LinearLayout.LayoutParams(dp(34), dp(34)));
        root.addView(selectBarHost);

        // active filter chip
        chip = tv(13, FG, false);
        chip.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(0xFF263238);
        cg.setCornerRadius(dp(16));
        chip.setBackground(cg);
        chip.setSingleLine(true);
        chip.setEllipsize(TextUtils.TruncateAt.END);
        chip.setVisibility(View.GONE);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!navStack.isEmpty()) {
                    Nav first = navStack.get(0);
                    navStack.clear();
                    restore(first);
                    updateBack();
                } else {
                    clearFilters();
                }
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(dp(16), dp(6), dp(16), 0);
        root.addView(chip, clp);

        // playlist quick actions row (visible on PLAYLISTS root)
        plActionRow = new LinearLayout(this);
        plActionRow.setOrientation(LinearLayout.HORIZONTAL);
        plActionRow.setGravity(Gravity.CENTER_VERTICAL);
        plActionRow.setPadding(dp(16), dp(4), dp(16), dp(2));
        plActionRow.setVisibility(View.GONE);
        TextView newPlBtn = tv(13, ACC, true);
        newPlBtn.setText("+ New playlist");
        newPlBtn.setPadding(0, dp(8), dp(16), dp(8));
        newPlBtn.setOnClickListener(v -> showCreatePlaylistDialog(null));
        plActionRow.addView(newPlBtn);
        TextView impPlBtn = tv(13, DIM, false);
        impPlBtn.setText("Import .m3u");
        impPlBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        impPlBtn.setOnClickListener(v -> requestOpenM3u());
        plActionRow.addView(impPlBtn);
        root.addView(plActionRow);

        // count + Play all + Sort row
        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.HORIZONTAL);
        info.setGravity(Gravity.CENTER_VERTICAL);
        info.setPadding(dp(16), 0, dp(8), 0);
        countTv = tv(12, DIM, false);
        info.addView(countTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        playTv = tv(13, ACC, false);
        playTv.setText("Play all");
        playTv.setPadding(dp(8), dp(10), dp(8), dp(10));
        playTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                playShown();
            }
        });
        info.addView(playTv);
        sortTv = tv(13, ACC, false);
        sortTv.setPadding(dp(8), dp(10), dp(8), dp(10));
        sortTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mode == 3 && fPlaylistId > 0) {
                    requestCreateM3u(fPlaylistName, fPlaylistId, null);
                    return;
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Sort by")
                        .setSingleChoiceItems(SORT_NAMES[mode], sortIdx[mode], new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                sortIdx[mode] = which;
                                d.dismiss();
                                pendPos = 0;
                                pendOff = 0;
                                updateInfo();
                                reload();
                            }
                        }).show();
            }
        });
        info.addView(sortTv);
        root.addView(info);

        // list (DragList supports normal scrolling + playlist reorder when drilled into a playlist)
        FrameLayout body = new FrameLayout(this);
        list = new DragList(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setFastScrollEnabled(true);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                Cursor c = adapter.c;
                if (c == null || !c.moveToPosition(pos)) return;
                int vm = adapter.m;
                if (selecting) {
                    toggleSelection(rowSelectionKey(c, vm));
                    return;
                }
                if (vm == 0) {
                    navStack.add(snapshot());
                    fAlbum = c.getString(0);
                    fAlbumName = c.getString(1);
                    mode = 2;
                    sortIdx[2] = 2;
                    pendPos = 0;
                    pendOff = 0;
                    updateBack();
                    refreshUi();
                    reload();
                } else if (vm == 1) {
                    navStack.add(snapshot());
                    fArtist = c.getString(0);
                    fAlbum = null;
                    fAlbumName = null;
                    mode = 0;
                    pendPos = 0;
                    pendOff = 0;
                    updateBack();
                    refreshUi();
                    reload();
                } else if (vm == 3) {
                    navStack.add(snapshot());
                    fPlaylistId = c.getLong(0);
                    fPlaylistName = c.getString(1);
                    pendPos = 0;
                    pendOff = 0;
                    updateBack();
                    refreshUi();
                    reload();
                } else if (vm == 4) {
                    if (query.trim().isEmpty()) playPlaylist(fPlaylistId, 0, pos);
                    else playSql("_id=?", new String[]{Long.toString(c.getLong(0))}, "_id", 0, 0);
                } else {
                    playSql("_id=?", new String[]{Long.toString(c.getLong(0))}, "_id", 0, 0);
                }
            }
        });
        list.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                Cursor c = adapter.c;
                if (c == null || !c.moveToPosition(pos)) return true;
                int vm = adapter.m;
                if (selecting) {
                    toggleSelection(rowSelectionKey(c, vm));
                    return true;
                }
                if (vm == 0) showPlayMenu(0, c.getString(0), c.getString(1), -1);
                else if (vm == 1) showPlayMenu(1, c.getString(0), c.getString(0), -1);
                else if (vm == 3) showPlayMenu(3, Long.toString(c.getLong(0)), c.getString(1), -1);
                else if (vm == 4) showPlayMenu(4, Long.toString(c.getLong(0)), c.getString(1), c.getLong(9));
                else showPlayMenu(2, Long.toString(c.getLong(0)), c.getString(1), -1);
                return true;
            }
        });
        body.addView(list, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        empty = tv(15, DIM, false);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(32), dp(32), dp(32), dp(32));
        empty.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (tree == null) pickFolder();
                else if (mode == 3 && fPlaylistId <= 0) showCreatePlaylistDialog(null);
            }
        });
        body.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        list.setEmptyView(empty);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(dp(12), dp(6), dp(12), 0);
        root.addView(buildMini(), mlp);

        // search bar at the bottom
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable sg = new GradientDrawable();
        sg.setColor(CARD);
        sg.setCornerRadius(dp(24));
        bar.setBackground(sg);
        search = new EditText(this);
        search.setHint("Search songs, artists, albums");
        search.setHintTextColor(DIM);
        search.setTextColor(FG);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        search.setSingleLine(true);
        search.setBackground(null);
        search.setPadding(dp(18), dp(12), dp(8), dp(12));
        search.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s.toString();
                pendPos = 0;
                pendOff = 0;
                clearBtn.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
                h.removeCallbacks(reloadRun);
                h.postDelayed(reloadRun, 180);
            }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
                return true;
            }
        });
        bar.addView(search, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        clearBtn = tv(18, DIM, false);
        clearBtn.setText("\u2715");
        clearBtn.setGravity(Gravity.CENTER);
        clearBtn.setVisibility(View.GONE);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                search.setText("");
            }
        });
        bar.addView(clearBtn, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(dp(12), dp(6), dp(12), dp(10));
        root.addView(bar, blp);

        frame.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(buildQueue(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(frame);
    }

    final Runnable reloadRun = new Runnable() {
        @Override
        public void run() {
            reload();
        }
    };

    void refreshUi() {
        for (int i = 0; i < 4; i++) {
            tabs[i].setTextColor(i == mode ? ACC : DIM);
            tabs[i].setPaintFlags(i == mode ? tabs[i].getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG
                    : tabs[i].getPaintFlags() & ~Paint.UNDERLINE_TEXT_FLAG);
        }
        plActionRow.setVisibility(mode == 3 && fPlaylistId <= 0 ? View.VISIBLE : View.GONE);
        updateInfo();
    }

    void updateInfo() {
        boolean plRoot = mode == 3 && fPlaylistId <= 0;
        boolean plDetail = mode == 3 && fPlaylistId > 0;
        playTv.setVisibility(plRoot ? View.GONE : View.VISIBLE);
        if (plDetail) {
            sortTv.setText("Export .m3u");
        } else {
            sortTv.setText("Sort: " + SORT_NAMES[mode][sortIdx[mode]] + " \u25BE");
        }
        if (fArtist != null || fAlbum != null || plDetail) {
            String t = "";
            if (plDetail) {
                t = fPlaylistName == null ? "Playlist" : fPlaylistName;
            } else {
                if (fArtist != null) t += fArtist;
                if (fAlbum != null) t += (t.isEmpty() ? "" : "  \u203A  ") + fAlbumName;
            }
            chip.setText(t + "  \u2715");
            chip.setVisibility(View.VISIBLE);
        } else {
            chip.setVisibility(View.GONE);
        }
        int n = adapter.getCount();
        countTv.setText(nf.format(n) + " " + (plDetail ? "songs" : UNIT[mode]));
        if (tree == null && mode != 3) {
            empty.setText("Tap here (or the folder icon) to choose your music folder");
        } else if (plRoot) {
            empty.setText("No playlists yet.\nTap here to create one or long-press any album/song.");
        } else if (plDetail) {
            empty.setText("This playlist is empty.\nLong-press songs or albums to add them here.");
        } else if (LibScanner.running() && n == 0) {
            LibScanner s = LibScanner.cur;
            empty.setText("Scanning\u2026 " + (s == null ? 0 : s.found) + " files found");
        } else if (!query.trim().isEmpty() || fArtist != null || fAlbum != null) {
            empty.setText("No results");
        } else {
            empty.setText("No music found.\nTap the refresh icon to scan again.");
        }
    }

    // ------------------------------------------------------------------ adapter

    static final class Holder {
        ImageView img;
        TextView t1, t2, r;
        IconView drag, rm;
    }

    final class Adapter extends BaseAdapter {
        Cursor c;
        int m;

        void swap(Cursor n, int mode) {
            Cursor o = c;
            c = n;
            m = mode;
            notifyDataSetChanged();
            if (o != null) o.close();
        }

        @Override
        public int getCount() {
            return c == null ? 0 : c.getCount();
        }

        @Override
        public Object getItem(int p) {
            return null;
        }

        @Override
        public long getItemId(int p) {
            return p;
        }

        @Override
        public View getView(int p, View v, ViewGroup parent) {
            Holder hd;
            if (v == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(6), dp(12), dp(6));
                hd = new Holder();
                hd.img = new ImageView(MainActivity.this);
                hd.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                hd.img.setBackgroundColor(0xFF2A2A2A);
                row.addView(hd.img, new LinearLayout.LayoutParams(dp(52), dp(52)));
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                hd.t1 = tv(16, FG, false);
                hd.t2 = tv(13, DIM, false);
                for (TextView t : new TextView[]{hd.t1, hd.t2}) {
                    t.setSingleLine(true);
                    t.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(t);
                }
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                cl.leftMargin = dp(12);
                row.addView(col, cl);
                hd.r = tv(12, DIM, false);
                LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rl.leftMargin = dp(8);
                row.addView(hd.r, rl);
                hd.rm = new IconView(MainActivity.this, "Remove", IconView.CLOSE).setScale(0.75f);
                hd.rm.setVisibility(View.GONE);
                row.addView(hd.rm, new LinearLayout.LayoutParams(dp(34), dp(38)));
                hd.drag = new IconView(MainActivity.this, "Drag to reorder", IconView.DRAG).decorative();
                hd.drag.setVisibility(View.GONE);
                row.addView(hd.drag, new LinearLayout.LayoutParams(dp(36), dp(38)));
                row.setTag(hd);
                v = row;
            } else {
                hd = (Holder) v.getTag();
            }
            if (c == null || !c.moveToPosition(p)) return v;

            boolean isSel = selecting && selectedKeys.contains(rowSelectionKey(c, m));
            v.setBackgroundColor(isSel ? 0xFF1F2D35 : 0);

            if (m == 0) {
                hd.rm.setVisibility(View.GONE);
                hd.drag.setVisibility(View.GONE);
                hd.r.setVisibility(View.VISIBLE);
                hd.t1.setText(c.getString(1));
                String y = c.getInt(4) > 0 ? " \u00B7 " + c.getInt(4) : "";
                hd.t2.setText(c.getString(2) + " \u00B7 " + plural(c.getLong(3), "song", "songs") + y);
                hd.r.setText(fmtTotal(c.getLong(5)));
                ArtCache.load(hd.img, c.getString(0));
            } else if (m == 1) {
                hd.rm.setVisibility(View.GONE);
                hd.drag.setVisibility(View.GONE);
                hd.r.setVisibility(View.VISIBLE);
                hd.t1.setText(c.getString(0));
                hd.t2.setText(plural(c.getLong(2), "album", "albums") + " \u00B7 " + plural(c.getLong(1), "song", "songs"));
                hd.r.setText(fmtTotal(c.getLong(3)));
                ArtCache.load(hd.img, c.getString(4));
            } else if (m == 3) {
                hd.rm.setVisibility(View.GONE);
                hd.drag.setVisibility(View.GONE);
                hd.r.setVisibility(View.VISIBLE);
                hd.t1.setText(c.getString(1));
                hd.t2.setText(plural(c.getLong(2), "song", "songs"));
                hd.r.setText(fmtTotal(c.getLong(3)));
                ArtCache.load(hd.img, c.getString(4));
            } else if (m == 4) {
                hd.r.setVisibility(View.GONE);
                final long psRowId = c.getLong(9);
                boolean canEdit = query.trim().isEmpty() && !selecting;
                hd.rm.setVisibility(canEdit ? View.VISIBLE : View.GONE);
                hd.drag.setVisibility(canEdit ? View.VISIBLE : View.GONE);
                hd.rm.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View b) {
                        PlaylistStore.removeRow(db, fPlaylistId, psRowId);
                        reload();
                    }
                });
                hd.t1.setText(c.getString(1));
                hd.t2.setText(c.getString(2) + " \u00B7 " + fmtDur(c.getLong(4)));
                ArtCache.load(hd.img, c.getString(5));
            } else {
                hd.rm.setVisibility(View.GONE);
                hd.drag.setVisibility(View.GONE);
                hd.r.setVisibility(View.VISIBLE);
                int tr = c.getInt(6);
                hd.t1.setText((fAlbum != null && tr > 0 ? tr + ". " : "") + c.getString(1));
                hd.t2.setText(c.getString(2) + " \u00B7 " + c.getString(3));
                hd.r.setText(fmtDur(c.getLong(4)));
                ArtCache.load(hd.img, c.getString(5));
            }
            return v;
        }
    }

    // ------------------------------------------------------------------ queue adapter

    static final class QHolder {
        ImageView img;
        TextView t1, t2;
        IconView rm;
    }

    final class QAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return Player.queue.size();
        }

        @Override
        public Object getItem(int p) {
            return null;
        }

        @Override
        public long getItemId(int p) {
            return p;
        }

        @Override
        public View getView(final int p, View v, ViewGroup parent) {
            QHolder hd;
            if (v == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(6), dp(4), dp(6));
                hd = new QHolder();
                hd.img = new ImageView(MainActivity.this);
                hd.img.setScaleType(ImageView.ScaleType.CENTER_CROP);
                hd.img.setBackgroundColor(0xFF2A2A2A);
                row.addView(hd.img, new LinearLayout.LayoutParams(dp(44), dp(44)));
                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                hd.t1 = tv(15, FG, false);
                hd.t2 = tv(12, DIM, false);
                for (TextView t : new TextView[]{hd.t1, hd.t2}) {
                    t.setSingleLine(true);
                    t.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(t);
                }
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                cl.leftMargin = dp(12);
                row.addView(col, cl);
                hd.rm = new IconView(MainActivity.this, "Remove from queue", IconView.CLOSE).setScale(0.8f);
                hd.rm.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View b) {
                        Object t = b.getTag();
                        if (t instanceof Integer) Player.remove((Integer) t);
                    }
                });
                row.addView(hd.rm, new LinearLayout.LayoutParams(dp(36), dp(40)));
                row.addView(new IconView(MainActivity.this, "Drag to reorder", IconView.DRAG).decorative(),
                        new LinearLayout.LayoutParams(dp(40), dp(40)));
                row.setTag(hd);
                v = row;
            } else {
                hd = (QHolder) v.getTag();
            }
            Player.Track t = p < Player.queue.size() ? Player.queue.get(p) : null;
            if (t == null) return v;
            boolean now = p == Player.index;
            hd.t1.setText(t.title);
            hd.t1.setTextColor(now ? ACC : FG);
            hd.t2.setText(t.artist + (t.album.isEmpty() ? "" : " \u00B7 " + t.album));
            hd.rm.setTag(p);
            v.setBackgroundColor(p == dragPos ? 0xFF2A2A2A : 0);
            ArtCache.load(hd.img, t.akey);
            return v;
        }
    }
}
