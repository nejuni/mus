package com.nejuni.mus;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.view.KeyEvent;
import android.widget.Toast;

import java.io.File;

/** Foreground media-playback service: MediaPlayer, audio focus, seekable MediaSession, sleep timer fade-out. */
public final class PlayerService extends Service {
    static final String A_PLAY = "com.nejuni.mus.PLAY";
    static final String A_NEXT = "com.nejuni.mus.NEXT";
    static final String A_PREV = "com.nejuni.mus.PREV";
    static final String A_STOP = "com.nejuni.mus.STOP";
    static final String A_TOGGLE = "com.nejuni.mus.TOGGLE";
    private static final String CH = "playback";
    private static final int NID = 1;

    static volatile PlayerService inst;

    private MediaPlayer mp, nextMp;
    private boolean prepared, nextPrepared, pausedByFocus, fg, noisyReg, stopping;
    private int errStreak, lastStartId, pendingSeekMs, nextIndex = -1;
    private String nextUri, lastHeroNotifUri;
    private static final long MEDIA_CLICK_WINDOW_MS = 380L;
    private float duckGain = 1f, fadeGain = 1f;
    private long lastSavedPosAt;
    private int mediaClicks;
    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest focus;
    private NotificationManager nm;
    private final Handler h = new Handler(Looper.getMainLooper());

    private final Runnable mediaClickRun = new Runnable() {
        @Override
        public void run() {
            int n = mediaClicks;
            mediaClicks = 0;
            if (n <= 0) return;
            if (n == 1) Player.toggle();
            else if (n == 2) Player.next();
            else Player.prev();
        }
    };

    private final Runnable sleepTick = new Runnable() {
        @Override
        public void run() {
            if (!SleepTimer.isActive()) return;
            long rem = SleepTimer.remainingMs();
            if (rem < 0) return; // afterTrack mode has no wall-clock deadline
            if (rem == 0) {
                setFadeVolume(1f);
                if (Player.active && !Player.paused) {
                    Player.pause();
                }
                SleepTimer.cancel();
                return;
            }
            setFadeVolume(SleepTimer.fadeVolumeForRemaining(rem));
            Player.changed();
            h.postDelayed(this, rem <= SleepTimer.FADE_OUT_MS ? 120L : 1000L);
        }
    };

    private final AudioManager.OnAudioFocusChangeListener focusL = new AudioManager.OnAudioFocusChangeListener() {
        @Override
        public void onAudioFocusChange(int change) {
            MediaPlayer m = mp;
            switch (change) {
                case AudioManager.AUDIOFOCUS_LOSS:
                    Player.pause();
                    break;
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                    if (m != null && prepared && m.isPlaying()) {
                        m.pause();
                        pausedByFocus = true;
                        Player.paused = true;
                        Player.Track t = Player.cur();
                        LastFmScrobbler.onPlaybackState(PlayerService.this, false, t, duration());
                        ListeningStats.onPlaybackState(PlayerService.this, false, t);
                        if (t != null) {
                            updateSession(t, false);
                            ensureForeground(t);
                        }
                        Player.changed();
                    }
                    break;
                case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                    duckGain = 0.25f;
                    applyPlayerVolume();
                    break;
                case AudioManager.AUDIOFOCUS_GAIN:
                    duckGain = 1f;
                    applyPlayerVolume();
                    if (pausedByFocus && prepared) {
                        m.start();
                        pausedByFocus = false;
                        Player.paused = false;
                        Player.Track t = Player.cur();
                        LastFmScrobbler.onPlaybackState(PlayerService.this, true, t, duration());
                        ListeningStats.onPlaybackState(PlayerService.this, true, t);
                        if (t != null) {
                            updateSession(t, true);
                            ensureForeground(t);
                        }
                        Player.changed();
                    }
                    break;
                default:
                    break;
            }
        }
    };

    /** Headphones unplugged / bluetooth gone: pause gently, don't lose the queue. */
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(i.getAction())) Player.pause();
        }
    };

    // ------------------------------------------------------------------ lifecycle

    @Override
    public void onCreate() {
        super.onCreate();
        inst = this;
        Player.bindContext(this);
        LastFmScrobbler.init(this);
        nm = getSystemService(NotificationManager.class);
        am = getSystemService(AudioManager.class);
        NotificationChannel ch = new NotificationChannel(CH, "Playback", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
        session = new MediaSession(this, "mus");
        session.setCallback(new MediaSession.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                KeyEvent ev = extractKeyEvent(mediaButtonIntent);
                if (ev == null || !isHandledMediaKey(ev.getKeyCode())) {
                    return super.onMediaButtonEvent(mediaButtonIntent);
                }
                if (ev.getAction() == KeyEvent.ACTION_DOWN && ev.getRepeatCount() == 0) {
                    handleMediaKeyDown(ev.getKeyCode());
                }
                return true;
            }

            @Override
            public void onSkipToNext() {
                Player.next();
            }

            @Override
            public void onSkipToPrevious() {
                Player.prev();
            }

            @Override
            public void onStop() {
                Player.stop();
            }

            @Override
            public void onPlay() {
                Player.resume();
            }

            @Override
            public void onPause() {
                Player.pause();
            }

            @Override
            public void onFastForward() {
                Player.seekTo(Player.position() + 10_000);
            }

            @Override
            public void onRewind() {
                Player.seekTo(Math.max(0, Player.position() - 10_000));
            }

            @Override
            public void onSeekTo(long pos) {
                Player.seekTo((int) Math.max(0L, pos));
            }
        }, h);
        syncSleepTimer();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        stopping = false;
        ensureForeground(Player.cur()); // must happen quickly after startForegroundService()
        String a = intent == null ? null : intent.getAction();
        if (A_NEXT.equals(a)) {
            Player.next();
        } else if (A_PREV.equals(a)) {
            Player.prev();
        } else if (A_TOGGLE.equals(a)) {
            Player.toggle();
        } else if (A_STOP.equals(a)) {
            Player.stop();
        } else if (A_PLAY.equals(a)) {
            int pos = intent.getIntExtra("pos", 0);
            playCurrent(pos);
        }
        if (!Player.active) shutdown();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (Player.isStopOnTaskRemoved(this)) {
            Player.pauseForTaskRemoved();
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        LastFmScrobbler.onStop();
        ListeningStats.onStop(this);
        h.removeCallbacksAndMessages(null);
        releasePlayer();
        unregisterNoisy();
        if (focus != null) am.abandonAudioFocusRequest(focus);
        if (session != null) {
            session.setActive(false);
            session.release();
        }
        if (inst == this) {
            inst = null;
            if (!stopping && Player.active) Player.reset();
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ sleep timer

    void syncSleepTimer() {
        h.removeCallbacks(sleepTick);
        h.removeCallbacks(mediaClickRun);
        mediaClicks = 0;
        if (SleepTimer.isActive() && SleepTimer.remainingMs() >= 0) {
            h.post(sleepTick);
        }
    }

    void setFadeVolume(float g) {
        fadeGain = Math.max(0f, Math.min(1f, g));
        applyPlayerVolume();
    }

    private void applyPlayerVolume() {
        MediaPlayer m = mp;
        if (m == null) return;
        float v = Math.max(0f, Math.min(1f, duckGain * fadeGain));
        try {
            m.setVolume(v, v);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------------------ playback

    void playCurrent() {
        playCurrent(0);
    }

    void playCurrent(int startMs) {
        prepareAndStart(startMs, true);
    }

    void loadPausedForNext() {
        prepareAndStart(0, false);
    }

    private void prepareAndStart(int startMs, final boolean autoStart) {
        final Player.Track t = Player.cur();
        if (t == null) {
            Player.stop();
            return;
        }
        stopping = false;
        Player.paused = !autoStart;
        pendingSeekMs = Math.max(0, startMs);
        if (autoStart) {
            registerNoisy();
            session.setActive(true);
            requestFocus();
        }
        releasePlayer();
        pausedByFocus = false;
        duckGain = 1f;
        final MediaPlayer m = new MediaPlayer();
        mp = m;
        m.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        m.setAudioAttributes(attrs());
        m.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer p) {
                if (mp != p) return;
                prepared = true;
                errStreak = 0;
                EqController.attach(PlayerService.this, p.getAudioSessionId(), t.uri);
                if (pendingSeekMs > 0) {
                    try {
                        p.seekTo(Math.min(pendingSeekMs, Math.max(0, p.getDuration() - 500)));
                    } catch (Exception ignored) {
                    }
                    pendingSeekMs = 0;
                }
                applyPlayerVolume();
                if (autoStart) {
                    p.start();
                    LastFmScrobbler.onTrackStart(PlayerService.this, t, p.getDuration());
                    ListeningStats.onTrackStart(PlayerService.this, t);
                    prepareNextForGapless();
                } else {
                    LastFmScrobbler.onStop();
                    ListeningStats.onStop(PlayerService.this);
                }
                updateSession(t, autoStart);
                ensureForeground(t);
                Player.changed();
            }
        });
        m.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
            @Override
            public void onCompletion(MediaPlayer p) {
                if (mp == p) handlePlayerCompleted(p);
            }
        });
        m.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer p, int what, int extra) {
                if (mp == p) postError();
                return true;
            }
        });
        try {
            m.setDataSource(this, Uri.parse(t.uri));
            m.prepareAsync();
        } catch (Exception e) {
            postError();
            return;
        }
        ensureForeground(t);
        updateSession(t, false);
        Player.changed();
    }

    static void syncNextIfRunning() {
        PlayerService s = inst;
        if (s != null) {
            s.h.post(new Runnable() {
                @Override
                public void run() {
                    if (inst == s && s.prepared && !Player.paused) {
                        s.prepareNextForGapless();
                    }
                }
            });
        }
    }

    private void releaseNextPlayer() {
        MediaPlayer nmMp = nextMp;
        nextMp = null;
        nextPrepared = false;
        nextIndex = -1;
        nextUri = null;
        if (mp != null && prepared) {
            try {
                mp.setNextMediaPlayer(null);
            } catch (Exception ignored) {
            }
        }
        if (nmMp != null) {
            nmMp.setOnPreparedListener(null);
            nmMp.setOnCompletionListener(null);
            nmMp.setOnErrorListener(null);
            try {
                nmMp.release();
            } catch (Exception ignored) {
            }
        }
    }

    private void prepareNextForGapless() {
        if (!Player.gaplessEnabled || SleepTimer.afterTrack || Player.repeat == Player.REPEAT_ONE || mp == null || !prepared) {
            releaseNextPlayer();
            return;
        }
        final int ni = Player.nextIndex();
        final Player.Track nt = Player.nextTrack();
        if (ni < 0 || nt == null || nt.uri == null || nt.uri.isEmpty()) {
            releaseNextPlayer();
            return;
        }
        if (nextMp != null && ni == nextIndex && nt.uri.equals(nextUri)) {
            return;
        }
        releaseNextPlayer();
        final MediaPlayer nmMp = new MediaPlayer();
        nextMp = nmMp;
        nextIndex = ni;
        nextUri = nt.uri;
        nextPrepared = false;
        nmMp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
        nmMp.setAudioAttributes(attrs());
        nmMp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
            @Override
            public void onPrepared(MediaPlayer p) {
                if (nextMp != p || mp == null || !prepared) {
                    if (nextMp != p) {
                        try {
                            p.release();
                        } catch (Exception ignored) {
                        }
                    }
                    return;
                }
                nextPrepared = true;
                try {
                    mp.setNextMediaPlayer(p);
                } catch (Exception e) {
                    releaseNextPlayer();
                }
            }
        });
        nmMp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
            @Override
            public boolean onError(MediaPlayer p, int what, int extra) {
                if (nextMp == p) releaseNextPlayer();
                return true;
            }
        });
        try {
            nmMp.setDataSource(this, Uri.parse(nt.uri));
            nmMp.prepareAsync();
        } catch (Exception e) {
            releaseNextPlayer();
        }
    }

    private void handlePlayerCompleted(MediaPlayer oldMp) {
        if (!SleepTimer.afterTrack && Player.gaplessEnabled && Player.repeat != Player.REPEAT_ONE
                && nextMp != null && nextPrepared && nextIndex == Player.nextIndex()) {
            MediaPlayer promoted = nextMp;
            final int promotedIndex = nextIndex;
            nextMp = null;
            nextPrepared = false;
            nextIndex = -1;
            nextUri = null;
            mp = promoted;
            prepared = true;
            errStreak = 0;
            promoted.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer p) {
                    if (mp == p) handlePlayerCompleted(p);
                }
            });
            promoted.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer p, int what, int extra) {
                    if (mp == p) postError();
                    return true;
                }
            });
            oldMp.setOnPreparedListener(null);
            oldMp.setOnCompletionListener(null);
            oldMp.setOnErrorListener(null);
            try {
                oldMp.release();
            } catch (Exception ignored) {
            }
            Player.onGaplessAdvanced(promotedIndex);
            Player.Track curT = Player.cur();
            if (curT != null) {
                EqController.attach(PlayerService.this, promoted.getAudioSessionId(), curT.uri);
                applyPlayerVolume();
                LastFmScrobbler.onTrackStart(PlayerService.this, curT, promoted.getDuration());
                ListeningStats.onTrackStart(PlayerService.this, curT);
                updateSession(curT, true);
                ensureForeground(curT);
                prepareNextForGapless();
            }
            return;
        }
        Player.onCompleted();
    }

    void seekTo(int ms) {
        MediaPlayer m = mp;
        if (m == null) return;
        int clamped = Math.max(0, ms);
        if (!prepared) {
            pendingSeekMs = clamped;
            return;
        }
        try {
            int dur = m.getDuration();
            if (dur > 0) clamped = Math.min(clamped, dur);
            m.seekTo(clamped);
            Player.restoredPosMs = clamped;
            Player.Track t = Player.cur();
            if (t != null) updateSession(t, !Player.paused && m.isPlaying());
            Player.saveState();
            Player.changed();
        } catch (Exception ignored) {
        }
    }

    /** Unplayable file: skip it; give up when the rest of the queue is not playable either. */
    private void postError() {
        h.post(new Runnable() {
            @Override
            public void run() {
                if (!Player.active) return;
                errStreak++;
                if (errStreak >= Player.queue.size() || Player.index + 1 >= Player.queue.size()) {
                    Toast.makeText(PlayerService.this, "Can't play this file", Toast.LENGTH_SHORT).show();
                    Player.stop();
                } else {
                    Player.next();
                }
            }
        });
    }

    /** Pause / resume from notification, lock screen, headset, or in-app player. */
    void setPaused(boolean p) {
        MediaPlayer m = mp;
        Player.Track t = Player.cur();
        if (t == null) return;
        if (m == null || !prepared) {
            if (!p) playCurrent(Player.restoredPosMs);
            return;
        }
        try {
            if (p) {
                m.pause();
            } else {
                registerNoisy();
                if (session != null) session.setActive(true);
                requestFocus();
                applyPlayerVolume();
                m.start();
            }
        } catch (Exception e) {
            return;
        }
        pausedByFocus = false;
        Player.paused = p;
        LastFmScrobbler.onPlaybackState(this, !p, t, duration());
        ListeningStats.onPlaybackState(this, !p, t);
        Player.restoredPosMs = position();
        Player.saveState();
        updateSession(t, !p);
        ensureForeground(t); // refreshes the pause / play icon
        Player.changed();
        if (!p) prepareNextForGapless();
    }

    void shutdown() {
        LastFmScrobbler.onStop();
        ListeningStats.onStop(this);
        stopping = true;
        h.removeCallbacks(sleepTick);
        h.removeCallbacks(mediaClickRun);
        mediaClicks = 0;
        releasePlayer();
        unregisterNoisy();
        if (focus != null) am.abandonAudioFocusRequest(focus);
        if (session != null) session.setActive(false);
        if (fg) {
            stopForeground(Service.STOP_FOREGROUND_REMOVE);
            fg = false;
        }
        nm.cancel(NID);
        stopSelf(lastStartId);
    }

    private void releasePlayer() {
        releaseNextPlayer();
        EqController.release();
        MediaPlayer m = mp;
        mp = null;
        prepared = false;
        if (m != null) {
            m.setOnPreparedListener(null);
            m.setOnCompletionListener(null);
            m.setOnErrorListener(null);
            try {
                m.release();
            } catch (Exception ignored) {
            }
        }
    }

    static int position() {
        PlayerService s = inst;
        try {
            if (s != null && s.mp != null && s.prepared) {
                int p = s.mp.getCurrentPosition();
                long now = System.currentTimeMillis();
                if (now - s.lastSavedPosAt > 5000L && s.mp.isPlaying()) {
                    s.lastSavedPosAt = now;
                    Player.restoredPosMs = p;
                    Player.saveState();
                    ListeningStats.tick(s);
                }
                return p;
            }
            return -1;
        } catch (Exception e) {
            return -1;
        }
    }

    static int duration() {
        PlayerService s = inst;
        try {
            return s != null && s.mp != null && s.prepared ? s.mp.getDuration() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------ focus / noisy

    private static AudioAttributes attrs() {
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }

    private void requestFocus() {
        if (focus == null) {
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs())
                    .setOnAudioFocusChangeListener(focusL, h).build();
        }
        am.requestAudioFocus(focus);
    }

    private void registerNoisy() {
        if (noisyReg) return;
        IntentFilter f = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(noisy, f);
        }
        noisyReg = true;
    }

    private void unregisterNoisy() {
        if (!noisyReg) return;
        noisyReg = false;
        try {
            unregisterReceiver(noisy);
        } catch (Exception ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private static KeyEvent extractKeyEvent(Intent i) {
        if (i == null || !Intent.ACTION_MEDIA_BUTTON.equals(i.getAction())) return null;
        if (Build.VERSION.SDK_INT >= 33) {
            return i.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent.class);
        }
        return i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
    }

    private static boolean isHandledMediaKey(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_STOP:
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                return true;
            default:
                return false;
        }
    }

    private void handleMediaKeyDown(int code) {
        switch (code) {
            case KeyEvent.KEYCODE_HEADSETHOOK:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                mediaClicks++;
                h.removeCallbacks(mediaClickRun);
                if (mediaClicks >= 3) {
                    mediaClickRun.run();
                } else {
                    h.postDelayed(mediaClickRun, MEDIA_CLICK_WINDOW_MS);
                }
                break;
            case KeyEvent.KEYCODE_MEDIA_PLAY:
                h.removeCallbacks(mediaClickRun);
                mediaClicks = 0;
                Player.resume();
                break;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
                h.removeCallbacks(mediaClickRun);
                mediaClicks = 0;
                Player.pause();
                break;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                h.removeCallbacks(mediaClickRun);
                mediaClicks = 0;
                Player.next();
                break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                h.removeCallbacks(mediaClickRun);
                mediaClicks = 0;
                Player.prev();
                break;
            case KeyEvent.KEYCODE_MEDIA_STOP:
                h.removeCallbacks(mediaClickRun);
                mediaClicks = 0;
                Player.stop();
                break;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                Player.seekTo(Player.position() + 10_000);
                break;
            case KeyEvent.KEYCODE_MEDIA_REWIND:
                Player.seekTo(Math.max(0, Player.position() - 10_000));
                break;
            default:
                break;
        }
    }

    // ------------------------------------------------------------------ session + notification

    private Bitmap art(final Player.Track t) {
        if (t == null) return null;
        Bitmap hero = ArtCache.cachedHero(t.uri);
        if (hero != null) return hero;
        if (t.uri != null && !t.uri.equals(lastHeroNotifUri)) {
            lastHeroNotifUri = t.uri;
            final String curUri = t.uri;
            ArtCache.loadHeroBitmap(this, t.uri, t.akey, new ArtCache.BitmapCb() {
                @Override
                public void onReady(Bitmap b) {
                    Player.Track now = Player.cur();
                    if (now != null && curUri.equals(now.uri) && Player.active) {
                        updateSession(now, !Player.paused && prepared && mp != null && mp.isPlaying());
                        ensureForeground(now);
                        MediaWidgetProvider.syncState(PlayerService.this);
                    }
                }
            });
        }
        try {
            if (t.akey == null) return null;
            File f = ArtCache.file(t.akey);
            return f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void updateSession(Player.Track t, boolean playing) {
        int dur = duration();
        MediaMetadata.Builder mb = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, t.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, t.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, t.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, dur > 0 ? dur : t.dur);
        Bitmap b = art(t);
        if (b != null) mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, b);
        session.setMetadata(mb.build());
        int pos = Math.max(0, position());
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                        | PlaybackState.ACTION_STOP | PlaybackState.ACTION_PLAY
                        | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_FAST_FORWARD | PlaybackState.ACTION_REWIND
                        | PlaybackState.ACTION_SEEK_TO)
                .setState(!playing && Player.paused ? PlaybackState.STATE_PAUSED
                        : playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_BUFFERING, pos, playing ? 1f : 0f)
                .build());
    }

    private PendingIntent act(String action, int code) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        return PendingIntent.getService(this, code, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification.Action action(int icon, String label, String action, int code) {
        return new Notification.Action.Builder(Icon.createWithResource(this, icon), label, act(action, code)).build();
    }

    private Notification build(Player.Track t) {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(t == null ? "mus" : t.title)
                .setContentText(t == null ? "" : t.artist)
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .addAction(action(R.drawable.ic_prev, "Previous", A_PREV, 1))
                .addAction(Player.paused ? action(R.drawable.ic_play, "Play", A_TOGGLE, 4)
                        : action(R.drawable.ic_pause, "Pause", A_TOGGLE, 4))
                .addAction(action(R.drawable.ic_next, "Next", A_NEXT, 3))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2));
        if (Build.VERSION.SDK_INT >= 31) {
            b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        }
        Bitmap art = t == null ? null : art(t);
        if (art != null) b.setLargeIcon(art);
        return b.build();
    }

    private void ensureForeground(Player.Track t) {
        Notification n = build(t);
        if (!fg) {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NID, n);
            }
            fg = true;
        } else {
            nm.notify(NID, n);
        }
    }
}
