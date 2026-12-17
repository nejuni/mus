package com.nejuni.mus;

import android.os.SystemClock;

import java.util.Locale;

/**
 * Sleep timer with presets, "after this song", custom minutes, and gradual 30-second fade-out
 * ported cleanly from juni-font's SleepTimer.
 */
final class SleepTimer {
    static final int[] PRESETS = {5, 10, 15, 30, 45, 60};
    static final long FADE_OUT_MS = 30_000L;
    static final int MIN_CUSTOM = 1;
    static final int MAX_CUSTOM = 180;

    static int chosenMinutes = -1;
    static long deadlineElapsedMs = -1L;
    static boolean afterTrack;
    static boolean fadeOutEnabled = true;

    private SleepTimer() {
    }

    static synchronized void startMinutes(int minutes) {
        chosenMinutes = minutes;
        afterTrack = false;
        deadlineElapsedMs = SystemClock.elapsedRealtime() + minutes * 60_000L;
        Player.changed();
        PlayerService s = PlayerService.inst;
        if (s != null) s.syncSleepTimer();
    }

    static synchronized void startAfterTrack() {
        chosenMinutes = -1;
        deadlineElapsedMs = -1L;
        afterTrack = true;
        Player.changed();
        PlayerService s = PlayerService.inst;
        if (s != null) s.syncSleepTimer();
    }

    static synchronized void cancel() {
        if (chosenMinutes < 0 && deadlineElapsedMs < 0 && !afterTrack) return;
        chosenMinutes = -1;
        deadlineElapsedMs = -1L;
        afterTrack = false;
        PlayerService s = PlayerService.inst;
        if (s != null) {
            s.setFadeVolume(1f);
            s.syncSleepTimer();
        }
        Player.changed();
    }

    static synchronized boolean isActive() {
        return deadlineElapsedMs > 0 || afterTrack;
    }

    static synchronized long remainingMs() {
        if (deadlineElapsedMs <= 0) return -1L;
        return Math.max(0L, deadlineElapsedMs - SystemClock.elapsedRealtime());
    }

    static synchronized float fadeVolumeForRemaining(long remainingMs) {
        if (!fadeOutEnabled || remainingMs < 0 || remainingMs >= FADE_OUT_MS) return 1f;
        if (remainingMs == 0) return 0f;
        return Math.max(0f, Math.min(1f, remainingMs / (float) FADE_OUT_MS));
    }

    static synchronized String statusText() {
        if (afterTrack) return "End";
        long rem = remainingMs();
        if (rem < 0) return null;
        long totalSec = (rem + 999L) / 1000L;
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        if (h > 0) return String.format(Locale.US, "%d:%02d:%02d", h, m, s);
        return String.format(Locale.US, "%d:%02d", m, s);
    }
}
