package com.nejuni.mus;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Pure zero-dependency Last.fm / Libre.fm scrobbler ported from juni-font's
 * LastFM.kt + ScrobbleManager.kt + ScrobbleOutbox.kt + ScrobbleRetry.kt.
 *
 * Features:
 * - Uses BuildConfig.LASTFM_API_KEY / BuildConfig.LASTFM_SECRET injected by Gradle/CI (or optional Settings override).
 * - Full MD5 api_sig signing + auth.getMobileSession + track.updateNowPlaying + track.scrobble.
 * - Durable offline JSON outbox with deduplication and exponential backoff retry when back online.
 * - Configurable scrobble timing (min duration, percentage threshold, max delay, primary-artist-only, Now Playing).
 */
final class LastFmScrobbler {
    private static final String TAG = "LastFmScrobbler";
    static final String DEFAULT_ENDPOINT = "https://ws.audioscrobbler.com/2.0/";
    static final String LIBREFM_ENDPOINT = "https://libre.fm/2.0/";

    private static final String PREFS_CFG = "mus_lastfm";
    private static final String PREFS_OUTBOX = "mus_scrobble_outbox";
    private static final int MAX_OUTBOX = 500;
    private static final int MAX_ATTEMPTS = 12;
    private static final long BASE_BACKOFF_MS = 30_000L;
    private static final long MAX_BACKOFF_MS = 3_600_000L;

    static final int DEF_MIN_DURATION_SEC = 30;
    static final float DEF_DELAY_PERCENT = 0.50f;
    static final int DEF_MAX_DELAY_SEC = 180;

    interface AuthCallback {
        void onResult(boolean ok, String usernameOrError);
    }

    interface FlushCallback {
        void onDone(int sent, int dropped, int remaining, String lastError);
    }

    static final class Config {
        boolean enabled;
        boolean scrobbleTracks = true;
        boolean nowPlaying = true;
        boolean primaryArtistOnly;
        int minDurationSec = DEF_MIN_DURATION_SEC;
        float delayPercent = DEF_DELAY_PERCENT;
        int maxDelaySec = DEF_MAX_DELAY_SEC;
        String endpoint = DEFAULT_ENDPOINT;
        String username = "";
        String sessionKey = "";
        String overrideKey = "";
        String overrideSecret = "";

        String apiKey() {
            if (overrideKey != null && !overrideKey.trim().isEmpty()) return overrideKey.trim();
            return BuildConfig.LASTFM_API_KEY == null ? "" : BuildConfig.LASTFM_API_KEY.trim();
        }

        String secret() {
            if (overrideSecret != null && !overrideSecret.trim().isEmpty()) return overrideSecret.trim();
            return BuildConfig.LASTFM_SECRET == null ? "" : BuildConfig.LASTFM_SECRET.trim();
        }

        boolean hasCredentials() {
            return !apiKey().isEmpty() && !secret().isEmpty();
        }

        boolean isSignedIn() {
            return sessionKey != null && !sessionKey.isEmpty();
        }

        boolean isActive() {
            return hasCredentials() && enabled && isSignedIn();
        }

        String accountId() {
            if (!username.trim().isEmpty()) return "lastfm:" + username.trim();
            if (!sessionKey.isEmpty()) return "lastfm:" + sha256Short(sessionKey);
            return "";
        }
    }

    private static final Handler mainH = new Handler(Looper.getMainLooper());
    private static final ExecutorService netEx = Executors.newSingleThreadExecutor();
    private static final Object OUTBOX_LOCK = new Object();

    private static Context appCtx;
    private static final Config cfg = new Config();
    private static boolean loaded;
    private static boolean netRegistered;

    // Scrobble timer state (main thread)
    private static Player.Track currentTrack;
    private static int currentDurSec;
    private static long songStartedAtSec;
    private static boolean songStarted;
    private static boolean trackScrobbled;
    private static long remainingMs;
    private static long timerStartedAtMs;

    private static final Runnable scrobbleFire = new Runnable() {
        @Override
        public void run() {
            Player.Track t = currentTrack;
            int dur = currentDurSec;
            long startedAt = songStartedAtSec;
            timerStartedAtMs = 0L;
            remainingMs = 0L;
            if (t == null || trackScrobbled) return;
            trackScrobbled = true;
            enqueueScrobble(t, dur, startedAt);
        }
    };

    private static final Runnable retryFire = new Runnable() {
        @Override
        public void run() {
            flushAsync(null);
        }
    };

    private LastFmScrobbler() {
    }

    static synchronized void init(Context c) {
        if (appCtx == null) appCtx = c.getApplicationContext();
        if (!loaded) {
            loadConfig();
            loaded = true;
        }
        registerNetworkCallback();
    }

    static synchronized Config config(Context c) {
        init(c);
        return cfg;
    }

    private static SharedPreferences cfgPrefs() {
        return appCtx.getSharedPreferences(PREFS_CFG, Context.MODE_PRIVATE);
    }

    private static SharedPreferences outboxPrefs() {
        return appCtx.getSharedPreferences(PREFS_OUTBOX, Context.MODE_PRIVATE);
    }

    private static void loadConfig() {
        SharedPreferences p = cfgPrefs();
        cfg.enabled = p.getBoolean("enabled", false);
        cfg.scrobbleTracks = p.getBoolean("scrobble_tracks", true);
        cfg.nowPlaying = p.getBoolean("now_playing", true);
        cfg.primaryArtistOnly = p.getBoolean("primary_artist", false);
        cfg.minDurationSec = Math.max(15, Math.min(120, p.getInt("min_dur", DEF_MIN_DURATION_SEC)));
        cfg.delayPercent = Math.max(0.10f, Math.min(1.0f, p.getFloat("delay_pct", DEF_DELAY_PERCENT)));
        cfg.maxDelaySec = Math.max(30, Math.min(300, p.getInt("max_delay", DEF_MAX_DELAY_SEC)));
        cfg.endpoint = p.getString("endpoint", DEFAULT_ENDPOINT);
        cfg.username = p.getString("username", "");
        cfg.sessionKey = p.getString("session_key", "");
        cfg.overrideKey = p.getString("override_key", "");
        cfg.overrideSecret = p.getString("override_secret", "");
    }

    static synchronized void saveConfig(Context c) {
        init(c);
        cfgPrefs().edit()
                .putBoolean("enabled", cfg.enabled)
                .putBoolean("scrobble_tracks", cfg.scrobbleTracks)
                .putBoolean("now_playing", cfg.nowPlaying)
                .putBoolean("primary_artist", cfg.primaryArtistOnly)
                .putInt("min_dur", cfg.minDurationSec)
                .putFloat("delay_pct", cfg.delayPercent)
                .putInt("max_delay", cfg.maxDelaySec)
                .putString("endpoint", cfg.endpoint)
                .putString("username", cfg.username)
                .putString("session_key", cfg.sessionKey)
                .putString("override_key", cfg.overrideKey)
                .putString("override_secret", cfg.overrideSecret)
                .apply();
    }

    static void signOut(Context c) {
        synchronized (LastFmScrobbler.class) {
            init(c);
            cfg.sessionKey = "";
            cfg.username = "";
            cfg.enabled = false;
            saveConfig(c);
        }
        synchronized (OUTBOX_LOCK) {
            outboxPrefs().edit().remove("pending").remove("last_error").apply();
        }
    }

    // ------------------------------------------------------------------ playback lifecycle hooks

    static void onTrackStart(Context c, final Player.Track t, final int durMs) {
        mainH.post(new Runnable() {
            @Override
            public void run() {
                init(c);
                cancelTimer();
                if (t == null) {
                    currentTrack = null;
                    songStarted = false;
                    return;
                }
                currentTrack = t;
                int durSec = durMs > 0 ? (durMs / 1000) : (int) Math.max(0L, t.dur / 1000L);
                currentDurSec = durSec;
                songStartedAtSec = System.currentTimeMillis() / 1000L;
                songStarted = true;
                trackScrobbled = false;

                if (!cfg.isActive()) return;
                if (cfg.nowPlaying) {
                    sendNowPlaying(t, durSec);
                }
                if (cfg.scrobbleTracks && durSec > cfg.minDurationSec) {
                    long thresholdMs = Math.round(durSec * 1000.0 * cfg.delayPercent);
                    remainingMs = Math.min(thresholdMs, cfg.maxDelaySec * 1000L);
                    if (remainingMs <= 0L) {
                        scrobbleFire.run();
                    } else {
                        timerStartedAtMs = System.currentTimeMillis();
                        mainH.postDelayed(scrobbleFire, remainingMs);
                    }
                }
                flushAsync(null);
            }
        });
    }

    static void onPlaybackState(Context c, final boolean playing, final Player.Track t, final int durMs) {
        mainH.post(new Runnable() {
            @Override
            public void run() {
                init(c);
                if (t == null) {
                    cancelTimer();
                    songStarted = false;
                    currentTrack = null;
                    return;
                }
                if (!playing) {
                    pauseTimer();
                    return;
                }
                if (!songStarted || currentTrack == null || !t.uri.equals(currentTrack.uri)) {
                    onTrackStart(c, t, durMs);
                    return;
                }
                resumeTimer();
            }
        });
    }

    static void onStop() {
        mainH.post(new Runnable() {
            @Override
            public void run() {
                cancelTimer();
                songStarted = false;
                trackScrobbled = false;
                currentTrack = null;
            }
        });
    }

    private static void pauseTimer() {
        mainH.removeCallbacks(scrobbleFire);
        if (timerStartedAtMs > 0L) {
            long elapsed = Math.max(0L, System.currentTimeMillis() - timerStartedAtMs);
            remainingMs = Math.max(0L, remainingMs - elapsed);
            timerStartedAtMs = 0L;
        }
    }

    private static void resumeTimer() {
        if (!cfg.isActive() || !cfg.scrobbleTracks || trackScrobbled || remainingMs <= 0L) return;
        mainH.removeCallbacks(scrobbleFire);
        timerStartedAtMs = System.currentTimeMillis();
        mainH.postDelayed(scrobbleFire, remainingMs);
    }

    private static void cancelTimer() {
        mainH.removeCallbacks(scrobbleFire);
        timerStartedAtMs = 0L;
        remainingMs = 0L;
    }

    // ------------------------------------------------------------------ auth & API calls

    static void signIn(Context c, final String username, final String password, final AuthCallback cb) {
        init(c);
        final String apiKey = cfg.apiKey();
        final String secret = cfg.secret();
        final String endpoint = cfg.endpoint;
        netEx.execute(new Runnable() {
            @Override
            public void run() {
                if (apiKey.isEmpty() || secret.isEmpty()) {
                    mainH.post(() -> cb.onResult(false, "Missing LASTFM_API_KEY / LASTFM_SECRET"));
                    return;
                }
                try {
                    TreeMap<String, String> params = new TreeMap<>();
                    params.put("username", username.trim());
                    params.put("password", password);
                    String resp = postSigned(endpoint, apiKey, secret, "auth.getMobileSession", null, params);
                    JSONObject obj = new JSONObject(resp);
                    if (obj.has("error")) {
                        String msg = obj.optString("message", "Authentication failed");
                        mainH.post(() -> cb.onResult(false, msg));
                        return;
                    }
                    JSONObject sess = obj.optJSONObject("session");
                    if (sess == null || sess.optString("key", "").isEmpty()) {
                        mainH.post(() -> cb.onResult(false, "Empty session response"));
                        return;
                    }
                    final String sk = sess.getString("key");
                    final String name = sess.optString("name", username.trim());
                    synchronized (LastFmScrobbler.class) {
                        cfg.sessionKey = sk;
                        cfg.username = name;
                        cfg.enabled = true;
                        saveConfig(appCtx);
                    }
                    mainH.post(() -> cb.onResult(true, name));
                } catch (Exception e) {
                    final String msg = e.getMessage() != null ? e.getMessage() : "Login failed";
                    mainH.post(() -> cb.onResult(false, msg));
                }
            }
        });
    }

    private static void sendNowPlaying(final Player.Track t, final int durSec) {
        final String apiKey = cfg.apiKey();
        final String secret = cfg.secret();
        final String sk = cfg.sessionKey;
        final String endpoint = cfg.endpoint;
        final boolean prim = cfg.primaryArtistOnly;
        if (apiKey.isEmpty() || secret.isEmpty() || sk.isEmpty()) return;

        netEx.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    TreeMap<String, String> p = new TreeMap<>();
                    p.put("artist", scrobbleArtist(t.artist, prim));
                    p.put("track", t.title);
                    if (t.album != null && !t.album.trim().isEmpty()) p.put("album", t.album.trim());
                    if (durSec > 0) p.put("duration", Integer.toString(durSec));
                    postSigned(endpoint, apiKey, secret, "track.updateNowPlaying", sk, p);
                } catch (Exception e) {
                    Log.w(TAG, "Now playing failed: " + e.getMessage());
                }
            }
        });
    }

    // ------------------------------------------------------------------ durable offline outbox

    private static void enqueueScrobble(Player.Track t, int durSec, long timestampSec) {
        if (appCtx == null || !cfg.isActive()) return;
        String acct = cfg.accountId();
        if (acct.isEmpty()) return;
        String artist = scrobbleArtist(t.artist, cfg.primaryArtistOnly);
        String track = t.title == null ? "" : t.title.trim();
        if (artist.isEmpty() || track.isEmpty()) return;
        String album = t.album == null ? "" : t.album.trim();
        String key = acct + "\u0000" + artist + "\u0000" + track + "\u0000" + timestampSec;

        synchronized (OUTBOX_LOCK) {
            try {
                JSONArray arr = readArrayLocked();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null && key.equals(o.optString("key"))) return;
                }
                JSONObject item = new JSONObject();
                item.put("key", key);
                item.put("acct", acct);
                item.put("artist", artist);
                item.put("track", track);
                item.put("album", album);
                item.put("dur", durSec);
                item.put("ts", timestampSec);
                item.put("attempts", 0);
                item.put("nextAt", 0L);
                arr.put(item);
                while (arr.length() > MAX_OUTBOX) {
                    arr.remove(0);
                }
                outboxPrefs().edit().putString("pending", arr.toString()).apply();
            } catch (Exception ignored) {
            }
        }
        flushAsync(null);
    }

    static int pendingCount(Context c) {
        init(c);
        synchronized (OUTBOX_LOCK) {
            return readArrayLocked().length();
        }
    }

    static String lastOutboxError(Context c) {
        init(c);
        synchronized (OUTBOX_LOCK) {
            return outboxPrefs().getString("last_error", "");
        }
    }

    static void flushAsync(final FlushCallback cb) {
        if (appCtx == null) return;
        netEx.execute(new Runnable() {
            @Override
            public void run() {
                drainOutbox(cb);
            }
        });
    }

    private static void drainOutbox(final FlushCallback cb) {
        String apiKey, secret, sk, endpoint, acct;
        boolean canSend;
        synchronized (LastFmScrobbler.class) {
            apiKey = cfg.apiKey();
            secret = cfg.secret();
            sk = cfg.sessionKey;
            endpoint = cfg.endpoint;
            acct = cfg.accountId();
            canSend = cfg.isActive() && cfg.scrobbleTracks;
        }
        if (!canSend) {
            if (cb != null) mainH.post(() -> cb.onDone(0, 0, pendingCount(appCtx), ""));
            return;
        }

        List<JSONObject> due = new ArrayList<>();
        long now = System.currentTimeMillis();
        synchronized (OUTBOX_LOCK) {
            JSONArray arr = readArrayLocked();
            JSONArray filtered = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (!acct.equals(o.optString("acct"))) continue;
                filtered.put(o);
                if (o.optLong("nextAt", 0L) <= now) due.add(o);
            }
            if (filtered.length() != arr.length()) {
                outboxPrefs().edit().putString("pending", filtered.toString()).apply();
            }
        }

        if (due.isEmpty()) {
            scheduleNextRetry();
            if (cb != null) mainH.post(() -> cb.onDone(0, 0, pendingCount(appCtx), lastOutboxError(appCtx)));
            return;
        }

        int sent = 0, dropped = 0;
        String lastErr = "";

        for (JSONObject item : due) {
            String key = item.optString("key");
            TreeMap<String, String> p = new TreeMap<>();
            p.put("artist[0]", item.optString("artist"));
            p.put("track[0]", item.optString("track"));
            p.put("timestamp[0]", Long.toString(item.optLong("ts")));
            String album = item.optString("album", "");
            if (!album.isEmpty()) p.put("album[0]", album);
            int dur = item.optInt("dur", 0);
            if (dur > 0) p.put("duration[0]", Integer.toString(dur));

            int outcome = 0; // 0 = sent, 1 = transient, 2 = permanent
            String errMsg = "";
            try {
                String resp = postSigned(endpoint, apiKey, secret, "track.scrobble", sk, p);
                JSONObject obj = new JSONObject(resp);
                if (obj.has("error")) {
                    int code = obj.optInt("error", 0);
                    errMsg = "Last.fm error " + code + ": " + obj.optString("message", "");
                    // Permanent Last.fm errors: 6 invalid params, 10 invalid key, 13 invalid signature, 9 invalid session
                    if (code == 6 || code == 10 || code == 13 || code == 26 || code == 4 || code == 9) {
                        outcome = 2;
                    } else {
                        outcome = 1;
                    }
                } else {
                    outcome = 0;
                }
            } catch (HttpStatusException hse) {
                errMsg = hse.getMessage();
                outcome = (hse.code == 400 || hse.code == 401 || hse.code == 403 || hse.code == 404) ? 2 : 1;
            } catch (Exception e) {
                errMsg = e.getMessage() != null ? e.getMessage() : "Offline";
                outcome = 1;
            }

            synchronized (OUTBOX_LOCK) {
                JSONArray arr = readArrayLocked();
                JSONArray next = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject cur = arr.optJSONObject(i);
                    if (cur == null) continue;
                    if (!key.equals(cur.optString("key"))) {
                        next.put(cur);
                        continue;
                    }
                    if (outcome == 0) {
                        sent++;
                    } else if (outcome == 2) {
                        dropped++;
                        lastErr = errMsg;
                    } else {
                        int att = cur.optInt("attempts", 0) + 1;
                        if (att >= MAX_ATTEMPTS) {
                            dropped++;
                            lastErr = errMsg;
                        } else {
                            long wait = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS << Math.min(10, att - 1));
                            try {
                                cur.put("attempts", att);
                                cur.put("nextAt", System.currentTimeMillis() + wait);
                                cur.put("err", errMsg);
                            } catch (Exception ignored) {
                            }
                            lastErr = errMsg;
                            next.put(cur);
                        }
                    }
                }
                SharedPreferences.Editor ed = outboxPrefs().edit().putString("pending", next.toString());
                if (sent > 0 && next.length() == 0) ed.putString("last_error", "");
                else if (!lastErr.isEmpty()) ed.putString("last_error", lastErr);
                ed.apply();
            }
        }

        scheduleNextRetry();
        final int fSent = sent, fDropped = dropped;
        final String fErr = lastErr;
        if (cb != null) {
            final int rem = pendingCount(appCtx);
            mainH.post(() -> cb.onDone(fSent, fDropped, rem, fErr));
        }
    }

    private static void scheduleNextRetry() {
        mainH.removeCallbacks(retryFire);
        long soonest = Long.MAX_VALUE;
        synchronized (OUTBOX_LOCK) {
            JSONArray arr = readArrayLocked();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null) {
                    long t = o.optLong("nextAt", 0L);
                    if (t < soonest) soonest = t;
                }
            }
        }
        if (soonest < Long.MAX_VALUE) {
            long delay = Math.max(5_000L, soonest - System.currentTimeMillis());
            mainH.postDelayed(retryFire, Math.min(delay, MAX_BACKOFF_MS));
        }
    }

    private static JSONArray readArrayLocked() {
        String s = outboxPrefs().getString("pending", null);
        if (s == null || s.isEmpty()) return new JSONArray();
        try {
            return new JSONArray(s);
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void registerNetworkCallback() {
        if (netRegistered || appCtx == null) return;
        try {
            ConnectivityManager cm = appCtx.getSystemService(ConnectivityManager.class);
            if (cm == null) return;
            netRegistered = true;
            cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    NetworkCapabilities nc = cm.getNetworkCapabilities(network);
                    if (nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                        flushAsync(null);
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ HTTP + crypto helpers

    private static final class HttpStatusException extends Exception {
        final int code;

        HttpStatusException(int code, String msg) {
            super("HTTP " + code + (msg == null ? "" : " " + msg));
            this.code = code;
        }
    }

    private static String postSigned(String endpoint, String apiKey, String secret, String method,
                                     String sk, TreeMap<String, String> extra) throws Exception {
        TreeMap<String, String> sigParams = new TreeMap<>();
        sigParams.put("method", method);
        sigParams.put("api_key", apiKey);
        if (sk != null && !sk.isEmpty()) sigParams.put("sk", sk);
        if (extra != null) sigParams.putAll(extra);

        StringBuilder sigSrc = new StringBuilder();
        for (Map.Entry<String, String> e : sigParams.entrySet()) {
            sigSrc.append(e.getKey()).append(e.getValue());
        }
        sigSrc.append(secret);
        String apiSig = md5Hex(sigSrc.toString());

        StringBuilder form = new StringBuilder();
        for (Map.Entry<String, String> e : sigParams.entrySet()) {
            appendForm(form, e.getKey(), e.getValue());
        }
        appendForm(form, "api_sig", apiSig);
        appendForm(form, "format", "json");
        byte[] body = form.toString().getBytes(StandardCharsets.UTF_8);

        HttpURLConnection conn = (HttpURLConnection) new URL(endpoint).openConnection();
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(12_000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", "mus/1.3 (Android)");
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        conn.setRequestProperty("Content-Length", Integer.toString(body.length));
        try (OutputStream os = conn.getOutputStream()) {
            os.write(body);
        }
        int code = conn.getResponseCode();
        InputStream is = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String text = is == null ? "" : readUtf8(is);
        if (code >= 400 && (text == null || !text.contains("\"error\""))) {
            throw new HttpStatusException(code, conn.getResponseMessage());
        }
        return text;
    }

    private static void appendForm(StringBuilder sb, String k, String v) throws Exception {
        if (sb.length() > 0) sb.append('&');
        sb.append(URLEncoder.encode(k, "UTF-8")).append('=').append(URLEncoder.encode(v == null ? "" : v, "UTF-8"));
    }

    private static String readUtf8(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = is.read(buf)) >= 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String md5Hex(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        return sb.toString();
    }

    private static String sha256Short(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) sb.append(String.format(Locale.ROOT, "%02x", d[i] & 0xFF));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    static String scrobbleArtist(String raw, boolean primaryOnly) {
        String s = raw == null ? "" : raw.trim();
        if (!primaryOnly || s.isEmpty()) return s;
        String low = s.toLowerCase(Locale.ROOT);
        String[] seps = {", ", "; ", " & ", " feat. ", " ft. ", " featuring ", " with ", " / ", " x "};
        int cut = -1;
        for (String sep : seps) {
            int idx = low.indexOf(sep);
            if (idx > 0 && (cut < 0 || idx < cut)) cut = idx;
        }
        return cut > 0 ? s.substring(0, cut).trim() : s;
    }
}
