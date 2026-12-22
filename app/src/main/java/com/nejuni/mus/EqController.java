package com.nejuni.mus;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.media.audiofx.BassBoost;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.net.Uri;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Lightweight zero-dependency Equalizer + Bass Boost controller bound to the active MediaPlayer audio session.
 * Uses zero audio-effect memory when turned off.
 */
final class EqController {
    private static Equalizer eq;
    private static BassBoost bass;
    private static LoudnessEnhancer loudness;
    private static int sessionId;
    private static boolean enabled;
    private static boolean loudnessEnabled = true;
    private static int loudnessTargetMb = 250;
    private static String activeTrackUri;
    private static int bassStrength; // 0..1000
    private static short[] customLevels;
    private static int numBands = 5;
    private static short minLevel = -1500, maxLevel = 1500;
    private static String[] presetNames = new String[0];
    private static int selectedPreset = -1; // -1 = custom
    private static boolean prefsLoaded;
    private static final LruCache<String, Integer> RG_CACHE = new LruCache<>(64);

    private EqController() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences("mus_eq", Context.MODE_PRIVATE);
    }

    static synchronized void loadPrefs(Context c) {
        if (prefsLoaded) return;
        prefsLoaded = true;
        SharedPreferences p = prefs(c);
        enabled = p.getBoolean("on", false);
        loudnessEnabled = p.getBoolean("loudness", true);
        bassStrength = Math.max(0, Math.min(1000, p.getInt("bass", 0)));
        selectedPreset = p.getInt("preset", -1);
        String levelsStr = p.getString("levels", null);
        if (levelsStr != null && !levelsStr.isEmpty()) {
            String[] parts = levelsStr.split(",");
            customLevels = new short[parts.length];
            for (int i = 0; i < parts.length; i++) {
                try {
                    customLevels[i] = Short.parseShort(parts[i].trim());
                } catch (Exception ignored) {
                }
            }
        }
    }

    static synchronized void savePrefs(Context c) {
        SharedPreferences.Editor ed = prefs(c).edit()
                .putBoolean("on", enabled)
                .putBoolean("loudness", loudnessEnabled)
                .putInt("bass", bassStrength)
                .putInt("preset", selectedPreset);
        if (customLevels != null && customLevels.length > 0) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < customLevels.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(customLevels[i]);
            }
            ed.putString("levels", sb.toString());
        }
        ed.apply();
    }

    static synchronized void attach(Context c, int audioSessionId) {
        attach(c, audioSessionId, null);
    }

    static synchronized void attach(final Context c, final int audioSessionId, final String trackUri) {
        loadPrefs(c);
        if (audioSessionId <= 0) return;
        if (sessionId != audioSessionId) {
            release();
            sessionId = audioSessionId;
        }
        activeTrackUri = trackUri;
        loudnessTargetMb = 250;
        if (trackUri != null && !trackUri.isEmpty()) {
            Integer cachedMb = RG_CACHE.get(trackUri);
            if (cachedMb != null) {
                loudnessTargetMb = cachedMb;
            } else {
                final Context app = c.getApplicationContext();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        int mb = readReplayGainMb(app, trackUri);
                        RG_CACHE.put(trackUri, mb);
                        synchronized (EqController.class) {
                            if (trackUri.equals(activeTrackUri) && sessionId == audioSessionId) {
                                loudnessTargetMb = mb;
                                applyLoudnessOnly();
                            }
                        }
                    }
                }, "rg-scan").start();
            }
        }
        if (enabled || loudnessEnabled) {
            ensureEffects(enabled);
            applyAll();
        }
    }

    static synchronized void release() {
        if (eq != null) {
            try {
                eq.release();
            } catch (Exception ignored) {
            }
            eq = null;
        }
        if (bass != null) {
            try {
                bass.release();
            } catch (Exception ignored) {
            }
            bass = null;
        }
        if (loudness != null) {
            try {
                loudness.release();
            } catch (Exception ignored) {
            }
            loudness = null;
        }
        sessionId = 0;
    }

    static synchronized boolean isEnabled(Context c) {
        loadPrefs(c);
        return enabled;
    }

    static synchronized boolean isLoudnessEnabled(Context c) {
        loadPrefs(c);
        return loudnessEnabled;
    }

    static synchronized void setLoudnessEnabled(Context c, boolean on) {
        loadPrefs(c);
        loudnessEnabled = on;
        savePrefs(c);
        if (sessionId > 0) {
            if (on) ensureEffects(false);
            applyLoudnessOnly();
        }
    }

    private static void applyLoudnessOnly() {
        if (loudness == null) return;
        try {
            loudness.setTargetGain(loudnessTargetMb);
            loudness.setEnabled(loudnessEnabled);
        } catch (Exception ignored) {
        }
    }

    private static int readReplayGainMb(Context c, String uriStr) {
        try (java.io.InputStream in = c.getContentResolver().openInputStream(Uri.parse(uriStr))) {
            if (in == null) return 250;
            byte[] buf = new byte[65536];
            int n = in.read(buf);
            if (n <= 0) return 250;
            String s = new String(buf, 0, n, java.nio.charset.StandardCharsets.ISO_8859_1);
            int idx = s.toUpperCase(java.util.Locale.ROOT).indexOf("REPLAYGAIN_TRACK_GAIN");
            if (idx >= 0) {
                String tail = s.substring(idx, Math.min(s.length(), idx + 80));
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("([+-]?\\d+(?:\\.\\d+)?)\\s*dB",
                        java.util.regex.Pattern.CASE_INSENSITIVE).matcher(tail);
                if (m.find()) {
                    float db = Float.parseFloat(m.group(1));
                    // Reference -14 LUFS target vs ReplayGain -18 LUFS baseline (+4 dB), bounded for safety.
                    return Math.max(-600, Math.min(600, Math.round((db + 4.0f) * 100f)));
                }
            }
        } catch (Throwable ignored) {
        }
        return 250;
    }

    private static void ensureEffects(boolean includeEq) {
        if (sessionId <= 0) return;
        try {
            if (includeEq) {
                if (eq == null) {
                    eq = new Equalizer(0, sessionId);
                    numBands = Math.max(1, (int) eq.getNumberOfBands());
                    short[] range = eq.getBandLevelRange();
                    if (range != null && range.length >= 2) {
                        minLevel = range[0];
                        maxLevel = range[1];
                    }
                    int pc = eq.getNumberOfPresets();
                    presetNames = new String[pc];
                    for (short i = 0; i < pc; i++) {
                        presetNames[i] = eq.getPresetName(i);
                    }
                    if (customLevels == null || customLevels.length != numBands) {
                        customLevels = new short[numBands];
                        for (short i = 0; i < numBands; i++) {
                            customLevels[i] = eq.getBandLevel(i);
                        }
                    }
                }
                if (bass == null) {
                    bass = new BassBoost(0, sessionId);
                }
            }
            if (loudnessEnabled && loudness == null) {
                loudness = new LoudnessEnhancer(sessionId);
            }
        } catch (Exception e) {
            if (eq == null && bass == null && loudness == null) release();
        }
    }

    private static void applyAll() {
        try {
            if (eq != null) {
                eq.setEnabled(enabled);
                if (enabled) {
                    if (selectedPreset >= 0 && selectedPreset < eq.getNumberOfPresets()) {
                        eq.usePreset((short) selectedPreset);
                        for (short i = 0; i < numBands; i++) {
                            customLevels[i] = eq.getBandLevel(i);
                        }
                    } else if (customLevels != null) {
                        for (short i = 0; i < Math.min(numBands, customLevels.length); i++) {
                            short clamped = (short) Math.max(minLevel, Math.min(maxLevel, customLevels[i]));
                            eq.setBandLevel(i, clamped);
                        }
                    }
                }
            }
            if (bass != null) {
                bass.setEnabled(enabled && bassStrength > 0);
                if (enabled && bass.getStrengthSupported()) {
                    bass.setStrength((short) bassStrength);
                }
            }
            applyLoudnessOnly();
        } catch (Exception ignored) {
        }
    }

    static synchronized void showDialog(final Context ctx, final Runnable onStateChanged) {
        loadPrefs(ctx);
        if (sessionId <= 0) {
            Toast.makeText(ctx, "Start playing a track to tune Equalizer", Toast.LENGTH_SHORT).show();
            return;
        }
        ensureEffects(true);
        if (eq == null) {
            Toast.makeText(ctx, "Equalizer unavailable on this device", Toast.LENGTH_SHORT).show();
            return;
        }

        final float d = ctx.getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Math.round(18 * d), Math.round(10 * d), Math.round(18 * d), Math.round(8 * d));

        // Enable toggle + Preset picker row
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        final Switch sw = new Switch(ctx);
        sw.setText("Equalizer  ");
        sw.setTextColor(MainActivity.FG);
        sw.setChecked(enabled);
        top.addView(sw);
        top.addView(new View(ctx), new LinearLayout.LayoutParams(0, 1, 1));

        final TextView presetBtn = new TextView(ctx);
        presetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        presetBtn.setTextColor(MainActivity.ACC);
        presetBtn.setTypeface(Typeface.DEFAULT_BOLD);
        presetBtn.setPadding(Math.round(10 * d), Math.round(6 * d), Math.round(10 * d), Math.round(6 * d));
        presetBtn.setText((selectedPreset >= 0 && selectedPreset < presetNames.length ? presetNames[selectedPreset] : "Custom") + " \u25BE");
        top.addView(presetBtn);
        root.addView(top);

        final SeekBar[] bandBars = new SeekBar[numBands];
        final TextView[] bandDb = new TextView[numBands];
        final int range = Math.max(1, maxLevel - minLevel);

        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            enabled = isChecked;
            if (isChecked) ensureEffects(true);
            applyAll();
            savePrefs(ctx);
            if (onStateChanged != null) onStateChanged.run();
        });

        presetBtn.setOnClickListener(v -> {
            if (presetNames.length == 0) return;
            new AlertDialog.Builder(ctx)
                    .setTitle("Preset")
                    .setItems(presetNames, (d2, which) -> {
                        selectedPreset = which;
                        enabled = true;
                        sw.setChecked(true);
                        applyAll();
                        savePrefs(ctx);
                        presetBtn.setText(presetNames[which] + " \u25BE");
                        for (int b = 0; b < numBands; b++) {
                            if (customLevels != null && b < customLevels.length) {
                                bandBars[b].setProgress(customLevels[b] - minLevel);
                                bandDb[b].setText(fmtDb(customLevels[b]));
                            }
                        }
                        if (onStateChanged != null) onStateChanged.run();
                    })
                    .show();
        });

        for (short i = 0; i < numBands; i++) {
            final short band = i;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, Math.round(4 * d), 0, Math.round(4 * d));

            TextView freq = new TextView(ctx);
            freq.setTextColor(MainActivity.DIM);
            freq.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            int hz = eq.getCenterFreq(band) / 1000;
            freq.setText(hz >= 1000 ? (hz / 1000) + "kHz" : hz + "Hz");
            row.addView(freq, new LinearLayout.LayoutParams(Math.round(52 * d), ViewGroup.LayoutParams.WRAP_CONTENT));

            SeekBar sb = new SeekBar(ctx);
            sb.setMax(range);
            short curVal = customLevels != null && band < customLevels.length ? customLevels[band] : 0;
            sb.setProgress(Math.max(0, Math.min(range, curVal - minLevel)));
            bandBars[band] = sb;
            row.addView(sb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

            TextView dbTv = new TextView(ctx);
            dbTv.setTextColor(MainActivity.FG);
            dbTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            dbTv.setGravity(Gravity.END);
            dbTv.setText(fmtDb(curVal));
            bandDb[band] = dbTv;
            row.addView(dbTv, new LinearLayout.LayoutParams(Math.round(50 * d), ViewGroup.LayoutParams.WRAP_CONTENT));

            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                    if (!fromUser) return;
                    short lv = (short) (minLevel + progress);
                    if (customLevels != null && band < customLevels.length) customLevels[band] = lv;
                    selectedPreset = -1;
                    presetBtn.setText("Custom \u25BE");
                    dbTv.setText(fmtDb(lv));
                    if (!enabled) {
                        enabled = true;
                        sw.setChecked(true);
                    }
                    try {
                        if (eq != null) {
                            eq.setEnabled(true);
                            eq.setBandLevel(band, lv);
                        }
                    } catch (Exception ignored) {
                    }
                }

                @Override
                public void onStartTrackingTouch(SeekBar seekBar) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar seekBar) {
                    savePrefs(ctx);
                    if (onStateChanged != null) onStateChanged.run();
                }
            });
            root.addView(row);
        }

        // Bass Boost
        LinearLayout bassRow = new LinearLayout(ctx);
        bassRow.setOrientation(LinearLayout.HORIZONTAL);
        bassRow.setGravity(Gravity.CENTER_VERTICAL);
        bassRow.setPadding(0, Math.round(8 * d), 0, Math.round(2 * d));
        TextView bassLbl = new TextView(ctx);
        bassLbl.setTextColor(MainActivity.DIM);
        bassLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bassLbl.setText("Bass");
        bassRow.addView(bassLbl, new LinearLayout.LayoutParams(Math.round(52 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        SeekBar bassSb = new SeekBar(ctx);
        bassSb.setMax(1000);
        bassSb.setProgress(bassStrength);
        bassRow.addView(bassSb, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView bassPct = new TextView(ctx);
        bassPct.setTextColor(MainActivity.FG);
        bassPct.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        bassPct.setGravity(Gravity.END);
        bassPct.setText((bassStrength / 10) + "%");
        bassRow.addView(bassPct, new LinearLayout.LayoutParams(Math.round(50 * d), ViewGroup.LayoutParams.WRAP_CONTENT));
        bassSb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                bassStrength = progress;
                bassPct.setText((progress / 10) + "%");
                if (!enabled && progress > 0) {
                    enabled = true;
                    sw.setChecked(true);
                }
                applyAll();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                savePrefs(ctx);
                if (onStateChanged != null) onStateChanged.run();
            }
        });
        root.addView(bassRow);

        ScrollView sv = new ScrollView(ctx);
        sv.addView(root);
        new AlertDialog.Builder(ctx)
                .setTitle("Equalizer")
                .setView(sv)
                .setNeutralButton("Reset", (d2, w) -> {
                    selectedPreset = -1;
                    bassStrength = 0;
                    if (customLevels != null) {
                        for (int k = 0; k < customLevels.length; k++) customLevels[k] = 0;
                    }
                    applyAll();
                    savePrefs(ctx);
                    if (onStateChanged != null) onStateChanged.run();
                })
                .setPositiveButton("Done", null)
                .show();
    }

    private static String fmtDb(short mb) {
        int db = Math.round(mb / 100f);
        return (db > 0 ? "+" : "") + db + "dB";
    }
}
