package com.nejuni.mus;

import android.content.SharedPreferences;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: plays or pauses the last queue without opening the app. */
public final class PlaybackTile extends TileService {
    private final SharedPreferences.OnSharedPreferenceChangeListener redraw =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override
                public void onSharedPreferenceChanged(SharedPreferences sharedPreferences, String key) {
                    draw();
                }
            };

    @Override
    public void onStartListening() {
        MediaWidgetProvider.prefs(this).registerOnSharedPreferenceChangeListener(redraw);
        draw();
    }

    @Override
    public void onStopListening() {
        MediaWidgetProvider.prefs(this).unregisterOnSharedPreferenceChangeListener(redraw);
    }

    @Override
    public void onClick() {
        MediaWidgetActions.handleAction(this, MediaWidgetActions.ACTION_TOGGLE);
        draw();
    }

    private void draw() {
        Tile tile = getQsTile();
        if (tile == null) return;
        MediaWidgetProvider.Snapshot snap = MediaWidgetProvider.loadSnapshot(this);
        tile.setState(snap.isPlaying ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(snap.hasTrack ? snap.title : "Tap to play");
        }
        tile.updateTile();
    }
}
