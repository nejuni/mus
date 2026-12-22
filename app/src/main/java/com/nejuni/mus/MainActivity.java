package com.nejuni.mus;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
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
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.media.MediaExtractor;
import android.media.MediaFormat;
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
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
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
    static final int REQ_EXPORT_BACKUP = 4;
    static final int REQ_IMPORT_BACKUP = 5;
    static final long FAV_PID = PlaylistStore.FAV_PID;
    static final int PAGE_NOW = 0;
    static final int PAGE_QUEUE = 1;
    static final int PAGE_LYRICS = 2;
    static final int FAV_COLOR = 0xFFFF6B6B;

    // ---- app themes: switchable palette (applied in onCreate, before the UI is built) ----
    static int BG = 0xFF121212, FG = 0xFFEEEEEE, DIM = 0xFF9E9E9E, ACC = 0xFF4FC3F7, CARD = 0xFF1E1E1E;
    static int TRACK = 0xFF37474F, LINE = 0xFF3A3A3A, SEL = 0xFF263238, ROWSEL = 0xFF1F2D35, ARTBG = 0xFF242424, LYTINT = 0xFFFFFFFF;
    static final String[] TH_NAMES = {"Classic", "Warm Sepia", "Ink Blue", "Forest Moss", "Midnight Purple",
            "Rose Dusk", "Ocean Teal", "Slate", "AMOLED Black"};
    //                              bg          card        text        dim         accent      lyric text
    static final int[][] TH = {
            {0xFF121212, 0xFF1E1E1E, 0xFFEEEEEE, 0xFF9E9E9E, 0xFF4FC3F7, 0xFFFFFFFF},
            {0xFF1C1713, 0xFF2A231D, 0xFFEFE4D2, 0xFFA39382, 0xFFE0A96D, 0xFFF2E6D0},
            {0xFF0E1623, 0xFF172336, 0xFFDCE6F5, 0xFF8A9BB5, 0xFF6EA8FE, 0xFFD6E2F5},
            {0xFF101915, 0xFF1A2822, 0xFFDDEBE1, 0xFF8FA89A, 0xFF7BD389, 0xFFD8E8DC},
            {0xFF15111F, 0xFF211B30, 0xFFE6DFF5, 0xFF9A8FB5, 0xFFB794F6, 0xFFE3D9F7},
            {0xFF1D1417, 0xFF2B1D22, 0xFFF3E0E5, 0xFFA88C95, 0xFFF28BA8, 0xFFF5E1E7},
            {0xFF0F1A1C, 0xFF18282B, 0xFFD9ECEE, 0xFF86A3A7, 0xFF4DD0E1, 0xFFD4EAEC},
            {0xFF1A1D21, 0xFF262A30, 0xFFE1E5EA, 0xFF8D96A3, 0xFF7FB7BE, 0xFFE1E5EA},
            {0xFF000000, 0xFF111111, 0xFFE6E6E6, 0xFF8A8A8A, 0xFF4FC3F7, 0xFFF0F0F0},
    };
    static int themeIdx = 0;
    static boolean amoledBg = false;
    static int customAccent = 0; // 0 = theme default
    static final int[] ACCENT_SWATCHES = {
            0,
            0xFF4FC3F7,
            0xFF6EA8FE,
            0xFF7BD389,
            0xFFE0A96D,
            0xFFB794F6,
            0xFFF28BA8,
            0xFFFF7043,
            0xFFEEEEEE
    };

    static int mixColor(int a, int b, float t) {
        int r = Math.round(((a >> 16) & 255) * (1 - t) + ((b >> 16) & 255) * t);
        int g = Math.round(((a >> 8) & 255) * (1 - t) + ((b >> 8) & 255) * t);
        int bl = Math.round((a & 255) * (1 - t) + (b & 255) * t);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    static void applyTheme(int i) {
        themeIdx = Math.max(0, Math.min(TH.length - 1, i));
        int[] t = TH[themeIdx];
        BG = amoledBg ? 0xFF000000 : t[0];
        CARD = amoledBg ? 0xFF101010 : t[1];
        FG = t[2];
        DIM = t[3];
        ACC = customAccent != 0 ? (0xFF000000 | customAccent) : t[4];
        LYTINT = t[5];
        TRACK = mixColor(BG, FG, 0.22f);
        LINE = mixColor(BG, FG, 0.16f);
        SEL = mixColor(CARD, ACC, 0.16f);
        ROWSEL = mixColor(BG, ACC, 0.14f);
        ARTBG = mixColor(CARD, FG, 0.06f);
        IconView.ICON = mixColor(FG, DIM, 0.35f);
    }
    static final String[] TABS = {"ALBUMS", "ARTISTS", "SONGS", "PLAYLISTS", "FOLDERS"};
    static final int[] TAB_ORDER = {2, 0, 1, 3, 4};
    // one linear swipe sequence that matches the bottom dock exactly:
    // Queue | Player | Folders | Songs | Albums | Artists | Playlists (| Search button)
    // value = library tab index, or POS_QUEUE / POS_PLAYER for the two player-screen pages
    static final int POS_QUEUE = -2, POS_PLAYER = -1;
    static final int[] DOCK_ORDER = {POS_QUEUE, POS_PLAYER, 4, 2, 0, 1, 3};
    static final String[] UNIT = {"albums", "artists", "songs", "playlists", "folders"};

    static final String[][] SORT_NAMES = {
            {"Name A\u2013Z", "Artist A\u2013Z", "Year (newest)", "Year (oldest)", "Most songs", "Longest", "Recently added"},
            {"Name A\u2013Z", "Most songs", "Most albums", "Longest total"},
            {"Title A\u2013Z", "Artist A\u2013Z", "Album (track order)", "Longest", "Shortest", "Largest file", "Recently added", "Year (newest)"},
            {"Name A\u2013Z", "Newest", "Most songs", "Longest"},
            {"Name A\u2013Z", "Most songs", "Longest total"}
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
                    "dur DESC, p.name COLLATE NOCASE"},
            {"folder COLLATE NOCASE",
                    "COUNT(*) DESC, folder COLLATE NOCASE",
                    "SUM(dur) DESC"}
    };
    static final String GROUP_ORDER = "album COLLATE NOCASE, akey, track, title COLLATE NOCASE";

    SQLiteDatabase db;
    SharedPreferences prefs;
    AudioManager am;
    Uri tree;
    int mode = 0;
    final int[] sortIdx = new int[5];
    String fArtist, fAlbum, fAlbumName, fFolder, query = "";
    long fPlaylistId = -1;
    String fPlaylistName;
    int seq;

    static final class Nav {
        int mode, pos, off;
        int[] sorts;
        String artist, album, albumName, playlistName, folder;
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

    // Now Playing / Queue / Lyrics + Settings UI
    boolean started, queueOpen, settingsOpen, historyOpen, progTicking, showTotalDuration;
    boolean lyricsBlurEnabled = true;
    boolean keepLyricsAwake = true;
    View lyTopFade, lyBotFade;
    int playerPage = PAGE_NOW;
    int dragPos = -1;
    String heroArtKey, lyricsLoadedUri;
    Lyrics.Result curLyrics = Lyrics.Result.EMPTY;
    Player.Track undoTrack;
    int undoPos = -1;
    LinearLayout queueView, settingsView, historyView, plActionRow, selectBarHost, nowPane, qPane, lyricsPane, qUndoBar;
    LinearLayout settingsContent, historySummaryBox;
    android.widget.ListView historyList;
    int historyTab = 0; // 0 = Recent, 1 = Most played
    final ArrayList<ListeningStats.Entry> historyEntries = new ArrayList<>();
    BaseAdapter historyAdapter;
    TextView histTabRecent, histTabTop;
    FrameLayout playerBody;
    ImageView pArt, pStripArt;
    TextView playTv, qCount, qTimeLeft, qTimeRight, qTrackPos;
    TextView pPageTitle, pPageSub, pTitle, pArtist, pAlbum, pStripTitle, pStripSub, sleepBadgeTv, qUndoText;
    SeekCapsule pSeek, pVolume;
    View playerBottom;
    IconView pPlayPauseBtn, pShuffleBtn, pRepeatBtn, pSleepBtn,
            pFavBtn, pStripFavBtn, pQueueBtn, pLyricsBtn, pMoreBtn, pAddPlBtn, pEqBtn, pHistoryBtn;
    DragList qList, list;
    LyricsView lyricsView;
    QAdapter qAdapter;
    EditText qSearch;
    View qSearchBar;
    String qFilter = "";
    ScrollView qResultsScroll;
    LinearLayout qResults;
    int qHighlight = -1;
    Adapter adapter;
    boolean ticking, wasRunning, volReg;

    boolean inPl() {
        return fPlaylistId > 0 || fPlaylistId == FAV_PID;
    }

    boolean isFavPl() {
        return fPlaylistId == FAV_PID;
    }

    TextView statsTv, countTv, sortTv, chip, empty, clearBtn;
    final IconView[] tabs = new IconView[5];
    IconView plTab, qTab;
    FrameLayout qHeadFrame;
    FrameLayout qStack;            // player page stack: [lyrics layer + scrims] under [qMain controls]
    LinearLayout qMain;            // header + body + transport deck (transparent, above the lyrics layer)
    View lyTopScrim, lyBotScrim, lyTopSolid, lyBotSolid;
    LinearLayout lyStrip;
    boolean lyShown = true;
    boolean lyTouchOnControls, lySwipeHandled;
    float lyDownX, lyDownY;
    int lyPrevPage = -1;
    static final long LY_HIDE_MS = 3000L;
    static final int LY_STRIP_DROP = 28;   // dp the Lyrics song strip sits below the very top
    static final PathInterpolator LY_EASING = new PathInterpolator(0.41f, 0f, 0.12f, 0.99f);
    final Runnable lyHideRun = new Runnable() {
        @Override
        public void run() {
            setLyricsChrome(false);
        }
    };
    LinearLayout dockBar;   // the single bottom dock, pinned in the outer frame (never slides with the pages)
    View playerFiller, playerGap, playerGap2;
    IconView searchFab;
    View searchBar;
    EditText search;
    RefreshView refresh;
    TextView libTitle;
    String statsFull = " ";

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
        LastFmScrobbler.init(this);
        db = Db.get(this);
        am = getSystemService(AudioManager.class);
        prefs = getSharedPreferences("p", MODE_PRIVATE);
        amoledBg = prefs.getBoolean("amoledBg", false);
        customAccent = prefs.getInt("customAccent", 0);
        applyTheme(prefs.getInt("theme", 0));
        SleepTimer.fadeOutEnabled = prefs.getBoolean("sleepFade", true);
        showTotalDuration = prefs.getBoolean("showTotalDur", false);
        lyricsBlurEnabled = prefs.getBoolean("lyricsBlur", true);
        keepLyricsAwake = prefs.getBoolean("keepLyricsAwake", true);
        for (int i = 0; i < 5; i++) sortIdx[i] = prefs.getInt("sort" + i, 0);
        String s = prefs.getString("tree", null);
        if (s != null) {
            Uri u = Uri.parse(s);
            if (hasPerm(u)) tree = u;
        }
        buildUi();
        if (prefs.getBoolean("reopenSettings", false)) {
            prefs.edit().putBoolean("reopenSettings", false).apply();
            h.post(new Runnable() {
                @Override
                public void run() {
                    openSettings();
                }
            });
        }
        Player.restoreIfNeeded(this);
        MediaWidgetProvider.syncState(this);
        refreshUi();
        reload();
        loadStats();
        openQueue(PAGE_NOW);
        handleExternalIntent(getIntent());
        if (tree == null) {
            pickFolder();
        } else if (!LibScanner.running()
                && (q1("SELECT COUNT(*) FROM songs") == 0 || q1("SELECT COUNT(*) FROM songs WHERE meta=0") > 0)) {
            startScan();
        }
        if (LibScanner.running()) startTick();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleExternalIntent(intent);
    }

    void handleExternalIntent(final Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action) && intent.getData() != null) {
            final Uri dataUri = intent.getData();
            intent.setData(null);
            ex.execute(new Runnable() {
                @Override
                public void run() {
                    final Player.Track track = trackFromExternalUri(dataUri);
                    if (track == null) {
                        runOnUiThread(() -> Toast.makeText(MainActivity.this, "Cannot open audio file", Toast.LENGTH_SHORT).show());
                        return;
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            ArrayList<Player.Track> one = new ArrayList<>(1);
                            one.add(track);
                            Player.play(MainActivity.this, one, 0);
                            openQueue(PAGE_NOW);
                            askNotifications();
                        }
                    });
                }
            });
        } else if (intent.getBooleanExtra("openNow", false)
                || "android.intent.action.MUSIC_PLAYER".equals(action)) {
            openQueue(PAGE_NOW);
        }
    }

    private Player.Track trackFromExternalUri(Uri uri) {
        if (uri == null) return null;
        String uriStr = uri.toString();
        // Reuse scanned DB metadata + .lrc link if already in the library
        Cursor c = db.rawQuery("SELECT doc,title,artist,album,akey,dur,lrc_doc FROM songs WHERE doc=? LIMIT 1", new String[]{uriStr});
        try {
            if (c.moveToFirst()) {
                Player.Track hit = trackFromCursor(c, 0, 1, 2, 3, 4, 5, 6);
                if (hit != null) return hit;
            }
        } catch (Exception ignored) {
        } finally {
            c.close();
        }
        String title = leafName(uriStr);
        int dot = title.lastIndexOf('.');
        if (dot > 0) title = title.substring(0, dot);
        String artist = "Unknown artist";
        String album = "";
        long dur = 0L;
        android.media.MediaMetadataRetriever mmr = new android.media.MediaMetadataRetriever();
        try {
            mmr.setDataSource(this, uri);
            String t = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE);
            String a = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String al = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_ALBUM);
            String ds = mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (t != null && !t.trim().isEmpty()) title = t.trim();
            if (a != null && !a.trim().isEmpty()) artist = a.trim();
            if (al != null && !al.trim().isEmpty()) album = al.trim();
            if (ds != null) dur = Long.parseLong(ds);
        } catch (Throwable ignored) {
        } finally {
            try {
                mmr.release();
            } catch (Throwable ignored) {
            }
        }
        if (title.isEmpty()) title = "Audio Track";
        return new Player.Track(null, uriStr, null, title, artist, album, null, dur);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (LibScanner.running()) startTick();
        updateVolumeSlider();
        LastFmScrobbler.flushAsync(null);
    }

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        Player.listener = uiRun;
        registerVolumeReceiver();
        updatePlayerUi();
        updateVolumeSlider();
        updateKeepScreenOn();
    }

    @Override
    protected void onStop() {
        if (search != null && search.hasFocus()) {
            search.clearFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
        }
        started = false;
        if (Player.active && !Player.queue.isEmpty()) {
            Player.saveState();
        }
        updateKeepScreenOn();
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
        if (settingsOpen) {
            if (settingsSearchVisible()) setSettingsSearch(false);
            else closeSettings();
            return true;
        }
        if (historyOpen) {
            closeHistory();
            return true;
        }
        if (queueOpen) {
            if (queueSearchVisible()) {
                setQueueSearch(false);
                return true;
            }
            if (playerPage != PAGE_NOW) {
                goPlayerPage(PAGE_NOW);
            } else {
                animateCloseQueue();
            }
            return true;
        }
        if (librarySearchVisible()) {
            setLibrarySearch(false);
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
        if (fArtist != null || fAlbum != null || fFolder != null || inPl()) {
            clearFilters();
            return true;
        }
        return false;
    }

    void selectTab(final int idx) {
        selectTab(idx, false);
    }

    void selectTab(final int idx, boolean syncReload) {
        if (mode == idx) {
            if (inPl() || fArtist != null || fAlbum != null || fFolder != null) {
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
        if (idx == 3) fFolder = null;
        if (idx == 4) {
            fFolder = null;
            fArtist = null;
            fAlbum = null;
            fAlbumName = null;
        }
        if (inPl() && idx != 3) {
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
        if (syncReload) reloadSync();
        else reload();
    }

    // Swipe order = dock order: Queue <-> Player <-> Folders <-> Songs <-> Albums <-> Artists <-> Playlists.
    // Works anywhere on the screen except on the seek bar / volume bar (so scrubbing never triggers a page change).
    // If nothing is playing the Queue and Player pages are skipped.

    boolean touchInView(View v, float rx, float ry) {
        if (v == null || v.getVisibility() != View.VISIBLE) return false;
        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        return rx >= loc[0] && rx <= loc[0] + v.getWidth() && ry >= loc[1] - dp(10) && ry <= loc[1] + v.getHeight() + dp(10);
    }

    // The right-hand strip of the queue list is the drag handle / 3-dot button, so a page swipe must not start there.
    boolean touchOnQueueGripStrip(float rx, float ry) {
        if (qList == null || qList.getVisibility() != View.VISIBLE || !touchInView(qList, rx, ry)) return false;
        int[] loc = new int[2];
        qList.getLocationOnScreen(loc);
        return rx - loc[0] > qList.getWidth() - dp(100);
    }

    // ------------------------------------------------------------------ finger-following page slide
    // Swiping between library tabs, Library <-> Queue/Player, and Queue <-> Player moves the pages
    // together with the finger, then settles (or springs back) on release.
    static final int SL_TAB = 1, SL_TO_PLAYER = 2, SL_TO_LIB = 3, SL_PLAYER_PAGE = 4;
    LinearLayout slideRoot;
    FrameLayout slideFrame, slideBody;
    boolean slArmed, slActive, slAnimating;
    int slKind, slDir, slTarget, slPrevPage, slW;
    float slDownX, slDownY, slX;
    VelocityTracker slVt;
    ImageView slOverlay, slStaleOv;
    Nav slNav;
    ArrayList<Nav> slNavStack;
    final ArrayList<View> slLive = new ArrayList<>();

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        lyricsChromeTouch(ev);
        if (slAnimating) return true;
        if (slideDrag(ev)) return true;
        return super.dispatchTouchEvent(ev);
    }

    void slDisarm() {
        slArmed = false;
        slActive = false;
        if (slVt != null) {
            slVt.recycle();
            slVt = null;
        }
    }

    boolean slideDrag(MotionEvent ev) {
        int a = ev.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            slDisarm();
            if (settingsOpen || slideBody == null || slideRoot == null) return false;
            if (queueOpen) {
                if (playerPage != PAGE_NOW && playerPage != PAGE_QUEUE) return false;
                float rx = ev.getRawX(), ry = ev.getRawY();
                if (touchInView(pSeek, rx, ry) || touchInView(pVolume, rx, ry)) return false;
                if (playerPage == PAGE_QUEUE && (touchOnQueueGripStrip(rx, ry)
                        || touchInView(qSearchBar, rx, ry) || touchInView(qResultsScroll, rx, ry))) return false;
            } else if (selecting) {
                return false;
            }
            slArmed = true;
            slDownX = ev.getRawX();
            slDownY = ev.getRawY();
            slVt = VelocityTracker.obtain();
            slVt.addMovement(ev);
            return false;
        }
        if (!slArmed) return false;
        if (slVt != null) slVt.addMovement(ev);
        if (a == MotionEvent.ACTION_MOVE) {
            float dx = ev.getRawX() - slDownX, dy = ev.getRawY() - slDownY;
            if (!slActive) {
                if (Math.abs(dy) > dp(20) && Math.abs(dy) > Math.abs(dx)) {
                    slDisarm();
                    return false;
                } else if (Math.abs(dx) > dp(16) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    if (!slStart(dx > 0 ? 1 : -1)) {
                        slDisarm();
                        return false;
                    }
                    MotionEvent c = MotionEvent.obtain(ev);
                    c.setAction(MotionEvent.ACTION_CANCEL);
                    super.dispatchTouchEvent(c);
                    c.recycle();
                    slActive = true;
                } else {
                    return false;
                }
            }
            slMove(dx);
            return true;
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            if (!slActive) {
                slDisarm();
                return false;
            }
            float vx = 0;
            if (slVt != null) {
                slVt.computeCurrentVelocity(1000);
                vx = slVt.getXVelocity();
            }
            boolean commit;
            if (a == MotionEvent.ACTION_CANCEL) commit = false;
            else if (vx * slDir > dp(700) && Math.abs(slX) > dp(24)) commit = true;
            else if (vx * slDir < -dp(700)) commit = false;
            else commit = Math.abs(slX) > slW * 0.33f;
            slDisarm();
            slFinish(commit);
            return true;
        }
        return slActive;
    }

    Bitmap slSnap(View v) {
        Bitmap b = Bitmap.createBitmap(Math.max(1, v.getWidth()), Math.max(1, v.getHeight()), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.drawColor(BG);
        v.draw(c);
        return b;
    }

    ImageView slMakeOverlay(View of, ViewGroup parent) {
        ImageView ov = new ImageView(this);
        ov.setScaleType(ImageView.ScaleType.FIT_XY);
        ov.setImageBitmap(slSnap(of));
        FrameLayout.LayoutParams olp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        int at = (parent == slideFrame && dockBar != null) ? slideFrame.indexOfChild(dockBar) : -1;
        // inserted just under the dock so the dock stays on top and pinned while the page snapshot slides
        if (at >= 0) parent.addView(ov, at, olp);
        else parent.addView(ov, olp);
        return ov;
    }

    void slRemoveOverlay(ImageView ov) {
        if (ov == null) return;
        android.graphics.drawable.Drawable d = ov.getDrawable();
        ov.setImageDrawable(null);
        if (d instanceof android.graphics.drawable.BitmapDrawable) {
            Bitmap b = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
            if (b != null && !b.isRecycled()) b.recycle();
        }
        if (ov.getParent() instanceof ViewGroup) ((ViewGroup) ov.getParent()).removeView(ov);
    }

    // position of the current screen in DOCK_ORDER
    int curDockPos() {
        int want = queueOpen ? (playerPage == PAGE_QUEUE ? POS_QUEUE : POS_PLAYER) : mode;
        for (int i = 0; i < DOCK_ORDER.length; i++) if (DOCK_ORDER[i] == want) return i;
        return 0;
    }

    // neighbour of a dock position (step = -1 / +1); -1 if none.
    int stepDockPos(int pos, int step) {
        int np = pos + step;
        return np < 0 || np >= DOCK_ORDER.length ? -1 : np;
    }

    // switch library tab for a swipe without the "tap active tab -> scroll to top / clear filters" side effect
    void gotoLibTab(int idx) {
        if (mode != idx) selectTab(idx, true);
    }

    // Decide what the swipe does and prepare both pages. Returns false if there is nothing to slide to.
    boolean slStart(int dir) {
        slW = slideRoot.getWidth();
        if (slW <= 0) return false;
        if (slStaleOv != null) {
            slRemoveOverlay(slStaleOv);
            slStaleOv = null;
        }
        // finger moving right (dir > 0) -> the screen to the LEFT in the dock, and vice versa
        int np = stepDockPos(curDockPos(), dir > 0 ? -1 : 1);
        if (np < 0) return false;
        int target = DOCK_ORDER[np];
        boolean toPlayerUi = target < 0;
        slDir = dir;
        slX = 0;
        slLive.clear();
        if (queueOpen && toPlayerUi) {
            // Queue <-> Player
            slKind = SL_PLAYER_PAGE;
            slPrevPage = playerPage;
            slOverlay = slMakeOverlay(queueView, slideFrame);
            setPlayerPage(target == POS_QUEUE ? PAGE_QUEUE : PAGE_NOW);
        } else if (queueOpen) {
            // Queue/Player -> library
            slKind = SL_TO_LIB;
            slNav = snapshot();
            slNavStack = new ArrayList<>(navStack);
            gotoLibTab(target);
            updateDockColors(target);
        } else if (toPlayerUi) {
            // library -> Queue/Player
            slKind = SL_TO_PLAYER;
            openQueue(target == POS_QUEUE ? PAGE_QUEUE : PAGE_NOW);
        } else {
            slKind = SL_TAB;
            slTarget = target;
            slNav = snapshot();
            slNavStack = new ArrayList<>(navStack);
            for (int i = 0; i < slideBody.getChildCount(); i++) slLive.add(slideBody.getChildAt(i));
            slOverlay = slMakeOverlay(slideBody, slideBody);
            selectTab(slTarget, true);
        }
        slApply(0);
        return true;
    }

    void slMove(float dx) {
        float x = dx - slDir * dp(16);
        if (slDir > 0) x = Math.max(0f, Math.min((float) slW, x));
        else x = Math.min(0f, Math.max((float) -slW, x));
        slX = x;
        slApply(x);
    }

    void slApply(float x) {
        float inX = x + (slDir > 0 ? -slW : slW);
        switch (slKind) {
            case SL_TAB:
                if (slOverlay != null) slOverlay.setTranslationX(x);
                for (View v : slLive) v.setTranslationX(inX);
                break;
            case SL_TO_PLAYER:
                slideRoot.setTranslationX(x);
                queueView.setTranslationX(inX);
                break;
            case SL_TO_LIB:
                queueView.setTranslationX(x);
                slideRoot.setTranslationX(inX);
                break;
            case SL_PLAYER_PAGE:
                if (slOverlay != null) slOverlay.setTranslationX(x);
                queueView.setTranslationX(inX);
                break;
            default:
                break;
        }
    }

    void slFinish(final boolean commit) {
        slAnimating = true;
        final float from = slX;
        final float to = commit ? slDir * slW : 0f;
        ValueAnimator va = ValueAnimator.ofFloat(from, to);
        va.setDuration(Math.max(90L, (long) (240f * Math.abs(to - from) / Math.max(1, slW))));
        va.setInterpolator(new DecelerateInterpolator());
        va.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator an) {
                slApply((Float) an.getAnimatedValue());
            }
        });
        va.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator an) {
                slEnd(commit);
            }
        });
        va.start();
    }

    void slRestoreNav() {
        if (slNav != null) restore(slNav, true);
        if (slNavStack != null) {
            navStack.clear();
            navStack.addAll(slNavStack);
        }
        updateBack();
    }

    void slEnd(boolean commit) {
        switch (slKind) {
            case SL_TAB:
                for (View v : slLive) v.setTranslationX(0);
                if (commit) {
                    slRemoveOverlay(slOverlay);
                } else {
                    if (slOverlay != null) slOverlay.setTranslationX(0);
                    slRestoreNav();
                    slStaleOv = slOverlay;
                    final ImageView ov = slOverlay;
                    h.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            slRemoveOverlay(ov);
                            if (slStaleOv == ov) slStaleOv = null;
                        }
                    }, 220);
                }
                break;
            case SL_TO_PLAYER:
                slideRoot.setTranslationX(0);
                queueView.setTranslationX(0);
                if (!commit) closeQueue();
                break;
            case SL_TO_LIB:
                slideRoot.setTranslationX(0);
                queueView.setTranslationX(0);
                if (commit) closeQueue();
                else slRestoreNav();
                break;
            case SL_PLAYER_PAGE:
                queueView.setTranslationX(0);
                if (!commit) setPlayerPage(slPrevPage);
                slRemoveOverlay(slOverlay);
                break;
            default:
                break;
        }
        slOverlay = null;
        slLive.clear();
        slKind = 0;
        slActive = false;
        slAnimating = false;
    }

    void showFolderPicker() {
        final ArrayList<String> names = new ArrayList<>();
        final ArrayList<String> labels = new ArrayList<>();
        Cursor c = db.rawQuery("SELECT folder,COUNT(*) FROM songs WHERE folder IS NOT NULL GROUP BY folder COLLATE NOCASE ORDER BY folder COLLATE NOCASE", null);
        try {
            while (c.moveToNext()) {
                names.add(c.getString(0));
                labels.add(c.getString(0) + "  (" + c.getLong(1) + ")");
            }
        } finally {
            c.close();
        }
        if (names.isEmpty()) {
            Toast.makeText(this, "No folders found", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Folders")
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        navStack.add(snapshot());
                        fFolder = names.get(which);
                        fArtist = null;
                        fAlbum = null;
                        fAlbumName = null;
                        fPlaylistId = -1;
                        fPlaylistName = null;
                        mode = 2;
                        if (sortIdx[2] == 2) sortIdx[2] = 0;
                        exitSelection();
                        pendPos = 0;
                        pendOff = 0;
                        updateBack();
                        refreshUi();
                        reload();
                    }
                })
                .show();
    }

    void clearFilters() {
        fArtist = null;
        fAlbum = null;
        fAlbumName = null;
        fFolder = null;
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
        n.folder = fFolder;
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
        restore(n, false);
    }

    void restore(Nav n, boolean syncReload) {
        mode = n.mode;
        fArtist = n.artist;
        fAlbum = n.album;
        fFolder = n.folder;
        fAlbumName = n.albumName;
        fPlaylistId = n.playlistId;
        fPlaylistName = n.playlistName;
        System.arraycopy(n.sorts, 0, sortIdx, 0, sortIdx.length);
        pendPos = n.pos;
        pendOff = n.off;
        exitSelection();
        refreshUi();
        if (syncReload) reloadSync();
        else reload();
    }

    void updateBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (backHelper == null) backHelper = new BackHelper();
            backHelper.set(this,
                    settingsOpen || historyOpen || queueOpen || selecting || !navStack.isEmpty() || fArtist != null || fAlbum != null || fFolder != null || inPl(),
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

    boolean hasWritePerm(Uri u) {
        if (u == null) return false;
        for (UriPermission p : getContentResolver().getPersistedUriPermissions()) {
            if (p.getUri().equals(u) && p.isReadPermission() && p.isWritePermission()) return true;
        }
        return false;
    }

    void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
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

        if (req == REQ_EXPORT_BACKUP) {
            ex.execute(() -> {
                String msg;
                try {
                    msg = BackupManager.exportToUri(MainActivity.this, db, u);
                } catch (Exception e) {
                    msg = "Backup failed: " + e.getMessage();
                }
                final String outMsg = msg;
                runOnUiThread(() -> Toast.makeText(MainActivity.this, outMsg, Toast.LENGTH_LONG).show());
            });
            return;
        }

        if (req == REQ_IMPORT_BACKUP) {
            ex.execute(() -> {
                String msg;
                boolean ok = false;
                try {
                    msg = BackupManager.importFromUri(MainActivity.this, db, u);
                    ok = true;
                } catch (Exception e) {
                    msg = "Restore failed: " + e.getMessage();
                }
                final String outMsg = msg;
                final boolean importedOk = ok;
                runOnUiThread(() -> {
                    Toast.makeText(MainActivity.this, outMsg, Toast.LENGTH_LONG).show();
                    if (importedOk) {
                        prefs.edit().putBoolean("reopenSettings", true).apply();
                        recreate();
                    }
                });
            });
            return;
        }

        if (req != REQ_TREE) return;
        try {
            getContentResolver().takePersistableUriPermission(u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            try {
                getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
        }
        boolean changed = tree == null || !tree.equals(u);
        tree = u;
        prefs.edit().putString("tree", u.toString()).apply();
        fArtist = null;
        fAlbum = null;
        fAlbumName = null;
        fFolder = null;
        fPlaylistId = -1;
        fPlaylistName = null;
        navStack.clear();
        updateBack();
        pendPos = 0;
        pendOff = 0;
        refreshUi();
        if (changed) {
            LibScanner.start(this, tree, db, true);
            startTick();
        }
        if (settingsOpen) rebuildSettingsRows();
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
        return where(a, artist, album, fFolder, q);
    }

    String where(ArrayList<String> a, String artist, String album, String folder, String q) {
        return where(a, artist, album, folder, q, 0);
    }

    // scope: 0 = songs (title/artist/album), 1 = artists, 2 = albums, 3 = folders (search matches that kind of name)
    String where(ArrayList<String> a, String artist, String album, String folder, String q, int scope) {
        StringBuilder w = new StringBuilder("1=1");
        if (folder != null) {
            w.append(" AND folder=?");
            a.add(folder);
        }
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
            String p = "%" + t + "%";
            if (scope == 1) {
                w.append(" AND (pa LIKE ? OR artist LIKE ? OR aartist LIKE ?)");
                a.add(p);
                a.add(p);
                a.add(p);
            } else if (scope == 2) {
                w.append(" AND (album LIKE ? OR aartist LIKE ? OR artist LIKE ?)");
                a.add(p);
                a.add(p);
                a.add(p);
            } else if (scope == 3) {
                w.append(" AND folder LIKE ?");
                a.add(p);
            } else {
                w.append(" AND (title LIKE ? OR artist LIKE ? OR album LIKE ? OR aartist LIKE ?)");
                a.add(p);
                a.add(p);
                a.add(p);
                a.add(p);
            }
        }
        return w.toString();
    }

    // The SELECT behind each library view (used by the list itself and by the search-results popup).
    String listSql(int m, int sort, ArrayList<String> a, String qa, String qb, String qf, String qq, long qPid) {
        String sql;
        if (m == 3 && qPid == FAV_PID) {
            StringBuilder fw = new StringBuilder("fav=1");
            for (String t : qq.trim().split("\\s+")) {
                if (t.isEmpty()) continue;
                fw.append(" AND (title LIKE ? OR artist LIKE ? OR album LIKE ?)");
                String p = "%" + t + "%";
                a.add(p);
                a.add(p);
                a.add(p);
            }
            sql = "SELECT _id,title,artist,album,dur,akey,track,year,doc,_id "
                    + "FROM songs WHERE " + fw + " ORDER BY " + SORT_SQL[2][sortIdx[2]];
        } else if (m == 3 && qPid > 0) {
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
        } else if (m == 4) {
            String w = where(a, qa, qb, qf, qq, 3);
            sql = "SELECT folder,COUNT(*),COUNT(DISTINCT akey),SUM(dur),MIN(akey) FROM songs WHERE " + w
                    + " AND folder IS NOT NULL GROUP BY folder COLLATE NOCASE ORDER BY " + SORT_SQL[4][Math.min(sort, SORT_SQL[4].length - 1)];
        } else if (m == 3) {
            String qTrim = qq.trim().toLowerCase(Locale.ROOT);
            boolean showFav = qTrim.isEmpty() || "favourites".contains(qTrim) || "favorites".contains(qTrim);
            StringBuilder pw = new StringBuilder("1=1");
            for (String t : qq.trim().split("\\s+")) {
                if (t.isEmpty()) continue;
                pw.append(" AND p.name LIKE ?");
                a.add("%" + t + "%");
            }
            String[] plOuterSorts = {
                    "name COLLATE NOCASE",
                    "c_at DESC",
                    "cnt DESC, name COLLATE NOCASE",
                    "dur DESC, name COLLATE NOCASE"
            };
            String plOrder = plOuterSorts[Math.max(0, Math.min(plOuterSorts.length - 1, sort))];
            sql = "SELECT _id,name,cnt,dur,cover FROM ("
                    + (showFav ? "SELECT " + FAV_PID + " AS _id,'Favourites' AS name,"
                            + "(SELECT COUNT(*) FROM songs WHERE fav=1) AS cnt,"
                            + "COALESCE((SELECT SUM(dur) FROM songs WHERE fav=1),0) AS dur,"
                            + "(SELECT akey FROM songs WHERE fav=1 ORDER BY _id DESC LIMIT 1) AS cover,"
                            + "0 AS ord, 0 AS c_at UNION ALL " : "")
                    + "SELECT p._id,p.name,COUNT(ps._id) cnt,COALESCE(SUM(s.dur),0) dur,"
                    + "(SELECT s2.akey FROM playlist_songs ps2 JOIN songs s2 ON s2.doc=ps2.doc "
                    + "WHERE ps2.pid=p._id ORDER BY ps2.pos ASC, ps2._id ASC LIMIT 1) cover,"
                    + "1 AS ord, p.created_at AS c_at "
                    + "FROM playlists p LEFT JOIN playlist_songs ps ON ps.pid=p._id "
                    + "LEFT JOIN songs s ON s.doc=ps.doc "
                    + "WHERE " + pw + " GROUP BY p._id"
                    + ") ORDER BY ord ASC, " + plOrder;
        } else {
            String w = where(a, qa, qb, qf, qq, m == 1 ? 1 : (m == 0 ? 2 : 0));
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
        return sql;
    }

    void reloadSync() {
        final int s = ++seq;
        final int m = mode;
        final int sort = sortIdx[m];
        try {
            ArrayList<String> a = new ArrayList<>();
            String sql = listSql(m, sort, a, fArtist, fAlbum, fFolder, query, fPlaylistId);
            final Cursor c = db.rawQuery(sql, a.toArray(new String[0]));
            c.getCount();
            if (s != seq || isDestroyed()) {
                c.close();
                return;
            }
            int viewMode = m == 4 ? 5 : ((m == 3 && (fPlaylistId > 0 || fPlaylistId == FAV_PID)) ? 4 : m);
            adapter.swap(c, viewMode);
            list.setCb(viewMode == 4 && fPlaylistId > 0 && query.trim().isEmpty() && !selecting ? playlistDragCb : null);
            updateInfo();
            if (pendPos >= 0) {
                list.setSelectionFromTop(pendPos, pendOff);
                pendPos = -1;
            }
        } catch (Exception ignored) {
        }
    }

    void reload() {
        final int s = ++seq;
        final int m = mode;
        final int sort = sortIdx[m];
        final String qa = fArtist, qb = fAlbum, qf = fFolder, qq = query;
        final long qPid = fPlaylistId;
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ArrayList<String> a = new ArrayList<>();
                    String sql = listSql(m, sort, a, qa, qb, qf, qq, qPid);
                    final Cursor c = db.rawQuery(sql, a.toArray(new String[0]));
                    c.getCount();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (s != seq || isDestroyed()) {
                                c.close();
                                return;
                            }
                            int viewMode = m == 4 ? 5 : ((m == 3 && (qPid > 0 || qPid == FAV_PID)) ? 4 : m);
                            adapter.swap(c, viewMode);
                            list.setCb(viewMode == 4 && qPid > 0 && query.trim().isEmpty() && !selecting ? playlistDragCb : null);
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
                            statsFull = t;
                            if (mode == 4) statsTv.setText(t);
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
        Cursor c = db.rawQuery("SELECT doc FROM songs WHERE _id=?", new String[]{Long.toString(id)});
        try {
            if (c.moveToFirst()) showSongByDoc(c.getString(0), null);
        } finally {
            c.close();
        }
    }

    void showCurrentTrackInfo() {
        Player.Track t = Player.cur();
        if (t != null) showSongByDoc(t.doc, t);
    }

    void showSongByDoc(final String doc, final Player.Track fallback) {
        final Uri tr = tree;
        ex.execute(new Runnable() {
            @Override
            public void run() {
                String title = fallback != null ? fallback.title : "";
                String artist = fallback != null ? fallback.artist : "";
                String aartist = "";
                String album = fallback != null ? fallback.album : "";
                int year = 0, track = 0, bitrate = 0, fav = 0;
                long dur = fallback != null ? fallback.dur : 0L, size = 0L;
                String ext = "", folder = "", lrcDoc = null;
                String uriStr = fallback != null ? fallback.uri : null;
                String lrcUri = fallback != null ? fallback.lrcUri : null;

                if (doc != null && !doc.isEmpty()) {
                    Cursor c = db.rawQuery(
                            "SELECT title,artist,aartist,album,year,track,dur,size,bitrate,ext,folder,lrc_doc,fav FROM songs WHERE doc=?",
                            new String[]{doc});
                    try {
                        if (c.moveToFirst()) {
                            title = nz(c.getString(0));
                            artist = nz(c.getString(1));
                            aartist = nz(c.getString(2));
                            album = nz(c.getString(3));
                            year = c.getInt(4);
                            track = c.getInt(5);
                            dur = c.getLong(6);
                            size = c.getLong(7);
                            bitrate = c.getInt(8);
                            ext = nz(c.getString(9));
                            folder = nz(c.getString(10));
                            lrcDoc = c.getString(11);
                            fav = c.getInt(12);
                            if (tr != null) {
                                uriStr = DocumentsContract.buildDocumentUriUsingTree(tr, doc).toString();
                                if (lrcDoc != null) lrcUri = DocumentsContract.buildDocumentUriUsingTree(tr, lrcDoc).toString();
                            }
                        }
                    } finally {
                        c.close();
                    }
                }

                String codec = "";
                int sampleRate = 0, channels = 0, detectedBitrate = bitrate;
                if (uriStr != null) {
                    MediaExtractor me = new MediaExtractor();
                    try {
                        me.setDataSource(MainActivity.this, Uri.parse(uriStr), null);
                        for (int i = 0; i < me.getTrackCount(); i++) {
                            MediaFormat fmt = me.getTrackFormat(i);
                            String mime = fmt.getString(MediaFormat.KEY_MIME);
                            if (mime != null && mime.startsWith("audio/")) {
                                codec = mime.substring(6).toUpperCase(Locale.ROOT);
                                if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    sampleRate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                                }
                                if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                                }
                                if (detectedBitrate <= 0 && fmt.containsKey(MediaFormat.KEY_BIT_RATE)) {
                                    detectedBitrate = fmt.getInteger(MediaFormat.KEY_BIT_RATE);
                                }
                                break;
                            }
                        }
                    } catch (Exception ignored) {
                    } finally {
                        me.release();
                    }
                }

                Lyrics.Result lyr = uriStr != null ? Lyrics.load(MainActivity.this, uriStr, lrcUri) : Lyrics.Result.EMPTY;
                final String dialogTitle = title.isEmpty() ? "Song Info" : title;
                final StringBuilder sb = new StringBuilder();
                sb.append("Artist: ").append(artist).append('\n');
                if (!aartist.isEmpty() && !aartist.equals(artist)) sb.append("Album artist: ").append(aartist).append('\n');
                if (!album.isEmpty()) sb.append("Album: ").append(album).append('\n');
                if (year > 0) sb.append("Year: ").append(year).append('\n');
                if (track > 0) sb.append("Track: ").append(track).append('\n');
                if (dur > 0) sb.append("Length: ").append(fmtDur(dur)).append('\n');
                if (size > 0) sb.append("Size: ").append(fmtSize(size)).append('\n');
                String fmtStr = ext;
                if (!codec.isEmpty() && !codec.equalsIgnoreCase(ext)) fmtStr = ext.isEmpty() ? codec : ext + " (" + codec + ")";
                if (!fmtStr.isEmpty()) sb.append("Format: ").append(fmtStr).append('\n');
                if (detectedBitrate > 0) sb.append("Bitrate: ").append(detectedBitrate / 1000).append(" kbps\n");
                if (sampleRate > 0) {
                    sb.append("Audio: ").append(String.format(Locale.US, "%.1f kHz", sampleRate / 1000f));
                    if (channels == 1) sb.append(" \u00B7 Mono");
                    else if (channels == 2) sb.append(" \u00B7 Stereo");
                    else if (channels > 2) sb.append(" \u00B7 ").append(channels).append(" ch");
                    sb.append('\n');
                }
                sb.append("Lyrics: ").append(lyr.label());
                if (lrcDoc != null) sb.append(" (.lrc sidecar)");
                sb.append('\n');
                sb.append("Favourite: ").append(fav != 0 ? "Yes" : "No");
                if (!folder.isEmpty()) sb.append("\nFolder: ").append(folder);
                final String msg = sb.toString();

                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed()) return;
                        new AlertDialog.Builder(MainActivity.this).setTitle(dialogTitle).setMessage(msg)
                                .setPositiveButton("OK", null).show();
                    }
                });
            }
        });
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
        if (tr == null || (pid <= 0 && pid != FAV_PID)) return;
        final String favOrder = SORT_SQL[2][sortIdx[2]];
        ex.execute(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Player.Track> out;
                if (pid == FAV_PID) {
                    out = new ArrayList<>();
                    Cursor c = db.rawQuery("SELECT doc,title,artist,album,akey,dur,lrc_doc FROM songs WHERE fav=1 ORDER BY " + favOrder, null);
                    try {
                        while (c.moveToNext()) {
                            Player.Track t = trackFromCursor(c, 0, 1, 2, 3, 4, 5, 6);
                            if (t != null) out.add(t);
                        }
                    } finally {
                        c.close();
                    }
                } else {
                    out = PlaylistStore.tracks(db, tr, pid);
                }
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
            openQueue(PAGE_NOW);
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

    void playShown() {
        if (adapter.getCount() == 0) return;
        if (mode == 3 && inPl() && query.trim().isEmpty()) {
            playPlaylist(fPlaylistId, 0, 0);
            return;
        }
        if ((mode == 3 && !inPl()) || mode == 4) {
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

    String docForSongId(long id) {
        Cursor c = db.rawQuery("SELECT doc FROM songs WHERE _id=?", new String[]{Long.toString(id)});
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    void toggleCurrentFav() {
        Player.Track t = Player.cur();
        if (t == null || t.doc == null || t.doc.isEmpty()) return;
        Db.toggleFav(db, t.doc);
        syncFavButtons(t);
        if (isFavPl() || (mode == 3 && !inPl())) reload();
    }

    void showPlayMenu(final int m, final String key, final String name, final long plRowId) {
        if (m == 3) { // playlist row
            final long pid = Long.parseLong(key);
            if (pid == FAV_PID) {
                String[] items = new String[]{"Play", "Play next", "Add to queue", "Export .m3u"};
                new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which <= 2) playPlaylist(FAV_PID, which, 0);
                        else requestCreateM3u(name, FAV_PID, null);
                    }
                }).show();
                return;
            }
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

        if (m == 4) { // song inside playlist (including Favourites)
            if (isFavPl()) {
                String[] items = new String[]{"Play", "Play next", "Add to queue", "Remove from Favourites", "Add to playlist", "Details"};
                new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 5) showSong(Long.parseLong(key));
                        else if (which == 4) resolveDocsFor("_id=?", new String[]{key}, "_id", MainActivity.this::showPlaylistPicker);
                        else if (which == 3) {
                            String doc = docForSongId(Long.parseLong(key));
                            if (doc != null) Db.setFavDocs(db, Collections.singletonList(doc), false);
                            syncFavButtons(Player.cur());
                            reload();
                        } else playSql("_id=?", new String[]{key}, "_id", which, 0);
                    }
                }).show();
                return;
            }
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

        if (m == 2) {
            final String songDoc = docForSongId(Long.parseLong(key));
            final boolean isFav = Db.isFav(db, songDoc);
            String[] items = new String[]{"Play", "Play next", "Add to queue",
                    isFav ? "Remove from Favourites" : "Add to Favourites",
                    "Add to playlist", "Select items", "Details"};
            new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    if (which == 6) {
                        showSong(Long.parseLong(key));
                    } else if (which == 5) {
                        enterSelection(key);
                    } else if (which == 4) {
                        resolveDocsFor("_id=?", new String[]{key}, "_id", MainActivity.this::showPlaylistPicker);
                    } else if (which == 3) {
                        if (songDoc != null) {
                            Db.toggleFav(db, songDoc);
                            syncFavButtons(Player.cur());
                        }
                    } else {
                        playSql("_id=?", new String[]{key}, "_id", which, 0);
                    }
                }
            }).show();
            return;
        }

        if (m == 5) { // folder row
            String[] items = new String[]{"Play folder", "Play next", "Add to queue", "Add to playlist"};
            new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface d, int which) {
                    if (which == 3) {
                        resolveDocsFor("folder=?", new String[]{key}, GROUP_ORDER, MainActivity.this::showPlaylistPicker);
                    } else {
                        playSql("folder=?", new String[]{key}, GROUP_ORDER, which, 0);
                    }
                }
            }).show();
            return;
        }

        String[] items = new String[]{m == 0 ? "Play album" : "Play all songs", "Play next", "Add to queue", "Add to playlist", "Select items"};
        new AlertDialog.Builder(this).setTitle(name).setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                if (which == 4 && m == 0) {
                    enterSelection(key);
                    return;
                }
                if (which == 4 && m == 1) {
                    Toast.makeText(MainActivity.this, "Select items in Albums or Songs", Toast.LENGTH_SHORT).show();
                    return;
                }
                if (which == 3) {
                    if (m == 0) resolveDocsFor("akey=?", new String[]{key}, GROUP_ORDER, MainActivity.this::showPlaylistPicker);
                    else resolveDocsFor("pa=? COLLATE NOCASE", new String[]{key}, GROUP_ORDER, MainActivity.this::showPlaylistPicker);
                    return;
                }
                if (m == 0) playSql("akey=?", new String[]{key}, GROUP_ORDER, which, 0);
                else playSql("pa=? COLLATE NOCASE", new String[]{key}, GROUP_ORDER, which, 0);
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
        return (viewMode == 0 || viewMode == 5) ? c.getString(0) : Long.toString(c.getLong(0));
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
                        } else if (action == 5) {
                            Db.setFavDocs(db, docs, true);
                            syncFavButtons(Player.cur());
                            Toast.makeText(MainActivity.this, "Added " + docs.size() + " to Favourites", Toast.LENGTH_SHORT).show();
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

    void syncFavButtons(Player.Track t) {
        boolean fav = t != null && t.doc != null && Db.isFav(db, t.doc);
        int icon = fav ? IconView.STAR_FILLED : IconView.STAR;
        int col = fav ? ACC : IconView.ICON;
        if (pFavBtn != null) pFavBtn.setType(icon).setColor(col);
        if (pStripFavBtn != null) pStripFavBtn.setType(icon).setColor(col);
        MediaWidgetProvider.syncState(this);
    }

    void syncActionStates(Player.Track t) {
        syncFavButtons(t);
        if (pLyricsBtn != null) {
            pLyricsBtn.setColor(playerPage == PAGE_LYRICS ? ACC : IconView.ICON);
        }
        if (pEqBtn != null) {
            pEqBtn.setColor(EqController.isEnabled(this) ? ACC : IconView.ICON);
        }
        String st = SleepTimer.statusText();
        if (pSleepBtn != null) {
            pSleepBtn.setColor(st != null ? ACC : IconView.ICON);
        }
    }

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
            syncActionStates(t);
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
                        syncActionStates(Player.cur());
                    }
                });
            }
        });
    }

    final Runnable uiRun = new Runnable() {
        @Override
        public void run() {
            updatePlayerUi();
        }
    };

    void updatePlayerUi() {
        if (queueView == null) return;
        Player.Track t = Player.cur();
        boolean on = t != null;
        if (on) {
            ensureLyricsLoaded(t);
            if (!t.uri.equals(heroArtKey)) {
                heroArtKey = t.uri;
                if (pArt != null) ArtCache.loadHero(this, pArt, t.uri, t.akey);
                if (pStripArt != null) ArtCache.load(pStripArt, t.akey);
            }
            if (pTitle != null) {
                pTitle.setText(t.title);
                pArtist.setText(t.artist);
                if (!t.album.isEmpty()) {
                    pAlbum.setText(t.album);
                    pAlbum.setVisibility(View.VISIBLE);
                } else {
                    pAlbum.setVisibility(View.GONE);
                }
            }
            if (pStripTitle != null) {
                pStripTitle.setText(t.title);
                pStripSub.setText(t.artist + (t.album.isEmpty() ? "" : " \u00B7 " + t.album));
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
            syncActionStates(t);
            if (!progTicking) {
                progTicking = true;
                h.post(progRun);
            }
        } else {
            heroArtKey = null;
            lyricsLoadedUri = null;
            curLyrics = Lyrics.Result.EMPTY;
            dismissQueueUndo(false);
            // nothing playing: show placeholders instead of closing the player pages
            if (pArt != null) pArt.setImageDrawable(null);
            if (pStripArt != null) pStripArt.setImageDrawable(null);
            if (pTitle != null) {
                pTitle.setText("[No song in queue]");
                pArtist.setText("[unknown]");
                pAlbum.setText("[unknown]");
                pAlbum.setVisibility(View.VISIBLE);
            }
            if (pStripTitle != null) {
                pStripTitle.setText("[No song in queue]");
                pStripSub.setText("[unknown]");
            }
            if (pPlayPauseBtn != null) pPlayPauseBtn.setType(IconView.PLAY);
            if (pSeek != null) pSeek.setValue(0f);
            updateTimeLabels(0, 0);
            syncFavButtons(null);
        }
        if (queueOpen) {
            {
                if (pPageSub != null) pPageSub.setText(plural(Player.queue.size(), "song", "songs"));
                if (qCount != null) qCount.setText("");
                if (qTrackPos != null) {
                    qTrackPos.setText(on ? (Player.index + 1) + " / " + Player.queue.size() : "0 / 0");
                }
                if (qAdapter != null) qAdapter.notifyDataSetChanged();
                syncPlayerPageUi();
            }
        }
        updateKeepScreenOn();
    }

    void updateKeepScreenOn() {
        Window w = getWindow();
        if (w == null) return;
        boolean keep = started && queueOpen && playerPage == PAGE_LYRICS && !Player.paused && keepLyricsAwake;
        if (keep) w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
            if (queueOpen) {
                if (!pSeek.isDragging()) {
                    pSeek.setValue(f);
                    updateTimeLabels(p, d);
                }
                if (lyricsView != null && playerPage == PAGE_LYRICS) {
                    lyricsView.updatePlayback(p, !Player.paused);
                }
                if (sleepBadgeTv != null) {
                    String st = SleepTimer.statusText();
                    if (st != null) sleepBadgeTv.setText(st);
                }
            }
            h.postDelayed(this, queueOpen && playerPage == PAGE_LYRICS && !Player.paused ? 150L : 400L);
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

    void setPlayerPage(int page) {
        if (page != PAGE_QUEUE) setQueueSearch(false);
        playerPage = page;
        syncPlayerPageUi();
        if (page == PAGE_QUEUE && qList != null) {
            qList.setSelection(Math.max(0, qAdapter.viewPos(Player.index)));
        }
        updateBack();
    }

    // The body always fills the space above the controls, on Now Playing, Queue and Lyrics alike, so the
    // seekbar / play-pause row / volume bar sit at the exact same spot on every page (pinned above the dock).
    void applyPlayerBodyHeight() {
        if (playerBody == null || !(playerBody.getLayoutParams() instanceof LinearLayout.LayoutParams)) return;
        if (playerFiller != null) playerFiller.setVisibility(View.GONE);
        boolean now = playerPage != PAGE_QUEUE;   // Lyrics shares the Now Playing geometry, so every control sits on the same spot
        // Now Playing: body only as tall as its content, the seekbar + play/pause row follow right under the icon
        // row, and the volume bar stays at the bottom. Queue / Lyrics: body fills, controls pinned above the dock.
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) playerBody.getLayoutParams();
        int bh = now ? ViewGroup.LayoutParams.WRAP_CONTENT : 0;
        float bw = now ? 0f : 1f;
        if (lp.height != bh || lp.weight != bw) {
            lp.height = bh;
            lp.weight = bw;
            playerBody.setLayoutParams(lp);
        }
        if (playerBottom != null && playerBottom.getLayoutParams() instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams blp = (LinearLayout.LayoutParams) playerBottom.getLayoutParams();
            int ph = now ? 0 : ViewGroup.LayoutParams.WRAP_CONTENT;
            float pw = now ? 1f : 0f;
            if (blp.height != ph || blp.weight != pw) {
                blp.height = ph;
                blp.weight = pw;
                playerBottom.setLayoutParams(blp);
            }
            playerBottom.setPadding(dp(20), now ? dp(16) : dp(6), dp(20), dp(6));
        }
        if (playerGap != null) playerGap.setVisibility(now ? View.VISIBLE : View.GONE);
        if (playerGap2 != null) playerGap2.setVisibility(now ? View.VISIBLE : View.GONE);
    }

    void syncPlayerPageUi() {
        if (nowPane == null || qPane == null || lyricsPane == null) return;
        applyPlayerBodyHeight();
        // on Lyrics the (hidden) Now Playing pane still gives the body its height, so the controls don't move
        nowPane.setVisibility(playerPage == PAGE_NOW ? View.VISIBLE : (playerPage == PAGE_LYRICS ? View.INVISIBLE : View.GONE));
        qPane.setVisibility(playerPage == PAGE_QUEUE ? View.VISIBLE : View.GONE);
        lyricsPane.setVisibility(playerPage == PAGE_LYRICS ? View.VISIBLE : View.GONE);
        if (pPageSub != null) pPageSub.setVisibility(playerPage == PAGE_QUEUE ? View.VISIBLE : View.INVISIBLE);
        // the queue page is just the list + search bar: hide seekbar/controls/volume so search sits at the bottom
        if (playerBottom != null) {
            boolean lyHidden = playerPage == PAGE_LYRICS && !lyShown;
            playerBottom.setVisibility(playerPage == PAGE_QUEUE ? View.GONE : (lyHidden ? View.INVISIBLE : View.VISIBLE));
        }
        if (pPageTitle != null) {
            pPageTitle.setText(playerPage == PAGE_QUEUE ? "Queue" : (playerPage == PAGE_LYRICS ? "" : "Now Playing"));
            pPageTitle.setVisibility(playerPage == PAGE_LYRICS ? View.INVISIBLE : View.VISIBLE);   // empty top bar on Lyrics
        }
        if (pHistoryBtn != null) {
            pHistoryBtn.setVisibility(playerPage == PAGE_LYRICS ? View.INVISIBLE : View.VISIBLE);
        }
        if (lyricsView != null) lyricsView.setVisibility(playerPage == PAGE_LYRICS ? View.VISIBLE : View.GONE);
        if (lyStrip != null) lyStrip.setVisibility(playerPage == PAGE_LYRICS ? (lyShown ? View.VISIBLE : View.INVISIBLE) : View.GONE);
        if (playerPage == PAGE_LYRICS && qStack != null) qStack.post(new Runnable() {
            @Override
            public void run() {
                positionLyricsScrims();
            }
        });
        if (playerPage != lyPrevPage) {
            lyPrevPage = playerPage;
            if (playerPage == PAGE_LYRICS) lyricsChromeStart();
            else lyricsChromeRestore();
        }
        if (pQueueBtn != null) pQueueBtn.setColor(playerPage == PAGE_QUEUE ? ACC : IconView.ICON);
        updateDockColors();
        if (pLyricsBtn != null) {
            pLyricsBtn.setColor(playerPage == PAGE_LYRICS ? ACC : IconView.ICON);
        }
        if (playerPage == PAGE_LYRICS && lyricsView != null) {
            lyricsView.updatePlayback(Player.position(), !Player.paused);
        }
        updateKeepScreenOn();
    }

    // Close the soft keyboard + drop focus from the library search box (so it doesn't cover the player)
    void hideKeyboardAndClearFocus() {
        try {
            View f = getCurrentFocus();
            if (search != null && search.hasFocus()) search.clearFocus();
            if (qSearch != null && qSearch.hasFocus()) qSearch.clearFocus();
            if (f != null) f.clearFocus();
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) {
                View tok = f != null ? f : (search != null ? search : getWindow().getDecorView());
                im.hideSoftInputFromWindow(tok.getWindowToken(), 0);
                im.hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
            }
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ search icon behaviour

    void showImeFor(final EditText e) {
        e.requestFocus();
        e.post(new Runnable() {
            @Override
            public void run() {
                InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT);
            }
        });
    }

    boolean librarySearchVisible() {
        return searchBar != null && searchBar.getVisibility() == View.VISIBLE;
    }

    void setLibrarySearch(boolean show) {
        if (searchBar == null || search == null) return;
        if (show) {
            search.setHint(libSearchHint());
            searchBar.setVisibility(View.VISIBLE);
            showImeFor(search);
        } else {
            if (search.length() > 0) search.setText("");
            search.clearFocus();
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(search.getWindowToken(), 0);
            searchBar.setVisibility(View.GONE);
            libSearch = "";
            libHighlightKey = null;
            refreshLibResults();
            if (adapter != null) adapter.notifyDataSetChanged();
        }
    }

    // One search icon, always searching what is on screen: settings, the queue (also from Now Playing / Lyrics),
    // or the current library tab (songs / albums / artists / folders / playlists).
    void onSearchFab() {
        if (historyOpen) return;
        if (settingsOpen) {
            setSettingsSearch(!settingsSearchVisible());
            return;
        }
        if (queueOpen) {
            if (playerPage != PAGE_QUEUE) goPlayerPage(PAGE_QUEUE);
            setQueueSearch(playerPage == PAGE_QUEUE && queueSearchVisible() ? false : true);
            return;
        }
        setLibrarySearch(!librarySearchVisible());
    }

    // ------------------------------------------------------------------ Lyrics: auto-hiding controls
    // On the Lyrics page the top strip, the transport deck, the dock and the search button fade out after 3 s so the
    // lyrics fill the whole screen; touching / scrolling the lyrics brings them back for another 3 s.
    View[] lyChromeViews() {
        return new View[]{lyStrip, playerBottom, dockBar, searchFab, lyTopScrim, lyBotScrim};
    }

    void lyricsChromeStart() {
        h.removeCallbacks(lyHideRun);
        lyricsChromeRestore();
        if (lyTopScrim != null) lyTopScrim.setVisibility(View.VISIBLE);
        if (lyBotScrim != null) lyBotScrim.setVisibility(View.VISIBLE);
        positionLyricsScrims();
        h.postDelayed(lyHideRun, LY_HIDE_MS);
    }

    // everything back to normal (other pages, player closed)
    void lyricsChromeRestore() {
        h.removeCallbacks(lyHideRun);
        lyShown = true;
        boolean onLyrics = queueOpen && playerPage == PAGE_LYRICS;
        for (View v : lyChromeViews()) {
            if (v == null) continue;
            v.animate().cancel();
            v.setAlpha(1f);
            v.setTranslationY(0f);
            boolean scrim = v == lyTopScrim || v == lyBotScrim;
            if (scrim) v.setVisibility(onLyrics ? View.VISIBLE : View.GONE);
            else if (v == lyStrip) v.setVisibility(onLyrics ? View.VISIBLE : View.GONE);
            else if (v == playerBottom) v.setVisibility(playerPage == PAGE_QUEUE ? View.GONE : View.VISIBLE);
            else v.setVisibility(View.VISIBLE);
        }
    }

    void setLyricsChrome(final boolean show) {
        if (!queueOpen || playerPage != PAGE_LYRICS) return;
        if (lyShown == show) return;
        lyShown = show;
        for (final View v : lyChromeViews()) {
            if (v == null) continue;
            v.animate().cancel();
            boolean topEl = v == lyStrip || v == lyTopScrim;
            float hiddenShift = topEl ? -dp(10) : dp(16);
            if (show) {
                if (v.getVisibility() != View.VISIBLE) {
                    v.setAlpha(0f);
                    v.setTranslationY(hiddenShift);
                    v.setVisibility(View.VISIBLE);
                }
                v.animate().alpha(1f).translationY(0f).setDuration(280).setInterpolator(LY_EASING).start();
            } else {
                v.animate().alpha(0f).translationY(hiddenShift).setDuration(300).setInterpolator(LY_EASING)
                        .withEndAction(new Runnable() {
                            @Override
                            public void run() {
                                if (!lyShown) v.setVisibility(View.INVISIBLE);   // INVISIBLE keeps the layout, and drops touches
                            }
                        }).start();
            }
        }
    }

    void lyricsChromeTouch(MotionEvent ev) {
        if (!queueOpen || playerPage != PAGE_LYRICS || settingsOpen || historyOpen) return;
        int a = ev.getActionMasked();
        float rx = ev.getRawX(), ry = ev.getRawY();
        if (a == MotionEvent.ACTION_DOWN) {
            lyDownX = rx;
            lyDownY = ry;
            lySwipeHandled = false;
            lyTouchOnControls = lyShown && (touchInView(playerBottom, rx, ry)
                    || touchInView(dockBar, rx, ry)
                    || touchInView(lyStrip, rx, ry)
                    || touchInView(searchFab, rx, ry));
            if (lyTouchOnControls) {
                h.removeCallbacks(lyHideRun);
            }
        } else if (a == MotionEvent.ACTION_MOVE) {
            if (lyTouchOnControls) {
                h.removeCallbacks(lyHideRun);
                return;
            }
            if (!lySwipeHandled) {
                float dx = rx - lyDownX;
                float dy = ry - lyDownY;
                if (Math.abs(dy) > dp(24) && Math.abs(dy) > Math.abs(dx) * 1.3f) {
                    lySwipeHandled = true;
                    if (dy < 0) {
                        // Finger swiping UP reveals controls smoothly + resets 3s auto-hide
                        h.removeCallbacks(lyHideRun);
                        setLyricsChrome(true);
                        h.postDelayed(lyHideRun, LY_HIDE_MS);
                    } else {
                        // Finger swiping DOWN hides controls immediately
                        h.removeCallbacks(lyHideRun);
                        setLyricsChrome(false);
                    }
                }
            }
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
            if (lyTouchOnControls || lyShown) {
                h.removeCallbacks(lyHideRun);
                h.postDelayed(lyHideRun, LY_HIDE_MS);
            }
            lyTouchOnControls = false;
        }
    }

    // soft fades under the strip and above the deck, sized to the real positions of those controls
    void positionLyricsScrims() {
        if (lyTopSolid == null || lyBotSolid == null || lyStrip == null || playerBottom == null || queueView == null) return;
        if (queueView.getHeight() <= 0 || lyStrip.getHeight() <= 0 || playerBottom.getHeight() <= 0) return;
        int[] q = new int[2], s = new int[2], b = new int[2];
        queueView.getLocationInWindow(q);
        lyStrip.getLocationInWindow(s);
        playerBottom.getLocationInWindow(b);
        int topH = Math.max(dp(40), s[1] - q[1] + lyStrip.getHeight());
        int botH = Math.max(dp(60), queueView.getHeight() - (b[1] - q[1]));
        ViewGroup.LayoutParams tl = lyTopSolid.getLayoutParams();
        if (tl.height != topH) {
            tl.height = topH;
            lyTopSolid.setLayoutParams(tl);
        }
        ViewGroup.LayoutParams bl = lyBotSolid.getLayoutParams();
        if (bl.height != botH) {
            bl.height = botH;
            lyBotSolid.setLayoutParams(bl);
        }
    }

    // Queue <-> Now Playing by tap / back button: same slide, same duration and curve as the finger swipe,
    // so every way of switching between those two pages looks identical. (Lyrics keeps its instant switch.)
    void goPlayerPage(int page) {
        if (!queueOpen || page == playerPage) return;
        if (slAnimating || slActive || slideRoot == null || slideRoot.getWidth() <= 0
                || page == PAGE_LYRICS || playerPage == PAGE_LYRICS) {
            setPlayerPage(page);
            return;
        }
        if (slStaleOv != null) {
            slRemoveOverlay(slStaleOv);
            slStaleOv = null;
        }
        slW = slideRoot.getWidth();
        slDir = page == PAGE_QUEUE ? 1 : -1;   // Queue sits to the left of Now Playing in the dock order
        slX = 0;
        slLive.clear();
        slKind = SL_PLAYER_PAGE;
        slPrevPage = playerPage;
        slOverlay = slMakeOverlay(queueView, slideFrame);
        setPlayerPage(page);
        slApply(0);
        slActive = true;
        slFinish(true);
    }

    // player closes instantly (no slide animation)
    void animateCloseQueue() {
        if (!queueOpen || slAnimating) return;
        closeQueue();
    }

    void openQueue(int initialPage) {
        hideKeyboardAndClearFocus();
        queueOpen = true;
        playerPage = initialPage;
        applyPlayerBodyHeight();
        queueView.setVisibility(View.VISIBLE);
        int p = Player.position(), d = Player.duration();
        if (pSeek != null) pSeek.setValue(d > 0 ? p / (float) d : 0f);
        updateTimeLabels(p, d);
        updatePlayerUi();
        updateVolumeSlider();
        if (initialPage == PAGE_QUEUE && qList != null && Player.cur() != null) {
            qList.setSelection(Math.max(0, qAdapter.viewPos(Player.index)));
        }
        updateDockColors();
        updateKeepScreenOn();
        updateBack();
    }

    void closeQueue() {
        setQueueSearch(false);
        if (qSearch != null && qSearch.length() > 0) qSearch.setText("");
        qHighlight = -1;
        queueOpen = false;
        lyricsChromeRestore();
        lyPrevPage = -1;
        queueView.setVisibility(View.GONE);
        updateDockColors();
        updateKeepScreenOn();
        updateBack();
    }

    final Runnable hideUndoRun = new Runnable() {
        @Override
        public void run() {
            dismissQueueUndo(true);
        }
    };

    void showQueueItemMenu(final int pos) {
        if (pos < 0 || pos >= Player.queue.size()) return;
        final Player.Track t = Player.queue.get(pos);
        String[] items = new String[]{"Play next", "Add to queue", "Add to playlist", "Remove from queue"};
        new AlertDialog.Builder(this).setTitle(t.title).setItems(items, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface d, int which) {
                if (which == 0) {
                    if (pos == Player.index) {
                        Toast.makeText(MainActivity.this, "Already playing", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    int target = pos > Player.index ? Player.index + 1 : Player.index;
                    Player.move(pos, target);
                    Toast.makeText(MainActivity.this, "Will play next", Toast.LENGTH_SHORT).show();
                } else if (which == 1) {
                    Player.Track copy = new Player.Track(t.doc, t.uri, t.lrcUri, t.title, t.artist, t.album, t.akey, t.dur);
                    Player.add(MainActivity.this, Collections.singletonList(copy));
                    Toast.makeText(MainActivity.this, "Added to queue", Toast.LENGTH_SHORT).show();
                } else if (which == 2) {
                    if (t.doc == null) {
                        Toast.makeText(MainActivity.this, "Can't add this song", Toast.LENGTH_SHORT).show();
                    } else {
                        showPlaylistPicker(new ArrayList<>(Collections.singletonList(t.doc)));
                    }
                } else if (which == 3) {
                    removeQueueTrackWithUndo(pos);
                }
            }
        }).show();
    }

    void removeQueueTrackWithUndo(int pos) {
        if (pos < 0 || pos >= Player.queue.size()) return;
        if (Player.queue.size() <= 1 || pos == Player.index) {
            Player.remove(pos);
            return;
        }
        Player.Track removed = Player.removeReturning(pos);
        if (removed == null) return;
        undoTrack = removed;
        undoPos = pos;
        h.removeCallbacks(hideUndoRun);
        if (qUndoBar != null && qUndoText != null) {
            qUndoText.setText("Removed \"" + removed.title + "\"");
            qUndoBar.setVisibility(View.VISIBLE);
            h.postDelayed(hideUndoRun, 4500L);
        }
    }

    void dismissQueueUndo(boolean clearData) {
        h.removeCallbacks(hideUndoRun);
        if (clearData) {
            undoTrack = null;
            undoPos = -1;
        }
        if (qUndoBar != null) qUndoBar.setVisibility(View.GONE);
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

    LinearLayout buildQueue() {
        queueView = new LinearLayout(this);
        queueView.setOrientation(LinearLayout.VERTICAL);
        queueView.setBackgroundColor(BG);
        queueView.setClickable(true);
        queueView.setVisibility(View.GONE);
        qMain = new LinearLayout(this);
        qMain.setOrientation(LinearLayout.VERTICAL);
        qStack = new FrameLayout(this);

        // ---- Header: Page Title (Now Playing / Queue / Lyrics) | Equalizer on the top right ----
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(4), dp(8), dp(2));

        LinearLayout pTitles = new LinearLayout(this);
        pTitles.setOrientation(LinearLayout.VERTICAL);
        pTitles.setPadding(dp(12), dp(6), dp(6), dp(6));
        pPageTitle = tv(20, FG, true);
        pPageTitle.setText("Now Playing");
        pPageSub = tv(12, DIM, false);
        pPageSub.setText(" ");
        pPageSub.setPadding(0, dp(2), 0, 0);
        pPageSub.setVisibility(View.INVISIBLE);   // reserved on every page so the header never changes height
        pTitles.addView(pPageTitle);
        pTitles.addView(pPageSub);
        head.addView(pTitles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        pEqBtn = ctl("Equalizer", IconView.EQ, 0.95f, v -> EqController.showDialog(MainActivity.this,
                () -> syncActionStates(Player.cur())));
        pHistoryBtn = ctl("History & Replay", IconView.HISTORY, 0.95f, v -> openHistory());
        head.addView(pHistoryBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        // (the equalizer button lives in the Now Playing action row, before the three dots)
        qHeadFrame = new FrameLayout(this);
        qHeadFrame.addView(head, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        // extra room under the header (cancelled by the negative margin, so nothing else moves) lets the Lyrics song strip
        // sit lower, midway between the top of the screen and where the lyrics start
        qHeadFrame.setPadding(0, 0, 0, dp(LY_STRIP_DROP));
        qHeadFrame.setClipToPadding(false);   // otherwise the padding clips the lowered strip
        qHeadFrame.setClipChildren(false);
        LinearLayout.LayoutParams hfLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hfLp.bottomMargin = -dp(LY_STRIP_DROP);
        qMain.addView(qHeadFrame, hfLp);

        // ---- Middle switchable body: PAGE_NOW / PAGE_QUEUE / PAGE_LYRICS ----
        playerBody = new FrameLayout(this);

        // 1) PAGE_NOW: Artwork -> Song Name -> Artist Name -> Album -> Actions Row
        nowPane = new LinearLayout(this);
        nowPane.setOrientation(LinearLayout.VERTICAL);
        nowPane.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        nowPane.setPadding(dp(24), dp(4), dp(24), dp(6));

        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        int artPx = Math.max(dp(185), Math.min(dp(340), Math.min(screenW - dp(56), Math.round(screenH * 0.39f))));

        pArt = new ImageView(this);
        pArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pArt.setBackgroundColor(ARTBG);
        final float artRadius = dp(16);
        pArt.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), artRadius);
            }
        });
        pArt.setClipToOutline(true);

        final GestureDetector artGestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null || e2 == null) return false;
                float dx = e2.getX() - e1.getX();
                float dy = e2.getY() - e1.getY();
                if (dy > Math.abs(dx) * 1.2f && dy > dp(56)) {
                    animateCloseQueue();
                    return true;
                }
                return false;
            }
        });
        pArt.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return artGestures.onTouchEvent(event);
            }
        });
        nowPane.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                return artGestures.onTouchEvent(event);
            }
        });
        nowPane.addView(pArt, new LinearLayout.LayoutParams(artPx, artPx));

        pTitle = tv(20, FG, true);
        pTitle.setGravity(Gravity.CENTER_HORIZONTAL);
        pTitle.setSingleLine(true);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = dp(16);
        nowPane.addView(pTitle, tLp);

        pArtist = tv(15, 0xFFBDBDBD, false);
        pArtist.setGravity(Gravity.CENTER_HORIZONTAL);
        pArtist.setSingleLine(true);
        pArtist.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        aLp.topMargin = dp(3);
        nowPane.addView(pArtist, aLp);

        pAlbum = tv(13, 0xFF8A8A8A, false);
        pAlbum.setGravity(Gravity.CENTER_HORIZONTAL);
        pAlbum.setSingleLine(true);
        pAlbum.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams alLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alLp.topMargin = dp(2);
        nowPane.addView(pAlbum, alLp);

        // Action row (centred in the free space under the song info):
        // Favourite | Add to playlist | Shuffle | Repeat | Equalizer | More (Embed lyrics, Song info, Equalizer, Settings)
        LinearLayout actRow = new LinearLayout(this);
        actRow.setOrientation(LinearLayout.HORIZONTAL);
        actRow.setGravity(Gravity.CENTER);

        pFavBtn = ctl("Favourite", IconView.STAR, 1.0f, v -> toggleCurrentFav());
        pQueueBtn = ctl("Queue", IconView.QUEUE, 1.0f, v -> setPlayerPage(PAGE_QUEUE));   // not shown here; kept for state updates
        pAddPlBtn = ctl("Add to playlist", IconView.PLAYLIST_ADD, 1.0f, v -> {
            Player.Track tr = Player.cur();
            if (tr != null && tr.doc != null) showPlaylistPicker(Collections.singletonList(tr.doc));
        });
        pShuffleBtn = ctl("Shuffle", IconView.SHUFFLE, 1.0f, v -> Player.toggleShuffle());
        pRepeatBtn = ctl("Repeat", IconView.REPEAT, 1.0f, v -> Player.cycleRepeat());
        pMoreBtn = ctl("More options", IconView.MORE, 1.0f, v -> showNowPlayingMoreMenu());

        for (IconView btn : new IconView[]{pFavBtn, pAddPlBtn, pShuffleBtn, pRepeatBtn, pEqBtn, pMoreBtn}) {
            actRow.addView(btn, new LinearLayout.LayoutParams(0, dp(52), 1));
        }
        LinearLayout actSlot = new LinearLayout(this);
        actSlot.setOrientation(LinearLayout.VERTICAL);
        actSlot.setGravity(Gravity.CENTER);
        // nudge the icon row down so it sits midway between the album line and the seek bar; the negative bottom
        // margin cancels the nudge, so the seek bar / controls below keep their exact position
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(12);
        actLp.bottomMargin = -dp(12);
        actSlot.setClipChildren(false);
        nowPane.setClipChildren(false);
        nowPane.setClipToPadding(false);   // nowPane has bottom padding, which would otherwise clip the pressed highlight
        actSlot.setClipToPadding(false);
        playerBody.setClipChildren(false);
        qMain.setClipChildren(false);   // the pressed-state highlight reaches below the slot
        actSlot.addView(actRow, actLp);
        nowPane.addView(actSlot, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        playerBody.addView(nowPane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 2) PAGE_QUEUE: qPane holds qSubHead + DragList + qUndoBar
        qPane = new LinearLayout(this);
        qPane.setOrientation(LinearLayout.VERTICAL);
        qPane.setVisibility(View.GONE);
        LinearLayout qSubHead = new LinearLayout(this);
        qSubHead.setOrientation(LinearLayout.HORIZONTAL);
        qSubHead.setGravity(Gravity.CENTER_VERTICAL);
        qSubHead.setPadding(dp(16), dp(2), dp(12), dp(4));
        qCount = tv(12, DIM, false);
        qSubHead.addView(qCount, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView openLyrFromQ = tv(12, ACC, false);
        openLyrFromQ.setText("Lyrics");
        openLyrFromQ.setPadding(dp(6), dp(6), dp(6), dp(6));
        openLyrFromQ.setOnClickListener(v -> setPlayerPage(PAGE_LYRICS));
        qSubHead.addView(openLyrFromQ);
        TextView savePlBtn = tv(12, ACC, false);
        savePlBtn.setText("Save playlist");
        savePlBtn.setPadding(dp(6), dp(6), dp(6), dp(6));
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
        TextView shufQBtn = tv(12, ACC, false);
        shufQBtn.setText("Shuffle");
        shufQBtn.setPadding(dp(6), dp(6), dp(6), dp(6));
        shufQBtn.setOnClickListener(v -> {
            if (Player.shuffleUpcoming()) {
                Toast.makeText(MainActivity.this, "Shuffled upcoming songs", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(MainActivity.this, "Need at least 2 upcoming songs", Toast.LENGTH_SHORT).show();
            }
        });
        qSubHead.addView(shufQBtn);
        TextView clearQBtn = tv(12, DIM, false);
        clearQBtn.setText("Clear");
        clearQBtn.setPadding(dp(6), dp(6), dp(6), dp(6));
        clearQBtn.setOnClickListener(v -> {
            String[] opts = {"Clear upcoming", "Clear played history"};
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle("Clear queue")
                    .setItems(opts, (d, which) -> {
                        if (which == 0) {
                            Player.clearUpcoming();
                        } else if (!Player.clearHistory()) {
                            Toast.makeText(MainActivity.this, "No played history to clear", Toast.LENGTH_SHORT).show();
                        }
                    })
                    .show();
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
                Player.jump(qAdapter.realIndex(pos));
                goPlayerPage(PAGE_NOW);
            }
        });
        FrameLayout qFrame = new FrameLayout(this);
        qFrame.addView(qList, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        qResults = new LinearLayout(this);
        qResults.setOrientation(LinearLayout.VERTICAL);
        qResultsScroll = new ScrollView(this) {
            @Override
            protected void onMeasure(int w, int h) {
                int cap = Math.min(MeasureSpec.getSize(h), dp(300));
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
            }
        };
        GradientDrawable rbg = new GradientDrawable();
        rbg.setColor(CARD);
        rbg.setCornerRadius(dp(16));
        qResultsScroll.setBackground(rbg);
        qResultsScroll.setClipToOutline(true);
        qResultsScroll.setVerticalScrollBarEnabled(false);
        qResultsScroll.setVisibility(View.GONE);
        qResultsScroll.addView(qResults, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams rLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        rLp.setMargins(dp(8), 0, dp(8), dp(4));
        qFrame.addView(qResultsScroll, rLp);
        qPane.addView(qFrame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // search bar at the bottom of the queue
        LinearLayout qBar = new LinearLayout(this);
        qBar.setOrientation(LinearLayout.HORIZONTAL);
        qBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable qbg = new GradientDrawable();
        qbg.setColor(CARD);
        qbg.setCornerRadius(dp(24));
        qBar.setBackground(qbg);
        qSearchBar = qBar;
        qBar.setVisibility(View.GONE);   // appears when the search icon is tapped
        qSearch = new EditText(this);
        qSearch.setHint("Search in this queue\u2026");
        qSearch.setHintTextColor(DIM);
        qSearch.setTextColor(FG);
        qSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        qSearch.setSingleLine(true);
        qSearch.setBackground(null);
        qSearch.setPadding(dp(18), dp(10), dp(8), dp(10));
        qSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        final TextView qClear = tv(18, DIM, false);
        qClear.setText("\u2715");
        qClear.setGravity(Gravity.CENTER);
        qClear.setVisibility(View.GONE);
        qClear.setOnClickListener(v -> qSearch.setText(""));
        qSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                qFilter = s.toString().trim().toLowerCase(Locale.ROOT);
                qClear.setVisibility(qFilter.isEmpty() ? View.GONE : View.VISIBLE);
                qHighlight = -1;
                qAdapter.notifyDataSetChanged();
                updateQResults();
            }
        });
        qSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (!qFilter.isEmpty()) {
                    for (int i = 0; i < Player.queue.size(); i++) {
                        if (qMatch(Player.queue.get(i))) {
                            jumpToQueueTrack(i);
                            return true;
                        }
                    }
                }
                InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
                if (im != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
                return true;
            }
        });
        qSearch.setOnClickListener(v -> updateQResults());
        qBar.addView(qSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        qBar.addView(qClear, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout.LayoutParams qbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qbLp.setMargins(dp(12), dp(4), dp(12), dp(6));
        qPane.addView(qBar, qbLp);

        qUndoBar = new LinearLayout(this);
        qUndoBar.setOrientation(LinearLayout.HORIZONTAL);
        qUndoBar.setGravity(Gravity.CENTER_VERTICAL);
        qUndoBar.setPadding(dp(16), dp(8), dp(12), dp(8));
        GradientDrawable uBg = new GradientDrawable();
        uBg.setColor(SEL);
        uBg.setCornerRadius(dp(12));
        qUndoBar.setBackground(uBg);
        qUndoBar.setVisibility(View.GONE);
        qUndoText = tv(13, FG, false);
        qUndoText.setSingleLine(true);
        qUndoText.setEllipsize(TextUtils.TruncateAt.END);
        qUndoBar.addView(qUndoText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView undoBtn = tv(13, ACC, true);
        undoBtn.setText("UNDO");
        undoBtn.setPadding(dp(12), dp(4), dp(8), dp(4));
        undoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (undoTrack != null && undoPos >= 0) {
                    Player.insertAt(undoPos, undoTrack);
                }
                dismissQueueUndo(true);
            }
        });
        qUndoBar.addView(undoBtn);
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uLp.setMargins(dp(16), dp(4), dp(16), dp(6));
        qPane.addView(qUndoBar, uLp);
        playerBody.addView(qPane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // 3) PAGE_LYRICS: compact song header + full juni-font LyricsView
        lyricsPane = new LinearLayout(this);
        lyricsPane.setOrientation(LinearLayout.VERTICAL);
        lyricsPane.setVisibility(View.GONE);

        LinearLayout strip = new LinearLayout(this);
        lyStrip = strip;
        strip.setOrientation(LinearLayout.HORIZONTAL);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPadding(dp(34), dp(4), dp(10), dp(6));   // 34dp = lyrics text inset (24dp pad + 10dp glow room), so the art lines up with the lyrics
        pStripArt = new ImageView(this);
        pStripArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        pStripArt.setBackgroundColor(ARTBG);
        final float stripRad = dp(8);
        pStripArt.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View v, Outline outline) {
                outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), stripRad);
            }
        });
        pStripArt.setClipToOutline(true);
        strip.addView(pStripArt, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout stripCol = new LinearLayout(this);
        stripCol.setOrientation(LinearLayout.VERTICAL);
        pStripTitle = tv(15, FG, true);
        pStripSub = tv(12, DIM, false);
        for (TextView t : new TextView[]{pStripTitle, pStripSub}) {
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            stripCol.addView(t);
        }
        LinearLayout.LayoutParams scl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        scl.leftMargin = dp(12);
        strip.addView(stripCol, scl);

        pStripFavBtn = ctl("Favourite", IconView.STAR, 0.9f, v -> toggleCurrentFav());
        strip.addView(pStripFavBtn, new LinearLayout.LayoutParams(dp(38), dp(38)));
        // the song strip lives in the (empty) top bar on the Lyrics page; the header keeps its height, so nothing else moves
        strip.setVisibility(View.GONE);
        strip.setTranslationY(dp(LY_STRIP_DROP));
        qHeadFrame.addView(strip, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        lyricsView = new LyricsView(this);
        lyricsView.setBlurEnabled(lyricsBlurEnabled);
        lyricsView.setTint(LYTINT);
        lyricsView.setSeekListener(new LyricsView.SeekListener() {
            @Override
            public void onSeekToLine(long timeMs) {
                Player.seekTo((int) timeMs);
                if (Player.paused) Player.resume();
            }
        });
        lyricsView.setVisibility(View.GONE);   // added to qStack (full height, behind the controls)
        playerBody.addView(lyricsPane, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        qMain.addView(playerBody, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // ---- Bottom Deck: Scrubber -> Times -> [Lyrics | Shuffle | Prev | Play/Pause | Next | Repeat | Sleep] -> Volume Bar ----
        LinearLayout bottom = new LinearLayout(this);
        playerBottom = bottom;
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        bottom.setPadding(dp(20), dp(6), dp(20), dp(6));

        pSeek = new SeekCapsule(this, ACC, TRACK);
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
        // (the "1 / 1" track counter is no longer shown; qTrackPos stays unattached)
        qTimeRight.setGravity(Gravity.END);
        times.addView(qTimeRight, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        bottom.addView(times, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Transport: Lyrics | Prev | Play/Pause | Next | Sleep   (Shuffle and Repeat live in the Now Playing action row)
        LinearLayout ctr = new LinearLayout(this);
        ctr.setOrientation(LinearLayout.HORIZONTAL);
        ctr.setGravity(Gravity.CENTER_VERTICAL);
        ctr.setPadding(0, dp(4), 0, dp(4));

        pLyricsBtn = ctl("Lyrics", IconView.LYRICS, 0.95f, v -> {
            if (playerPage == PAGE_LYRICS) setPlayerPage(PAGE_NOW);
            else setPlayerPage(PAGE_LYRICS);
        });
        ctr.addView(pLyricsBtn, new LinearLayout.LayoutParams(0, dp(48), 1));

        ctr.addView(ctl("Previous", IconView.PREV, 1.25f, onPrev), new LinearLayout.LayoutParams(0, dp(52), 1.1f));

        pPlayPauseBtn = ctl("Play or pause", IconView.PAUSE, 1.5f, onToggle);
        pPlayPauseBtn.setColor(FG);
        GradientDrawable playBg = new GradientDrawable();
        playBg.setShape(GradientDrawable.OVAL);
        playBg.setColor(CARD);
        pPlayPauseBtn.setBackground(playBg);
        LinearLayout.LayoutParams ppLp = new LinearLayout.LayoutParams(dp(56), dp(56));
        ppLp.setMargins(dp(4), 0, dp(4), 0);
        ctr.addView(pPlayPauseBtn, ppLp);

        ctr.addView(ctl("Next", IconView.NEXT, 1.25f, onNext), new LinearLayout.LayoutParams(0, dp(52), 1.1f));

        FrameLayout sleepWrap = new FrameLayout(this);
        pSleepBtn = ctl("Sleep timer", IconView.SLEEP, 0.95f, v -> showSleepTimerDialog());
        sleepWrap.addView(pSleepBtn, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        sleepBadgeTv = tv(9, ACC, true);
        sleepBadgeTv.setGravity(Gravity.CENTER_HORIZONTAL);
        sleepBadgeTv.setVisibility(View.GONE);
        sleepWrap.addView(sleepBadgeTv, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        ctr.addView(sleepWrap, new LinearLayout.LayoutParams(0, dp(48), 1));

        bottom.addView(ctr, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Now Playing only: absorbs the spare height between play/pause and the volume bar, so the seekbar and
        // play/pause row sit right under the icon row while the volume bar stays pinned above the dock
        playerGap = new View(this);
        bottom.addView(playerGap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        playerGap.setVisibility(View.GONE);

        // Volume Bar IN LAST (matches juni-font VolumeRow: low speaker | capsule slider | high speaker)
        LinearLayout volRow = new LinearLayout(this);
        volRow.setOrientation(LinearLayout.HORIZONTAL);
        volRow.setGravity(Gravity.CENTER_VERTICAL);
        volRow.setPadding(0, dp(4), 0, 0);
        volRow.addView(new IconView(this, "Volume down", IconView.VOL_LOW).setScale(0.8f).decorative(),
                new LinearLayout.LayoutParams(dp(26), dp(28)));

        pVolume = new SeekCapsule(this, FG, TRACK);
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
        LinearLayout.LayoutParams volRowLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bottom.addView(volRow, volRowLp);

        // Now Playing only: second spacer under the volume bar, so it sits centred between play/pause and the dock
        playerGap2 = new View(this);
        bottom.addView(playerGap2, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        playerGap2.setVisibility(View.GONE);

        qMain.addView(bottom);

        // spare space under the controls on Now Playing, so the dock stays pinned to the bottom
        playerFiller = new View(this);
        qMain.addView(playerFiller, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        playerFiller.setVisibility(View.GONE);

        // empty slot where the pinned dock (outer frame) sits, so this page keeps exactly the same layout
        qMain.addView(new View(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dockHeight()));

        // Lyrics layer: full-height lyrics under the (fading) controls, so hiding / showing them never moves the text
        qStack.addView(lyricsView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final int FADE = dp(28);
        LinearLayout topS = new LinearLayout(this);
        topS.setOrientation(LinearLayout.VERTICAL);
        lyTopSolid = new View(this);
        lyTopSolid.setBackgroundColor(BG);
        topS.addView(lyTopSolid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(70)));
        View topFade = new View(this);
        lyTopFade = topFade;
        topFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{BG, BG & 0x00FFFFFF}));
        topS.addView(topFade, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FADE));
        topS.setVisibility(View.GONE);
        lyTopScrim = topS;
        qStack.addView(topS, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        LinearLayout botS = new LinearLayout(this);
        botS.setOrientation(LinearLayout.VERTICAL);
        View botFade = new View(this);
        lyBotFade = botFade;
        botFade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{BG & 0x00FFFFFF, BG}));
        botS.addView(botFade, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, FADE));
        lyBotSolid = new View(this);
        lyBotSolid.setBackgroundColor(BG);
        botS.addView(lyBotSolid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)));
        botS.setVisibility(View.GONE);
        lyBotScrim = botS;
        qStack.addView(botS, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        qStack.addView(qMain, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        qMain.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) {
                if (playerPage == PAGE_LYRICS) qStack.post(new Runnable() {
                    @Override
                    public void run() {
                        positionLyricsScrims();
                    }
                });
            }
        });
        queueView.addView(qStack, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return queueView;
    }


    /** Minimal stroke folder icon (same outline as IconView.FOLDER) tinted with the app accent, for the filter chip. */
    static final class FolderIconDrawable extends android.graphics.drawable.Drawable {
        private final Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final int size;

        FolderIconDrawable(int sizePx, int color) {
            size = sizePx;
            float u = sizePx / 24f;
            pt.setStyle(Paint.Style.STROKE);
            pt.setStrokeWidth(1.8f * u * 1.1f);
            pt.setStrokeJoin(Paint.Join.ROUND);
            pt.setStrokeCap(Paint.Cap.ROUND);
            pt.setColor(color);
            pt.setPathEffect(new android.graphics.CornerPathEffect(1.8f * u));
            setBounds(0, 0, sizePx, sizePx);
        }

        @Override
        public void draw(Canvas cv) {
            android.graphics.Rect b = getBounds();
            float u = b.width() / 24f;
            float ox = b.left, oy = b.top;
            path.reset();
            path.moveTo(ox + 3 * u, oy + 6 * u);
            path.lineTo(ox + 9.5f * u, oy + 6 * u);
            path.lineTo(ox + 11.5f * u, oy + 8.5f * u);
            path.lineTo(ox + 21 * u, oy + 8.5f * u);
            path.lineTo(ox + 21 * u, oy + 19 * u);
            path.lineTo(ox + 3 * u, oy + 19 * u);
            path.close();
            cv.drawPath(path, pt);
        }

        @Override
        public int getIntrinsicWidth() {
            return size;
        }

        @Override
        public int getIntrinsicHeight() {
            return size;
        }

        @Override
        public void setAlpha(int a) {
            pt.setAlpha(a);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
            pt.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }


    // ------------------------------------------------------------------ search (same behaviour everywhere)
    // Typing never filters the real list: a results popup (matches highlighted) appears over it, like the queue.
    // Tap a result - or press Enter for the first one - and the list scrolls to that row and highlights it.
    String libSearch = "";
    String libHighlightKey, libFirstKey;
    int rseq;
    ScrollView libResultsScroll;
    LinearLayout libResults;
    ScrollView settingsScroll, setResultsScroll;
    LinearLayout setResults;
    View setSearchBar;
    EditText setSearch;
    View setCardHighlighted;

    final Runnable libResRun = new Runnable() {
        @Override
        public void run() {
            refreshLibResults();
        }
    };

    int curViewMode() {
        return mode == 4 ? 5 : ((mode == 3 && (fPlaylistId > 0 || fPlaylistId == FAV_PID)) ? 4 : mode);
    }

    String libSearchHint() {
        switch (curViewMode()) {
            case 0:
                return "Search albums";
            case 1:
                return "Search artists";
            case 5:
                return "Search folders";
            case 3:
                return "Search playlists";
            case 4:
                return "Search in this playlist";
            default:
                return "Search songs";
        }
    }

    void hideImeFrom(View v) {
        try {
            if (v != null) v.clearFocus();
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null && v != null) im.hideSoftInputFromWindow(v.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
    }

    // every occurrence of every typed word, accent-coloured + bold (same look as the queue popup)
    CharSequence hilite(String text, String term) {
        if (text == null) return "";
        if (term == null || term.trim().isEmpty()) return text;
        String low = text.toLowerCase(Locale.ROOT);
        if (low.length() != text.length()) return text;
        android.text.SpannableString ss = new android.text.SpannableString(text);
        boolean any = false;
        for (String t : term.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            if (t.isEmpty()) continue;
            int from = 0, i;
            while ((i = low.indexOf(t, from)) >= 0) {
                ss.setSpan(new android.text.style.ForegroundColorSpan(ACC), i, i + t.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ss.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), i, i + t.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                from = i + t.length();
                any = true;
            }
        }
        return any ? ss : text;
    }

    ScrollView buildResultsPopup(LinearLayout box) {
        box.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this) {
            @Override
            protected void onMeasure(int w, int h) {
                int cap = Math.min(MeasureSpec.getSize(h), dp(300));
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST));
            }
        };
        GradientDrawable rbg = new GradientDrawable();
        rbg.setColor(CARD);
        rbg.setCornerRadius(dp(16));
        sv.setBackground(rbg);
        sv.setClipToOutline(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setVisibility(View.GONE);
        sv.addView(box, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    View resultDivider() {
        View div = new View(this);
        div.setBackgroundColor(LINE);
        div.setLayoutParams(dividerLp());
        return div;
    }

    LinearLayout.LayoutParams dividerLp() {
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
        dl.setMargins(dp(12), 0, dp(12), 0);
        return dl;
    }

    // one popup row: [art] title / sub ........ right
    View resultRow(boolean withArt, String akey, String t1, String t2, String right, String term, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), dp(8), dp(12), dp(8));
        if (withArt) {
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackgroundColor(ARTBG);
            row.addView(img, new LinearLayout.LayoutParams(dp(44), dp(44)));
            ArtCache.load(img, akey);
        }
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView a1 = tv(15, FG, false);
        TextView a2 = tv(12, DIM, false);
        a1.setText(hilite(t1, term));
        a2.setText(hilite(t2, term));
        for (TextView x : new TextView[]{a1, a2}) {
            x.setSingleLine(true);
            x.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(x);
        }
        a2.setVisibility(t2 == null || t2.isEmpty() ? View.GONE : View.VISIBLE);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        cl.leftMargin = withArt ? dp(12) : 0;
        row.addView(col, cl);
        if (right != null && !right.isEmpty()) {
            TextView r = tv(12, DIM, false);
            r.setText(right);
            r.setPadding(dp(8), 0, 0, 0);
            row.addView(r);
        }
        row.setOnClickListener(l);
        return row;
    }

    // identity of a row for search jump/highlight (artists, albums and folders are keyed by their text column)
    String hlKey(Cursor c, int vm) {
        return (vm == 0 || vm == 1 || vm == 5) ? c.getString(0) : Long.toString(c.getLong(0));
    }

    // {key, title, subtitle, right-hand text, art key} for one row of the current library view
    String[] rowOf(Cursor c, int vm) {
        String key = hlKey(c, vm);
        if (vm == 0) {
            String y = c.getInt(4) > 0 ? " \u00B7 " + c.getInt(4) : "";
            return new String[]{key, c.getString(1), c.getString(2) + " \u00B7 " + plural(c.getLong(3), "song", "songs") + y,
                    fmtTotal(c.getLong(5)), c.getString(0)};
        }
        if (vm == 1 || vm == 5) {
            return new String[]{key, c.getString(0), plural(c.getLong(2), "album", "albums") + " \u00B7 " + plural(c.getLong(1), "song", "songs"),
                    fmtTotal(c.getLong(3)), c.getString(4)};
        }
        if (vm == 3) {
            return new String[]{key, c.getString(1), plural(c.getLong(2), "song", "songs"), fmtTotal(c.getLong(3)), c.getString(4)};
        }
        if (vm == 4) {
            String sub = isFavPl() ? c.getString(2) + " \u00B7 " + c.getString(3) : c.getString(2) + " \u00B7 " + fmtDur(c.getLong(4));
            return new String[]{key, c.getString(1), sub, fmtDur(c.getLong(4)), c.getString(5)};
        }
        return new String[]{key, c.getString(1), c.getString(2) + " \u00B7 " + c.getString(3), fmtDur(c.getLong(4)), c.getString(5)};
    }

    void refreshLibResults() {
        if (libResultsScroll == null) return;
        final String term = libSearch.trim();
        if (!librarySearchVisible() || term.isEmpty()) {
            rseq++;
            libFirstKey = null;
            libResults.removeAllViews();
            libResultsScroll.setVisibility(View.GONE);
            return;
        }
        final int rs = ++rseq;
        final int m = mode, sort = sortIdx[m], vm = curViewMode();
        final String qa = fArtist, qb = fAlbum, qf = fFolder;
        final long qPid = fPlaylistId;
        ex.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ArrayList<String> a = new ArrayList<>();
                    String sql = listSql(m, sort, a, qa, qb, qf, term, qPid) + " LIMIT 100";
                    Cursor c = db.rawQuery(sql, a.toArray(new String[0]));
                    final ArrayList<String[]> rows = new ArrayList<>();
                    try {
                        while (c.moveToNext()) rows.add(rowOf(c, vm));
                    } finally {
                        c.close();
                    }
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (rs != rseq || isDestroyed()) return;
                            showLibResults(rows, term);
                        }
                    });
                } catch (Exception ignored) {
                }
            }
        });
    }

    void showLibResults(ArrayList<String[]> rows, String term) {
        libResults.removeAllViews();
        libFirstKey = rows.isEmpty() ? null : rows.get(0)[0];
        for (int i = 0; i < rows.size(); i++) {
            final String[] r = rows.get(i);
            if (i > 0) libResults.addView(resultDivider());
            libResults.addView(resultRow(true, r[4], r[1], r[2], r[3], term, v -> jumpToLibRow(r[0])));
        }
        if (rows.isEmpty()) {
            TextView none = tv(14, DIM, false);
            none.setText("No matches");
            none.setPadding(dp(18), dp(16), dp(18), dp(16));
            libResults.addView(none);
        }
        libResultsScroll.setVisibility(View.VISIBLE);
        libResultsScroll.scrollTo(0, 0);
    }

    // scroll the (unfiltered) list to a row and tint it for a few seconds
    void jumpToLibRow(final String key) {
        hideImeFrom(search);
        if (libResultsScroll != null) libResultsScroll.setVisibility(View.GONE);
        Cursor c = adapter.c;
        if (c == null || key == null) return;
        int vm = adapter.m, found = -1;
        for (int i = 0, n = c.getCount(); i < n; i++) {
            if (c.moveToPosition(i) && key.equals(hlKey(c, vm))) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            Toast.makeText(this, "Not in this list", Toast.LENGTH_SHORT).show();
            return;
        }
        libHighlightKey = key;
        adapter.notifyDataSetChanged();
        final int pos = found;
        final Runnable scroll = () -> list.setSelectionFromTop(pos, dp(24));
        list.post(scroll);
        list.postDelayed(scroll, 300);   // again after the keyboard has finished closing
        list.postDelayed(() -> {
            if (key.equals(libHighlightKey)) {
                libHighlightKey = null;
                adapter.notifyDataSetChanged();
            }
        }, 4500);
    }

    // the library view changed (tab, drill-down, back): new hint + results for the new view
    void onLibContextChanged() {
        libHighlightKey = null;
        if (search != null && librarySearchVisible()) {
            search.setHint(libSearchHint());
            refreshLibResults();
        }
    }

    // ---- queue search pill: hidden until the search icon is tapped
    boolean queueSearchVisible() {
        return qSearchBar != null && qSearchBar.getVisibility() == View.VISIBLE;
    }

    void setQueueSearch(boolean show) {
        if (qSearchBar == null || qSearch == null) return;
        if (show) {
            qSearchBar.setVisibility(View.VISIBLE);
            showImeFor(qSearch);
        } else {
            if (qSearch.length() > 0) qSearch.setText("");
            hideImeFrom(qSearch);
            qSearchBar.setVisibility(View.GONE);
            if (qResultsScroll != null) qResultsScroll.setVisibility(View.GONE);
        }
    }

    // ---- settings search
    boolean settingsSearchVisible() {
        return setSearchBar != null && setSearchBar.getVisibility() == View.VISIBLE;
    }

    void setSettingsSearch(boolean show) {
        if (setSearchBar == null || setSearch == null) return;
        if (show) {
            setSearchBar.setVisibility(View.VISIBLE);
            showImeFor(setSearch);
        } else {
            if (setSearch.length() > 0) setSearch.setText("");
            hideImeFrom(setSearch);
            setSearchBar.setVisibility(View.GONE);
            if (setResultsScroll != null) setResultsScroll.setVisibility(View.GONE);
        }
    }

    View settingsFirstHit;

    void refreshSettingsResults() {
        if (setResultsScroll == null || settingsContent == null) return;
        String term = setSearch == null ? "" : setSearch.getText().toString().trim();
        settingsFirstHit = null;
        if (!settingsSearchVisible() || term.isEmpty()) {
            setResults.removeAllViews();
            setResultsScroll.setVisibility(View.GONE);
            return;
        }
        String[] words = term.toLowerCase(Locale.ROOT).split("\\s+");
        setResults.removeAllViews();
        String section = "";
        int n = 0;
        for (int i = 0; i < settingsContent.getChildCount(); i++) {
            View v = settingsContent.getChildAt(i);
            if (v instanceof TextView) {
                section = ((TextView) v).getText().toString();
                continue;
            }
            if (!(v.getTag() instanceof String[])) continue;
            final String[] tg = (String[]) v.getTag();
            String hay = (tg[0] + " " + tg[1] + " " + section).toLowerCase(Locale.ROOT);
            boolean ok = true;
            for (String w : words) if (!w.isEmpty() && !hay.contains(w)) ok = false;
            if (!ok) continue;
            final View card = v;
            if (n == 0) settingsFirstHit = card;
            if (n > 0) setResults.addView(resultDivider());
            n++;
            setResults.addView(resultRow(false, null, tg[0], tg[1], section, term, x -> jumpToSettingsCard(card)));
        }
        if (n == 0) {
            TextView none = tv(14, DIM, false);
            none.setText("No matches");
            none.setPadding(dp(18), dp(16), dp(18), dp(16));
            setResults.addView(none);
        }
        setResultsScroll.setVisibility(View.VISIBLE);
        setResultsScroll.scrollTo(0, 0);
    }

    void setCardColor(View card, int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);
    }

    void jumpToSettingsCard(final View card) {
        hideImeFrom(setSearch);
        if (setResultsScroll != null) setResultsScroll.setVisibility(View.GONE);
        if (card.getParent() != settingsContent || settingsScroll == null) return;
        if (setCardHighlighted != null && setCardHighlighted != card) setCardColor(setCardHighlighted, CARD);
        setCardHighlighted = card;
        setCardColor(card, (ACC & 0x00FFFFFF) | 0x40000000);
        final Runnable scroll = () -> settingsScroll.smoothScrollTo(0, Math.max(0, card.getTop() - dp(40)));
        settingsScroll.post(scroll);
        settingsScroll.postDelayed(scroll, 300);
        settingsScroll.postDelayed(() -> {
            if (setCardHighlighted == card) {
                setCardColor(card, CARD);
                setCardHighlighted = null;
            }
        }, 4500);
    }

    String readableTreePath(Uri t) {
        try {
            String id = DocumentsContract.getTreeDocumentId(t);   // e.g. "primary:Music"
            int i = id.indexOf(':');
            String vol = i >= 0 ? id.substring(0, i) : id;
            String rel = i >= 0 ? id.substring(i + 1) : "";
            String base = "primary".equals(vol) ? "/storage/emulated/0" : "/storage/" + vol;
            return rel.isEmpty() ? base : base + "/" + rel;
        } catch (Exception e) {
            return Uri.decode(leafName(t.toString()));
        }
    }

    // ------------------------------------------------------------------ formatting

    // ------------------------------------------------------------------ queue search popup

    boolean qMatch(Player.Track t) {
        return (t.title != null && t.title.toLowerCase(Locale.ROOT).contains(qFilter))
                || (t.artist != null && t.artist.toLowerCase(Locale.ROOT).contains(qFilter))
                || (t.album != null && t.album.toLowerCase(Locale.ROOT).contains(qFilter));
    }

    CharSequence qHilite(String text) {
        if (text == null) return "";
        int i = qFilter.isEmpty() ? -1 : text.toLowerCase(Locale.ROOT).indexOf(qFilter);
        if (i < 0 || text.length() != text.toLowerCase(Locale.ROOT).length()) return text;
        android.text.SpannableString ss = new android.text.SpannableString(text);
        ss.setSpan(new android.text.style.ForegroundColorSpan(ACC), i, i + qFilter.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        ss.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), i, i + qFilter.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ss;
    }

    void updateQResults() {
        if (qResults == null || qResultsScroll == null) return;
        qResults.removeAllViews();
        if (qFilter.isEmpty()) {
            qResultsScroll.setVisibility(View.GONE);
            return;
        }
        int n = 0;
        for (int i = 0; i < Player.queue.size() && n < 100; i++) {
            final Player.Track t = Player.queue.get(i);
            if (!qMatch(t)) continue;
            if (n > 0) {
                View div = new View(this);
                div.setBackgroundColor(LINE);
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1);
                dl.setMargins(dp(12), 0, dp(12), 0);
                qResults.addView(div, dl);
            }
            n++;
            final int real = i;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(8), dp(12), dp(8));
            ImageView img = new ImageView(this);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setBackgroundColor(ARTBG);
            row.addView(img, new LinearLayout.LayoutParams(dp(44), dp(44)));
            ArtCache.load(img, t.akey);
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = tv(15, FG, false);
            TextView t2 = tv(12, DIM, false);
            TextView t3 = tv(12, DIM, false);
            t1.setText(qHilite(t.title));
            t2.setText(qHilite(t.artist));
            t3.setText(qHilite(t.album));
            for (TextView x : new TextView[]{t1, t2, t3}) {
                x.setSingleLine(true);
                x.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(x);
            }
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            cl.leftMargin = dp(12);
            row.addView(col, cl);
            TextView dur = tv(12, DIM, false);
            dur.setText(fmtDur(t.dur));
            dur.setPadding(dp(8), 0, 0, 0);
            row.addView(dur);
            row.setOnClickListener(v -> jumpToQueueTrack(real));
            qResults.addView(row);
        }
        if (n == 0) {
            TextView none = tv(14, DIM, false);
            none.setText("No matches");
            none.setPadding(dp(18), dp(16), dp(18), dp(16));
            qResults.addView(none);
        }
        qResultsScroll.setVisibility(View.VISIBLE);
        qResultsScroll.scrollTo(0, 0);
    }

    // scroll the (unfiltered) queue to a track and highlight its row for a few seconds
    void jumpToQueueTrack(final int real) {
        if (real < 0 || real >= Player.queue.size()) return;
        if (qResultsScroll != null) qResultsScroll.setVisibility(View.GONE);
        if (qSearch != null) {
            InputMethodManager im = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(qSearch.getWindowToken(), 0);
            qSearch.clearFocus();
        }
        qHighlight = real;
        qAdapter.notifyDataSetChanged();
        final Runnable scroll = () -> qList.setSelectionFromTop(real, dp(24));
        qList.post(scroll);
        qList.postDelayed(scroll, 300); // again after the keyboard has finished closing
        qList.postDelayed(() -> {
            if (qHighlight == real) {
                qHighlight = -1;
                qAdapter.notifyDataSetChanged();
            }
        }, 4500);
    }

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

    int dockHeight() {
        return dp(52);
    }

    // highlight for the dock: the screen currently shown (or the explicit target while a swipe is in progress)
    void updateDockColors() {
        int want = queueOpen ? (playerPage == PAGE_QUEUE ? POS_QUEUE : POS_PLAYER) : mode;
        updateDockColors(want);
    }

    void updateDockColors(int want) {
        for (int i = 0; i < tabs.length; i++) {
            if (tabs[i] != null) tabs[i].setColor(i == want ? ACC : DIM);
        }
        if (qTab != null) qTab.setColor(want == POS_QUEUE ? ACC : DIM);
        if (plTab != null) plTab.setColor(want == POS_PLAYER ? ACC : DIM);
    }

    // The one bottom dock, pinned in the outer frame above both pages (library and player), so it never moves
    // while the pages slide: Queue | Player | Folders | Songs | Albums | Artists | Playlists | Search
    // (swipe order follows this exact order, see DOCK_ORDER)
    LinearLayout buildDock() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(BG);
        row.setClickable(true);
        final int[] tabIcons = {IconView.ALBUM, IconView.ARTIST, IconView.SONG, IconView.PLAYLIST, IconView.FOLDER};
        for (int k = 0; k < DOCK_ORDER.length; k++) {
            final int idx = DOCK_ORDER[k];
            IconView t;
            if (idx == POS_QUEUE) {
                t = new IconView(this, "Queue", IconView.QUEUE);
                t.setColor(DIM);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (queueOpen) {
                            if (playerPage != PAGE_QUEUE) goPlayerPage(PAGE_QUEUE);
                        } else {
                            openQueue(PAGE_QUEUE);
                        }
                    }
                });
                qTab = t;
            } else if (idx == POS_PLAYER) {
                t = new IconView(this, "Player", IconView.PLAYER);
                t.setColor(DIM);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (queueOpen) {
                            if (playerPage != PAGE_NOW) goPlayerPage(PAGE_NOW);
                        } else {
                            openQueue(PAGE_NOW);
                        }
                    }
                });
                plTab = t;
            } else {
                String label = TABS[idx].charAt(0) + TABS[idx].substring(1).toLowerCase(Locale.ROOT);
                t = new IconView(this, label, tabIcons[idx]);
                t.setColor(idx == mode && !queueOpen ? ACC : DIM);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (queueOpen) {
                            closeQueue();
                            if (mode != idx) selectTab(idx);
                        } else {
                            selectTab(idx);
                        }
                    }
                });
                tabs[idx] = t;
            }
            row.addView(t, new LinearLayout.LayoutParams(0, dp(48), 1));
        }
        // empty slot at the end of the bar: the always-visible search button floats over it
        row.addView(new View(this), new LinearLayout.LayoutParams(dp(56), dp(48)));
        row.setPadding(0, 0, 0, dp(4));
        return row;
    }

    void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        final FrameLayout frame = new FrameLayout(this);
        slideRoot = root;
        slideFrame = frame;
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
        libTitle = tv(20, FG, true);
        libTitle.setText("mus");
        statsTv = tv(12, DIM, false);
        statsTv.setText(" ");
        statsTv.setPadding(0, dp(2), 0, dp(2));
        statsTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showStats();
            }
        });
        titles.addView(libTitle);
        titles.addView(statsTv);
        top.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        IconView historyBtn = ctl("History & Replay", IconView.HISTORY, 0.95f, v -> openHistory());
        top.addView(historyBtn, new LinearLayout.LayoutParams(dp(40), dp(40)));
        refresh = new RefreshView(this);
        root.addView(top);

        // the dock is a single pinned bar in the outer frame (see below); this page only reserves its space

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
        selectBarHost.addView(batchBtn("Fav", v -> collectSelectedTracks(5)));
        selectBarHost.addView(batchBtn("+ List", v -> collectSelectedTracks(3)));
        selectBarHost.addView(batchBtn("All", v -> selectAllVisible()));
        selectBarHost.addView(ctl("Cancel selection", IconView.CLOSE, 0.8f, v -> exitSelection()),
                new LinearLayout.LayoutParams(dp(34), dp(34)));
        root.addView(selectBarHost);

        // active filter chip
        chip = tv(13, FG, false);
        chip.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(SEL);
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
                final int sortMode = (mode == 3 && isFavPl()) ? 2 : mode;
                new AlertDialog.Builder(MainActivity.this).setTitle("Sort by")
                        .setSingleChoiceItems(SORT_NAMES[sortMode], sortIdx[sortMode], new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                sortIdx[sortMode] = which;
                                prefs.edit().putInt("sort" + sortMode, which).apply();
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
        slideBody = body;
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
                } else if (vm == 5) {
                    navStack.add(snapshot());
                    fFolder = c.getString(0);
                    fArtist = null;
                    fAlbum = null;
                    fAlbumName = null;
                    mode = 2;
                    if (sortIdx[2] == 2) sortIdx[2] = 0;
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
                else if (vm == 5) showPlayMenu(5, c.getString(0), c.getString(0), -1);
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
                else if (mode == 3 && !inPl()) showCreatePlaylistDialog(null);
            }
        });
        body.addView(empty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        list.setEmptyView(empty);
        libResults = new LinearLayout(this);
        libResultsScroll = buildResultsPopup(libResults);
        FrameLayout.LayoutParams lrLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lrLp.setMargins(dp(8), 0, dp(8), dp(4));
        body.addView(libResultsScroll, lrLp);
        root.addView(body, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // search bar at the bottom
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable sg = new GradientDrawable();
        sg.setColor(CARD);
        sg.setCornerRadius(dp(24));
        bar.setBackground(sg);
        bar.setVisibility(View.GONE);
        searchBar = bar;
        search = new EditText(this);
        search.setHint(libSearchHint());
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
                libSearch = s.toString();
                clearBtn.setVisibility(libSearch.isEmpty() ? View.GONE : View.VISIBLE);
                h.removeCallbacks(libResRun);
                h.postDelayed(libResRun, 120);
            }
        });
        search.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (libFirstKey != null && !libSearch.trim().isEmpty()) jumpToLibRow(libFirstKey);
                else hideImeFrom(v);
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
        blp.setMargins(dp(12), dp(6), dp(64), dp(2));
        root.addView(bar, blp);

        // empty slot at the very bottom, below the search bar, where the pinned dock sits
        root.addView(new View(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dockHeight()));

        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        root.requestFocus();
        frame.addView(root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(buildQueue(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // pinned dock: above both pages (they slide underneath it), below settings and the search button
        dockBar = buildDock();
        frame.addView(dockBar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
        updateDockColors();
        frame.addView(buildHistory(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        frame.addView(buildSettings(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // search icon that stays on top of every screen (library, player, queue, settings)
        searchFab = new IconView(this, "Search", IconView.SEARCH);
        searchFab.setColor(FG);
        GradientDrawable fabBg = new GradientDrawable();
        fabBg.setShape(GradientDrawable.OVAL);
        fabBg.setColor(CARD);
        fabBg.setStroke(dp(1), LINE);
        searchFab.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33FFFFFF), fabBg,
                new android.graphics.drawable.ShapeDrawable(new android.graphics.drawable.shapes.OvalShape())));
        searchFab.setOnClickListener(v -> onSearchFab());
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.END);
        fabLp.setMargins(0, 0, dp(6), dp(4));
        frame.addView(searchFab, fabLp);
        setContentView(frame);
    }

    // ------------------------------------------------------------------ Three-dot menu & Find Lyrics

    void showNowPlayingMoreMenu() {
        Player.Track t = Player.cur();
        if (t == null) {
            // nothing playing: only the entries that don't need a song
            new AlertDialog.Builder(this)
                    .setItems(new String[]{"Equalizer", "Settings"}, new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface d, int which) {
                            if (which == 0) EqController.showDialog(MainActivity.this, () -> syncActionStates(Player.cur()));
                            else openSettings();
                        }
                    })
                    .show();
            return;
        }
        String[] items = new String[]{"Embed lyrics", "Song info", "Equalizer", "Settings"};
        new AlertDialog.Builder(this)
                .setTitle(t.title)
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) showEmbedLyricsOptions();
                        else if (which == 1) showCurrentTrackInfo();
                        else if (which == 2) EqController.showDialog(MainActivity.this, () -> syncActionStates(Player.cur()));
                        else openSettings();
                    }
                })
                .show();
    }

    void showEmbedLyricsOptions() {
        final Player.Track track = Player.cur();
        if (track == null) return;
        String[] items = new String[]{"Find lyrics", "Paste lyrics"};
        new AlertDialog.Builder(this)
                .setTitle("Embed lyrics")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) showFindLyricsProviders();
                        else showPasteLyricsDialog(track);
                    }
                })
                .show();
    }

    void showPasteLyricsDialog(final Player.Track track) {
        final EditText input = new EditText(this);
        input.setHint("Paste lyrics here");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setSingleLine(false);
        input.setMinLines(8);
        input.setMaxLines(14);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setVerticalScrollBarEnabled(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(18), dp(8), dp(18), dp(4));
        wrap.addView(input, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Paste lyrics")
                .setView(wrap)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Embed", null)
                .create();
        dlg.getWindow().setSoftInputMode(
                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                        | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dlg.show();
        input.requestFocus();
        // Override so the dialog stays open when nothing was pasted
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) {
                Toast.makeText(MainActivity.this, "Paste some lyrics first", Toast.LENGTH_SHORT).show();
                return;
            }
            dlg.dismiss();
            int kind = LyricsFinder.KIND_PLAIN;
            if (text.matches("(?s).*<\\d+:\\d+(?:\\.\\d+)?>.*")) kind = LyricsFinder.KIND_SYLLABLE;
            else if (java.util.regex.Pattern.compile("^\\[\\d+:\\d+(?:[.:]\\d+)?\\][^\\n\\[]*\\[\\d+:\\d+(?:[.:]\\d+)?\\][^\\n\\[]*\\[\\d+:\\d+(?:[.:]\\d+)?\\]", java.util.regex.Pattern.MULTILINE).matcher(text).find()) kind = LyricsFinder.KIND_SYLLABLE;
            else if (text.matches("(?s).*\\[\\d+:\\d+(?:\\.\\d+)?\\].*")) kind = LyricsFinder.KIND_SIMPLE_LRC;
            embedFetchedLyrics(new LyricsFinder.SearchResult("Pasted", text, kind, null), track);
        });
    }

    void showFindLyricsProviders() {
        final Player.Track track = Player.cur();
        if (track == null) return;
        String[] rows = new String[LyricsFinder.PROVIDERS.length];
        for (int i = 0; i < LyricsFinder.PROVIDERS.length; i++) {
            rows[i] = LyricsFinder.PROVIDERS[i] + "  \u2014  " + LyricsFinder.PROVIDER_SUBS[i];
        }
        new AlertDialog.Builder(this)
                .setTitle("Find lyrics \u00B7 Pick provider")
                .setItems(rows, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        runProviderSearch(LyricsFinder.PROVIDERS[which], track);
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    void runProviderSearch(final String provider, final Player.Track track) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(22), dp(18), dp(22), dp(18));
        ProgressBar pb = new ProgressBar(this);
        box.addView(pb, new LinearLayout.LayoutParams(dp(28), dp(28)));
        TextView msgTv = tv(14, FG, false);
        msgTv.setText("Searching " + provider + "\u2026\n" + track.title);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        mlp.leftMargin = dp(16);
        box.addView(msgTv, mlp);

        final boolean[] cancelled = {false};
        final AlertDialog progDlg = new AlertDialog.Builder(this)
                .setTitle("Finding lyrics")
                .setView(box)
                .setNegativeButton("Cancel", (d, w) -> cancelled[0] = true)
                .show();
        progDlg.setOnCancelListener(d -> cancelled[0] = true);

        lyricsEx.execute(new Runnable() {
            @Override
            public void run() {
                final LyricsFinder.SearchResult res = LyricsFinder.searchProvider(provider, track);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed() || cancelled[0]) return;
                        try {
                            progDlg.dismiss();
                        } catch (Exception ignored) {
                        }
                        if (res.lyricsText == null || res.lyricsText.isEmpty()) {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle(provider)
                                    .setMessage(res.error != null ? res.error : "No lyrics found.")
                                    .setPositiveButton("Try another provider", (d, w) -> showFindLyricsProviders())
                                    .setNegativeButton("Close", null)
                                    .show();
                            return;
                        }
                        showFetchedLyricsPreview(res, track);
                    }
                });
            }
        });
    }

    void showFetchedLyricsPreview(final LyricsFinder.SearchResult res, final Player.Track track) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(18), dp(8), dp(18), dp(8));

        TextView badge = tv(13, ACC, true);
        badge.setText("Type: " + res.kindLabel() + "  \u00B7  Provider: " + res.provider);
        badge.setPadding(0, dp(2), 0, dp(8));
        wrap.addView(badge);

        ScrollView sv = new ScrollView(this);
        TextView preview = tv(13, FG, false);
        preview.setText(res.lyricsText);
        preview.setTextIsSelectable(true);
        preview.setLineSpacing(dp(2), 1.15f);
        sv.addView(preview);
        wrap.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(300)));

        new AlertDialog.Builder(this)
                .setTitle(track.title)
                .setView(wrap)
                .setPositiveButton("Embed", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        embedFetchedLyrics(res, track);
                    }
                })
                .setNeutralButton("Providers", (d, w) -> showFindLyricsProviders())
                .setNegativeButton("Cancel", null)
                .show();
    }

    void embedFetchedLyrics(final LyricsFinder.SearchResult res, final Player.Track track) {
        final String embedPayload = res.embedText();
        lyricsEx.execute(new Runnable() {
            @Override
            public void run() {
                String ext = "";
                if (track.doc != null) {
                    Cursor c = db.rawQuery("SELECT ext FROM songs WHERE doc=? LIMIT 1", new String[]{track.doc});
                    try {
                        if (c.moveToFirst()) ext = nz(c.getString(0));
                    } finally {
                        c.close();
                    }
                }
                final TagEditor.WriteResult wr = TagEditor.embedLyrics(MainActivity.this, track.uri, ext, embedPayload);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed()) return;
                        if (wr.ok) {
                            Lyrics.Result parsed = Lyrics.parse(embedPayload);
                            Lyrics.putCache(track.uri, parsed);
                            Player.Track cur = Player.cur();
                            if (cur != null && cur.uri.equals(track.uri)) {
                                curLyrics = parsed;
                                if (lyricsView != null) {
                                    lyricsView.setLyrics(parsed);
                                    lyricsView.updatePlayback(Player.position(), !Player.paused);
                                }
                                syncActionStates(cur);
                            }
                            Toast.makeText(MainActivity.this,
                                    "Embedded " + res.kindLabel() + " from " + res.provider,
                                    Toast.LENGTH_SHORT).show();
                        } else if (wr.permissionError) {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Write permission needed")
                                    .setMessage("To embed lyrics inside audio files, re-select your music folder with write permission enabled.")
                                    .setPositiveButton("Choose folder", (d, w) -> pickFolder())
                                    .setNegativeButton("Cancel", null)
                                    .show();
                        } else {
                            Toast.makeText(MainActivity.this, "Embed failed: " + wr.message, Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ Settings Screen (Folder, Lyrics, Last.fm)

    LinearLayout buildSettings() {
        settingsView = new LinearLayout(this);
        settingsView.setOrientation(LinearLayout.VERTICAL);
        settingsView.setBackgroundColor(BG);
        settingsView.setClickable(true);
        settingsView.setVisibility(View.GONE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(6), dp(12), dp(6));
        head.addView(ctl("Back", IconView.BACK, 1f, v -> closeSettings()),
                new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView stTitle = tv(18, FG, true);
        stTitle.setText("Settings");
        head.addView(stTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        settingsView.addView(head);

        ScrollView sv = new ScrollView(this);
        settingsScroll = sv;
        settingsContent = new LinearLayout(this);
        settingsContent.setOrientation(LinearLayout.VERTICAL);
        settingsContent.setPadding(dp(16), dp(4), dp(16), dp(80));
        sv.addView(settingsContent);
        FrameLayout sFrame = new FrameLayout(this);
        sFrame.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setResults = new LinearLayout(this);
        setResultsScroll = buildResultsPopup(setResults);
        FrameLayout.LayoutParams srLp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        srLp.setMargins(dp(8), 0, dp(8), dp(4));
        sFrame.addView(setResultsScroll, srLp);
        settingsView.addView(sFrame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // search pill at the bottom; appears when the search icon is tapped
        LinearLayout sBar = new LinearLayout(this);
        sBar.setOrientation(LinearLayout.HORIZONTAL);
        sBar.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable sbg = new GradientDrawable();
        sbg.setColor(CARD);
        sbg.setCornerRadius(dp(24));
        sBar.setBackground(sbg);
        sBar.setVisibility(View.GONE);
        setSearchBar = sBar;
        setSearch = new EditText(this);
        setSearch.setHint("Search settings");
        setSearch.setHintTextColor(DIM);
        setSearch.setTextColor(FG);
        setSearch.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        setSearch.setSingleLine(true);
        setSearch.setBackground(null);
        setSearch.setPadding(dp(18), dp(12), dp(8), dp(12));
        setSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        final TextView sClear = tv(18, DIM, false);
        sClear.setText("\u2715");
        sClear.setGravity(Gravity.CENTER);
        sClear.setVisibility(View.GONE);
        sClear.setOnClickListener(v -> setSearch.setText(""));
        setSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable e) {
                sClear.setVisibility(e.length() == 0 ? View.GONE : View.VISIBLE);
                refreshSettingsResults();
            }
        });
        setSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent e) {
                if (settingsFirstHit != null && setSearch.length() > 0) jumpToSettingsCard(settingsFirstHit);
                else hideImeFrom(v);
                return true;
            }
        });
        sBar.addView(setSearch, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        sBar.addView(sClear, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.setMargins(dp(12), dp(6), dp(64), dp(6));
        settingsView.addView(sBar, sbLp);
        return settingsView;
    }

    void openSettings() {
        settingsOpen = true;
        rebuildSettingsRows();
        settingsView.setVisibility(View.VISIBLE);
        updateBack();
    }

    // Settings: tappable theme previews (3 per row). The theme recolours the whole app, so the screen is recreated.
    LinearLayout themeRow() {
        LinearLayout card = settingsCard();
        card.setTag(new String[]{"Theme", "Colors for the whole app"});
        TextView t = tv(15, FG, false);
        t.setText("Theme");
        card.addView(t);
        TextView s = tv(12, DIM, false);
        s.setText("Colors for the whole app \u2014 tap a preview to apply");
        s.setPadding(0, dp(2), 0, dp(10));
        card.addView(s);
        LinearLayout row = null;
        for (int i = 0; i < TH.length; i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                card.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            final int idx = i;
            boolean sel = i == themeIdx;
            int[] p = TH[i];
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            LinearLayout sw = new LinearLayout(this);
            sw.setOrientation(LinearLayout.VERTICAL);
            sw.setGravity(Gravity.CENTER);
            GradientDrawable g = new GradientDrawable();
            g.setColor(p[0]);
            g.setCornerRadius(dp(10));
            g.setStroke(dp(2), sel ? p[4] : mixColor(p[0], p[2], 0.2f));
            sw.setBackground(g);
            TextView a = tv(14, p[2], true);
            a.setText("Theme");
            a.setGravity(Gravity.CENTER);
            sw.addView(a);
            TextView b = tv(12, p[3], false);
            b.setText("preview");
            b.setGravity(Gravity.CENTER);
            sw.addView(b);
            View bar = new View(this);
            GradientDrawable bg2 = new GradientDrawable();
            bg2.setColor(p[4]);
            bg2.setCornerRadius(dp(3));
            bar.setBackground(bg2);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(30), dp(5));
            blp.topMargin = dp(6);
            sw.addView(bar, blp);
            cell.addView(sw, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(76)));
            TextView n = tv(11, sel ? ACC : DIM, false);
            n.setText(TH_NAMES[i]);
            n.setGravity(Gravity.CENTER);
            n.setPadding(0, dp(4), 0, dp(8));
            cell.addView(n);
            cell.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (idx == themeIdx) return;
                    prefs.edit().putInt("theme", idx).putBoolean("reopenSettings", true).apply();
                    recreate();   // rebuild the UI with the new palette
                }
            });
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            cl.setMargins(dp(3), 0, dp(3), 0);
            row.addView(cell, cl);
        }
        return card;
    }

    LinearLayout accentRow() {
        LinearLayout card = settingsCard();
        card.setTag(new String[]{"Accent color", "Highlight color hex custom theme default"});
        LinearLayout hdr = new LinearLayout(this);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout hdrCol = new LinearLayout(this);
        hdrCol.setOrientation(LinearLayout.VERTICAL);
        TextView t = tv(15, FG, false);
        t.setText("Accent color");
        hdrCol.addView(t);
        String curLabel = customAccent == 0 ? "Theme default" : String.format(Locale.ROOT, "#%06X", customAccent & 0x00FFFFFF);
        TextView s = tv(12, DIM, false);
        s.setText("Highlight color (" + curLabel + ")");
        s.setPadding(0, dp(2), 0, 0);
        hdrCol.addView(s);
        hdr.addView(hdrCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        boolean isHexCustom = customAccent != 0;
        for (int sw : ACCENT_SWATCHES) {
            if (sw == customAccent) {
                isHexCustom = false;
                break;
            }
        }
        TextView hexBtn = tv(11, isHexCustom ? ACC : FG, true);
        hexBtn.setText(isHexCustom ? String.format(Locale.ROOT, "#%06X", customAccent & 0x00FFFFFF) : "Hex...");
        hexBtn.setGravity(Gravity.CENTER);
        hexBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable hg = new GradientDrawable();
        hg.setColor(mixColor(CARD, FG, 0.08f));
        hg.setCornerRadius(dp(12));
        if (isHexCustom) hg.setStroke(dp(1), ACC);
        hexBtn.setBackground(hg);
        hexBtn.setOnClickListener(v -> showCustomAccentDialog());
        hdr.addView(hexBtn);
        card.addView(hdr);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        for (int i = 0; i < ACCENT_SWATCHES.length; i++) {
            final int swVal = ACCENT_SWATCHES[i];
            int showCol = swVal == 0 ? TH[themeIdx][4] : swVal;
            boolean sel = customAccent == swVal;
            FrameLayout cell = new FrameLayout(this);
            TextView dot = tv(10, swVal == 0xFFEEEEEE ? 0xFF111111 : 0xFFFFFFFF, true);
            dot.setGravity(Gravity.CENTER);
            if (swVal == 0) dot.setText("A");
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(showCol);
            g.setStroke(dp(sel ? 3 : 1), sel ? FG : mixColor(CARD, FG, 0.25f));
            dot.setBackground(g);
            cell.setOnClickListener(v -> {
                if (customAccent == swVal) return;
                customAccent = swVal;
                prefs.edit().putInt("customAccent", swVal).putBoolean("reopenSettings", true).apply();
                recreate();
            });
            FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER);
            cell.addView(dot, dlp);
            row.addView(cell, new LinearLayout.LayoutParams(0, dp(32), 1));
        }
        card.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    void showCustomAccentDialog() {
        final EditText ed = new EditText(this);
        ed.setSingleLine(true);
        ed.setHint("#4FC3F7");
        ed.setText(String.format(Locale.ROOT, "#%06X", ACC & 0x00FFFFFF));
        ed.setSelection(ed.getText().length());
        int pad = dp(18);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(ed, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        new AlertDialog.Builder(this)
                .setTitle("Custom accent hex")
                .setMessage("Enter a 6-digit hex color like #FF6B6B")
                .setView(wrap)
                .setPositiveButton("Apply", (d, w) -> {
                    String raw = ed.getText().toString().trim();
                    if (!raw.startsWith("#")) raw = "#" + raw;
                    if (raw.length() != 7) {
                        Toast.makeText(MainActivity.this, "Use 6 hex digits (#RRGGBB)", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    try {
                        int parsed = android.graphics.Color.parseColor(raw) | 0xFF000000;
                        customAccent = parsed;
                        prefs.edit().putInt("customAccent", parsed).putBoolean("reopenSettings", true).apply();
                        recreate();
                    } catch (Exception e) {
                        Toast.makeText(MainActivity.this, "Invalid hex color", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Reset", (d, w) -> {
                    if (customAccent == 0) return;
                    customAccent = 0;
                    prefs.edit().putInt("customAccent", 0).putBoolean("reopenSettings", true).apply();
                    recreate();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    void closeSettings() {
        setSettingsSearch(false);
        settingsOpen = false;
        settingsView.setVisibility(View.GONE);
        updateBack();
    }

    // ------------------------------------------------------------------ History & Replay + Backup

    void requestExportBackup() {
        String date = new java.text.SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(new java.util.Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("application/json");
        i.putExtra(Intent.EXTRA_TITLE, "mus-backup-" + date + ".json");
        try {
            startActivityForResult(i, REQ_EXPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open file saver", Toast.LENGTH_SHORT).show();
        }
    }

    void requestImportBackup() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain"});
        try {
            startActivityForResult(i, REQ_IMPORT_BACKUP);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open file picker", Toast.LENGTH_SHORT).show();
        }
    }

    LinearLayout buildHistory() {
        historyView = new LinearLayout(this);
        historyView.setOrientation(LinearLayout.VERTICAL);
        historyView.setBackgroundColor(BG);
        historyView.setClickable(true);
        historyView.setVisibility(View.GONE);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(4), dp(6), dp(12), dp(6));
        head.addView(ctl("Back", IconView.BACK, 1f, v -> closeHistory()),
                new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView hTitle = tv(18, FG, true);
        hTitle.setText("History & Replay");
        head.addView(hTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView clearHist = tv(12, DIM, true);
        clearHist.setText("Clear");
        clearHist.setPadding(dp(10), dp(8), dp(10), dp(8));
        clearHist.setOnClickListener(v -> new AlertDialog.Builder(MainActivity.this)
                .setTitle("Clear listening history?")
                .setMessage("Reset recent plays, play counts & Replay summary on this device.")
                .setPositiveButton("Clear", (d, w) -> {
                    ex.execute(() -> {
                        ListeningStats.clearAll(db);
                        runOnUiThread(this::loadHistoryData);
                    });
                })
                .setNegativeButton("Cancel", null)
                .show());
        head.addView(clearHist);
        historyView.addView(head);

        historySummaryBox = new LinearLayout(this);
        historySummaryBox.setOrientation(LinearLayout.VERTICAL);
        historySummaryBox.setPadding(dp(16), dp(4), dp(16), dp(8));
        historyView.addView(historySummaryBox);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        tabRow.setPadding(dp(16), dp(2), dp(16), dp(6));
        histTabRecent = tv(13, ACC, true);
        histTabRecent.setText("RECENTLY PLAYED");
        histTabRecent.setPadding(dp(6), dp(6), dp(16), dp(6));
        histTabRecent.setOnClickListener(v -> {
            historyTab = 0;
            loadHistoryData();
        });
        histTabTop = tv(13, DIM, true);
        histTabTop.setText("MOST PLAYED");
        histTabTop.setPadding(dp(6), dp(6), dp(16), dp(6));
        histTabTop.setOnClickListener(v -> {
            historyTab = 1;
            loadHistoryData();
        });
        tabRow.addView(histTabRecent);
        tabRow.addView(histTabTop);
        historyView.addView(tabRow);

        historyList = new android.widget.ListView(this);
        historyList.setDivider(null);
        historyList.setDividerHeight(0);
        historyAdapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return historyEntries.size();
            }

            @Override
            public Object getItem(int position) {
                return historyEntries.get(position);
            }

            @Override
            public long getItemId(int position) {
                return position;
            }

            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                LinearLayout row;
                ImageView art;
                TextView t1, t2, rightTv;
                if (convertView == null) {
                    row = new LinearLayout(MainActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setPadding(dp(16), dp(8), dp(16), dp(8));
                    art = new ImageView(MainActivity.this);
                    art.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    art.setBackgroundColor(ARTBG);
                    art.setOutlineProvider(new ViewOutlineProvider() {
                        @Override
                        public void getOutline(View v, Outline outline) {
                            outline.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(6));
                        }
                    });
                    art.setClipToOutline(true);
                    row.addView(art, new LinearLayout.LayoutParams(dp(44), dp(44)));

                    LinearLayout col = new LinearLayout(MainActivity.this);
                    col.setOrientation(LinearLayout.VERTICAL);
                    col.setPadding(dp(12), 0, dp(8), 0);
                    t1 = tv(14, FG, false);
                    t1.setSingleLine(true);
                    t1.setEllipsize(TextUtils.TruncateAt.END);
                    t2 = tv(12, DIM, false);
                    t2.setSingleLine(true);
                    t2.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(t1);
                    col.addView(t2);
                    row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

                    rightTv = tv(11, DIM, false);
                    row.addView(rightTv);
                    row.setTag(new Object[]{art, t1, t2, rightTv});
                } else {
                    row = (LinearLayout) convertView;
                    Object[] tag = (Object[]) row.getTag();
                    art = (ImageView) tag[0];
                    t1 = (TextView) tag[1];
                    t2 = (TextView) tag[2];
                    rightTv = (TextView) tag[3];
                }
                ListeningStats.Entry e = historyEntries.get(position);
                t1.setText(e.title);
                t2.setText(e.artist + (e.album.isEmpty() ? "" : " \u00B7 " + e.album));
                if (historyTab == 0) {
                    rightTv.setText(android.text.format.DateUtils.getRelativeTimeSpanString(
                            e.timestampMs, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS));
                } else {
                    rightTv.setText(e.playCount + "x \u00B7 " + ListeningStats.fmtDuration(e.listenMs));
                }
                ArtCache.load(art, e.akey);
                return row;
            }
        };
        historyList.setAdapter(historyAdapter);
        historyList.setOnItemClickListener((parent, view, position, id) -> {
            if (position < 0 || position >= historyEntries.size()) return;
            ArrayList<Player.Track> tracks = new ArrayList<>(historyEntries.size());
            for (ListeningStats.Entry e : historyEntries) {
                tracks.add(e.toTrack());
            }
            Player.play(MainActivity.this, tracks, position);
            closeHistory();
            openQueue(PAGE_NOW);
            askNotifications();
        });
        historyView.addView(historyList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        return historyView;
    }

    void openHistory() {
        historyOpen = true;
        historyView.setVisibility(View.VISIBLE);
        if (searchFab != null) searchFab.setVisibility(View.GONE);
        loadHistoryData();
        updateBack();
    }

    void closeHistory() {
        historyOpen = false;
        historyView.setVisibility(View.GONE);
        if (searchFab != null) {
            boolean showFab = !(queueOpen && playerPage == PAGE_LYRICS && !lyShown);
            searchFab.setVisibility(showFab ? View.VISIBLE : View.INVISIBLE);
        }
        updateBack();
    }

    LinearLayout replayMetricCard(String label, String value, String sub) {
        LinearLayout card = settingsCard();
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        TextView lbl = tv(10, ACC, true);
        lbl.setText(label);
        card.addView(lbl);
        TextView val = tv(14, FG, true);
        val.setSingleLine(true);
        val.setEllipsize(TextUtils.TruncateAt.END);
        val.setText(value);
        val.setPadding(0, dp(2), 0, 0);
        card.addView(val);
        if (sub != null && !sub.isEmpty()) {
            TextView s = tv(11, DIM, false);
            s.setSingleLine(true);
            s.setEllipsize(TextUtils.TruncateAt.END);
            s.setText(sub);
            s.setPadding(0, dp(2), 0, 0);
            card.addView(s);
        }
        return card;
    }

    void loadHistoryData() {
        if (histTabRecent != null && histTabTop != null) {
            histTabRecent.setTextColor(historyTab == 0 ? ACC : DIM);
            histTabTop.setTextColor(historyTab == 1 ? ACC : DIM);
        }
        ex.execute(() -> {
            final ListeningStats.ReplaySummary sum = ListeningStats.querySummary(db);
            runOnUiThread(() -> {
                if (historySummaryBox == null) return;
                historySummaryBox.removeAllViews();

                LinearLayout row1 = new LinearLayout(MainActivity.this);
                row1.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout c1 = replayMetricCard("TOTAL LISTENED", ListeningStats.fmtDuration(sum.totalListenMs),
                        plural(sum.totalPlays, "play", "plays") + " \u00B7 " + plural(sum.uniqueSongs, "song", "songs"));
                LinearLayout c2 = replayMetricCard("BIGGEST DAY", sum.biggestDay,
                        sum.biggestDaySub.isEmpty() ? plural(sum.uniqueArtists, "artist", "artists") : sum.biggestDaySub);
                LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                p1.rightMargin = dp(4);
                LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
                p2.leftMargin = dp(4);
                row1.addView(c1, p1);
                row1.addView(c2, p2);
                historySummaryBox.addView(row1);

                LinearLayout row2 = new LinearLayout(MainActivity.this);
                row2.setOrientation(LinearLayout.HORIZONTAL);
                LinearLayout c3 = replayMetricCard("TOP ARTIST", sum.topArtist, sum.topArtistSub);
                LinearLayout c4 = replayMetricCard("TOP ALBUM", sum.topAlbum, sum.topAlbumSub);
                row2.addView(c3, p1);
                row2.addView(c4, p2);
                historySummaryBox.addView(row2);

                historySummaryBox.addView(replayMetricCard("TOP SONG", sum.topSong, sum.topSongSub));

                historyEntries.clear();
                historyEntries.addAll(historyTab == 0 ? sum.recent : sum.mostPlayed);
                if (historyAdapter != null) historyAdapter.notifyDataSetChanged();
            });
        });
    }

    void rebuildSettingsRows() {
        if (settingsContent == null) return;
        settingsContent.removeAllViews();

        // ---- Appearance ----
        settingsContent.addView(settingsHeader("APPEARANCE"));
        settingsContent.addView(themeRow());
        settingsContent.addView(settingsSwitchRow("Pure AMOLED background",
                "Use true #000000 black background with any theme",
                amoledBg, checked -> {
                    if (checked == amoledBg) return;
                    amoledBg = checked;
                    prefs.edit().putBoolean("amoledBg", checked).putBoolean("reopenSettings", true).apply();
                    recreate();
                }));
        settingsContent.addView(accentRow());

        // ---- Library section ----
        settingsContent.addView(settingsHeader("LIBRARY"));
        String folderSub = tree == null ? "No folder chosen yet"
                : readableTreePath(tree) + (hasWritePerm(tree) ? "" : "\nRead-only \u2014 tap to enable tag write");
        settingsContent.addView(settingsActionRow("Music folder", folderSub, v -> pickFolder()));
        settingsContent.addView(settingsActionRow("Rescan library", "Scan for new audio files & .lrc lyrics", v -> {
            closeSettings();
            startScan();
        }));

        // ---- Lyrics & Player section ----
        settingsContent.addView(settingsHeader("PLAYER & LYRICS"));
        settingsContent.addView(settingsSwitchRow("Blur inactive lyrics",
                "Soft Gaussian blur on background lyric lines",
                lyricsBlurEnabled, checked -> {
                    lyricsBlurEnabled = checked;
                    prefs.edit().putBoolean("lyricsBlur", checked).apply();
                    if (lyricsView != null) lyricsView.setBlurEnabled(checked);
                }));
        settingsContent.addView(settingsSwitchRow("Keep screen awake on lyrics",
                "Prevent screen sleep while lyrics are playing",
                keepLyricsAwake, checked -> {
                    keepLyricsAwake = checked;
                    prefs.edit().putBoolean("keepLyricsAwake", checked).apply();
                    updateKeepScreenOn();
                }));
        settingsContent.addView(settingsSwitchRow("Gapless playback",
                "Seamless transitions between consecutive album tracks",
                Player.gaplessEnabled, checked -> {
                    Player.gaplessEnabled = checked;
                    prefs.edit().putBoolean("gapless", checked).apply();
                    PlayerService.syncNextIfRunning();
                }));
        settingsContent.addView(settingsSwitchRow("Loudness normalization",
                "Balance volume across quiet & loud recordings",
                EqController.isLoudnessEnabled(this), checked -> EqController.setLoudnessEnabled(MainActivity.this, checked)));
        settingsContent.addView(settingsSwitchRow("Stop playback on swipe from Recents",
                "Closing app stops music while keeping your queue saved",
                Player.stopOnTaskRemoved, checked -> {
                    Player.stopOnTaskRemoved = checked;
                    prefs.edit().putBoolean("stopOnTaskRemoved", checked).apply();
                }));
        settingsContent.addView(settingsSwitchRow("Show total duration",
                "Show track length instead of remaining time",
                showTotalDuration, checked -> {
                    showTotalDuration = checked;
                    prefs.edit().putBoolean("showTotalDur", checked).apply();
                    updateTimeLabels(Player.position(), Player.duration());
                }));

        // ---- Backup & History section ----
        settingsContent.addView(settingsHeader("BACKUP & DATA"));
        settingsContent.addView(settingsActionRow("Listening History & Replay",
                "View play counts, top artists, albums & recent plays", v -> {
                    closeSettings();
                    openHistory();
                }));
        settingsContent.addView(settingsActionRow("Export backup (.json)",
                "Save playlists, favourites, queue, settings & listening history", v -> requestExportBackup()));
        settingsContent.addView(settingsActionRow("Import backup (.json)",
                "Restore playlists, favourites, queue, settings & history", v -> requestImportBackup()));

        // ---- Last.fm Scrobbling section ----
        final LastFmScrobbler.Config lc = LastFmScrobbler.config(this);
        settingsContent.addView(settingsHeader("LAST.FM SCROBBLING"));

        String acctSub;
        if (!lc.hasCredentials()) {
            acctSub = "API credentials not bundled — tap to configure & sign in";
        } else if (lc.isSignedIn()) {
            acctSub = "Signed in as " + lc.username + " (tap to sign out)";
        } else {
            acctSub = "Tap to sign in to " + (LastFmScrobbler.LIBREFM_ENDPOINT.equals(lc.endpoint) ? "Libre.fm" : "Last.fm");
        }
        settingsContent.addView(settingsSwitchRow("Last.fm Account", acctSub, lc.enabled, checked -> {
            if (checked && !lc.isSignedIn()) {
                showLastfmLoginDialog();
                rebuildSettingsRows();
            } else {
                lc.enabled = checked;
                LastFmScrobbler.saveConfig(MainActivity.this);
                rebuildSettingsRows();
            }
        }, v -> {
            if (lc.isSignedIn()) {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Sign out of Last.fm?")
                        .setMessage("Signed in as " + lc.username)
                        .setPositiveButton("Sign out", (d, w) -> {
                            LastFmScrobbler.signOut(MainActivity.this);
                            rebuildSettingsRows();
                        })
                        .setNegativeButton("Cancel", null)
                        .show();
            } else {
                showLastfmLoginDialog();
            }
        }));

        settingsContent.addView(settingsActionRow("Service endpoint",
                LastFmScrobbler.LIBREFM_ENDPOINT.equals(lc.endpoint) ? "Libre.fm (libre.fm/2.0/)" : "Last.fm (ws.audioscrobbler.com/2.0/)",
                v -> {
                    String[] opts = {"Last.fm", "Libre.fm"};
                    int curIdx = LastFmScrobbler.LIBREFM_ENDPOINT.equals(lc.endpoint) ? 1 : 0;
                    new AlertDialog.Builder(MainActivity.this)
                            .setTitle("Scrobble service")
                            .setSingleChoiceItems(opts, curIdx, (d, which) -> {
                                lc.endpoint = which == 1 ? LastFmScrobbler.LIBREFM_ENDPOINT : LastFmScrobbler.DEFAULT_ENDPOINT;
                                LastFmScrobbler.saveConfig(MainActivity.this);
                                d.dismiss();
                                rebuildSettingsRows();
                            }).show();
                }));

        settingsContent.addView(settingsSwitchRow("Scrobble tracks",
                "Submit completed listens to Last.fm (queues offline)",
                lc.scrobbleTracks, checked -> {
                    lc.scrobbleTracks = checked;
                    LastFmScrobbler.saveConfig(MainActivity.this);
                }));
        settingsContent.addView(settingsSwitchRow("Scrobble primary artist only",
                "Strip featuring/collaborators before scrobbling",
                lc.primaryArtistOnly, checked -> {
                    lc.primaryArtistOnly = checked;
                    LastFmScrobbler.saveConfig(MainActivity.this);
                }));
        settingsContent.addView(settingsSwitchRow("Send \"Now Playing\" updates",
                "Update your Last.fm profile while listening",
                lc.nowPlaying, checked -> {
                    lc.nowPlaying = checked;
                    LastFmScrobbler.saveConfig(MainActivity.this);
                }));

        settingsContent.addView(settingsSliderRow("Minimum song duration",
                "Ignore tracks shorter than threshold",
                lc.minDurationSec, 15, 120, val -> val + "s", val -> {
                    lc.minDurationSec = val;
                    LastFmScrobbler.saveConfig(MainActivity.this);
                }));
        settingsContent.addView(settingsSliderRow("Scrobble delay percent",
                "Share of track played before scrobbling",
                Math.round(lc.delayPercent * 100f), 10, 100, val -> val + "%", val -> {
                    lc.delayPercent = val / 100f;
                    LastFmScrobbler.saveConfig(MainActivity.this);
                }));
        settingsContent.addView(settingsSliderRow("Maximum scrobble delay",
                "Cap delay for long songs",
                lc.maxDelaySec, 30, 300, val -> val + "s", val -> {
                    lc.maxDelaySec = val;
                    LastFmScrobbler.saveConfig(MainActivity.this);
                }));

        int pending = LastFmScrobbler.pendingCount(this);
        String err = LastFmScrobbler.lastOutboxError(this);
        String outboxSub = "Pending offline scrobbles: " + pending
                + (err != null && !err.isEmpty() ? "\nLast error: " + err : "");
        settingsContent.addView(settingsActionRow("Flush offline scrobbles", outboxSub, v -> {
            Toast.makeText(MainActivity.this, "Flushing Last.fm outbox\u2026", Toast.LENGTH_SHORT).show();
            LastFmScrobbler.flushAsync((sent, dropped, rem, lastErr) -> {
                rebuildSettingsRows();
                Toast.makeText(MainActivity.this,
                        "Sent: " + sent + " \u00B7 Pending: " + rem, Toast.LENGTH_SHORT).show();
            });
        }));
        if (settingsSearchVisible()) refreshSettingsResults();
    }

    TextView settingsHeader(String title) {
        TextView h = tv(11, ACC, true);
        h.setText(title);
        h.setPadding(dp(4), dp(14), dp(4), dp(6));
        return h;
    }

    LinearLayout settingsCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);
        return card;
    }

    LinearLayout settingsActionRow(String title, String subtitle, View.OnClickListener onClick) {
        LinearLayout card = settingsCard();
        card.setTag(new String[]{title, subtitle == null ? "" : subtitle});
        TextView t = tv(15, FG, false);
        t.setText(title);
        card.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = tv(12, DIM, false);
            s.setText(subtitle);
            s.setPadding(0, dp(2), 0, 0);
            card.addView(s);
        }
        card.setOnClickListener(onClick);
        return card;
    }

    interface BoolConsumer {
        void accept(boolean v);
    }

    interface IntConsumer {
        void accept(int v);
    }

    interface IntFormatter {
        String fmt(int v);
    }

    LinearLayout settingsSwitchRow(String title, String subtitle, boolean checked, BoolConsumer onToggle) {
        return settingsSwitchRow(title, subtitle, checked, onToggle, null);
    }

    LinearLayout settingsSwitchRow(String title, String subtitle, boolean checked, BoolConsumer onToggle, View.OnClickListener rowClick) {
        LinearLayout card = settingsCard();
        card.setTag(new String[]{title, subtitle == null ? "" : subtitle});
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView t = tv(15, FG, false);
        t.setText(title);
        col.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = tv(12, DIM, false);
            s.setText(subtitle);
            s.setPadding(0, dp(2), 0, 0);
            col.addView(s);
        }
        card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((b, isChecked) -> onToggle.accept(isChecked));
        card.addView(sw);
        card.setOnClickListener(rowClick != null ? rowClick : v -> sw.setChecked(!sw.isChecked()));
        return card;
    }

    LinearLayout settingsSliderRow(String title, String subtitle, int current, final int min, int max,
                                   final IntFormatter fmt, final IntConsumer onChange) {
        LinearLayout card = settingsCard();
        card.setTag(new String[]{title, subtitle == null ? "" : subtitle});
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = tv(15, FG, false);
        t.setText(title);
        top.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView valTv = tv(13, ACC, true);
        valTv.setText(fmt.fmt(current));
        top.addView(valTv);
        card.addView(top);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = tv(12, DIM, false);
            s.setText(subtitle);
            s.setPadding(0, dp(2), 0, dp(6));
            card.addView(s);
        }
        SeekBar sb = new SeekBar(this);
        sb.setMax(Math.max(1, max - min));
        sb.setProgress(Math.max(0, Math.min(max - min, current - min)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                valTv.setText(fmt.fmt(min + progress));
                if (fromUser) onChange.accept(min + progress);
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        card.addView(sb);
        return card;
    }

    void showLastfmLoginDialog() {
        final LastFmScrobbler.Config lc = LastFmScrobbler.config(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(6));

        final EditText userEt = new EditText(this);
        userEt.setHint("Last.fm username");
        userEt.setTextColor(FG);
        userEt.setHintTextColor(DIM);
        userEt.setSingleLine(true);
        box.addView(userEt);

        final EditText passEt = new EditText(this);
        passEt.setHint("Password");
        passEt.setTextColor(FG);
        passEt.setHintTextColor(DIM);
        passEt.setSingleLine(true);
        passEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(passEt);

        final EditText keyEt = new EditText(this);
        final EditText secEt = new EditText(this);
        boolean builtWithCreds = BuildConfig.LASTFM_API_KEY != null && !BuildConfig.LASTFM_API_KEY.isEmpty()
                && BuildConfig.LASTFM_SECRET != null && !BuildConfig.LASTFM_SECRET.isEmpty();
        if (!builtWithCreds) {
            keyEt.setHint("LASTFM_API_KEY (optional if set in GitHub CI)");
            keyEt.setTextColor(FG);
            keyEt.setHintTextColor(DIM);
            keyEt.setSingleLine(true);
            keyEt.setText(lc.overrideKey);
            box.addView(keyEt);

            secEt.setHint("LASTFM_SECRET");
            secEt.setTextColor(FG);
            secEt.setHintTextColor(DIM);
            secEt.setSingleLine(true);
            secEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            secEt.setText(lc.overrideSecret);
            box.addView(secEt);
        }

        new AlertDialog.Builder(this)
                .setTitle("Last.fm Sign In")
                .setView(box)
                .setPositiveButton("Sign in", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        if (!builtWithCreds) {
                            lc.overrideKey = keyEt.getText().toString().trim();
                            lc.overrideSecret = secEt.getText().toString().trim();
                            LastFmScrobbler.saveConfig(MainActivity.this);
                        }
                        String u = userEt.getText().toString().trim();
                        String p = passEt.getText().toString();
                        if (u.isEmpty() || p.isEmpty()) return;
                        Toast.makeText(MainActivity.this, "Signing in\u2026", Toast.LENGTH_SHORT).show();
                        LastFmScrobbler.signIn(MainActivity.this, u, p, (ok, msg) -> {
                            rebuildSettingsRows();
                            Toast.makeText(MainActivity.this,
                                    ok ? "Signed in as " + msg : "Sign in failed: " + msg,
                                    Toast.LENGTH_LONG).show();
                        });
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    final Runnable reloadRun = new Runnable() {
        @Override
        public void run() {
            reload();
        }
    };

    void refreshUi() {
        updateDockColors();
        if (libTitle != null && statsTv != null) {
            String nm = TABS[mode];
            libTitle.setText(nm.charAt(0) + nm.substring(1).toLowerCase(Locale.ROOT));
            statsTv.setVisibility(View.VISIBLE);
        }
        plActionRow.setVisibility(mode == 3 && !inPl() ? View.VISIBLE : View.GONE);
        updateInfo();
        onLibContextChanged();
    }

    void updateInfo() {
        boolean plRoot = mode == 3 && !inPl();
        boolean plDetail = mode == 3 && inPl();
        playTv.setVisibility(plRoot || mode == 4 ? View.GONE : View.VISIBLE);
        if (plDetail && !isFavPl()) {
            sortTv.setText("Export .m3u");
        } else {
            int sm = (plDetail && isFavPl()) ? 2 : mode;
            sortTv.setText("Sort: " + SORT_NAMES[sm][sortIdx[sm]] + " \u25BE");
        }
        if (fArtist != null || fAlbum != null || fFolder != null || plDetail) {
            String t = "";
            if (plDetail) {
                t = fPlaylistName == null ? "Playlist" : fPlaylistName;
            } else {
                if (fFolder != null) t += fFolder;
                if (fArtist != null) t += (t.isEmpty() ? "" : "  \u203A  ") + fArtist;
                if (fAlbum != null) t += (t.isEmpty() ? "" : "  \u203A  ") + fAlbumName;
            }
            chip.setText(t + "  \u2715");
            // folder filter: minimal blue stroke folder (same shape as the dock icon) instead of the yellow emoji
            if (fFolder != null && !plDetail) {
                chip.setCompoundDrawablePadding(dp(7));
                chip.setCompoundDrawablesRelative(new FolderIconDrawable(dp(22), ACC), null, null, null);
            } else {
                chip.setCompoundDrawablesRelative(null, null, null, null);
            }
            chip.setVisibility(View.VISIBLE);
        } else {
            chip.setVisibility(View.GONE);
        }
        int n = adapter.getCount();
        String cnt = nf.format(n) + " " + (plDetail ? "songs" : UNIT[mode]);
        if (mode == 4) {
            // Folders: totals under the heading, folder count stays in the list row
            statsTv.setText(statsFull);
            countTv.setText(cnt);
        } else {
            // other tabs: the count of what is listed sits under the heading
            statsTv.setText(cnt);
            countTv.setText("");
        }
        if (tree == null && mode != 3) {
            empty.setText("Tap here (or open Settings) to choose your music folder");
        } else if (plRoot) {
            empty.setText("No playlists yet.\nTap here to create one or long-press any album/song.");
        } else if (plDetail && isFavPl()) {
            empty.setText("No favourites yet.\nTap the star on Now Playing or long-press any song.");
        } else if (plDetail) {
            empty.setText("This playlist is empty.\nLong-press songs or albums to add them here.");
        } else if (LibScanner.running() && n == 0) {
            LibScanner s = LibScanner.cur;
            empty.setText("Scanning\u2026 " + (s == null ? 0 : s.found) + " files found");
        } else if (!query.trim().isEmpty() || fArtist != null || fAlbum != null || fFolder != null) {
            empty.setText("No results");
        } else {
            empty.setText("No music found.\nOpen the Player page, tap \u22EE and choose Settings to rescan.");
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
            int rowBg = isSel ? ROWSEL : 0;
            if (!isSel && libHighlightKey != null && libHighlightKey.equals(hlKey(c, m))) {
                rowBg = (ACC & 0x00FFFFFF) | 0x40000000;   // row picked from the search results
            }
            v.setBackgroundColor(rowBg);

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
            } else if (m == 5) {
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
                if (isFavPl()) {
                    hd.rm.setVisibility(View.GONE);
                    hd.drag.setVisibility(View.GONE);
                    hd.r.setVisibility(View.VISIBLE);
                    hd.t1.setText(c.getString(1));
                    hd.t2.setText(c.getString(2) + " \u00B7 " + c.getString(3));
                    hd.r.setText(fmtDur(c.getLong(4)));
                    ArtCache.load(hd.img, c.getString(5));
                } else {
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
                }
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
        // view position -> index in Player.queue (always identity now; search uses a popup instead of filtering)
        final ArrayList<Integer> vis = new ArrayList<>();

        QAdapter() {
            rebuild();
        }

        void rebuild() {
            vis.clear();
            for (int i = 0; i < Player.queue.size(); i++) vis.add(i);
        }

        int realIndex(int viewPos) {
            return viewPos >= 0 && viewPos < vis.size() ? vis.get(viewPos) : -1;
        }

        int viewPos(int real) {
            int i = vis.indexOf(real);
            return i < 0 ? 0 : i;
        }

        @Override
        public void notifyDataSetChanged() {
            rebuild();
            super.notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return vis.size();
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
        public View getView(final int vp, View v, ViewGroup parent) {
            final int p = realIndex(vp);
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
                hd.rm = new IconView(MainActivity.this, "More options", IconView.MORE).setScale(0.9f);
                hd.rm.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View b) {
                        Object t = b.getTag();
                        if (t instanceof Integer) showQueueItemMenu((Integer) t);
                    }
                });
                row.addView(hd.rm, new LinearLayout.LayoutParams(dp(44), dp(44)));
                row.addView(new IconView(MainActivity.this, "Drag to reorder", IconView.DRAG).decorative(),
                        new LinearLayout.LayoutParams(dp(40), dp(40)));
                row.setTag(hd);
                v = row;
            } else {
                hd = (QHolder) v.getTag();
            }
            v.setTranslationX(0f);
            v.setAlpha(1f);
            Player.Track t = p >= 0 && p < Player.queue.size() ? Player.queue.get(p) : null;
            if (t == null) return v;
            boolean now = p == Player.index;
            hd.t1.setText(t.title);
            hd.t1.setTextColor(now ? ACC : FG);
            hd.t2.setText(t.artist + (t.album.isEmpty() ? "" : " \u00B7 " + t.album));
            hd.rm.setTag(p);
            v.setBackgroundColor(vp == dragPos ? SEL : (p == qHighlight ? ((ACC & 0x00FFFFFF) | 0x40000000) : 0));
            ArtCache.load(hd.img, t.akey);
            return v;
        }
    }
}
