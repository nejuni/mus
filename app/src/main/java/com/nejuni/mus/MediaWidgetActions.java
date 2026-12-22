package com.nejuni.mus;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles widget & Quick Settings tile transport actions, restoring the saved queue if the process was cold-started. */
public final class MediaWidgetActions extends BroadcastReceiver {
    static final String ACTION_TOGGLE = "com.nejuni.mus.WIDGET_TOGGLE";
    static final String ACTION_NEXT = "com.nejuni.mus.WIDGET_NEXT";
    static final String ACTION_PREV = "com.nejuni.mus.WIDGET_PREV";
    static final String ACTION_FAV = "com.nejuni.mus.WIDGET_FAV";

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        if (action == null) return;
        handleAction(context, action);
    }

    static void handleAction(Context context, String action) {
        Context app = context.getApplicationContext();
        ArtCache.init(app);
        LastFmScrobbler.init(app);
        Player.restoreIfNeeded(app);
        if (!Player.active || Player.queue.isEmpty()) {
            Intent open = new Intent(app, MainActivity.class)
                    .putExtra("openNow", true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            app.startActivity(open);
            return;
        }
        if (ACTION_TOGGLE.equals(action)) {
            Player.toggle();
        } else if (ACTION_NEXT.equals(action)) {
            Player.next();
        } else if (ACTION_PREV.equals(action)) {
            Player.prev();
        } else if (ACTION_FAV.equals(action)) {
            Player.Track t = Player.cur();
            if (t != null && t.doc != null && !t.doc.isEmpty()) {
                Db.toggleFav(Db.get(app), t.doc);
                Player.changed();
            }
        }
    }
}
