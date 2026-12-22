package com.nejuni.mus;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline lyrics reader & parser ported cleanly to zero-dependency Java from juni-font's EmbeddedLyrics + LrcLib:
 * - Reads matching .lrc sidecar files first, then embedded tags (ID3 SYLT/USLT/TXXX, FLAC/OGG/Opus Vorbis comments,
 *   M4A/MP4 ©lyr & freeform atoms, WAV id3 chunks, Matroska LYRICS, trailing ID3/APEv2/Lyrics3/MP4 moov).
 * - Parses standard LRC, Enhanced A2 word-synced LRC (<mm:ss.xx>), instrumental gaps, duet alignment, RTL, and plain text.
 */
final class Lyrics {
    static final long MIN_GAP_MS = 5_000L;
    private static final int MAX_TAG_BYTES = 16 * 1024 * 1024;
    private static final int MAX_LRC_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PLAIN_LINES = 2_000;

    private static final Pattern LINE_STAMP = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{2,3}))?]");
    private static final Pattern WORD_STAMP = Pattern.compile("<(\\d{1,3}):(\\d{2})(?:[.:](\\d{2,3}))?>");
    private static final Pattern BACKGROUND_TAG = Pattern.compile("^\\s*\\[bg:(.*)]\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern METADATA_LINE = Pattern.compile(
            "^\\[(ar|al|ti|length|re|ve|by|offset|kana|la)\\s*:[^]]*]$", Pattern.CASE_INSENSITIVE);
    private static final Pattern OFFSET_LINE = Pattern.compile(
            "^\\[offset\\s*:\\s*([+-]?\\d+)\\s*]$", Pattern.CASE_INSENSITIVE);
    private static final Pattern HTML_HEX = Pattern.compile("&#x([0-9a-fA-F]+);");
    private static final Pattern HTML_DEC = Pattern.compile("&#(\\d+);");

    private static final float RISE_MS = 700f;
    private static final float RISE_MIN_MS = 250f;
    private static final float LIFT_QUICK_MS = 150f;
    private static final float LIFT_HELD_MS = 900f;
    private static final float LIFT_FLOOR = 0.25f;

    private static final int GROW_MAX_CHARS = 7;
    private static final long GROW_MIN_SOLO_MS = 1_100L;
    private static final long GROW_MIN_SHORT_MS = 1_360L;
    private static final long GROW_SHORT_STEP_MS = 140L;
    private static final long GROW_MIN_FOUR_MS = 1_050L;
    private static final long GROW_MIN_LONG_MS = 900L;
    private static final long GROW_MS_PER_CHAR = 200L;
    private static final int GROW_DECAY_LONG_CHARS = 5;
    private static final float GROW_DECAY_QUICK_MS = 1_200f;
    private static final float GROW_DECAY_QUICK_FLOOR_MS = 800f;
    private static final float GROW_DECAY_LONG = 0.4f;
    private static final float GROW_DECAY_QUICK = 0.3f;
    private static final float GROW_DECAY_QUICK_TINY = 0.1f;
    private static final float GROW_DECAY_MAX = 0.7f;
    private static final float GROW_STAGGER = 0.09f;
    private static final float GROW_SPAN = 1.5f;
    private static final float GROW_IN = 0.25f;
    private static final float GROW_HOLD = 0.30f;
    private static final float GROW_OUT = 0.75f;
    private static final float GROW_REST = 1f;
    private static final float GROW_RAMP_MIN_MS = 400f;
    private static final float GROW_RAMP_MAX_MS = 3_000f;
    private static final float GROW_BASE_SHORT = 0.05f;
    private static final float GROW_BASE_LONG = 0.04f;
    private static final float GROW_SCALE_RANGE = 0.08f;
    private static final float GROW_SCALE_CEILING = 0.1f;
    private static final float GROW_SCALE_TRIM = 0.98f;
    private static final float GROW_SHIFT_EM = 25f / 34f;
    private static final float GROW_BLOOM_FLOOR = 0.35f;
    private static final float GROW_BLOOM_RANGE = 0.45f;
    private static final float GROW_BLOOM_PACE_MS = 1_500f;
    private static final float GROW_BLOOM_PACE_MAX = 1.1f;
    private static final float GROW_BLOOM_SHORT = 0.85f;
    private static final float GROW_BLOOM_LONG = 1.1f;
    private static final float GROW_LIFT_PACE_MS = 2_000f;
    private static final float GROW_LIFT_FLOOR = 0.3f;

    private static final byte[] ID3_MAGIC = "ID3".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] FLAC_MAGIC = "fLaC".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] OGG_MAGIC = "OggS".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] RIFF_MAGIC = "RIFF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WAVE_MAGIC = "WAVE".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] MATROSKA_MAGIC = new byte[]{0x1A, 0x45, (byte) 0xDF, (byte) 0xA3};
    private static final byte[] DATA_ATOM = "data".getBytes(StandardCharsets.ISO_8859_1);
    private static final byte[] LYR_ATOM = new byte[]{(byte) 0xA9, 'l', 'y', 'r'};
    private static final byte[] ID_TAGNAME = new byte[]{0x45, (byte) 0xA3};
    private static final byte[] ID_TAGSTRING = new byte[]{0x44, (byte) 0x87};
    private static final String WORD_LYRICS_FIELD = "bit_LYRICS";

    private static final LruCache<String, Result> CACHE = new LruCache<>(8);

    static final class Syllable {
        final long startMs, endMs;
        final int startChar, endChar;

        Syllable(long startMs, long endMs, int startChar, int endChar) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.startChar = startChar;
            this.endChar = endChar;
        }

        static List<Syllable> normalized(List<Syllable> parts, int length) {
            if (parts == null || parts.isEmpty()) return Collections.emptyList();
            ArrayList<Syllable> usable = new ArrayList<>();
            for (Syllable s : parts) {
                if (s.endChar > s.startChar && s.startChar < length) usable.add(s);
            }
            if (usable.size() < 2) return Collections.emptyList();
            Collections.sort(usable, new Comparator<Syllable>() {
                @Override
                public int compare(Syllable a, Syllable b) {
                    return Integer.compare(a.startChar, b.startChar);
                }
            });
            ArrayList<Syllable> out = new ArrayList<>(usable.size());
            for (int i = 0; i < usable.size(); i++) {
                Syllable p = usable.get(i);
                int startC = i == 0 ? 0 : p.startChar;
                int endC = (i + 1 < usable.size()) ? usable.get(i + 1).startChar : length;
                if (endC > startC) {
                    out.add(new Syllable(p.startMs, Math.max(p.startMs, p.endMs), startC, endC));
                }
            }
            return out.size() < 2 ? Collections.emptyList() : out;
        }
    }

    static final class Word {
        final long startMs;
        final long endMs;
        final String text;
        final List<Syllable> syllables;

        Word(long startMs, long endMs, String text) {
            this(startMs, endMs, text, Collections.<Syllable>emptyList());
        }

        Word(long startMs, long endMs, String text, List<Syllable> syllables) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
            this.syllables = syllables == null ? Collections.<Syllable>emptyList() : syllables;
        }

        float charsSungAt(long positionMs) {
            if (positionMs <= startMs) return 0f;
            if (positionMs >= endMs) return text.length();
            if (syllables.isEmpty()) {
                long span = Math.max(1L, endMs - startMs);
                return (positionMs - startMs) / (float) span * text.length();
            }
            for (int i = 0; i < syllables.size(); i++) {
                Syllable s = syllables.get(i);
                if (positionMs < s.startMs) return s.startChar;
                if (positionMs < s.endMs) {
                    long span = Math.max(1L, s.endMs - s.startMs);
                    float through = (positionMs - s.startMs) / (float) span;
                    return s.startChar + through * (s.endChar - s.startChar);
                }
            }
            return text.length();
        }

        boolean canGrow() {
            int len = text.length();
            if (len == 0 || len > GROW_MAX_CHARS) return false;
            for (int i = 0; i < len; i++) {
                char ch = text.charAt(i);
                if (ch == '-' || isBlockScript(ch) || isJoinedScript(ch)) return false;
            }
            long held = endMs - startMs;
            if (len == 1) return held >= GROW_MIN_SOLO_MS;
            if (len <= 3) return held >= GROW_MIN_SHORT_MS + (len - 2) * GROW_SHORT_STEP_MS;
            if (len == 4) return held >= GROW_MIN_FOUR_MS;
            return held >= GROW_MIN_LONG_MS && held >= len * GROW_MS_PER_CHAR;
        }
    }

    static final class CharGrowth {
        float scale = 1f;
        float shift;
        float rise;
        float bloom;
    }

    static final class GrowingWord {
        final int index;
        final long startMs, endMs, restsAtMs;
        private final int chars;
        private final float[] scalePeak, shiftPeak, risePeak, bloomPeak;

        GrowingWord(int index, Word word) {
            this.index = index;
            this.startMs = word.startMs;
            this.endMs = word.endMs;
            this.chars = word.text.length();
            scalePeak = new float[chars];
            shiftPeak = new float[chars];
            risePeak = new float[chars];
            bloomPeak = new float[chars];

            float held = Math.max(1L, endMs - startMs);
            float e0 = Math.max(0f, Math.min(1f, (held - GROW_RAMP_MIN_MS) / (GROW_RAMP_MAX_MS - GROW_RAMP_MIN_MS)));
            float earned = e0 * e0 * e0;
            float decay = decayRate(chars, held);
            float bloomPace = Math.min(GROW_BLOOM_PACE_MAX, held / GROW_BLOOM_PACE_MS);
            float bloomSpread = chars <= 3 ? GROW_BLOOM_SHORT : (chars >= 6 ? GROW_BLOOM_LONG : 1f);
            float base = chars <= 3 ? GROW_BASE_SHORT : GROW_BASE_LONG;
            float liftPace = Math.max(GROW_LIFT_FLOOR, Math.min(1f, held / GROW_LIFT_PACE_MS));

            for (int i = 0; i < chars; i++) {
                float place = chars > 1 ? i / (float) (chars - 1) : 0f;
                float reach = earned * (1f - place * decay);
                float sc = 1f + base + reach * GROW_SCALE_RANGE;
                scalePeak[i] = sc * GROW_SCALE_TRIM;
                bloomPeak[i] = (GROW_BLOOM_FLOOR + reach * GROW_BLOOM_RANGE) * bloomPace * bloomSpread;
                risePeak[i] = ((sc - 1f) / GROW_SCALE_CEILING) * liftPace;
                float centre = (i + 0.5f) / chars;
                shiftPeak[i] = (centre - 0.5f) * 2f * (sc - 1f) * GROW_SHIFT_EM * GROW_SCALE_TRIM;
            }
            float last = Math.max(0, chars - 1) * GROW_STAGGER + GROW_SPAN;
            restsAtMs = startMs + (long) (held * last);
        }

        void sampleInto(int charIndex, long positionMs, CharGrowth into) {
            float span = Math.max(1L, endMs - startMs);
            float elapsed = positionMs - startMs - charIndex * span * GROW_STAGGER;
            float phase = Math.max(0f, Math.min(1f, elapsed / (span * GROW_SPAN)));
            float peakScale = scalePeak[charIndex];
            if (phase < GROW_IN) {
                float t = smooth(phase / GROW_IN);
                into.scale = 1f + (peakScale - 1f) * t;
                into.shift = shiftPeak[charIndex] * t;
                into.rise = risePeak[charIndex] * t;
                into.bloom = bloomPeak[charIndex] * t;
            } else if (phase < GROW_HOLD) {
                into.scale = peakScale;
                into.shift = shiftPeak[charIndex];
                into.rise = risePeak[charIndex];
                into.bloom = bloomPeak[charIndex];
            } else if (phase < GROW_OUT) {
                float t = smooth((phase - GROW_HOLD) / (GROW_OUT - GROW_HOLD));
                into.scale = peakScale + (1f - peakScale) * t;
                into.shift = shiftPeak[charIndex] * (1f - t);
                into.rise = risePeak[charIndex] + (GROW_REST - risePeak[charIndex]) * t;
                into.bloom = bloomPeak[charIndex] * (1f - t);
            } else {
                into.scale = 1f;
                into.shift = 0f;
                into.rise = GROW_REST;
                into.bloom = 0f;
            }
        }
    }

    static final class Line {
        final long timeMs;
        final long endMs;
        final String text;
        final List<Word> words;
        final Line background;
        final boolean isGap;
        final boolean rightAligned;
        final boolean rtl;

        private int[][] wordSpansCache;
        private int[][] sweepSpansCache;
        private List<GrowingWord> growingCache;
        private long animFrom = Long.MIN_VALUE;
        private long animUntil = Long.MIN_VALUE;

        Line(long timeMs, long endMs, String text, List<Word> words, boolean rightAligned) {
            this(timeMs, endMs, text, words, rightAligned, null);
        }

        Line(long timeMs, long endMs, String text, List<Word> words, boolean rightAligned, Line background) {
            this.timeMs = timeMs;
            this.endMs = endMs;
            this.text = text;
            this.words = words == null ? Collections.<Word>emptyList() : words;
            this.isGap = text.trim().isEmpty();
            this.rightAligned = rightAligned;
            this.rtl = detectRtl(text);
            this.background = background;
        }

        long effectiveEndMs() {
            long lead = words.isEmpty() ? endMs : words.get(words.size() - 1).endMs;
            lead = Math.max(lead, endMs);
            if (background != null) {
                return Math.max(lead, background.effectiveEndMs());
            }
            return lead;
        }

        int[][] wordSpans() {
            if (wordSpansCache != null) return wordSpansCache;
            int[][] spans = new int[words.size()][2];
            int offset = 0;
            for (int i = 0; i < words.size(); i++) {
                Word w = words.get(i);
                int idx = text.indexOf(w.text, offset);
                int start = idx >= 0 ? idx : offset;
                int end = Math.min(text.length(), start + w.text.length());
                spans[i][0] = start;
                spans[i][1] = end;
                offset = end;
            }
            wordSpansCache = spans;
            return spans;
        }

        int[][] sweepSpans() {
            if (sweepSpansCache != null) return sweepSpansCache;
            int[][] ws = wordSpans();
            ArrayList<int[]> out = new ArrayList<>();
            for (int i = 0; i < words.size(); i++) {
                Word w = words.get(i);
                int s = ws[i][0];
                if (w.syllables.isEmpty()) {
                    out.add(ws[i]);
                } else {
                    for (Syllable syl : w.syllables) {
                        out.add(new int[]{
                                Math.min(text.length(), s + syl.startChar),
                                Math.min(text.length(), s + syl.endChar)
                        });
                    }
                }
            }
            sweepSpansCache = out.toArray(new int[0][]);
            return sweepSpansCache;
        }

        List<GrowingWord> growingWords() {
            if (growingCache != null) return growingCache;
            ArrayList<GrowingWord> list = new ArrayList<>();
            for (int i = 0; i < words.size(); i++) {
                Word w = words.get(i);
                if (w.canGrow()) list.add(new GrowingWord(i, w));
            }
            growingCache = list.isEmpty() ? Collections.<GrowingWord>emptyList() : list;
            return growingCache;
        }

        GrowingWord growingAt(int wordIdx) {
            List<GrowingWord> gw = growingWords();
            for (int i = 0; i < gw.size(); i++) {
                GrowingWord g = gw.get(i);
                if (g.index == wordIdx) return g;
            }
            return null;
        }

        boolean isGrowing(long positionMs) {
            List<GrowingWord> gw = growingWords();
            for (int i = 0; i < gw.size(); i++) {
                GrowingWord g = gw.get(i);
                if (positionMs >= g.startMs && positionMs <= g.restsAtMs) return true;
            }
            return false;
        }

        boolean isLifted(long positionMs) {
            if (words.isEmpty()) return false;
            if (positionMs <= words.get(0).startMs) return false;
            return positionMs < words.get(words.size() - 1).endMs + (long) RISE_MS || isGrowing(positionMs);
        }

        long animatesFromMs() {
            if (animFrom == Long.MIN_VALUE) {
                animFrom = words.isEmpty() ? timeMs : Math.min(timeMs, words.get(0).startMs);
            }
            return animFrom;
        }

        long animatesUntilMs() {
            if (animUntil == Long.MIN_VALUE) {
                long settled = words.isEmpty() ? endMs : words.get(words.size() - 1).endMs + (long) RISE_MS;
                long grown = Long.MIN_VALUE;
                List<GrowingWord> gw = growingWords();
                for (int i = 0; i < gw.size(); i++) {
                    grown = Math.max(grown, gw.get(i).restsAtMs);
                }
                animUntil = Math.max(endMs, Math.max(settled, grown));
            }
            return animUntil;
        }

        float wordLift(int index, long positionMs) {
            if (index < 0 || index >= words.size()) return 0f;
            Word w = words.get(index);
            float riseMs = Math.max(RISE_MIN_MS, Math.min(RISE_MS, (float) (w.endMs - w.startMs)));
            float rising = Math.max(0f, Math.min(1f, (positionMs - w.startMs) / riseMs));
            float falling = Math.max(0f, Math.min(1f, 1f - (positionMs - w.endMs) / RISE_MS));
            return liftHeight(w) * smooth(Math.min(rising, falling));
        }

        float wordFall(int index, long positionMs) {
            if (index < 0 || index >= words.size()) return 0f;
            Word w = words.get(index);
            float falling = Math.max(0f, Math.min(1f, 1f - (positionMs - w.endMs) / RISE_MS));
            return liftHeight(w) * smooth(falling);
        }

        float revealedChars(long positionMs) {
            if (words.isEmpty()) return positionMs >= timeMs ? text.length() : 0f;
            int[][] spans = wordSpans();
            for (int i = 0; i < words.size(); i++) {
                Word word = words.get(i);
                int start = spans[i][0];
                int end = spans[i][1];
                if (positionMs < word.startMs) return start;
                if (positionMs < word.endMs) return start + word.charsSungAt(positionMs);
                if (i + 1 < words.size()) {
                    Word next = words.get(i + 1);
                    if (positionMs < next.startMs) {
                        int gapStart = spans[i + 1][0];
                        long pause = Math.max(1L, next.startMs - word.endMs);
                        float through = (positionMs - word.endMs) / (float) pause;
                        return end + through * Math.max(0, gapStart - end);
                    }
                }
            }
            return text.length();
        }
    }

    static final class Result {
        final List<Line> lines;
        final boolean synced;
        final boolean wordSynced;

        Result(List<Line> lines, boolean synced, boolean wordSynced) {
            this.lines = lines;
            this.synced = synced;
            this.wordSynced = wordSynced;
        }

        String label() {
            if (lines.isEmpty()) return "None";
            if (wordSynced) return "Word / syllable-synced";
            if (synced) return "Line-synced";
            return "Plain (unsynced)";
        }

        static final Result EMPTY = new Result(Collections.<Line>emptyList(), false, false);
    }

    private Lyrics() {
    }

    static Result cached(String uri) {
        return uri == null ? null : CACHE.get(uri);
    }

    static void invalidate(String uri) {
        if (uri != null) CACHE.remove(uri);
    }

    static void putCache(String uri, Result res) {
        if (uri != null && res != null) CACHE.put(uri, res);
    }

    static Result load(Context ctx, String uriString, String lrcUriString) {
        if (uriString == null || uriString.isEmpty()) return Result.EMPTY;
        Result hit = CACHE.get(uriString);
        if (hit != null) return hit;

        String embedded = readEmbedded(ctx, Uri.parse(uriString));
        String raw = null;
        // Prefer embedded lyrics if tagged by Embed Lyrics ([re:...]), otherwise .lrc sidecar first
        if (embedded != null && embedded.trim().startsWith("[re:")) {
            raw = embedded;
        } else if (lrcUriString != null && !lrcUriString.isEmpty()) {
            raw = readTextUri(ctx, Uri.parse(lrcUriString));
        }
        if (raw == null || raw.trim().isEmpty()) {
            raw = embedded;
        }
        Result res = raw == null ? Result.EMPTY : parse(raw);
        CACHE.put(uriString, res);
        return res;
    }

    static String activePreview(Result res, long positionMs) {
        if (res == null || res.lines.isEmpty() || !res.synced) return null;
        int idx = activeIndex(res, positionMs);
        if (idx < 0 || idx >= res.lines.size()) return null;
        Line line = res.lines.get(idx);
        if (line.isGap) return "\u266A";
        return line.text;
    }

    static int activeIndex(Result res, long positionMs) {
        if (res == null || !res.synced || res.lines.isEmpty()) return -1;
        List<Line> lines = res.lines;
        int lo = 0, hi = lines.size() - 1, ans = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (lines.get(mid).timeMs <= positionMs) {
                ans = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return ans;
    }

    // ------------------------------------------------------------------ parser

    static Result parse(String raw) {
        if (raw == null || raw.trim().isEmpty()) return Result.EMPTY;
        long offsetMs = 0L;
        String[] rows = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        ArrayList<ParsedRow> parsedRows = new ArrayList<>();
        ArrayList<ParsedRow> lastLeadGroup = new ArrayList<>();
        boolean anyWords = false;

        for (String row : rows) {
            String trimmed = row.trim();
            if (!trimmed.isEmpty() && trimmed.charAt(0) == '\uFEFF') trimmed = trimmed.substring(1).trim();
            if (trimmed.isEmpty()) continue;

            Matcher bgm = BACKGROUND_TAG.matcher(trimmed);
            if (bgm.matches()) {
                if (!lastLeadGroup.isEmpty()) {
                    String bgBody = bgm.group(1);
                    for (ParsedRow leadRow : lastLeadGroup) {
                        leadRow.backgrounds.add(bgBody);
                    }
                }
                continue;
            }

            Matcher om = OFFSET_LINE.matcher(trimmed);
            if (om.matches()) {
                try {
                    offsetMs = Long.parseLong(om.group(1));
                } catch (Exception ignored) {
                }
                continue;
            }
            if (METADATA_LINE.matcher(trimmed).matches()) continue;

            Matcher m = LINE_STAMP.matcher(trimmed);
            ArrayList<Long> stamps = new ArrayList<>();
            int lastEnd = -1;
            while (m.find()) {
                if (stamps.isEmpty() && m.start() > 0) break;
                if (!stamps.isEmpty() && m.start() != lastEnd) break;
                stamps.add(parseStamp(m.group(1), m.group(2), m.group(3)));
                lastEnd = m.end();
            }
            if (stamps.isEmpty()) continue;

            String body = trimmed.substring(lastEnd);
            boolean right = false;
            String cleanedBody = body;
            if (cleanedBody.startsWith("{align:end}")) {
                right = true;
                cleanedBody = cleanedBody.substring("{align:end}".length());
            } else if (cleanedBody.startsWith("v2:") || cleanedBody.startsWith("V2:")) {
                right = true;
                cleanedBody = cleanedBody.substring(3).trim();
            } else if (cleanedBody.startsWith("v1:") || cleanedBody.startsWith("V1:")) {
                cleanedBody = cleanedBody.substring(3).trim();
            }

            // Inline stamps: word-by-word "[t]My [t]baby [t]lives[t]" -> Enhanced "<t>" word stamps,
            // line-level with end stamp "[t]My baby lives[t]" -> keep trailing end stamp as line endMs.
            long explicitEndMs = 0L;
            if (stamps.size() == 1 && !WORD_STAMP.matcher(cleanedBody).find()) {
                int inlineCount = 0;
                Matcher inl = LINE_STAMP.matcher(cleanedBody);
                while (inl.find()) inlineCount++;
                if (inlineCount > 0) {
                    String trimBody = cleanedBody.trim();
                    Matcher tail = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{2,3}))?\\]$").matcher(trimBody);
                    if (inlineCount == 1 && tail.find()) {
                        explicitEndMs = Math.max(0L, parseStamp(tail.group(1), tail.group(2), tail.group(3)) + offsetMs);
                        cleanedBody = trimBody.substring(0, tail.start()).trim();
                    } else {
                        String firstStamp = trimmed.substring(1, lastEnd - 1);
                        cleanedBody = "<" + firstStamp + ">"
                                + cleanedBody.replaceAll("\\[(\\d{1,3}:\\d{2}(?:[.:]\\d{2,3})?)]", "<$1>");
                    }
                }
            }

            lastLeadGroup.clear();
            for (long st : stamps) {
                long adjStart = Math.max(0L, st + offsetMs);
                long adjEnd = (stamps.size() == 1 && explicitEndMs > adjStart) ? explicitEndMs : 0L;
                ParsedRow pr = new ParsedRow(adjStart, adjEnd, cleanedBody, right, lastLeadGroup);
                parsedRows.add(pr);
                lastLeadGroup.add(pr);
            }
        }

        if (!parsedRows.isEmpty()) {
            Collections.sort(parsedRows, new Comparator<ParsedRow>() {
                @Override
                public int compare(ParsedRow a, ParsedRow b) {
                    return Long.compare(a.timeMs, b.timeMs);
                }
            });

            ArrayList<Line> timed = new ArrayList<>(parsedRows.size());
            for (int i = 0; i < parsedRows.size(); i++) {
                ParsedRow r = parsedRows.get(i);
                long nextTime = (i + 1 < parsedRows.size()) ? parsedRows.get(i + 1).timeMs : (r.timeMs + 5_000L);
                Line bg = buildBackgroundLine(r, offsetMs, nextTime);
                if (bg != null && !bg.words.isEmpty()) anyWords = true;

                List<Word> words = parseWordRuns(r.body, offsetMs, nextTime);
                if (!words.isEmpty()) {
                    anyWords = true;
                    StringBuilder joined = new StringBuilder();
                    for (int w = 0; w < words.size(); w++) {
                        if (w > 0) joined.append(' ');
                        joined.append(words.get(w).text);
                    }
                    long startT = Math.min(r.timeMs, words.get(0).startMs);
                    long endT = words.get(words.size() - 1).endMs;
                    timed.add(splitTrailingBracket(new Line(startT, endT, joined.toString(), words, r.rightAligned, bg)));
                } else {
                    String plainLine = decodeEntities(WORD_STAMP.matcher(r.body).replaceAll("").trim());
                    long endT = r.endMs > r.timeMs ? r.endMs : 0L;
                    timed.add(splitTrailingBracket(new Line(r.timeMs, endT, plainLine, Collections.<Word>emptyList(), r.rightAligned, bg)));
                }
            }

            boolean hasNonGap = false;
            ArrayList<Line> filtered = new ArrayList<>(timed.size() + 4);
            for (int i = 0; i < timed.size(); i++) {
                Line cur = timed.get(i);
                if (!cur.isGap) {
                    hasNonGap = true;
                    filtered.add(cur);
                    // Insert instrumental break gap when word-synced or end-stamped line finishes early
                    if ((!cur.words.isEmpty() || cur.endMs > cur.timeMs) && i + 1 < timed.size()) {
                        Line next = timed.get(i + 1);
                        if (!next.isGap) {
                            long effEnd = cur.words.isEmpty() ? cur.endMs : cur.effectiveEndMs();
                            if (effEnd > cur.timeMs && next.timeMs - effEnd >= MIN_GAP_MS) {
                                filtered.add(new Line(effEnd, next.timeMs, "", Collections.<Word>emptyList(), false));
                            }
                        }
                    }
                } else {
                    Line next = i + 1 < timed.size() ? timed.get(i + 1) : null;
                    if (next == null || next.timeMs - cur.timeMs >= MIN_GAP_MS) {
                        filtered.add(cur);
                    }
                }
            }
            if (hasNonGap) {
                Line first = filtered.get(0);
                if (!first.isGap && first.timeMs >= MIN_GAP_MS) {
                    filtered.add(0, new Line(0L, first.timeMs, "", Collections.<Word>emptyList(), false));
                }
                ArrayList<Line> finalized = new ArrayList<>(filtered.size());
                for (int i = 0; i < filtered.size(); i++) {
                    Line cur = filtered.get(i);
                    long endMs = cur.endMs;
                    if (endMs <= cur.timeMs) {
                        endMs = (i + 1 < filtered.size()) ? filtered.get(i + 1).timeMs : cur.timeMs + 5_000L;
                    }
                    finalized.add(new Line(cur.timeMs, endMs, cur.text, cur.words, cur.rightAligned, cur.background));
                }
                return new Result(finalized, true, anyWords);
            }
        }

        // Unsynced plain text
        ArrayList<Line> plain = new ArrayList<>();
        for (String row : rows) {
            String t = row.trim();
            if (!t.isEmpty() && t.charAt(0) == '\uFEFF') t = t.substring(1).trim();
            if (t.isEmpty() || METADATA_LINE.matcher(t).matches()) continue;
            plain.add(new Line(0L, 0L, decodeEntities(t), Collections.<Word>emptyList(), false));
            if (plain.size() >= MAX_PLAIN_LINES) break;
        }
        return plain.isEmpty() ? Result.EMPTY : new Result(plain, false, false);
    }

    private static final class ParsedRow {
        final long timeMs;
        final long endMs;
        final String body;
        final boolean rightAligned;
        final List<ParsedRow> group;
        final ArrayList<String> backgrounds = new ArrayList<>();

        ParsedRow(long timeMs, long endMs, String body, boolean rightAligned, List<ParsedRow> group) {
            this.timeMs = timeMs;
            this.endMs = endMs;
            this.body = body;
            this.rightAligned = rightAligned;
            this.group = new ArrayList<>(group);
            this.group.add(this);
        }
    }

    private static Line buildBackgroundLine(ParsedRow row, long offsetMs, long nextTime) {
        if (row.backgrounds.isEmpty()) return null;
        Line merged = null;
        for (int i = 0; i < row.backgrounds.size(); i++) {
            String body = row.backgrounds.get(i);
            String text = decodeEntities(WORD_STAMP.matcher(body).replaceAll("").trim());
            if (text.isEmpty()) continue;
            List<Word> words = parseWordRuns(body, offsetMs, nextTime);
            long bgStart = words.isEmpty() ? row.timeMs : words.get(0).startMs;
            long bgEnd = words.isEmpty()
                    ? (row.endMs > row.timeMs ? row.endMs : nextTime)
                    : words.get(words.size() - 1).endMs;
            // If this came from a multi-stamp chorus line and the [bg:...] is word-timed, attach it only to the matching chorus.
            if (!words.isEmpty() && row.group.size() > 1) {
                ParsedRow owner = row.group.get(0);
                for (int g = 0; g < row.group.size(); g++) {
                    ParsedRow cand = row.group.get(g);
                    if (cand.timeMs <= bgStart) owner = cand;
                }
                if (owner != row) continue;
            }
            Line part = new Line(bgStart, bgEnd, text, words, row.rightAligned);
            if (merged == null) {
                merged = part;
            } else {
                List<Word> combinedWords = (!merged.words.isEmpty() && !part.words.isEmpty())
                        ? mergeWords(merged.words, part.words)
                        : Collections.<Word>emptyList();
                merged = new Line(
                        Math.min(merged.timeMs, part.timeMs),
                        Math.max(merged.endMs, part.endMs),
                        merged.text + " " + part.text,
                        combinedWords,
                        merged.rightAligned);
            }
        }
        return merged;
    }

    private static List<Word> mergeWords(List<Word> a, List<Word> b) {
        ArrayList<Word> out = new ArrayList<>(a.size() + b.size());
        out.addAll(a);
        out.addAll(b);
        return out;
    }

    private static List<Word> parseWordRuns(String text, long offsetMs, long lineEndFallback) {
        Matcher m = WORD_STAMP.matcher(text);
        ArrayList<Long> starts = new ArrayList<>();
        ArrayList<Integer> txtStarts = new ArrayList<>();
        ArrayList<Integer> matchStarts = new ArrayList<>();
        while (m.find()) {
            starts.add(Math.max(0L, parseStamp(m.group(1), m.group(2), m.group(3)) + offsetMs));
            matchStarts.add(m.start());
            txtStarts.add(m.end());
        }
        if (starts.isEmpty()) return Collections.emptyList();

        long lineEnd = Math.max(starts.get(starts.size() - 1) + 500L, lineEndFallback);
        boolean anyWhitespace = false;
        ArrayList<Long> rStarts = new ArrayList<>(starts.size());
        ArrayList<Long> rEnds = new ArrayList<>(starts.size());
        ArrayList<String> rTexts = new ArrayList<>(starts.size());
        int lastIdx = starts.size() - 1;
        for (int i = 0; i < starts.size(); i++) {
            int s = txtStarts.get(i);
            int e = (i + 1 < starts.size()) ? matchStarts.get(i + 1) : text.length();
            String seg = decodeEntities(text.substring(s, e));
            // Drop empty closing stamps (e.g. <t1><t2> pairs) so a syllable boundary doesn't split a word;
            // keep only the final closing stamp so the last word flushes properly.
            if (seg.isEmpty() && i != lastIdx) continue;
            long wStart = starts.get(i);
            long wEnd = (i + 1 < starts.size()) ? starts.get(i + 1) : lineEnd;
            if (!seg.isEmpty()) {
                for (int k = 0; k < seg.length(); k++) {
                    if (Character.isWhitespace(seg.charAt(k))) {
                        anyWhitespace = true;
                        break;
                    }
                }
            }
            rStarts.add(wStart);
            rEnds.add(Math.max(wStart, wEnd));
            rTexts.add(seg);
        }

        ArrayList<Word> words = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        ArrayList<Syllable> parts = new ArrayList<>();
        long wStart = 0L, wEnd = 0L;

        for (int i = 0; i < rTexts.size(); i++) {
            String raw = rTexts.get(i);
            String content = raw.trim();
            if (content.isEmpty()) {
                flushWord(words, cur, parts, wStart, wEnd);
                continue;
            }
            boolean joins = anyWhitespace && cur.length() > 0 && !Character.isWhitespace(raw.charAt(0))
                    && !isUnspacedScript(cur.charAt(cur.length() - 1)) && !isUnspacedScript(content.charAt(0));
            if (!joins) flushWord(words, cur, parts, wStart, wEnd);
            if (cur.length() == 0) {
                wStart = rStarts.get(i);
                wEnd = wStart;
            }
            int from = cur.length();
            cur.append(content);
            long runEnd = rEnds.get(i);
            parts.add(new Syllable(rStarts.get(i), runEnd, from, cur.length()));
            wEnd = Math.max(wEnd, runEnd);
            if (!anyWhitespace || Character.isWhitespace(raw.charAt(raw.length() - 1))) {
                flushWord(words, cur, parts, wStart, wEnd);
            }
        }
        flushWord(words, cur, parts, wStart, wEnd);
        return words;
    }

    private static void flushWord(ArrayList<Word> out, StringBuilder cur, ArrayList<Syllable> parts, long start, long end) {
        if (cur.length() > 0) {
            String txt = cur.toString();
            out.add(new Word(start, Math.max(start + 40L, end), txt, Syllable.normalized(parts, txt.length())));
        }
        cur.setLength(0);
        parts.clear();
    }

    private static Line splitTrailingBracket(Line line) {
        if (line.background != null || line.isGap) return line;
        int open = bracketStart(line.text);
        if (open <= 0) return line;
        String lead = line.text.substring(0, open).trim();
        String backing = line.text.substring(open).trim();
        if (lead.isEmpty()) return line;
        boolean hasAlnum = false;
        for (int i = 0; i < backing.length(); i++) {
            if (Character.isLetterOrDigit(backing.charAt(i))) {
                hasAlnum = true;
                break;
            }
        }
        if (!hasAlnum) return line;

        if (line.words.isEmpty()) {
            Line bg = new Line(line.timeMs, line.endMs, backing, Collections.<Word>emptyList(), line.rightAligned);
            return new Line(line.timeMs, line.endMs, lead, Collections.<Word>emptyList(), line.rightAligned, bg);
        }

        int split = -1;
        int at = 0;
        for (int i = 0; i < line.words.size(); i++) {
            if (at == open) {
                split = i;
                break;
            }
            if (at > open) break;
            at += line.words.get(i).text.length() + 1;
        }
        if (split <= 0) return line;
        List<Word> leadWords = new ArrayList<>(line.words.subList(0, split));
        List<Word> bgWords = new ArrayList<>(line.words.subList(split, line.words.size()));
        long bgStart = bgWords.get(0).startMs;
        long bgEnd = bgWords.get(bgWords.size() - 1).endMs;
        long leadEnd = leadWords.get(leadWords.size() - 1).endMs;
        Line bg = new Line(bgStart, bgEnd, backing, bgWords, line.rightAligned);
        return new Line(line.timeMs, leadEnd, lead, leadWords, line.rightAligned, bg);
    }

    private static int bracketStart(String text) {
        int n = text.length();
        if (n < 3 || (text.charAt(n - 1) != ')' && text.charAt(n - 1) != '\uFF09')) return -1;
        int depth = 0;
        for (int i = n - 1; i >= 0; i--) {
            char ch = text.charAt(i);
            if (ch == ')' || ch == '\uFF09') depth++;
            else if (ch == '(' || ch == '\uFF08') {
                depth--;
                if (depth == 0) return i > 0 ? i : -1;
            }
        }
        return -1;
    }

    private static String decodeEntities(String text) {
        if (text == null || text.indexOf('&') < 0) return text == null ? "" : text;
        Matcher hm = HTML_HEX.matcher(text);
        StringBuffer sb = new StringBuffer();
        while (hm.find()) {
            hm.appendReplacement(sb, Matcher.quoteReplacement(codePointStr(hm.group(1), 16, hm.group(0))));
        }
        hm.appendTail(sb);
        Matcher dm = HTML_DEC.matcher(sb.toString());
        sb.setLength(0);
        while (dm.find()) {
            dm.appendReplacement(sb, Matcher.quoteReplacement(codePointStr(dm.group(1), 10, dm.group(0))));
        }
        dm.appendTail(sb);
        return sb.toString()
                .replace("&apos;", "'")
                .replace("&quot;", "\"")
                .replace("&nbsp;", " ")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&amp;", "&");
    }

    private static String codePointStr(String num, int radix, String fallback) {
        try {
            int val = Integer.parseInt(num, radix);
            return Character.isValidCodePoint(val) ? new String(Character.toChars(val)) : fallback;
        } catch (Exception e) {
            return fallback;
        }
    }

    private static float liftHeight(Word w) {
        float held = (float) Math.max(0L, w.endMs - w.startMs);
        float through = Math.max(0f, Math.min(1f, (held - LIFT_QUICK_MS) / (LIFT_HELD_MS - LIFT_QUICK_MS)));
        return LIFT_FLOOR + (1f - LIFT_FLOOR) * smooth(through);
    }

    private static float smooth(float f) {
        float x = Math.max(0f, Math.min(1f, f));
        return x * x * (3f - 2f * x);
    }

    private static float decayRate(int length, float heldMs) {
        boolean isLong = length > GROW_DECAY_LONG_CHARS;
        boolean quick = heldMs < GROW_DECAY_QUICK_MS;
        if (!isLong && !quick) return 0f;
        float s = 0f;
        if (isLong) {
            s += Math.min((length - GROW_DECAY_LONG_CHARS) / 5f, 1f) * GROW_DECAY_LONG;
        }
        if (quick) {
            float sh = Math.max(0f, 1f - (heldMs - GROW_DECAY_QUICK_FLOOR_MS) / 400f);
            s += sh * (length > 3 ? GROW_DECAY_QUICK : GROW_DECAY_QUICK_TINY);
        }
        return Math.min(s, GROW_DECAY_MAX);
    }

    private static boolean isBlockScript(char ch) {
        return (ch >= '\u4E00' && ch <= '\u9FFF')
                || (ch >= '\u3040' && ch <= '\u309F')
                || (ch >= '\u30A0' && ch <= '\u30FF')
                || (ch >= '\uAC00' && ch <= '\uD7AF');
    }

    private static boolean isJoinedScript(char ch) {
        return (ch >= '\u0590' && ch <= '\u1BFF')
                || (ch >= '\u1CD0' && ch <= '\u1CFF')
                || (ch >= '\uA8E0' && ch <= '\uA8FF')
                || (ch >= '\u200C' && ch <= '\u200D');
    }

    private static boolean isUnspacedScript(char ch) {
        return (ch >= '\u3400' && ch <= '\u9FFF')
                || (ch >= '\u3040' && ch <= '\u30FF')
                || (ch >= '\u3000' && ch <= '\u303F')
                || (ch >= '\uFF00' && ch <= '\uFFEF')
                || (ch >= '\u0E00' && ch <= '\u0E7F');
    }

    private static long parseStamp(String minS, String secS, String fracS) {
        long min = Long.parseLong(minS);
        long sec = Long.parseLong(secS);
        long frac = 0L;
        if (fracS != null) {
            if (fracS.length() == 2) frac = Long.parseLong(fracS) * 10L;
            else if (fracS.length() == 3) frac = Long.parseLong(fracS);
        }
        return min * 60_000L + sec * 1_000L + frac;
    }

    private static boolean detectRtl(String s) {
        for (int i = 0; i < s.length(); i++) {
            byte dir = Character.getDirectionality(s.charAt(i));
            if (dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT
                    || dir == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC) return true;
            if (dir == Character.DIRECTIONALITY_LEFT_TO_RIGHT) return false;
        }
        return false;
    }

    // ------------------------------------------------------------------ IO + containers

    private static String readTextUri(Context ctx, Uri uri) {
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            byte[] b = readAtMost(in, MAX_LRC_BYTES);
            if (b.length >= 2 && b[0] == (byte) 0xFF && b[1] == (byte) 0xFE) {
                return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
            }
            if (b.length >= 2 && b[0] == (byte) 0xFE && b[1] == (byte) 0xFF) {
                return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
            }
            int off = (b.length >= 3 && b[0] == (byte) 0xEF && b[1] == (byte) 0xBB && b[2] == (byte) 0xBF) ? 3 : 0;
            return new String(b, off, b.length - off, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readEmbedded(Context ctx, Uri uri) {
        try (InputStream in = openUri(ctx, uri)) {
            if (in != null) {
                byte[] head = readAtMost(in, MAX_TAG_BYTES);
                String s = fromBytes(head);
                if (s != null && !s.trim().isEmpty()) return s;
            }
        } catch (Throwable ignored) {
        }
        return readTailTags(ctx, uri);
    }

    private static InputStream openUri(Context ctx, Uri uri) throws Exception {
        if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
            File f = new File(uri.getPath());
            return f.exists() ? new FileInputStream(f) : null;
        }
        return ctx.getContentResolver().openInputStream(uri);
    }

    private static String fromBytes(byte[] head) {
        String found = null;
        if (startsWith(head, ID3_MAGIC)) found = id3(head);
        else if (startsWith(head, FLAC_MAGIC)) found = flac(head);
        else if (startsWith(head, OGG_MAGIC)) found = ogg(head);
        else if (startsWith(head, RIFF_MAGIC)) found = riff(head);
        else if (startsWith(head, MATROSKA_MAGIC)) found = matroska(head);
        else if (isMp4(head)) found = mp4(head);
        return (found != null && !found.trim().isEmpty()) ? found : null;
    }

    // ---- ID3v2 ----

    private static String id3(byte[] bytes) {
        if (bytes.length < 10) return null;
        int version = bytes[3] & 0xFF;
        if (version < 2 || version > 4) return null;
        int flags = bytes[5] & 0xFF;
        int pos = 10;
        Integer tagSize = readSynchsafe(bytes, 6);
        if (tagSize == null) return null;
        int end = Math.min(bytes.length, 10 + tagSize);
        if ((flags & 0x40) != 0) {
            int ext = 0;
            if (version == 3 && pos + 4 <= end) ext = 4 + (int) readU32(bytes, pos);
            else if (version == 4) {
                Integer ss = readSynchsafe(bytes, pos);
                if (ss == null) return null;
                ext = ss;
            }
            pos += ext;
        }
        String unsyncedFallback = null;
        while (pos < end) {
            int headerSize = version == 2 ? 6 : 10;
            if (pos + headerSize > end) break;
            int idLen = version == 2 ? 3 : 4;
            String fid = new String(bytes, pos, idLen, StandardCharsets.ISO_8859_1);
            if (fid.trim().isEmpty() || allZero(fid)) break;
            int frameSize;
            if (version == 2) {
                frameSize = ((bytes[pos + 3] & 0xFF) << 16) | ((bytes[pos + 4] & 0xFF) << 8) | (bytes[pos + 5] & 0xFF);
            } else if (version == 4) {
                Integer ss = readSynchsafe(bytes, pos + 4);
                if (ss == null) break;
                frameSize = ss;
            } else {
                frameSize = (int) readU32(bytes, pos + 4);
            }
            if (frameSize <= 0 || pos + headerSize + frameSize > end) break;
            int fflags = version == 2 ? 0 : (((bytes[pos + 8] & 0xFF) << 8) | (bytes[pos + 9] & 0xFF));
            byte[] payload = Arrays.copyOfRange(bytes, pos + headerSize, pos + headerSize + frameSize);
            if ((flags & 0x80) != 0 || (version == 4 && (fflags & 0x02) != 0)) {
                payload = removeUnsync(payload);
            }
            if ("SYLT".equals(fid) || "SLT".equals(fid)) {
                String sylt = synchronizedId3Text(payload);
                if (sylt != null && !sylt.trim().isEmpty()) return sylt;
            } else if ("USLT".equals(fid) || "ULT".equals(fid)) {
                String uslt = id3Text(payload, true);
                if (uslt != null && !uslt.trim().isEmpty()) {
                    if (LINE_STAMP.matcher(uslt).find()) return uslt; // synced LRC stored inside USLT wins too
                    if (unsyncedFallback == null) unsyncedFallback = uslt;
                }
            } else if ("TXXX".equals(fid) || "TXX".equals(fid)) {
                String txxx = userTextLyrics(payload);
                if (txxx != null && !txxx.trim().isEmpty()) {
                    if (LINE_STAMP.matcher(txxx).find()) return txxx;
                    if (unsyncedFallback == null) unsyncedFallback = txxx;
                }
            }
            pos += headerSize + frameSize;
        }
        return unsyncedFallback;
    }

    private static boolean allZero(String s) {
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) != 0) return false;
        return true;
    }

    private static String id3Text(byte[] payload, boolean hasLang) {
        if (payload.length == 0) return null;
        int enc = payload[0] & 0xFF;
        int descStart = hasLang ? 4 : 1;
        if (payload.length < descStart) return null;
        int term = findTerminator(payload, descStart, enc);
        int txtStart = term >= 0 ? term + terminatorWidth(enc) : descStart;
        String s = decodeId3(payload, txtStart, payload.length, enc).trim();
        return s.isEmpty() ? null : s;
    }

    private static String userTextLyrics(byte[] payload) {
        if (payload.length == 0) return null;
        int enc = payload[0] & 0xFF;
        int term = findTerminator(payload, 1, enc);
        if (term < 0) return null;
        String field = decodeId3(payload, 1, term, enc).trim();
        if (!isLyricsTag(field)) return null;
        String s = decodeId3(payload, term + terminatorWidth(enc), payload.length, enc).trim();
        return s.isEmpty() ? null : s;
    }

    private static String synchronizedId3Text(byte[] payload) {
        if (payload.length < 7) return null;
        int enc = payload[0] & 0xFF;
        int stampFormat = payload[4] & 0xFF;
        int pos = findTerminator(payload, 6, enc);
        if (pos < 0) return null;
        pos += terminatorWidth(enc);
        StringBuilder sb = new StringBuilder();
        while (pos < payload.length) {
            int end = findTerminator(payload, pos, enc);
            if (end < 0) break;
            String text = decodeId3(payload, pos, end, enc).trim();
            pos = end + terminatorWidth(enc);
            if (pos + 4 > payload.length) break;
            long stamp = readU32(payload, pos);
            pos += 4;
            if (!text.isEmpty()) {
                long ms = stampFormat == 1 ? (stamp * 1000L / 75L) : stamp;
                sb.append(String.format(Locale.ROOT, "[%02d:%02d.%03d]%s\n", ms / 60_000L, (ms / 1000L) % 60L, ms % 1000L, text));
            }
        }
        return sb.length() > 0 ? sb.toString() : null;
    }

    private static int terminatorWidth(int enc) {
        return (enc == 1 || enc == 2) ? 2 : 1;
    }

    private static int findTerminator(byte[] b, int from, int enc) {
        int w = terminatorWidth(enc);
        int p = from;
        while (p + w <= b.length) {
            if (b[p] == 0 && (w == 1 || b[p + 1] == 0)) return p;
            p += w;
        }
        return -1;
    }

    private static String decodeId3(byte[] b, int start, int end, int enc) {
        if (start >= end) return "";
        Charset cs;
        switch (enc) {
            case 0:
                cs = StandardCharsets.ISO_8859_1;
                break;
            case 1:
                cs = StandardCharsets.UTF_16;
                break;
            case 2:
                cs = StandardCharsets.UTF_16BE;
                break;
            default:
                cs = StandardCharsets.UTF_8;
                break;
        }
        String s = new String(b, start, end - start, cs);
        int a = 0, z = s.length();
        while (a < z && (s.charAt(a) == '\u0000' || s.charAt(a) == '\uFEFF')) a++;
        while (z > a && (s.charAt(z - 1) == '\u0000' || s.charAt(z - 1) == '\uFEFF')) z--;
        return s.substring(a, z);
    }

    private static byte[] removeUnsync(byte[] b) {
        byte[] out = new byte[b.length];
        int w = 0, r = 0;
        while (r < b.length) {
            out[w++] = b[r];
            if (b[r] == (byte) 0xFF && r + 1 < b.length && b[r + 1] == 0) r++;
            r++;
        }
        return Arrays.copyOf(out, w);
    }

    // ---- FLAC / OGG / Opus ----

    private static String flac(byte[] b) {
        int pos = FLAC_MAGIC.length;
        while (pos + 4 <= b.length) {
            int flags = b[pos] & 0xFF;
            int len = ((b[pos + 1] & 0xFF) << 16) | ((b[pos + 2] & 0xFF) << 8) | (b[pos + 3] & 0xFF);
            int start = pos + 4;
            if (start + len > b.length) return null;
            if ((flags & 0x7F) == 4) return vorbisComment(b, start, start + len);
            if ((flags & 0x80) != 0) return null;
            pos = start + len;
        }
        return null;
    }

    private static String ogg(byte[] b) {
        byte[][] markers = new byte[][]{
                "OpusTags".getBytes(StandardCharsets.US_ASCII),
                new byte[]{3, 'v', 'o', 'r', 'b', 'i', 's'}
        };
        for (byte[] mk : markers) {
            int from = 0;
            while (true) {
                int at = indexOf(b, mk, from, b.length);
                if (at < 0) break;
                int start = at + mk.length;
                String s = vorbisComment(b, start, b.length);
                if (s != null) return s;
                from = start;
            }
        }
        return null;
    }

    private static String vorbisComment(byte[] b, int start, int end) {
        if (start + 4 > end) return null;
        int pos = start;
        int vendor = readU32LE(b, pos);
        pos += 4;
        if (vendor < 0 || pos + vendor + 4 > end) return null;
        pos += vendor;
        int count = Math.min(readU32LE(b, pos), 4096);
        pos += 4;
        String plain = null;
        for (int i = 0; i < count; i++) {
            if (pos + 4 > end) break;
            int len = readU32LE(b, pos);
            pos += 4;
            if (len < 0 || pos + len > end) break;
            String entry = new String(b, pos, len, StandardCharsets.UTF_8);
            pos += len;
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String name = entry.substring(0, eq).toUpperCase(Locale.ROOT);
            String val = entry.substring(eq + 1);
            if (val.trim().isEmpty()) continue;
            if (name.equals(WORD_LYRICS_FIELD.toUpperCase(Locale.ROOT))) return val;
            if (isLyricsTag(name) && plain == null) plain = val;
        }
        return plain;
    }

    private static boolean isLyricsTag(String s) {
        String key = s.toUpperCase(Locale.ROOT).replace('_', ' ').replace('-', ' ').trim();
        return "LYRICS".equals(key) || "UNSYNCED LYRICS".equals(key)
                || key.startsWith("LYRICS ") || key.startsWith("UNSYNCED LYRICS ")
                || key.startsWith("UNSYNCEDLYRICS") || key.equals(WORD_LYRICS_FIELD.toUpperCase(Locale.ROOT));
    }

    // ---- MP4 / M4A ----

    private static String mp4(byte[] b) {
        int[] moov = topLevelBox(b, "moov");
        if (moov == null) return null;
        String s = ilstText(b, moov[0], moov[1], true);
        if (s != null) return s;
        return ilstText(b, moov[0], moov[1], false);
    }

    private static int[] topLevelBox(byte[] b, String type) {
        int pos = 0;
        while (pos + 8 <= b.length) {
            long decl = readU32(b, pos);
            int header = 8;
            long size = decl;
            if (decl == 1L) {
                if (pos + 16 > b.length) return null;
                size = readU64(b, pos + 8);
                header = 16;
            } else if (decl == 0L) {
                size = b.length - pos;
            }
            if (size < header || size > Integer.MAX_VALUE) return null;
            int end = (int) Math.min(b.length, pos + size);
            if (type.equals(new String(b, pos + 4, 4, StandardCharsets.ISO_8859_1))) {
                return new int[]{pos, end};
            }
            pos += (int) size;
        }
        return null;
    }

    private static String ilstText(byte[] b, int from, int endExcl, boolean freeform) {
        byte[] marker = freeform ? WORD_LYRICS_FIELD.getBytes(StandardCharsets.UTF_8) : LYR_ATOM;
        int at = from;
        while (true) {
            int found = indexOf(b, marker, at, endExcl);
            if (found < 0) return null;
            int data = indexOf(b, DATA_ATOM, found, endExcl);
            if (data < 0) return null;
            String s = dataText(b, data, endExcl);
            if (s != null) return s;
            at = found + marker.length;
        }
    }

    private static String dataText(byte[] b, int dataAt, int endExcl) {
        int start = dataAt - 4;
        if (start < 0 || dataAt + 12 > endExcl) return null;
        int size = (int) readU32(b, start);
        if (size <= 16 || start + size > endExcl) return null;
        if ((int) readU32(b, dataAt + 4) != 1) return null;
        return new String(b, dataAt + 12, start + size - (dataAt + 12), StandardCharsets.UTF_8);
    }

    // ---- RIFF / WAVE ----

    private static String riff(byte[] b) {
        if (b.length < 12) return null;
        for (int i = 0; i < 4; i++) if (b[8 + i] != WAVE_MAGIC[i]) return null;
        int pos = 12;
        while (pos + 8 <= b.length) {
            String cid = new String(b, pos, 4, StandardCharsets.ISO_8859_1);
            int len = readU32LE(b, pos + 4);
            int dataStart = pos + 8;
            if (len < 0 || (long) dataStart + len > b.length) return null;
            if ("id3 ".equalsIgnoreCase(cid)) {
                String res = id3(Arrays.copyOfRange(b, dataStart, dataStart + len));
                if (res != null) return res;
            }
            pos = dataStart + len + (len & 1);
        }
        return null;
    }

    // ---- Matroska / WebM ----

    private static String matroska(byte[] b) {
        String plain = null;
        for (String name : new String[]{WORD_LYRICS_FIELD, "LYRICS"}) {
            byte[] needle = name.getBytes(StandardCharsets.US_ASCII);
            int from = 0;
            while (true) {
                int at = indexOf(b, needle, from, b.length);
                if (at < 0) break;
                from = at + needle.length;
                if (at < 3 || b[at - 3] != ID_TAGNAME[0] || b[at - 2] != ID_TAGNAME[1]) continue;
                if ((b[at - 1] & 0x7F) != needle.length) continue;
                int strAt = indexOf(b, ID_TAGSTRING, from, b.length);
                if (strAt < 0) continue;
                long[] vint = readVint(b, strAt + 2);
                if (vint == null) continue;
                int valAt = strAt + 2 + (int) vint[1];
                if (vint[0] <= 0 || valAt + vint[0] > b.length) continue;
                String val = new String(b, valAt, (int) vint[0], StandardCharsets.UTF_8);
                if (val.trim().isEmpty()) continue;
                if (WORD_LYRICS_FIELD.equals(name)) return val;
                if (plain == null) plain = val;
            }
        }
        return plain;
    }

    private static long[] readVint(byte[] b, int off) {
        if (off >= b.length) return null;
        int first = b[off] & 0xFF;
        if (first == 0) return null;
        int w = 1, mask = 0x80;
        while ((first & mask) == 0) {
            mask >>= 1;
            w++;
        }
        if (off + w > b.length) return null;
        long val = (first & ~mask) & 0xFFL;
        for (int i = 1; i < w; i++) val = (val << 8) | (b[off + i] & 0xFFL);
        return new long[]{val, w};
    }

    // ---- Trailing tags ----

    private static String readTailTags(Context ctx, Uri uri) {
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            if (pfd == null) return null;
            long length = pfd.getStatSize();
            if (length <= 0) return null;
            int count = (int) Math.min(length, MAX_TAG_BYTES);
            try (FileInputStream stream = new FileInputStream(pfd.getFileDescriptor())) {
                stream.getChannel().position(Math.max(0L, length - count));
                ByteBuffer buf = ByteBuffer.allocate(count);
                while (buf.hasRemaining() && stream.getChannel().read(buf) >= 0) {
                    // read tail
                }
                byte[] tail = Arrays.copyOf(buf.array(), buf.position());
                for (int m = tail.length - ID3_MAGIC.length; m >= 0; m--) {
                    if (tail[m] == 'I' && tail[m + 1] == 'D' && tail[m + 2] == '3') {
                        String s = id3(Arrays.copyOfRange(tail, m, tail.length));
                        if (s != null) return s;
                    }
                }
                String ape = parseApeLyrics(tail);
                if (ape != null) return ape;
                String l3 = parseLyrics3(tail);
                if (l3 != null) return l3;

                byte[] moov = "moov".getBytes(StandardCharsets.ISO_8859_1);
                int mk = indexOf(tail, moov, 0, tail.length);
                while (mk >= 4) {
                    int start = mk - 4;
                    long sz = readU32(tail, start);
                    if (sz >= 8 && start + sz <= tail.length) {
                        String s = mp4(Arrays.copyOfRange(tail, start, start + (int) sz));
                        if (s != null) return s;
                    }
                    mk = indexOf(tail, moov, mk + moov.length, tail.length);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static String parseApeLyrics(byte[] b) {
        byte[] sig = "APETAGEX".getBytes(StandardCharsets.US_ASCII);
        int footer = 0;
        while ((footer = indexOf(b, sig, footer, b.length)) >= 0) {
            if (footer + 32 <= b.length) {
                int tagSize = readU32LE(b, footer + 12);
                int count = readU32LE(b, footer + 16);
                int start = footer + 32 - tagSize;
                if (tagSize >= 32 && start >= 0 && count >= 1 && count <= 100_000) {
                    int pos = start;
                    String fallback = null;
                    for (int i = 0; i < count; i++) {
                        if (pos + 8 > footer) break;
                        int valSize = readU32LE(b, pos);
                        pos += 8;
                        int ks = pos;
                        while (pos < footer && b[pos] != 0) pos++;
                        if (pos >= footer || valSize < 0 || valSize > footer - pos - 1) break;
                        String key = new String(b, ks, pos - ks, StandardCharsets.ISO_8859_1);
                        pos++;
                        String val = new String(b, pos, valSize, StandardCharsets.UTF_8).replace("\u0000", "").trim();
                        pos += valSize;
                        if (WORD_LYRICS_FIELD.equalsIgnoreCase(key) && !val.isEmpty()) return val;
                        if (isLyricsTag(key) && fallback == null && !val.isEmpty()) fallback = val;
                    }
                    if (fallback != null) return fallback;
                }
            }
            footer += sig.length;
        }
        return null;
    }

    private static String parseLyrics3(byte[] b) {
        byte[] footer = "LYRICS200".getBytes(StandardCharsets.US_ASCII);
        int at = lastIndexOf(b, footer);
        if (at < 6) return null;
        int tagLen;
        try {
            tagLen = Integer.parseInt(new String(b, at - 6, 6, StandardCharsets.US_ASCII));
        } catch (Exception e) {
            return null;
        }
        int start = at - 6 - tagLen;
        byte[] begin = "LYRICSBEGIN".getBytes(StandardCharsets.US_ASCII);
        if (start < begin.length) return null;
        for (int i = 0; i < begin.length; i++) if (b[start - begin.length + i] != begin[i]) return null;
        int pos = start, end = at - 6;
        while (pos + 8 <= end) {
            String id = new String(b, pos, 3, StandardCharsets.US_ASCII);
            int len;
            try {
                len = Integer.parseInt(new String(b, pos + 3, 5, StandardCharsets.US_ASCII));
            } catch (Exception e) {
                return null;
            }
            pos += 8;
            if (pos + len > end) return null;
            if ("LYR".equals(id)) {
                String s = new String(b, pos, len, StandardCharsets.ISO_8859_1).trim();
                return s.isEmpty() ? null : s;
            }
            pos += len;
        }
        return null;
    }

    // ---- byte utils ----

    private static byte[] readAtMost(InputStream in, int max) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(max, 65536));
        byte[] buf = new byte[65536];
        int total = 0;
        while (total < max) {
            int n = in.read(buf, 0, Math.min(buf.length, max - total));
            if (n <= 0) break;
            out.write(buf, 0, n);
            total += n;
        }
        return out.toByteArray();
    }

    private static Integer readSynchsafe(byte[] b, int off) {
        if (off < 0 || off + 4 > b.length) return null;
        int v = 0;
        for (int i = 0; i < 4; i++) {
            int bt = b[off + i] & 0xFF;
            if ((bt & 0x80) != 0) return null;
            v = (v << 7) | bt;
        }
        return v;
    }

    private static boolean startsWith(byte[] b, byte[] p) {
        if (b.length < p.length) return false;
        for (int i = 0; i < p.length; i++) if (b[i] != p[i]) return false;
        return true;
    }

    private static boolean isMp4(byte[] b) {
        return b.length > 12 && b[4] == 'f' && b[5] == 't' && b[6] == 'y' && b[7] == 'p';
    }

    private static int indexOf(byte[] hay, byte[] needle, int from, int until) {
        if (needle.length == 0) return -1;
        int last = Math.min(until, hay.length) - needle.length;
        for (int i = Math.max(0, from); i <= last; i++) {
            boolean ok = true;
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    ok = false;
                    break;
                }
            }
            if (ok) return i;
        }
        return -1;
    }

    private static int lastIndexOf(byte[] hay, byte[] needle) {
        if (needle.length == 0 || needle.length > hay.length) return -1;
        for (int i = hay.length - needle.length; i >= 0; i--) {
            boolean ok = true;
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) {
                    ok = false;
                    break;
                }
            }
            if (ok) return i;
        }
        return -1;
    }

    private static long readU32(byte[] b, int off) {
        return ((b[off] & 0xFFL) << 24) | ((b[off + 1] & 0xFFL) << 16)
                | ((b[off + 2] & 0xFFL) << 8) | (b[off + 3] & 0xFFL);
    }

    private static long readU64(byte[] b, int off) {
        long v = 0L;
        for (int i = 0; i < 8; i++) v = (v << 8) | (b[off + i] & 0xFFL);
        return v;
    }

    private static int readU32LE(byte[] b, int off) {
        return (b[off] & 0xFF) | ((b[off + 1] & 0xFF) << 8)
                | ((b[off + 2] & 0xFF) << 16) | ((b[off + 3] & 0xFF) << 24);
    }
}
