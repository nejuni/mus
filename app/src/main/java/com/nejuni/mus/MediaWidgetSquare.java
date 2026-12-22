package com.nejuni.mus;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;

public final class MediaWidgetSquare extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        MediaWidgetProvider.Snapshot snap = MediaWidgetProvider.loadSnapshot(context);
        MediaWidgetProvider.updateProvider(context, appWidgetManager, MediaWidgetSquare.class,
                R.layout.widget_media_square, snap);
    }
}
