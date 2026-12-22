package com.nejuni.mus;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Playback queue, shuffle/repeat state, persistence & controls on the main thread.
 * Actual audio decoding & notification/MediaSession are owned by {@link PlayerService}.
 */
final class Player {
    static final int REPEAT_OFF = 0;
    static final int REPEAT_ALL = 1;
    static final int REPEAT_ONE = 2;

    static final class Track {
        final String doc, uri, lrcUri, title, artist, album, akey;
        final long dur;

        Track(String doc, String uri, String lrcUri, String title, String artist, String album, String akey, long dur) {
            this.doc = doc;
            this.uri = uri;
            this.lrcUri = lrcUri;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.akey = akey;
            this.dur = dur;
        }
    }

    static final ArrayList<Track> queue = new ArrayList<>();
    static final ArrayList<Track> canonical = new ArrayList<>();
    static int index = -1;
    static boolean active;
    static boolean paused;
    static boolean shuffle;
    static boolean gaplessEnabled = true;
    static boolean stopOnTaskRemoved = true;
    static int repeat = REPEAT_OFF;
    static int restoredPosMs;
    static boolean restoredPending;
    private static boolean restoreAttempted;
    static Runnable listener;
    private static Context appCtx;

    private Player() {
    }

    static void bindContext(Context c) {
        if (c == null) return;
        appCtx = c.getApplicationContext();
        SharedPreferences appP = appCtx.getSharedPreferences("p", Context.MODE_PRIVATE);
        gaplessEnabled = appP.getBoolean("gapless", true);
        stopOnTaskRemoved = appP.getBoolean("stopOnTaskRemoved", true);
    }

    static boolean isStopOnTaskRemoved(Context c) {
        bindContext(c);
        return stopOnTaskRemoved;
    }

    static Track cur() {
        return active && index >= 0 && index < queue.size() ? queue.get(index) : null;
    }

    static void changed() {
        Runnable l = listener;
        if (l != null) l.run();
        if (appCtx != null) MediaWidgetProvider.syncState(appCtx);
    }

    /** Replace the queue and start playing at {@code start}. */
    static void play(Context c, List<Track> t, int start) {
        bindContext(c);
        if (t.isEmpty()) return;
        canonical.clear();
        canonical.addAll(t);
        queue.clear();
        int safeStart = Math.max(0, Math.min(start, canonical.size() - 1));
        if (shuffle && canonical.size() > 1) {
            Track picked = canonical.get(safeStart);
            ArrayList<Track> rest = new ArrayList<>(canonical.size() - 1);
            for (int i = 0; i < canonical.size(); i++) {
                if (i != safeStart) rest.add(canonical.get(i));
            }
            Collections.shuffle(rest);
            queue.add(picked);
            queue.addAll(rest);
            index = 0;
        } else {
            queue.addAll(canonical);
            index = safeStart;
        }
        restoredPending = false;
        restoredPosMs = 0;
        active = true;
        paused = false;
        saveState();
        changed();
        Intent i = new Intent(c, PlayerService.class).setAction(PlayerService.A_PLAY);
        c.startForegroundService(i);
    }

    /** Insert right after the current song (starts playing if nothing is playing). */
    static void playNext(Context c, List<Track> t) {
        bindContext(c);
        if (t.isEmpty()) return;
        if (!active) {
            play(c, t, 0);
            return;
        }
        queue.addAll(index + 1, t);
        canonical.addAll(t);
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
    }

    /** Append to the end of the queue (starts playing if nothing is playing). */
    static void add(Context c, List<Track> t) {
        bindContext(c);
        if (t.isEmpty()) return;
        if (!active) {
            play(c, t, 0);
            return;
        }
        queue.addAll(t);
        canonical.addAll(t);
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
    }

    static void toggleShuffle() {
        shuffle = !shuffle;
        Track current = cur();
        if (active && current != null && queue.size() > 1) {
            if (shuffle) {
                ArrayList<Track> rest = new ArrayList<>();
                for (int i = 0; i < queue.size(); i++) {
                    if (i != index) rest.add(queue.get(i));
                }
                Collections.shuffle(rest);
                queue.clear();
                queue.add(current);
                queue.addAll(rest);
                index = 0;
            } else if (!canonical.isEmpty()) {
                // Keep any user-added tracks missing from canonical, restore canonical order
                ArrayList<Track> rebuilt = new ArrayList<>(canonical.size());
                for (Track ct : canonical) {
                    if (queue.contains(ct)) rebuilt.add(ct);
                }
                for (Track qt : queue) {
                    if (!rebuilt.contains(qt)) rebuilt.add(qt);
                }
                if (!rebuilt.isEmpty()) {
                    queue.clear();
                    queue.addAll(rebuilt);
                    int found = queue.indexOf(current);
                    index = found >= 0 ? found : 0;
                }
            }
        }
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
    }

    static void cycleRepeat() {
        repeat = (repeat + 1) % 3;
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
    }

    static int nextIndex() {
        if (!active || queue.isEmpty()) return -1;
        if (index + 1 < queue.size()) return index + 1;
        if (repeat == REPEAT_ALL) return 0;
        return -1;
    }

    static Track nextTrack() {
        int ni = nextIndex();
        return ni >= 0 && ni < queue.size() ? queue.get(ni) : null;
    }

    static void onGaplessAdvanced(int newIndex) {
        if (newIndex < 0 || newIndex >= queue.size()) return;
        index = newIndex;
        paused = false;
        restoredPending = false;
        restoredPosMs = 0;
        saveState();
        changed();
    }

    private static void startCur(int startMs) {
        paused = false;
        restoredPending = false;
        restoredPosMs = startMs;
        saveState();
        changed();
        PlayerService s = PlayerService.inst;
        if (s != null) {
            s.playCurrent(startMs);
        } else if (appCtx != null) {
            Intent i = new Intent(appCtx, PlayerService.class).setAction(PlayerService.A_PLAY);
            if (startMs > 0) i.putExtra("pos", startMs);
            appCtx.startForegroundService(i);
        }
    }

    static void next() {
        if (!active || queue.isEmpty()) return;
        if (index + 1 < queue.size()) {
            index++;
            startCur(0);
        } else if (repeat == REPEAT_ALL) {
            index = 0;
            startCur(0);
        } else {
            index = 0;
            stop(true);
        }
    }

    static void prev() {
        if (!active || queue.isEmpty()) return;
        if (position() > 3000) {
            seekTo(0);
            if (paused) resume();
            return;
        }
        if (index > 0) {
            index--;
        } else if (repeat == REPEAT_ALL) {
            index = queue.size() - 1;
        }
        startCur(0);
    }

    static void jump(int i) {
        if (!active || i < 0 || i >= queue.size()) return;
        index = i;
        startCur(0);
    }

    /** Called by the service when a song finishes naturally. */
    static void onCompleted() {
        if (!active || queue.isEmpty()) return;
        if (SleepTimer.afterTrack) {
            SleepTimer.cancel();
            if (index + 1 < queue.size()) {
                index++;
                restoredPosMs = 0;
                restoredPending = true;
                paused = true;
                PlayerService s = PlayerService.inst;
                if (s != null) s.loadPausedForNext();
                saveState();
                changed();
            } else {
                pause();
                seekTo(0);
            }
            return;
        }
        if (repeat == REPEAT_ONE) {
            startCur(0);
            return;
        }
        if (index + 1 < queue.size()) {
            index++;
            startCur(0);
        } else if (repeat == REPEAT_ALL) {
            index = 0;
            startCur(0);
        } else {
            index = 0;
            stop(true);
        }
    }

    static void move(int from, int to) {
        if (from < 0 || to < 0 || from >= queue.size() || to >= queue.size() || from == to) return;
        Track t = queue.remove(from);
        queue.add(to, t);
        if (index == from) index = to;
        else if (from < index && index <= to) index--;
        else if (to <= index && index < from) index++;
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
    }

    static Track removeReturning(int i) {
        if (!active || i < 0 || i >= queue.size()) return null;
        boolean wasCur = i == index;
        Track removed = queue.remove(i);
        canonical.remove(removed);
        if (queue.isEmpty()) {
            clearQueue();
            return removed;
        }
        if (i < index) {
            index--;
        } else if (wasCur) {
            if (index >= queue.size()) index = queue.size() - 1;
            startCur(0);
            return removed;
        }
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
        return removed;
    }

    static void remove(int i) {
        removeReturning(i);
    }

    static void insertAt(int pos, Track t) {
        if (!active || t == null) return;
        int safe = Math.max(0, Math.min(pos, queue.size()));
        queue.add(safe, t);
        if (safe <= index) index++;
        if (!canonical.contains(t)) canonical.add(t);
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
    }

    static void clearUpcoming() {
        if (!active || index < 0 || index >= queue.size() - 1) return;
        while (queue.size() > index + 1) {
            canonical.remove(queue.remove(queue.size() - 1));
        }
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
    }

    static boolean shuffleUpcoming() {
        if (!active || index < 0 || index >= queue.size() - 2) return false;
        Collections.shuffle(queue.subList(index + 1, queue.size()));
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
        return true;
    }

    static boolean clearHistory() {
        if (!active || index <= 0 || queue.isEmpty()) return false;
        ArrayList<Track> removed = new ArrayList<>(queue.subList(0, index));
        queue.subList(0, index).clear();
        index = 0;
        for (Track t : removed) {
            if (!queue.contains(t)) canonical.remove(t);
        }
        saveState();
        changed();
        PlayerService.syncNextIfRunning();
        return true;
    }

    static void seekTo(int ms) {
        if (!active) return;
        restoredPosMs = Math.max(0, ms);
        PlayerService s = PlayerService.inst;
        if (s != null) {
            s.seekTo(restoredPosMs);
        } else {
            changed();
        }
    }

    static void pause() {
        setPaused(true);
    }

    static void resume() {
        setPaused(false);
    }

    static void toggle() {
        setPaused(!paused);
    }

    private static void setPaused(boolean p) {
        if (!active) return;
        if (!p && restoredPending) {
            startCur(restoredPosMs);
            return;
        }
        if (paused == p) return;
        PlayerService s = PlayerService.inst;
        if (s != null) {
            s.setPaused(p);
        } else if (!p && appCtx != null) {
            startCur(restoredPosMs);
        }
    }

    static void stop() {
        stop(true);
    }

    static void stop(boolean resetPosToZero) {
        LastFmScrobbler.onStop();
        ListeningStats.onStop(appCtx);
        SleepTimer.cancel();
        if (queue.isEmpty()) {
            clearQueue();
            return;
        }
        if (index < 0 || index >= queue.size()) index = 0;
        restoredPosMs = resetPosToZero ? 0 : Math.max(0, position());
        active = true;
        paused = true;
        restoredPending = true;
        saveState();
        PlayerService s = PlayerService.inst;
        if (s != null) s.shutdown();
        changed();
    }

    static void pauseForTaskRemoved() {
        if (!queue.isEmpty()) {
            restoredPosMs = Math.max(0, position());
        }
        LastFmScrobbler.onStop();
        ListeningStats.onStop(appCtx);
        SleepTimer.cancel();
        paused = true;
        restoredPending = !queue.isEmpty();
        active = !queue.isEmpty();
        saveState();
        PlayerService s = PlayerService.inst;
        if (s != null) s.shutdown();
        changed();
    }

    static void clearQueue() {
        LastFmScrobbler.onStop();
        ListeningStats.onStop(appCtx);
        active = false;
        paused = false;
        restoredPending = false;
        restoredPosMs = 0;
        queue.clear();
        canonical.clear();
        index = -1;
        SleepTimer.cancel();
        clearSavedQueue();
        PlayerService s = PlayerService.inst;
        if (s != null) s.shutdown();
        changed();
    }

    /** The service died without us asking: keep queue + last saved position intact. */
    static void reset() {
        ListeningStats.onStop(appCtx);
        if (!queue.isEmpty()) {
            paused = true;
            restoredPending = true;
            active = true;
        } else {
            active = false;
            paused = false;
        }
        saveState();
        changed();
    }

    static int position() {
        if (restoredPending) return restoredPosMs;
        int p = PlayerService.position();
        return p >= 0 ? p : restoredPosMs;
    }

    static int duration() {
        int d = PlayerService.duration();
        if (d > 0) return d;
        Track t = cur();
        return t == null ? 0 : (int) t.dur;
    }

    // ------------------------------------------------------------------ persistence

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("mus_queue", Context.MODE_PRIVATE);
    }

    static void saveState() {
        Context c = appCtx;
        if (c == null) return;
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor ed = p.edit()
                .putBoolean("shuffle", shuffle)
                .putInt("repeat", repeat);
        if (!active || queue.isEmpty() || index < 0 || index >= queue.size()) {
            ed.remove("q").remove("idx").remove("pos").apply();
            return;
        }
        try {
            JSONArray arr = new JSONArray();
            for (Track t : queue) {
                JSONObject o = new JSONObject();
                o.put("doc", t.doc == null ? "" : t.doc);
                o.put("uri", t.uri);
                o.put("lrc", t.lrcUri == null ? "" : t.lrcUri);
                o.put("t", t.title);
                o.put("a", t.artist);
                o.put("al", t.album);
                o.put("k", t.akey == null ? "" : t.akey);
                o.put("d", t.dur);
                arr.put(o);
            }
            ed.putString("q", arr.toString())
                    .putInt("idx", index)
                    .putInt("pos", Math.max(0, position()))
                    .apply();
        } catch (Exception ignored) {
        }
    }

    static void clearSavedQueue() {
        Context c = appCtx;
        if (c == null) return;
        prefs(c).edit().remove("q").remove("idx").remove("pos").apply();
    }

    static void restoreIfNeeded(Context c) {
        bindContext(c);
        if (restoreAttempted) return;
        restoreAttempted = true;
        SharedPreferences p = prefs(c);
        shuffle = p.getBoolean("shuffle", false);
        repeat = Math.max(0, Math.min(2, p.getInt("repeat", REPEAT_OFF)));
        if (active && !queue.isEmpty()) return;
        String raw = p.getString("q", null);
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONArray arr = new JSONArray(raw);
            if (arr.length() == 0) return;
            ArrayList<Track> loaded = new ArrayList<>(arr.length());
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String uri = o.optString("uri", "");
                if (uri.isEmpty()) continue;
                String doc = o.optString("doc", "");
                String lrc = o.optString("lrc", "");
                String akey = o.optString("k", "");
                loaded.add(new Track(
                        doc.isEmpty() ? null : doc,
                        uri,
                        lrc.isEmpty() ? null : lrc,
                        o.optString("t", ""),
                        o.optString("a", ""),
                        o.optString("al", ""),
                        akey.isEmpty() ? null : akey,
                        o.optLong("d", 0L)));
            }
            if (loaded.isEmpty()) return;
            queue.clear();
            queue.addAll(loaded);
            canonical.clear();
            canonical.addAll(loaded);
            index = Math.max(0, Math.min(p.getInt("idx", 0), queue.size() - 1));
            restoredPosMs = Math.max(0, p.getInt("pos", 0));
            restoredPending = true;
            active = true;
            paused = true;
            changed();
        } catch (Exception ignored) {
        }
    }
}
