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
    private static final Pattern METADATA_LINE = Pattern.compile(
            "^\\[(ar|al|ti|length|re|ve|by|offset|kana|la)\\s*:[^]]*]$", Pattern.CASE_INSENSITIVE);
    private static final Pattern OFFSET_LINE = Pattern.compile(
            "^\\[offset\\s*:\\s*([+-]?\\d+)\\s*]$", Pattern.CASE_INSENSITIVE);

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

    static final class Word {
        final long startMs;
        final long endMs;
        final String text;

        Word(long startMs, long endMs, String text) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.text = text;
        }
    }

    static final class Line {
        final long timeMs;
        final long endMs;
        final String text;
        final List<Word> words;
        final boolean isGap;
        final boolean rightAligned;
        final boolean rtl;

        Line(long timeMs, long endMs, String text, List<Word> words, boolean rightAligned) {
            this.timeMs = timeMs;
            this.endMs = endMs;
            this.text = text;
            this.words = words;
            this.isGap = text.trim().isEmpty();
            this.rightAligned = rightAligned;
            this.rtl = detectRtl(text);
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

        static final Result EMPTY = new Result(Collections.<Line>emptyList(), false, false);
    }

    private Lyrics() {
    }

    static Result cached(String uri) {
        return uri == null ? null : CACHE.get(uri);
    }

    static Result load(Context ctx, String uriString, String lrcUriString) {
        if (uriString == null || uriString.isEmpty()) return Result.EMPTY;
        Result hit = CACHE.get(uriString);
        if (hit != null) return hit;

        String raw = null;
        if (lrcUriString != null && !lrcUriString.isEmpty()) {
            raw = readTextUri(ctx, Uri.parse(lrcUriString));
        }
        if (raw == null || raw.trim().isEmpty()) {
            raw = readEmbedded(ctx, Uri.parse(uriString));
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
        ArrayList<Line> timed = new ArrayList<>();
        boolean anyWords = false;

        for (String row : rows) {
            String trimmed = row.trim();
            if (!trimmed.isEmpty() && trimmed.charAt(0) == '\uFEFF') trimmed = trimmed.substring(1).trim();
            if (trimmed.isEmpty()) continue;

            Matcher om = OFFSET_LINE.matcher(trimmed);
            if (om.matches()) {
                try {
                    offsetMs = Long.parseLong(om.group(1));
                } catch (Exception ignored) {
                }
                continue;
            }
            if (METADATA_LINE.matcher(trimmed).matches()) continue;

            // A single LRC line can carry multiple repeating timestamps like [00:12.00][01:05.00]chorus
            Matcher m = LINE_STAMP.matcher(trimmed);
            ArrayList<Long> stamps = new ArrayList<>();
            int lastEnd = -1;
            while (m.find()) {
                if (stamps.isEmpty() && m.start() > 0) break; // require stamps at line start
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

            List<Word> words = parseWordRuns(cleanedBody, offsetMs);
            if (!words.isEmpty()) anyWords = true;
            String plainLine = WORD_STAMP.matcher(cleanedBody).replaceAll("").trim();

            for (long st : stamps) {
                long adjusted = Math.max(0L, st + offsetMs);
                long endMs = words.isEmpty() ? 0L : words.get(words.size() - 1).endMs;
                timed.add(new Line(adjusted, endMs, plainLine, words, right));
            }
        }

        if (!timed.isEmpty()) {
            Collections.sort(timed, new Comparator<Line>() {
                @Override
                public int compare(Line a, Line b) {
                    return Long.compare(a.timeMs, b.timeMs);
                }
            });
            boolean hasNonGap = false;
            ArrayList<Line> filtered = new ArrayList<>(timed.size() + 1);
            for (int i = 0; i < timed.size(); i++) {
                Line cur = timed.get(i);
                if (!cur.isGap) {
                    hasNonGap = true;
                    filtered.add(cur);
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
                // Fill endMs from next line when missing
                ArrayList<Line> finalized = new ArrayList<>(filtered.size());
                for (int i = 0; i < filtered.size(); i++) {
                    Line cur = filtered.get(i);
                    long endMs = cur.endMs;
                    if (endMs <= cur.timeMs) {
                        endMs = (i + 1 < filtered.size()) ? filtered.get(i + 1).timeMs : cur.timeMs + 5_000L;
                    }
                    finalized.add(new Line(cur.timeMs, endMs, cur.text, cur.words, cur.rightAligned));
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
            plain.add(new Line(0L, 0L, t, Collections.<Word>emptyList(), false));
            if (plain.size() >= MAX_PLAIN_LINES) break;
        }
        return plain.isEmpty() ? Result.EMPTY : new Result(plain, false, false);
    }

    private static List<Word> parseWordRuns(String text, long offsetMs) {
        Matcher m = WORD_STAMP.matcher(text);
        ArrayList<Long> starts = new ArrayList<>();
        ArrayList<Integer> txtStarts = new ArrayList<>();
        ArrayList<Integer> matchStarts = new ArrayList<>();
        while (m.find()) {
            starts.add(Math.max(0L, parseStamp(m.group(1), m.group(2), m.group(3)) + offsetMs));
            matchStarts.add(m.start());
            txtStarts.add(m.end());
        }
        if (starts.size() < 2) return Collections.emptyList();
        ArrayList<Word> out = new ArrayList<>(starts.size());
        for (int i = 0; i < starts.size(); i++) {
            int s = txtStarts.get(i);
            int e = (i + 1 < starts.size()) ? matchStarts.get(i + 1) : text.length();
            String seg = text.substring(s, e);
            long wStart = starts.get(i);
            long wEnd = (i + 1 < starts.size()) ? starts.get(i + 1) : (wStart + 500L);
            if (!seg.isEmpty()) out.add(new Word(wStart, Math.max(wStart + 50L, wEnd), seg));
        }
        return out;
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
