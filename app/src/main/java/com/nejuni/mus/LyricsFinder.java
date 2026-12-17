package com.nejuni.mus;

import android.text.Html;
import android.util.Base64;
import android.util.Xml;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.StringReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure zero-dependency port of all online lyric providers from rc-dsd.pyw:
 * lrc.red, LyricsPlus (6 mirrors), Zarz-LRC, Apple Music, KuGou, BiniLyrics, BetterLyrics,
 * BetterLyrics QQ, QQ Music, LRCLIB, Musixmatch, Spotify, Netease, Deezer, YouTube, Genius.
 */
final class LyricsFinder {
    static final int KIND_PLAIN = 0;
    static final int KIND_SIMPLE_LRC = 1;
    static final int KIND_SYLLABLE = 2;

    static final String[] PROVIDERS = {
            "lrc.red",
            "LyricsPlus",
            "Zarz-LRC",
            "Apple Music",
            "KuGou",
            "BiniLyrics",
            "BetterLyrics",
            "BetterLyrics QQ",
            "QQ Music",
            "LRCLIB",
            "Musixmatch",
            "Spotify",
            "Netease",
            "Deezer",
            "YouTube",
            "Genius"
    };

    static final String[] PROVIDER_SUBS = {
            "ISRC catalog · Synced / TTML",
            "6 mirrors · Syllable-by-syllable",
            "Apple Music · Syllable-by-syllable",
            "Apple Music proxy · Syllable / eLRC",
            "KuGou · Synced LRC",
            "BiniLyrics · Synced / TTML",
            "BetterLyrics · Synced / TTML",
            "BetterLyrics QQ · Synced / Karaoke",
            "QQ Music direct · Synced LRC",
            "LRCLIB · Synced LRC / Plain",
            "Musixmatch · Word-synced",
            "Spotify proxy · Word-synced",
            "Netease proxy · Synced LRC",
            "Deezer proxy · Synced LRC",
            "YouTube proxy · Synced LRC",
            "Genius web · Plain lyrics"
    };

    static final class SearchResult {
        final String provider;
        final String lyricsText;
        final int kind; // KIND_PLAIN / KIND_SIMPLE_LRC / KIND_SYLLABLE
        final String error;

        SearchResult(String provider, String lyricsText, int kind, String error) {
            this.provider = provider;
            this.lyricsText = lyricsText;
            this.kind = kind;
            this.error = error;
        }

        String kindLabel() {
            if (kind == KIND_SYLLABLE) return "Syllable-by-syllable";
            if (kind == KIND_SIMPLE_LRC) return "Simple LRC (line-synced)";
            return "Plain lyrics (unsynced)";
        }

        String embedText() {
            if (lyricsText == null) return "";
            String cleaned = lyricsText.trim();
            if (kind == KIND_PLAIN) {
                return cleaned + "\n";
            }
            return "[re:" + provider + "]\n" + cleaned + "\n";
        }
    }

    static final class Meta {
        final String title;
        final String artist;
        final String album;
        final double dur;

        Meta(String rawTitle, String rawArtist, String rawAlbum, long durMs) {
            this.title = forSearch(rawTitle == null ? "" : rawTitle);
            String art = (rawArtist == null ? "" : rawArtist).trim();
            art = art.replaceAll("(?i)\\s*-\\s*Topic$", "").trim();
            if (LibScanner.UNKNOWN.equalsIgnoreCase(art)) art = "";
            this.artist = art;
            String alb = (rawAlbum == null ? "" : rawAlbum).trim();
            this.album = LibScanner.UNKNOWN.equalsIgnoreCase(alb) ? "" : alb;
            this.dur = durMs > 0 ? (durMs / 1000.0) : 0.0;
        }
    }

    private static final String BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36";
    private static final String CURL_UA = "curl/8.0";
    private static final String PLAIN_PREFIX = "#PLAIN\n";
    private static final double TOL = 5.0;
    private static final int RETRIES = 3;

    private static final Pattern[] CREDITS = {
            Pattern.compile("\\s*[(\\[]\\s*(?:feat|ft|featuring|with)\\b[^)\\]]*[)\\]]", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s+(?:feat|ft|featuring)\\.?\\s+.*$", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*[(\\[]\\s*(?:official\\s*)?(?:music\\s*)?(?:video|audio|visuali[sz]er|lyrics?\\s*video|lyrics?|m/?v|hd|hq|4k|full\\s*song)\\s*[)\\]]", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*[(\\[]\\s*official\\s*[)\\]]", Pattern.CASE_INSENSITIVE),
    };
    private static final Pattern[] SIMPLIFY_RES = {
            Pattern.compile("\\s*\\(feat\\.?.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(ft\\.?.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(featuring.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(with.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*-\\s*Remaster(?:ed)?.*$", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*-\\s*\\d{4}\\s*Remaster.*$", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(Remaster(?:ed)?.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(Deluxe.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(Bonus.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(Live.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(Acoustic.*?\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(Radio Edit\\)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\s*\\(Single Version\\)", Pattern.CASE_INSENSITIVE),
    };
    private static final Pattern BRACKETED = Pattern.compile("[(\\[][^)\\]]*[)\\]]");
    private static final Pattern LRC_LINE = Pattern.compile("\\[(\\d+):(\\d+(?:\\.\\d+)?)\\](.*)");
    private static final Pattern LRC_TOK = Pattern.compile("<(\\d+):(\\d+(?:\\.\\d+)?)>([^<]*)");
    private static final Pattern KARAOKE_LINE = Pattern.compile("^\\[(\\d+),(\\d+)\\](.*)$");
    private static final Pattern KARAOKE_PRE = Pattern.compile("\\((\\d+),(\\d+)(?:,\\d+)?\\)([^()]*)");
    private static final Pattern KARAOKE_SUF = Pattern.compile("([^()]*)\\((\\d+),(\\d+)(?:,\\d+)?\\)");
    private static final Pattern LYRIC_CONTENT_ATTR = Pattern.compile("LyricContent\\s*=\\s*\"([^\"]*)\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern VOICE_PREFIX_RE = Pattern.compile("(?i)^v[1-9]\\d*:\\s*");
    private static final Pattern BG_LINE_RE = Pattern.compile("(?i)^\\[bg:.*\\]$");
    private static final Pattern WRITER_CREDIT_RE = Pattern.compile("(?i)^Written\\s+by\\s*:.+$");
    private static final Pattern CREDIT_LINE_RE = Pattern.compile(".+\\][^\\[]+[:：].+");
    private static final Pattern FULL_LRC_TS_RE = Pattern.compile("\\[\\d{2}:\\d{2}\\.\\d{2,3}\\].*");
    private static final Pattern APPLE_INDEX_RE = Pattern.compile("/assets/index~[^\"' <]+\\.js");
    private static final Pattern APPLE_TOKEN_RE = Pattern.compile("eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");
    private static final Pattern GENIUS_DIV_RE = Pattern.compile("(?is)<div[^>]+(?:data-lyrics-container=\"true\"|class=\"[^\"]*\\blyrics\\b[^\"]*\")[^>]*>");

    private static final Set<String> VERSION_WORDS = new HashSet<>(Arrays.asList(
            "live", "remix", "remixed", "mix", "acoustic", "unplugged", "instrumental", "karaoke",
            "cappella", "acapella", "demo", "edit", "version", "cover", "sped", "slowed", "reverb",
            "nightcore", "lofi", "orchestral", "extended"
    ));

    private static final String[] LP_MIRRORS = {
            "https://lyricsplus.prjktla.my.id",
            "https://lyricsplus.atomix.one",
            "https://lyricsplus.binimum.org",
            "https://lyricsplus.prjktla.workers.dev",
            "https://lyricsplus-seven.vercel.app",
            "https://lyrics-plus-backend.vercel.app"
    };
    private static volatile String lpGoodMirror = null;

    private static final Object APPLE_LOCK = new Object();
    private static String appleTokenCache = "";
    private static final HashMap<String, String> appleIdsCache = new HashMap<>();

    private static final ThreadLocal<int[]> FAIL_COUNT = ThreadLocal.withInitial(() -> new int[1]);

    private LyricsFinder() {
    }

    static SearchResult searchProvider(String provider, Player.Track track) {
        if (track == null) return new SearchResult(provider, null, KIND_PLAIN, "No track playing");
        Meta m = new Meta(track.title, track.artist, track.album, track.dur);
        if (m.title.isEmpty()) return new SearchResult(provider, null, KIND_PLAIN, "Song has no title metadata");

        for (int attempt = 1; attempt <= RETRIES; attempt++) {
            FAIL_COUNT.get()[0] = 0;
            String raw = null;
            try {
                raw = dispatch(provider, m);
            } catch (Exception ignored) {
            }
            if (raw != null && (raw.startsWith(PLAIN_PREFIX) || lrcOk(raw))) {
                boolean isPlain = raw.startsWith(PLAIN_PREFIX);
                String body = isPlain ? raw.substring(PLAIN_PREFIX.length()).trim() : raw.trim();
                int kind = classify(body, isPlain);
                return new SearchResult(provider, body, kind, null);
            }
            if (FAIL_COUNT.get()[0] == 0) {
                return new SearchResult(provider, null, KIND_PLAIN, "No lyrics found on " + provider);
            }
            if (attempt < RETRIES) {
                try {
                    Thread.sleep(750L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        return new SearchResult(provider, null, KIND_PLAIN, "Request failed after " + RETRIES + " attempts");
    }

    private static int classify(String text, boolean forcedPlain) {
        if (forcedPlain) return KIND_PLAIN;
        Lyrics.Result res = Lyrics.parse(text);
        if (res.wordSynced) return KIND_SYLLABLE;
        if (res.synced) return KIND_SIMPLE_LRC;
        return KIND_PLAIN;
    }

    private static String dispatch(String provider, Meta m) throws Exception {
        switch (provider) {
            case "lrc.red":
                return pLrcRed(m);
            case "LyricsPlus":
                return pLyricsPlus(m);
            case "Zarz-LRC":
                return pZarzLrc(m);
            case "Apple Music":
                return pApple(m);
            case "KuGou":
                return pKuGou(m);
            case "BiniLyrics":
                return pBini(m);
            case "BetterLyrics":
                return pBetter(m, false);
            case "BetterLyrics QQ":
                return pBetter(m, true);
            case "QQ Music":
                return pQqMusic(m);
            case "LRCLIB":
                return pLrcLib(m);
            case "Musixmatch":
                return pMusixmatch(m);
            case "Spotify":
                return pSpotify(m);
            case "Netease":
                return pNetease(m);
            case "Deezer":
                return pDeezer(m);
            case "YouTube":
                return pYouTube(m);
            case "Genius":
                return pGenius(m);
            default:
                return null;
        }
    }

    // ------------------------------------------------------------------ HTTP helpers

    private static final class HttpRes {
        final int status;
        final String body;

        HttpRes(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static HttpRes httpEx(String url, int timeoutMs, String ua, Map<String, String> headers) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(timeoutMs);
            conn.setReadTimeout(timeoutMs);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", ua != null ? ua : CURL_UA);
            conn.setRequestProperty("Accept", "*/*");
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    conn.setRequestProperty(e.getKey(), e.getValue());
                }
            }
            int st = conn.getResponseCode();
            if (st >= 500 || st == 408 || st == 429) {
                FAIL_COUNT.get()[0]++;
            }
            InputStream is = st >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = is == null ? "" : readStream(is, 8 << 20);
            return new HttpRes(st, body);
        } catch (Exception e) {
            FAIL_COUNT.get()[0]++;
            return new HttpRes(0, null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String http(String url, int timeoutMs, String ua, Map<String, String> headers) {
        HttpRes r = httpEx(url, timeoutMs, ua, headers);
        return r.status == 200 ? r.body : null;
    }

    private static Object jsonGet(String url, int timeoutMs, String ua, Map<String, String> headers) {
        String raw = http(url, timeoutMs, ua, headers);
        if (raw == null || raw.isEmpty()) return null;
        String clean = stripBom(raw);
        try {
            return new JSONTokener(clean).nextValue();
        } catch (Exception e) {
            return null;
        }
    }

    private static String readStream(InputStream is, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, tot = 0;
        while ((n = is.read(buf)) >= 0) {
            int take = Math.min(n, maxBytes - tot);
            if (take > 0) {
                bos.write(buf, 0, take);
                tot += take;
            }
            if (tot >= maxBytes) break;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String stripBom(String s) {
        if (s == null) return "";
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return "";
        }
    }

    private static String encPlus(String s) {
        try {
            return URLEncoder.encode(s == null ? "" : s, "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    // ------------------------------------------------------------------ Normalization & scoring

    private static String forSearch(String title) {
        String t = title.split(" \\| ")[0];
        for (Pattern p : CREDITS) t = p.matcher(t).replaceAll(" ");
        t = t.replaceAll("\\s+", " ").trim().replaceAll("[,\\-\u2013\u2014]+$", "").trim();
        return t.isEmpty() ? title.trim() : t;
    }

    private static String norm(String s) {
        if (s == null) return "";
        String nfd = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nfd.length(); i++) {
            char ch = nfd.charAt(i);
            if (Character.getType(ch) == Character.NON_SPACING_MARK) continue;
            ch = Character.toLowerCase(ch);
            sb.append(Character.isLetterOrDigit(ch) ? ch : ' ');
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    private static String looseNorm(String s) {
        if (s == null) return "";
        String nfd = Normalizer.normalize(s.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < nfd.length(); i++) {
            char ch = nfd.charAt(i);
            if (Character.getType(ch) == Character.NON_SPACING_MARK) continue;
            if (ch == '\u0111') sb.append("dj");
            else if (ch == '\u00DF') sb.append("ss");
            else if (ch == '\u00E6') sb.append("ae");
            else if (ch == '\u0153') sb.append("oe");
            else if (Character.isLetterOrDigit(ch)) sb.append(ch);
            else sb.append(' ');
        }
        return sb.toString().trim().replaceAll("\\s+", " ");
    }

    private static String core(String t) {
        String sub = BRACKETED.matcher(t == null ? "" : t).replaceAll(" ");
        int dash = sub.indexOf(" - ");
        String c = norm(dash >= 0 ? sub.substring(0, dash) : sub);
        return c.isEmpty() ? norm(t) : c;
    }

    private static Set<String> versions(String t) {
        StringBuilder extra = new StringBuilder();
        Matcher m = BRACKETED.matcher(t == null ? "" : t);
        while (m.find()) extra.append(m.group()).append(' ');
        int dash = t == null ? -1 : t.indexOf(" - ");
        if (dash >= 0) extra.append(t.substring(dash + 3));
        Set<String> out = new HashSet<>();
        for (String w : norm(extra.toString()).split("\\s+")) {
            if (VERSION_WORDS.contains(w)) out.add(w);
        }
        return out;
    }

    private static Set<String> artists(String a) {
        if (a == null) return Collections.emptySet();
        String[] parts = a.split("(?i)\\s*(?:,|&|;|/|\\s+and\\s+|\\s+x\\s+|\\s+with\\s+|\\s+feat\\.?\\s+|\\s+ft\\.?\\s+)\\s*");
        Set<String> out = new HashSet<>();
        for (String p : parts) {
            String n = norm(p);
            if (!n.isEmpty()) out.add(n);
        }
        return out;
    }

    private static String simplifyTrack(String t) {
        String s = t == null ? "" : t;
        for (Pattern rx : SIMPLIFY_RES) s = rx.matcher(s).replaceAll("");
        String n = norm(s);
        return n.isEmpty() ? s.trim().toLowerCase(Locale.ROOT) : n;
    }

    private static String primaryArtist(String a) {
        String s = a == null ? "" : a.trim();
        String low = s.toLowerCase(Locale.ROOT);
        for (String sep : new String[]{", ", "; ", " & ", " feat. ", " ft. ", " featuring ", " with "}) {
            int idx = low.indexOf(sep);
            if (idx > 0) return s.substring(0, idx).trim();
        }
        return s;
    }

    private static boolean containsWords(String hay, String needle) {
        if (needle.isEmpty()) return false;
        String[] hw = hay.split("\\s+");
        String[] nw = needle.split("\\s+");
        int n = nw.length;
        if (n == 0 || n > hw.length) return false;
        for (int i = 0; i <= hw.length - n; i++) {
            boolean ok = true;
            for (int j = 0; j < n; j++) {
                if (!hw[i + j].equals(nw[j])) {
                    ok = false;
                    break;
                }
            }
            if (ok) return true;
        }
        return false;
    }

    private static boolean titlesMatch(String cand, String exp, boolean decorated) {
        String c = simplifyTrack(cand), e = simplifyTrack(exp);
        return !c.isEmpty() && !e.isEmpty() && (c.equals(e) || (decorated && containsWords(c, e)));
    }

    private static boolean artistsMatch(String cand, String exp) {
        String e = looseNorm(primaryArtist(exp));
        if (e.isEmpty()) return true;
        String c = looseNorm(primaryArtist(cand));
        String[] cw = c.split("\\s+"), ew = e.split("\\s+");
        Arrays.sort(cw);
        Arrays.sort(ew);
        if (Arrays.equals(cw, ew)) return true;
        Set<String> ca = artists(cand), ea = artists(exp);
        for (String x : ca) {
            if (ea.contains(x)) return true;
        }
        return false;
    }

    private static boolean artistInTitle(String title, String artist) {
        String e = looseNorm(primaryArtist(artist));
        return !e.isEmpty() && containsWords(looseNorm(title), e);
    }

    private static boolean durMatch(double cand, double exp) {
        return cand <= 0 || exp <= 0 || Math.abs(cand - exp) <= 10.0;
    }

    private static double clockSec(Object v) {
        if (v == null) return 0.0;
        String s = String.valueOf(v).trim();
        if (s.isEmpty() || "null".equals(s)) return 0.0;
        if (s.indexOf(':') < 0) {
            try {
                return Double.parseDouble(s);
            } catch (Exception e) {
                return 0.0;
            }
        }
        double tot = 0.0;
        for (String p : s.split(":")) {
            try {
                tot = tot * 60 + Integer.parseInt(p.trim());
            } catch (Exception e) {
                return 0.0;
            }
        }
        return tot;
    }

    private static int candScore(String ct, String ca, double cd, String targetTitle, String targetArtist, double targetDur) {
        String t = simplifyTrack(targetTitle), st = simplifyTrack(ct);
        String a = primaryArtist(targetArtist).toLowerCase(Locale.ROOT);
        String sa = primaryArtist(ca).toLowerCase(Locale.ROOT);
        return compScore(st, t, 50) + compScore(sa, a, 60)
                + (targetDur > 0 && cd > 0 && Math.abs(cd - targetDur) <= 10.0 ? 20 : 0);
    }

    private static int compScore(String x, String y, int w) {
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return w;
        return (x.contains(y) || y.contains(x)) ? w / 2 : 0;
    }

    private static List<String[]> metaTries(Meta m, boolean simplify) {
        ArrayList<String[]> out = new ArrayList<>();
        String pa = primaryArtist(m.artist), t = m.title;
        out.add(new String[]{pa, t});
        if (!m.artist.equals(pa)) out.add(new String[]{m.artist, t});
        if (simplify) {
            String st = simplifyTrack(t);
            if (!st.isEmpty() && !st.equalsIgnoreCase(t)) out.add(new String[]{pa, st});
        }
        return out;
    }

    // ------------------------------------------------------------------ Format conversions (TTML, Karaoke, LRC)

    private static String stamp(double t) {
        double v = Math.max(t, 0.0);
        int min = (int) (v / 60.0);
        double sec = v - min * 60.0;
        return String.format(Locale.US, "%02d:%06.3f", min, sec);
    }

    private static double tm(String minS, String secS) {
        return Integer.parseInt(minS) * 60.0 + Double.parseDouble(secS);
    }

    private static double tsec(String raw) {
        String v = raw.trim();
        if (v.endsWith("ms")) return Double.parseDouble(v.substring(0, v.length() - 2)) / 1000.0;
        if (v.endsWith("s")) v = v.substring(0, v.length() - 1);
        double t = 0.0;
        for (String p : v.split(":")) t = t * 60.0 + Double.parseDouble(p);
        return t;
    }

    private static boolean isSkipRole(String role) {
        if (role == null) return false;
        return "x-translation".equals(role) || "x-roman".equals(role) || "x-bg".equals(role);
    }

    private static String ttmlToLrc(String x) {
        if (x == null || x.trim().isEmpty()) return null;
        try {
            XmlPullParser xp = Xml.newPullParser();
            xp.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
            xp.setInput(new StringReader(x));
            ArrayList<String> res = new ArrayList<>();
            int ev = xp.getEventType();
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG && localName(xp.getName()).equals("p")) {
                    String pBegin = attrVal(xp, "begin");
                    String pEnd = attrVal(xp, "end");
                    if (pBegin != null) {
                        double pStart = tsec(pBegin);
                        ArrayList<double[]> wordTimes = new ArrayList<>();
                        ArrayList<String> wordTexts = new ArrayList<>();
                        StringBuilder plainText = new StringBuilder();
                        int pDepth = xp.getDepth();
                        int subEv = xp.next();
                        while (!(subEv == XmlPullParser.END_TAG && xp.getDepth() == pDepth) && subEv != XmlPullParser.END_DOCUMENT) {
                            if (subEv == XmlPullParser.START_TAG && localName(xp.getName()).equals("span")) {
                                String role = attrVal(xp, "role");
                                String sb = attrVal(xp, "begin");
                                String txt = readElementText(xp);
                                if (!isSkipRole(role)) {
                                    plainText.append(txt);
                                    if (sb != null && !txt.isEmpty()) {
                                        try {
                                            wordTimes.add(new double[]{tsec(sb)});
                                            wordTexts.add(txt);
                                        } catch (Exception ignored) {
                                        }
                                    }
                                }
                            } else if (subEv == XmlPullParser.TEXT) {
                                String t = xp.getText();
                                if (t != null) {
                                    plainText.append(t);
                                    if (!wordTexts.isEmpty() && !t.isEmpty() && Character.isWhitespace(t.charAt(0))) {
                                        int last = wordTexts.size() - 1;
                                        if (!wordTexts.get(last).endsWith(" ")) {
                                            wordTexts.set(last, wordTexts.get(last) + " ");
                                        }
                                    }
                                }
                            }
                            subEv = xp.next();
                        }
                        if (!wordTimes.isEmpty()) {
                            double lastT = wordTimes.get(wordTimes.size() - 1)[0];
                            double endT = lastT + 0.5;
                            if (pEnd != null) {
                                try {
                                    endT = tsec(pEnd);
                                } catch (Exception ignored) {
                                }
                            }
                            StringBuilder ln = new StringBuilder();
                            ln.append('[').append(stamp(pStart)).append(']');
                            for (int i = 0; i < wordTimes.size(); i++) {
                                ln.append('<').append(stamp(wordTimes.get(i)[0])).append('>').append(wordTexts.get(i));
                            }
                            ln.append('<').append(stamp(endT)).append('>');
                            res.add(ln.toString());
                        } else {
                            String txt = plainText.toString().replaceAll("\\s+", " ").trim();
                            if (!txt.isEmpty()) res.add("[" + stamp(pStart) + "]" + txt);
                        }
                    }
                }
                ev = xp.next();
            }
            return res.isEmpty() ? null : String.join("\n", res);
        } catch (Exception e) {
            return null;
        }
    }

    private static String readElementText(XmlPullParser xp) throws Exception {
        StringBuilder sb = new StringBuilder();
        int targetDepth = xp.getDepth();
        int ev = xp.next();
        while (!(ev == XmlPullParser.END_TAG && xp.getDepth() == targetDepth) && ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.TEXT) sb.append(xp.getText());
            ev = xp.next();
        }
        return sb.toString();
    }

    private static String localName(String tag) {
        if (tag == null) return "";
        int i = tag.lastIndexOf(':');
        return i >= 0 ? tag.substring(i + 1) : tag;
    }

    private static String attrVal(XmlPullParser xp, String name) {
        for (int i = 0; i < xp.getAttributeCount(); i++) {
            String k = xp.getAttributeName(i);
            if (k.equals(name) || k.endsWith(":" + name)) return xp.getAttributeValue(i);
        }
        return null;
    }

    private static String unescapeHtml(String s) {
        if (s == null || s.indexOf('&') < 0) return s == null ? "" : s;
        return Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString();
    }

    private static String karaokeToLrc(String raw) {
        Matcher am = LYRIC_CONTENT_ATTR.matcher(raw);
        String content = am.find() ? unescapeHtml(am.group(1)) : raw;
        ArrayList<String> res = new ArrayList<>();
        for (String ln : content.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            Matcher lm = KARAOKE_LINE.matcher(ln.trim());
            if (!lm.matches()) continue;
            int ls = Integer.parseInt(lm.group(1)), ld = Integer.parseInt(lm.group(2));
            String body = lm.group(3);
            ArrayList<int[]> preT = new ArrayList<>();
            ArrayList<String> preS = new ArrayList<>();
            int preLen = 0;
            Matcher pm = KARAOKE_PRE.matcher(body);
            while (pm.find()) {
                preT.add(new int[]{Integer.parseInt(pm.group(1)), Integer.parseInt(pm.group(2))});
                preS.add(pm.group(3));
                preLen += pm.group(3).length();
            }
            ArrayList<int[]> sufT = new ArrayList<>();
            ArrayList<String> sufS = new ArrayList<>();
            int sufLen = 0;
            Matcher sm = KARAOKE_SUF.matcher(body);
            while (sm.find()) {
                sufT.add(new int[]{Integer.parseInt(sm.group(2)), Integer.parseInt(sm.group(3))});
                sufS.add(sm.group(1));
                sufLen += sm.group(1).length();
            }
            List<int[]> wt = preLen >= sufLen ? preT : sufT;
            List<String> ws = preLen >= sufLen ? preS : sufS;
            if (wt.isEmpty()) continue;
            StringBuilder row = new StringBuilder();
            row.append('[').append(stamp(Math.min(ls, wt.get(0)[0]) / 1000.0)).append(']');
            for (int i = 0; i < wt.size(); i++) {
                row.append('<').append(stamp(wt.get(i)[0] / 1000.0)).append('>').append(unescapeHtml(ws.get(i)));
            }
            row.append('<').append(stamp((ls + ld) / 1000.0)).append('>');
            res.add(row.toString());
        }
        return res.isEmpty() ? null : String.join("\n", res);
    }

    private static final String[] DIG_KEYS = {
            "ttml", "ttmlContent", "lyrics", "lrc", "content", "text", "plainLyrics",
            "syncedLyrics", "line", "lines", "lyric", "data", "result", "response"
    };

    private static String digJson(Object j) {
        if (j instanceof String) {
            String s = ((String) j).trim();
            if (s.isEmpty()) return null;
            if (s.startsWith("{") || s.startsWith("[")) {
                try {
                    Object n = new JSONTokener(s).nextValue();
                    if (n instanceof JSONObject || n instanceof JSONArray) return digJson(n);
                } catch (Exception ignored) {
                }
            }
            return s;
        }
        if (j instanceof JSONArray) {
            JSONArray a = (JSONArray) j;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < a.length(); i++) {
                String x = digJson(a.opt(i));
                if (x != null && !x.isEmpty()) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(x);
                }
            }
            return sb.length() > 0 ? sb.toString() : null;
        }
        if (j instanceof JSONObject) {
            JSONObject d = (JSONObject) j;
            if (d.optBoolean("isError", false) || !d.optBoolean("ok", true)) return null;
            if (d.has("error") && !d.isNull("error") && !"".equals(d.optString("error", ""))) return null;
            for (String k : DIG_KEYS) {
                if (d.has(k) && !d.isNull(k)) {
                    String r = digJson(d.opt(k));
                    if (r != null) return r;
                }
            }
            JSONObject meta = d.optJSONObject("metadata");
            if (meta != null) return digJson(meta);
        }
        return null;
    }

    private static String toLrc(String raw) {
        String v = stripBom(raw).trim();
        if (v.isEmpty()) return null;
        String c;
        try {
            Object j = new JSONTokener(v).nextValue();
            c = (j instanceof JSONObject || j instanceof JSONArray) ? digJson(j) : v;
        } catch (Exception e) {
            c = v;
        }
        if (c == null || c.isEmpty()) return null;
        if (c.toLowerCase(Locale.ROOT).contains("&lt;tt")) c = unescapeHtml(c);
        if (c.toLowerCase(Locale.ROOT).contains("<tt")) return ttmlToLrc(c);
        if (c.contains("LyricContent") || Pattern.compile("(?m)^\\[\\d+,\\d+\\]").matcher(c).find()) {
            return karaokeToLrc(c);
        }
        if (c.trim().startsWith("<")) return null;
        return c;
    }

    private static boolean lrcOk(String raw) {
        if (raw == null) return false;
        for (String r : raw.split("\n")) {
            Matcher m = LRC_LINE.matcher(r);
            if (!m.matches()) continue;
            String body = m.group(3);
            Matcher tmM = LRC_TOK.matcher(body);
            boolean hasTok = false, anyTokText = false;
            while (tmM.find()) {
                hasTok = true;
                if (!tmM.group(3).trim().isEmpty()) {
                    anyTokText = true;
                    break;
                }
            }
            if (hasTok ? anyTokText : !body.trim().isEmpty()) return true;
        }
        return false;
    }

    private static Object ci(JSONObject d, String... names) {
        if (d == null) return null;
        for (String n : names) {
            if (d.has(n) && !d.isNull(n)) return d.opt(n);
        }
        Iterator<String> keys = d.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            for (String n : names) {
                if (k.equalsIgnoreCase(n) && !d.isNull(k)) return d.opt(k);
            }
        }
        return null;
    }

    private static String ciStr(JSONObject d, String... names) {
        Object o = ci(d, names);
        return o == null ? "" : String.valueOf(o);
    }

    private static String cleanSyncedLrc(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        ArrayList<String> out = new ArrayList<>();
        ArrayList<String> plains = new ArrayList<>();
        ArrayList<Boolean> nzs = new ArrayList<>();

        for (String ln : raw.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String s = ln.trim();
            if (s.isEmpty() || BG_LINE_RE.matcher(s).matches()) continue;
            Matcher mm = LRC_LINE.matcher(s);
            if (!mm.matches()) continue;
            double ts = tm(mm.group(1), mm.group(2));
            String body = VOICE_PREFIX_RE.matcher(mm.group(3).replaceAll("^\\s+", "")).replaceAll("");
            Matcher tokM = LRC_TOK.matcher(body);
            boolean hasTok = false, anyTok = false, tokNz = ts > 0;
            StringBuilder plainTok = new StringBuilder();
            while (tokM.find()) {
                hasTok = true;
                String wt = tokM.group(3);
                if (!wt.trim().isEmpty()) anyTok = true;
                plainTok.append(wt);
                if (tm(tokM.group(1), tokM.group(2)) > 0) tokNz = true;
            }
            String plain;
            boolean nz;
            if (hasTok) {
                if (!anyTok) continue;
                plain = plainTok.toString().trim();
                nz = tokNz;
            } else {
                body = body.trim();
                if (body.isEmpty()) continue;
                plain = body;
                nz = ts > 0;
            }
            out.add("[" + mm.group(1) + ":" + mm.group(2) + "]" + body);
            plains.add(plain);
            nzs.add(nz);
        }
        if (out.isEmpty()) return null;
        boolean hasTiming = false;
        for (int i = 0; i < out.size(); i++) {
            if (nzs.get(i) && !(i == out.size() - 1 && WRITER_CREDIT_RE.matcher(plains.get(i)).matches())) {
                hasTiming = true;
                break;
            }
        }
        if (!hasTiming) return null;
        String res = String.join("\n", out);
        return lrcOk(res) ? res : null;
    }

    private static boolean proxyErr(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (!s.startsWith("{")) return false;
        try {
            JSONObject j = new JSONObject(s);
            for (String k : new String[]{"lyrics", "lyric", "lrc", "content", "lines", "syncedLyrics",
                    "unsyncedLyrics", "elrc", "elrcMultiPerson", "ttmlContent", "ttml"}) {
                if (j.has(k) && !j.isNull(k)) return false;
            }
            if (j.has("success") && !j.optBoolean("success", true)) return true;
            if (j.optBoolean("isError", false)) return true;
            for (String k : new String[]{"message", "error", "detail", "reason"}) {
                String v = j.optString(k, "").trim();
                if (!v.isEmpty()) return true;
            }
            if (j.has("code")) {
                int c = j.optInt("code", 200);
                if (c != 0 && c != 200) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static String paxLinesToLrc(String kind, JSONArray lines, boolean wordTiming) {
        if (lines == null) return null;
        String k = kind == null ? "" : kind.trim().toLowerCase(Locale.ROOT);
        if ("unsynced".equals(k)) return null;
        boolean words = wordTiming && "syllable".equals(k);
        ArrayList<String> out = new ArrayList<>();
        for (int i = 0; i < lines.length(); i++) {
            JSONObject ln = lines.optJSONObject(i);
            if (ln == null) continue;
            Object tsObj = ci(ln, "timestamp");
            if (tsObj == null) continue;
            double tsMs;
            try {
                tsMs = Double.parseDouble(String.valueOf(tsObj));
            } catch (Exception e) {
                continue;
            }
            Object det = ci(ln, "text");
            if (det instanceof String) {
                String txt = ((String) det).trim();
                if (!txt.isEmpty()) out.add("[" + stamp(tsMs / 1000.0) + "]" + txt);
                continue;
            }
            if (!(det instanceof JSONArray)) continue;
            JSONArray detArr = (JSONArray) det;
            ArrayList<JSONObject> items = new ArrayList<>();
            boolean anyText = false;
            boolean hasSylTs = false;
            for (int d = 0; d < detArr.length(); d++) {
                JSONObject it = detArr.optJSONObject(d);
                if (it == null) continue;
                String wt = it.optString("text", "");
                if (!wt.isEmpty()) items.add(it);
                if (!wt.trim().isEmpty()) anyText = true;
                if (ci(it, "timestamp") != null) hasSylTs = true;
            }
            if (!anyText) continue;
            if (words && hasSylTs) {
                StringBuilder parts = new StringBuilder();
                Double lastEnd = null;
                for (JSONObject it : items) {
                    String txt = it.optString("text", "");
                    if (!it.optBoolean("part", false)) txt += " ";
                    Object dts = ci(it, "timestamp"), dend = ci(it, "endtime");
                    if (dts != null) {
                        double tSec = Double.parseDouble(String.valueOf(dts)) / 1000.0;
                        if (lastEnd != null && Math.abs(lastEnd - tSec) > 0.005) {
                            parts.append('<').append(stamp(lastEnd)).append('>');
                        }
                        parts.append('<').append(stamp(tSec)).append('>');
                    }
                    parts.append(txt);
                    lastEnd = dend != null ? Double.parseDouble(String.valueOf(dend)) / 1000.0 : null;
                }
                if (lastEnd != null) {
                    parts.append('<').append(stamp(lastEnd)).append('>');
                } else {
                    Object le = ci(ln, "endtime");
                    if (le != null) parts.append('<').append(stamp(Double.parseDouble(String.valueOf(le)) / 1000.0)).append('>');
                }
                out.add("[" + stamp(tsMs / 1000.0) + "]" + parts);
            } else {
                StringBuilder sb = new StringBuilder();
                for (JSONObject it : items) {
                    sb.append(it.optString("text", ""));
                    if (!it.optBoolean("part", false)) sb.append(' ');
                }
                String txt = sb.toString().trim();
                if (!txt.isEmpty()) out.add("[" + stamp(tsMs / 1000.0) + "]" + txt);
            }
        }
        return cleanSyncedLrc(String.join("\n", out));
    }

    private static String applePayloadToLrc(String raw, boolean zarz) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty() || s.startsWith("<") || proxyErr(s)) return null;
        try {
            Object j = new JSONTokener(s).nextValue();
            if (j instanceof String) return zarz ? null : cleanSyncedLrc((String) j);
            if (j instanceof JSONArray) return zarz ? null : paxLinesToLrc("Syllable", (JSONArray) j, true);
            if (!(j instanceof JSONObject)) return null;
            JSONObject obj = (JSONObject) j;
            String kind = ciStr(obj, "type");
            Object ctObj = ci(obj, "content");
            JSONArray content = ctObj instanceof JSONArray ? (JSONArray) ctObj : null;
            if (zarz) {
                if ((!"syllable".equalsIgnoreCase(kind) && !"line".equalsIgnoreCase(kind)) || content == null) return null;
                return paxLinesToLrc(kind, content, "syllable".equalsIgnoreCase(kind));
            }
            for (String k : new String[]{"elrc", "elrcMultiPerson"}) {
                String v = ciStr(obj, k).trim();
                if (!v.isEmpty()) {
                    String r = cleanSyncedLrc(v);
                    if (r != null) return r;
                }
            }
            if (content != null && content.length() > 0) {
                String r = paxLinesToLrc(kind.isEmpty() ? "Syllable" : kind, content, true);
                if (r != null) return r;
            }
            String ttml = ciStr(obj, "ttmlContent", "ttml");
            if (ttml.toLowerCase(Locale.ROOT).contains("<tt")) return cleanSyncedLrc(ttmlToLrc(ttml));
            return null;
        } catch (Exception e) {
            return zarz ? null : cleanSyncedLrc(s);
        }
    }

    private static String proxyToLrc(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty() || proxyErr(s)) return null;
        try {
            Object j = new JSONTokener(s).nextValue();
            if (j instanceof String) return cleanSyncedLrc((String) j);
            if (j instanceof JSONArray) return paxLinesToLrc("Syllable", (JSONArray) j, true);
            if (!(j instanceof JSONObject)) return null;
            JSONObject obj = (JSONObject) j;
            for (String k : new String[]{"lyrics", "lyric", "lyrics_text", "syncedLyrics"}) {
                Object v = ci(obj, k);
                if (v instanceof String && !((String) v).trim().isEmpty()) {
                    String vs = (String) v;
                    String r = cleanSyncedLrc(vs.toLowerCase(Locale.ROOT).contains("<tt") ? ttmlToLrc(vs) : vs);
                    if (r != null) return r;
                }
            }
            Object ly = ci(obj, "lyrics");
            if (ly instanceof JSONArray && ((JSONArray) ly).length() > 0) {
                String r = paxLinesToLrc("Syllable", (JSONArray) ly, true);
                if (r != null) return r;
            }
            Object ct = ci(obj, "content");
            if (ct instanceof JSONArray && ((JSONArray) ct).length() > 0) {
                String kind = ciStr(obj, "type");
                String r = paxLinesToLrc(kind.isEmpty() ? "Syllable" : kind, (JSONArray) ct, true);
                if (r != null) return r;
            }
            return null;
        } catch (Exception e) {
            if (s.startsWith("{") || s.startsWith("[")) return null;
            return cleanSyncedLrc(s.toLowerCase(Locale.ROOT).contains("<tt") ? ttmlToLrc(s) : s);
        }
    }

    // ------------------------------------------------------------------ 16 Providers

    private static String pLrcRed(Meta m) {
        Object o = jsonGet("https://lrc.red/search.json?q=" + enc(m.title + " " + m.artist), 8000, CURL_UA, null);
        if (!(o instanceof JSONObject)) return null;
        JSONArray hits = ((JSONObject) o).optJSONArray("hits");
        if (hits == null) return null;
        String wt = core(m.title);
        Set<String> wv = versions(m.title), wa = artists(m.artist);
        String bestIsrc = null;
        double bestDiff = Double.MAX_VALUE;
        for (int i = 0; i < hits.length(); i++) {
            JSONObject h = hits.optJSONObject(i);
            if (h == null) continue;
            String name = h.optString("title", "");
            String isrc = h.optString("isrc", "").toUpperCase(Locale.ROOT);
            if (name.isEmpty() || !isrc.matches("[A-Z]{2}[A-Z0-9]{3}\\d{7}")) continue;
            if (!core(name).equals(wt) || !versions(name).equals(wv)) continue;
            if (!wa.isEmpty()) {
                boolean inter = false;
                for (String a : artists(h.optString("artist", ""))) {
                    if (wa.contains(a)) {
                        inter = true;
                        break;
                    }
                }
                if (!inter) continue;
            }
            double d = (m.dur > 0 && h.has("duration") && !h.isNull("duration"))
                    ? Math.abs(h.optDouble("duration", 0) - m.dur) : 0.0;
            if (d <= TOL && d < bestDiff) {
                bestDiff = d;
                bestIsrc = isrc;
            }
        }
        if (bestIsrc == null) return null;
        String raw = http("https://lrc.red/s/" + enc(bestIsrc) + ".lrc", 8000, CURL_UA, null);
        if (raw != null && lrcOk(raw)) return raw;
        String t = http("https://lrc.red/s/" + enc(bestIsrc) + ".ttml", 8000, CURL_UA, null);
        return (t != null && t.contains("<tt")) ? ttmlToLrc(t) : null;
    }

    private static String pBetter(Meta m, boolean qq) {
        StringBuilder url = new StringBuilder("https://lyrics-api.boidu.dev/");
        if (qq) url.append("qq/");
        url.append("getLyrics?s=").append(enc(m.title)).append("&a=").append(enc(m.artist));
        if (m.dur > 0) url.append("&d=").append((int) m.dur);
        if (!m.album.isEmpty()) url.append("&al=").append(enc(m.album));
        return toLrc(http(url.toString(), 9000, CURL_UA, null));
    }

    private static String stripCredits(String txt) {
        ArrayList<String> lines = new ArrayList<>();
        for (String l : txt.split("\n")) {
            String s = l.trim();
            if (FULL_LRC_TS_RE.matcher(s).matches()) lines.add(s);
        }
        if (lines.isEmpty()) return "";
        int hl = Math.min(30, lines.size() - 1);
        int hc = 0;
        for (int i = hl; i >= 0; i--) {
            if (CREDIT_LINE_RE.matcher(lines.get(i)).matches()) {
                hc = i + 1;
                break;
            }
        }
        List<String> body = lines.subList(hc, lines.size());
        int tl = Math.min(30, body.size() - 1);
        int tc = 0;
        for (int i = 0; i <= tl; i++) {
            if (CREDIT_LINE_RE.matcher(body.get(body.size() - 1 - i)).matches()) {
                tc = i + 1;
                break;
            }
        }
        if (tc >= body.size()) return "";
        return String.join("\n", body.subList(0, body.size() - tc));
    }

    private static String pKuGou(Meta m) {
        String parT = m.title.replaceAll("[(（].*?[)）]", "").trim();
        if (parT.isEmpty()) parT = m.title;
        String parA = m.artist.replaceAll("[(（].*?[)）]", "").trim();
        if (parA.isEmpty()) parA = m.artist;
        String kw = parT + (parA.isEmpty() ? "" : " - " + parA) + (m.album.isEmpty() ? "" : " " + m.album);
        int sec = (int) m.dur;

        String searchUrl = "https://mobileservice.kugou.com/api/v3/search/song?version=9108&plat=0&pagesize=8&showtype=0&keyword=" + enc(kw);
        Object d = jsonGet(searchUrl, 8000, CURL_UA, null);
        JSONArray info = (d instanceof JSONObject) ? (((JSONObject) d).optJSONObject("data") != null
                ? ((JSONObject) d).optJSONObject("data").optJSONArray("info") : null) : null;
        ArrayList<JSONObject> cands = new ArrayList<>();
        if (info != null) {
            for (int i = 0; i < info.length(); i++) {
                JSONObject it = info.optJSONObject(i);
                if (it == null || it.optString("hash", "").isEmpty()) continue;
                int idur = it.optInt("duration", -1);
                if (sec <= 0 || Math.abs(idur - sec) <= 8) cands.add(it);
            }
            Collections.sort(cands, (a, b) -> Integer.compare(Math.abs(a.optInt("duration", 0) - sec), Math.abs(b.optInt("duration", 0) - sec)));
        }
        JSONObject picked = null;
        for (JSONObject it : cands) {
            Object r = jsonGet("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&hash=" + enc(it.optString("hash")), 8000, CURL_UA, null);
            JSONArray ca = r instanceof JSONObject ? ((JSONObject) r).optJSONArray("candidates") : null;
            if (ca != null && ca.length() > 0) {
                picked = ca.optJSONObject(0);
                break;
            }
        }
        if (picked == null) {
            String qs = "https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=" + enc(kw)
                    + (sec > 0 ? "&duration=" + (sec * 1000) : "");
            Object r = jsonGet(qs, 8000, CURL_UA, null);
            JSONArray ca = r instanceof JSONObject ? ((JSONObject) r).optJSONArray("candidates") : null;
            if (ca != null && ca.length() > 0) picked = ca.optJSONObject(0);
        }
        if (picked == null) return null;
        Object dl = jsonGet("https://lyrics.kugou.com/download?fmt=lrc&charset=utf8&client=pc&ver=1&id="
                + enc(picked.optString("id")) + "&accesskey=" + enc(picked.optString("accesskey")), 8000, CURL_UA, null);
        if (!(dl instanceof JSONObject)) return null;
        String b64 = ((JSONObject) dl).optString("content", "");
        if (b64.isEmpty()) return null;
        try {
            String txt = new String(Base64.decode(b64, Base64.DEFAULT), StandardCharsets.UTF_8);
            String cleaned = stripCredits(txt);
            return cleaned.isEmpty() ? null : cleaned;
        } catch (Exception e) {
            return null;
        }
    }

    private static String pLrcLib(Meta m) {
        if (!m.artist.isEmpty()) {
            String url = "https://lrclib.net/api/get?track_name=" + enc(m.title) + "&artist_name=" + enc(m.artist)
                    + (m.dur > 0 ? "&duration=" + (int) m.dur : "");
            Object d = jsonGet(url, 8000, CURL_UA, null);
            if (d instanceof JSONObject) {
                String sy = ((JSONObject) d).optString("syncedLyrics", "").trim();
                if (!sy.isEmpty()) return sy;
                String pl = ((JSONObject) d).optString("plainLyrics", "").trim();
                if (!pl.isEmpty()) return PLAIN_PREFIX + pl;
            }
        }
        String sq = m.artist.isEmpty() ? ("q=" + enc(m.title))
                : ("track_name=" + enc(m.title) + "&artist_name=" + enc(m.artist));
        Object d = jsonGet("https://lrclib.net/api/search?" + sq, 8000, CURL_UA, null);
        if (!(d instanceof JSONArray)) return null;
        JSONArray arr = (JSONArray) d;
        JSONObject bestSynced = null, bestPlain = null;
        double bs = Double.MAX_VALUE, bp = Double.MAX_VALUE;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject h = arr.optJSONObject(i);
            if (h == null) continue;
            double diff = Math.abs(h.optDouble("duration", 0.0) - m.dur);
            if (!h.optString("syncedLyrics", "").trim().isEmpty() && diff < bs) {
                bs = diff;
                bestSynced = h;
            } else if (!h.optString("plainLyrics", "").trim().isEmpty() && diff < bp) {
                bp = diff;
                bestPlain = h;
            }
        }
        if (bestSynced != null) return bestSynced.optString("syncedLyrics");
        if (bestPlain != null) return PLAIN_PREFIX + bestPlain.optString("plainLyrics").trim();
        return null;
    }

    private static String pBini(Meta m) {
        String url = "https://lyrics-api.binimum.org/?track=" + enc(m.title) + "&artist=" + enc(m.artist)
                + (m.album.isEmpty() ? "" : "&album=" + enc(m.album))
                + (m.dur > 0 ? "&duration=" + (int) m.dur : "");
        Object d = jsonGet(url, 8000, CURL_UA, null);
        if (!(d instanceof JSONObject)) return null;
        JSONArray res = ((JSONObject) d).optJSONArray("results");
        if (res == null) return null;
        int limit = Math.min(3, res.length());
        for (int i = 0; i < limit; i++) {
            JSONObject h = res.optJSONObject(i);
            if (h == null) continue;
            String lurl = h.optString("lyricsUrl", "");
            if (lurl.isEmpty()) continue;
            double hd = h.optDouble("duration", 0);
            if (hd > 0 && m.dur > 0) {
                if (hd > 10000) hd /= 1000.0;
                if (Math.abs(hd - m.dur) > 10.0) continue;
            }
            String r = toLrc(http(lurl, 8000, CURL_UA, null));
            if (r != null) return r;
        }
        return null;
    }

    private static String lpToLrc(Object obj) {
        if (!(obj instanceof JSONObject)) return null;
        JSONArray lyrics = ((JSONObject) obj).optJSONArray("lyrics");
        if (lyrics == null) return null;
        ArrayList<String> res = new ArrayList<>();
        for (int i = 0; i < lyrics.length(); i++) {
            JSONObject l = lyrics.optJSONObject(i);
            if (l == null || !l.has("time") || l.isNull("time")) continue;
            double t = l.optDouble("time");
            JSONArray syl = l.optJSONArray("syllabus");
            ArrayList<JSONObject> validSyl = new ArrayList<>();
            if (syl != null) {
                for (int j = 0; j < syl.length(); j++) {
                    JSONObject s = syl.optJSONObject(j);
                    if (s != null && !s.isNull("text") && !s.isNull("time")) validSyl.add(s);
                }
            }
            if (!validSyl.isEmpty()) {
                double end = 0;
                StringBuilder row = new StringBuilder();
                row.append('[').append(stamp(t / 1000.0)).append(']');
                for (JSONObject x : validSyl) {
                    double xt = x.optDouble("time");
                    double xd = x.optDouble("duration", 0);
                    if (xt + xd > end) end = xt + xd;
                    row.append('<').append(stamp(xt / 1000.0)).append('>').append(x.optString("text", ""));
                }
                row.append('<').append(stamp(end / 1000.0)).append('>');
                res.add(row.toString());
            } else {
                String txt = l.optString("text", "").trim();
                if (!txt.isEmpty()) res.add("[" + stamp(t / 1000.0) + "]" + txt);
            }
        }
        return res.isEmpty() ? null : String.join("\n", res);
    }

    private static String pLyricsPlus(Meta m) {
        LinkedHashSet<String> hosts = new LinkedHashSet<>();
        if (lpGoodMirror != null) hosts.add(lpGoodMirror);
        Collections.addAll(hosts, LP_MIRRORS);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CompletionService<String[]> cs = new ExecutorCompletionService<>(pool);
            ArrayList<Future<String[]>> futures = new ArrayList<>();
            final String qs = "/v2/lyrics/get?title=" + enc(m.title) + "&artist=" + enc(m.artist)
                    + (m.dur > 0 ? "&duration=" + (int) m.dur : "")
                    + (m.album.isEmpty() ? "" : "&album=" + enc(m.album));
            for (final String host : hosts) {
                futures.add(cs.submit(() -> {
                    FAIL_COUNT.get()[0] = 0;
                    String ans = lpToLrc(jsonGet(host + qs, 8000, CURL_UA, null));
                    return new String[]{host, ans, FAIL_COUNT.get()[0] > 0 ? "1" : "0"};
                }));
            }
            boolean cleanMiss = false;
            for (int i = 0; i < futures.size(); i++) {
                try {
                    String[] r = cs.take().get();
                    if (r[1] != null) {
                        lpGoodMirror = r[0];
                        return r[1];
                    }
                    if ("0".equals(r[2])) cleanMiss = true;
                } catch (Exception ignored) {
                }
            }
            if (!cleanMiss) FAIL_COUNT.get()[0]++;
            return null;
        } finally {
            pool.shutdownNow();
        }
    }

    private static String appleTokenFetch() {
        String htmlBody = http("https://beta.music.apple.com", 15000, BROWSER_UA, null);
        if (htmlBody == null) return "";
        Matcher idx = APPLE_INDEX_RE.matcher(htmlBody);
        if (!idx.find()) return "";
        String js = http("https://beta.music.apple.com" + idx.group(0), 15000, BROWSER_UA, null);
        if (js == null) return "";
        Matcher tok = APPLE_TOKEN_RE.matcher(js);
        return tok.find() ? tok.group(0) : "";
    }

    private static String appleToken(String refreshFrom) {
        synchronized (APPLE_LOCK) {
            if (refreshFrom != null && refreshFrom.equals(appleTokenCache)) appleTokenCache = "";
            if (!appleTokenCache.isEmpty()) return appleTokenCache;
        }
        String tok = appleTokenFetch();
        synchronized (APPLE_LOCK) {
            if (!tok.isEmpty()) appleTokenCache = tok;
            return appleTokenCache;
        }
    }

    private static String appleSongId(Meta m) {
        String key = m.title + "\0" + m.artist + "\0" + (int) m.dur;
        synchronized (APPLE_LOCK) {
            if (appleIdsCache.containsKey(key)) return appleIdsCache.get(key);
        }
        String found = null;
        int before = FAIL_COUNT.get()[0];
        for (String[] tryPair : metaTries(m, false)) {
            String a = tryPair[0], t = tryPair[1];
            String qstr = (t + " " + a).trim();
            if (qstr.isEmpty()) continue;
            String tok = appleToken(null);
            if (tok.isEmpty()) return null;
            HttpRes res = appleSearch(tok, qstr);
            if (res.status == 401) {
                tok = appleToken(tok);
                if (tok.isEmpty()) return null;
                res = appleSearch(tok, qstr);
            }
            if (res.status != 200 || res.body == null) continue;
            try {
                JSONObject d = new JSONObject(stripBom(res.body));
                Object rObj = ci(d, "results");
                Object songsObj = rObj instanceof JSONObject ? ci((JSONObject) rObj, "songs") : null;
                Object dataObj = songsObj instanceof JSONObject ? ci((JSONObject) songsObj, "data") : null;
                JSONArray songs = dataObj instanceof JSONArray ? (JSONArray) dataObj : null;
                Object resObj = ci(d, "resources");
                JSONObject resSongs = resObj instanceof JSONObject && ci((JSONObject) resObj, "songs") instanceof JSONObject
                        ? (JSONObject) ci((JSONObject) resObj, "songs") : null;
                if (songs == null || resSongs == null) continue;
                String bestId = null;
                int bestSc = -1;
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject s = songs.optJSONObject(i);
                    String sid = s == null ? "" : s.optString("id", "").trim();
                    JSONObject resSong = sid.isEmpty() ? null : resSongs.optJSONObject(sid);
                    JSONObject attr = resSong == null ? null : resSong.optJSONObject("attributes");
                    if (attr == null) continue;
                    String cname = ciStr(attr, "name");
                    String cart = ciStr(attr, "artistName");
                    double cdur = Double.parseDouble(ciStr(attr, "durationInMillis").isEmpty() ? "0" : ciStr(attr, "durationInMillis")) / 1000.0;
                    if (titlesMatch(cname, t, false) && artistsMatch(cart, a) && durMatch(cdur, m.dur)) {
                        int sc = candScore(cname, cart, cdur, t, a, m.dur);
                        if (sc > bestSc) {
                            bestSc = sc;
                            bestId = sid;
                        }
                    }
                }
                if (bestId != null) {
                    found = bestId;
                    break;
                }
            } catch (Exception ignored) {
            }
        }
        synchronized (APPLE_LOCK) {
            if (appleIdsCache.size() >= 64) appleIdsCache.clear();
            if (found != null || FAIL_COUNT.get()[0] == before) appleIdsCache.put(key, found);
        }
        return found;
    }

    private static HttpRes appleSearch(String token, String query) {
        String url = "https://amp-api.music.apple.com/v1/catalog/us/search?term=" + enc(query)
                + "&types=songs&limit=25&l=en-US&platform=web&format%5Bresources%5D=map&include%5Bsongs%5D=artists&extend=artistUrl";
        HashMap<String, String> hdr = new HashMap<>();
        hdr.put("Authorization", "Bearer " + token);
        hdr.put("Origin", "https://music.apple.com");
        hdr.put("Referer", "https://music.apple.com/");
        hdr.put("Accept", "application/json");
        hdr.put("Accept-Language", "en-US,en;q=0.5");
        hdr.put("x-apple-renewal", "true");
        return httpEx(url, 15000, "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:95.0) Gecko/20100101 Firefox/95.0", hdr);
    }

    private static String pZarzLrc(Meta m) {
        String sid = appleSongId(m);
        if (sid == null) return null;
        HttpRes r = httpEx("https://api.zarz.moe/apple-music/lyrics?id=" + enc(sid) + "&v=1", 18000, CURL_UA,
                Collections.singletonMap("Accept", "application/json"));
        return r.status == 200 && r.body != null ? applePayloadToLrc(r.body, true) : null;
    }

    private static String pApple(Meta m) {
        String sid = appleSongId(m);
        if (sid == null) return null;
        HttpRes r = httpEx("https://lyrics.paxsenix.org/apple-music/lyrics?id=" + enc(sid), 15000, CURL_UA,
                Collections.singletonMap("Accept", "application/json"));
        return r.status == 200 && r.body != null ? applePayloadToLrc(r.body, false) : null;
    }

    private static Map<String, String> qqHeaders() {
        HashMap<String, String> h = new HashMap<>();
        h.put("Accept", "application/json");
        h.put("Referer", "https://y.qq.com/");
        return h;
    }

    private static Double qqDuration(String mid) {
        Object d = jsonGet("https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?format=json&songmid=" + enc(mid),
                8000, BROWSER_UA, qqHeaders());
        if (!(d instanceof JSONObject) || !"0".equals(ciStr((JSONObject) d, "code"))) return null;
        Object dataObj = ci((JSONObject) d, "data");
        if (!(dataObj instanceof JSONArray) || ((JSONArray) dataObj).length() == 0) return null;
        JSONObject first = ((JSONArray) dataObj).optJSONObject(0);
        if (first == null) return null;
        try {
            double iv = Double.parseDouble(ciStr(first, "interval"));
            return iv > 0 ? iv : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static String pQqMusic(Meta m) {
        Map<String, String> hdr = qqHeaders();
        for (String[] tryPair : metaTries(m, false)) {
            String a = tryPair[0], t = tryPair[1];
            String qstr = (t + " " + a).trim();
            if (qstr.isEmpty()) continue;
            Object d = jsonGet("https://c.y.qq.com/splcloud/fcgi-bin/smartbox_new.fcg?format=json&key=" + enc(qstr), 8000, BROWSER_UA, hdr);
            if (!(d instanceof JSONObject) || !"0".equals(ciStr((JSONObject) d, "code"))) continue;
            Object dataObj = ci((JSONObject) d, "data");
            Object songObj = dataObj instanceof JSONObject ? ci((JSONObject) dataObj, "song") : null;
            Object itemsObj = songObj instanceof JSONObject ? ci((JSONObject) songObj, "itemlist") : null;
            if (!(itemsObj instanceof JSONArray)) continue;
            JSONArray items = (JSONArray) itemsObj;
            ArrayList<JSONObject> cands = new ArrayList<>();
            ArrayList<Integer> scores = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject s = items.optJSONObject(i);
                if (s == null) continue;
                String mid = ciStr(s, "mid").trim();
                String name = ciStr(s, "name");
                String singer = ciStr(s, "singer").replace("/", ", ");
                if (!mid.isEmpty() && titlesMatch(name, t, false) && artistsMatch(singer, a)) {
                    cands.add(s);
                    scores.add(candScore(name, singer, 0.0, t, a, m.dur));
                }
            }
            ArrayList<Integer> order = new ArrayList<>();
            for (int i = 0; i < cands.size(); i++) order.add(i);
            Collections.sort(order, (i1, i2) -> Integer.compare(scores.get(i2), scores.get(i1)));
            JSONObject sel = null;
            for (int k = 0; k < Math.min(3, order.size()); k++) {
                JSONObject s = cands.get(order.get(k));
                Double dur = qqDuration(ciStr(s, "mid").trim());
                if (dur != null && !durMatch(dur, m.dur)) continue;
                sel = s;
                break;
            }
            if (sel == null) continue;
            String lyUrl = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&songmid="
                    + enc(ciStr(sel, "mid")) + "&songid=" + enc(ciStr(sel, "id"));
            Object ly = jsonGet(lyUrl, 8000, BROWSER_UA, hdr);
            if (!(ly instanceof JSONObject) || !"0".equals(ciStr((JSONObject) ly, "code"))) continue;
            String raw = ciStr((JSONObject) ly, "lyric").trim();
            if (raw.isEmpty()) continue;
            if (!raw.startsWith("[")) {
                try {
                    raw = new String(Base64.decode(raw.replaceAll("[\\r\\n]+", ""), Base64.DEFAULT), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    continue;
                }
            }
            if (raw.indexOf('&') >= 0) raw = unescapeHtml(raw);
            String res = cleanSyncedLrc(raw);
            if (res != null) return res;
        }
        return null;
    }

    private static String pMusixmatch(Meta m) {
        if (m.artist.isEmpty()) return null;
        for (String[] tp : metaTries(m, false)) {
            if (tp[0].isEmpty() || tp[1].isEmpty()) continue;
            String url = "https://lyrics.paxsenix.org/musixmatch/lyrics?t=" + enc(tp[1]) + "&a=" + enc(tp[0])
                    + "&type=word&format=lrc" + (m.dur > 0 ? "&d=" + Math.round(m.dur) : "");
            HttpRes r = httpEx(url, 12000, CURL_UA, Collections.singletonMap("Accept", "application/json"));
            if (r.status != 200 || r.body == null) continue;
            String s = r.body.trim();
            if (s.isEmpty() || proxyErr(s)) continue;
            String txt;
            try {
                Object j = new JSONTokener(s).nextValue();
                txt = j instanceof String ? (String) j : null;
            } catch (Exception e) {
                txt = s.startsWith("{") ? null : s;
            }
            if (txt != null) {
                String res = cleanSyncedLrc(txt);
                if (res != null) return res;
            }
        }
        return null;
    }

    private static String pSpotify(Meta m) {
        Map<String, String> hdr = Collections.singletonMap("Accept", "application/json");
        for (String[] tp : metaTries(m, true)) {
            String qstr = (tp[1] + " " + tp[0]).trim();
            if (qstr.isEmpty()) continue;
            HttpRes r = httpEx("https://lyrics.paxsenix.org/spotify/search?q=" + enc(qstr), 10000, CURL_UA, hdr);
            if (r.status != 200 || r.body == null || proxyErr(r.body)) continue;
            try {
                JSONArray songs = new JSONArray(stripBom(r.body));
                JSONObject sel = null;
                int bestSc = -1;
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject s = songs.optJSONObject(i);
                    if (s == null) continue;
                    String tid = ciStr(s, "trackId").trim();
                    String name = ciStr(s, "name");
                    String art = ciStr(s, "artistName");
                    double dur = clockSec(ci(s, "duration"));
                    if (!tid.isEmpty() && titlesMatch(name, tp[1], false) && artistsMatch(art, tp[0]) && durMatch(dur, m.dur)) {
                        int sc = candScore(name, art, dur, tp[1], tp[0], m.dur);
                        if (sc > bestSc) {
                            bestSc = sc;
                            sel = s;
                        }
                    }
                }
                if (sel == null) continue;
                HttpRes r2 = httpEx("https://lyrics.paxsenix.org/spotify/lyrics?id=" + enc(ciStr(sel, "trackId").trim()), 12000, CURL_UA, hdr);
                if (r2.status == 200 && r2.body != null) {
                    String res = proxyToLrc(r2.body);
                    if (res != null) return res;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String pNetease(Meta m) {
        HashMap<String, String> hdr = new HashMap<>();
        hdr.put("Accept", "application/json");
        hdr.put("Accept-Language", "en-US,en;q=0.9");
        hdr.put("Cache-Control", "max-age=0");
        for (String[] tp : metaTries(m, true)) {
            String qstr = (tp[1] + " " + tp[0]).trim();
            if (qstr.isEmpty()) continue;
            Object d = jsonGet("https://lyrics.paxsenix.org/netease/search?q=" + enc(qstr), 10000, CURL_UA, hdr);
            if (!(d instanceof JSONObject)) continue;
            String code = ciStr((JSONObject) d, "code");
            if (!code.isEmpty() && !"0".equals(code) && !"200".equals(code)) continue;
            Object resObj = ci((JSONObject) d, "result");
            Object songsObj = resObj instanceof JSONObject ? ci((JSONObject) resObj, "songs") : null;
            if (!(songsObj instanceof JSONArray)) continue;
            JSONArray songs = (JSONArray) songsObj;
            JSONObject sel = null;
            int bestSc = -1;
            for (int i = 0; i < songs.length(); i++) {
                JSONObject s = songs.optJSONObject(i);
                if (s == null || ci(s, "id") == null) continue;
                String name = ciStr(s, "name");
                String art = neteaseArtists(s);
                if (titlesMatch(name, tp[1], false) && artistsMatch(art, tp[0])) {
                    int sc = candScore(name, art, 0.0, tp[1], tp[0], m.dur);
                    if (sc > bestSc) {
                        bestSc = sc;
                        sel = s;
                    }
                }
            }
            if (sel == null) continue;
            Object ly = jsonGet("https://lyrics.paxsenix.org/netease/lyrics?id=" + enc(ciStr(sel, "id")), 10000, CURL_UA, hdr);
            if (ly instanceof JSONObject) {
                Object lrcObj = ci((JSONObject) ly, "lrc");
                if (lrcObj instanceof JSONObject) {
                    String res = cleanSyncedLrc(ciStr((JSONObject) lrcObj, "lyric"));
                    if (res != null) return res;
                }
            }
        }
        return null;
    }

    private static String neteaseArtists(JSONObject s) {
        Object a = ci(s, "artists");
        if (!(a instanceof JSONArray)) return "";
        JSONArray arr = (JSONArray) a;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject x = arr.optJSONObject(i);
            String n = x == null ? "" : x.optString("name", "").trim();
            if (!n.isEmpty()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(n);
            }
        }
        return sb.toString();
    }

    private static String pDeezer(Meta m) {
        Map<String, String> hdr = Collections.singletonMap("Accept", "application/json");
        for (String[] tp : metaTries(m, false)) {
            String qstr = tp[0].isEmpty() ? tp[1] : (tp[0] + " " + tp[1]).trim();
            if (qstr.isEmpty()) continue;
            Object d = jsonGet("https://api.deezer.com/search?q=" + enc(qstr) + "&limit=10", 8000, CURL_UA, hdr);
            if (!(d instanceof JSONObject)) continue;
            JSONArray items = ((JSONObject) d).optJSONArray("data");
            if (items == null) continue;
            JSONObject sel = null;
            int bestSc = -1;
            for (int i = 0; i < items.length(); i++) {
                JSONObject s = items.optJSONObject(i);
                if (s == null || s.isNull("id")) continue;
                String name = s.optString("title", "");
                JSONObject artObj = s.optJSONObject("artist");
                String art = artObj != null ? artObj.optString("name", "") : "";
                double dur = s.optDouble("duration", 0.0);
                if (titlesMatch(name, tp[1], false) && artistsMatch(art, tp[0]) && durMatch(dur, m.dur)) {
                    int sc = candScore(name, art, dur, tp[1], tp[0], m.dur);
                    if (sc > bestSc) {
                        bestSc = sc;
                        sel = s;
                    }
                }
            }
            if (sel == null) continue;
            HttpRes r = httpEx("https://lyrics.paxsenix.org/deezer/lyrics?id=" + enc(sel.optString("id")), 12000, CURL_UA, hdr);
            if (r.status == 200 && r.body != null) {
                String res = proxyToLrc(r.body);
                if (res != null) return res;
            }
        }
        return null;
    }

    private static String pYouTube(Meta m) {
        Map<String, String> hdr = Collections.singletonMap("Accept", "application/json");
        for (String[] tp : metaTries(m, true)) {
            String qstr = (tp[1] + " " + tp[0]).trim();
            if (qstr.isEmpty()) continue;
            HttpRes r = httpEx("https://lyrics.paxsenix.org/youtube/search?q=" + enc(qstr), 10000, CURL_UA, hdr);
            if (r.status != 200 || r.body == null || proxyErr(r.body)) continue;
            try {
                JSONArray songs = new JSONArray(stripBom(r.body));
                JSONObject sel = null;
                int bestSc = -1;
                for (int i = 0; i < songs.length(); i++) {
                    JSONObject s = songs.optJSONObject(i);
                    if (s == null) continue;
                    String vid = ciStr(s, "videoId").trim();
                    String name = ciStr(s, "title");
                    String author = ciStr(s, "author");
                    double dur = clockSec(ci(s, "duration"));
                    if (!vid.isEmpty() && titlesMatch(name, tp[1], true)
                            && (artistsMatch(author, tp[0]) || artistInTitle(name, tp[0]))
                            && durMatch(dur, m.dur)) {
                        int sc = candScore(name, author, dur, tp[1], tp[0], m.dur);
                        if (sc > bestSc) {
                            bestSc = sc;
                            sel = s;
                        }
                    }
                }
                if (sel == null) continue;
                HttpRes r2 = httpEx("https://lyrics.paxsenix.org/youtube/lyrics?id=" + enc(ciStr(sel, "videoId").trim()), 12000, CURL_UA, hdr);
                if (r2.status == 200 && r2.body != null) {
                    String res = proxyToLrc(r2.body);
                    if (res != null) return res;
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String pGenius(Meta m) {
        String nob = BRACKETED.matcher(m.title).replaceAll(" ").replaceAll("[^\\w\\s]", " ").replaceAll("\\s+", " ").trim();
        ArrayList<String[]> tries = new ArrayList<>();
        tries.add(new String[]{(m.artist + " " + m.title).trim(), m.title});
        if (!nob.isEmpty() && !nob.equals(m.title)) {
            tries.add(new String[]{(m.artist + " " + nob).trim(), nob});
        }
        if (!m.artist.isEmpty()) tries.add(new String[]{nob.isEmpty() ? m.title : nob, nob.isEmpty() ? m.title : nob});

        String url = null;
        for (String[] tr : tries) {
            if (tr[0].isEmpty()) continue;
            url = geniusSearch(tr[0], tr[1], m.artist);
            if (url != null) break;
        }
        if (url == null) return null;
        String page = http(url, 10000, "BitChord", null);
        if (page == null) return null;
        String extracted = extractGeniusText(page)
                .replace('\u00A0', ' ').replace("\u200B", " ").replace("\uFEFF", " ");
        extracted = extracted.replaceAll("(?i)\\d*You might also like", "");
        extracted = extracted.trim().replaceAll("(?i)\\d*Embed\\s*$", "");
        ArrayList<String> res = new ArrayList<>();
        boolean gap = false;
        for (String x : extracted.split("\n")) {
            String l = x.trim();
            if (l.isEmpty()) {
                if (!res.isEmpty() && !gap) {
                    res.add("");
                    gap = true;
                }
            } else {
                res.add(l);
                gap = false;
            }
        }
        while (!res.isEmpty() && res.get(res.size() - 1).isEmpty()) res.remove(res.size() - 1);
        return res.isEmpty() ? null : PLAIN_PREFIX + String.join("\n", res);
    }

    private static String geniusSearch(String query, String title, String artist) {
        Object d = jsonGet("https://genius.com/api/search/multi?q=" + encPlus(query), 8000, "BitChord", null);
        if (!(d instanceof JSONObject)) return null;
        JSONObject resp = ((JSONObject) d).optJSONObject("response");
        JSONArray secs = resp == null ? null : resp.optJSONArray("sections");
        if (secs == null) return null;
        String nt = norm(title);
        Set<String> wa = artists(artist);
        String best = null;
        int bs = 0;
        for (int i = 0; i < secs.length(); i++) {
            JSONObject sec = secs.optJSONObject(i);
            if (sec == null || !"song".equals(sec.optString("type"))) continue;
            JSONArray hits = sec.optJSONArray("hits");
            if (hits == null) continue;
            for (int j = 0; j < hits.length(); j++) {
                JSONObject r = hits.optJSONObject(j) != null ? hits.optJSONObject(j).optJSONObject("result") : null;
                if (r == null) continue;
                String ti = norm(r.optString("title", "")), ar = r.optString("artist_names", "");
                if (ti.isEmpty() || nt.isEmpty() || !(ti.equals(nt) || nt.contains(ti) || ti.contains(nt))) continue;
                boolean am = false;
                String nar = norm(ar);
                Set<String> candArts = artists(ar);
                for (String a : wa) {
                    if (candArts.contains(a) || (!a.isEmpty() && nar.contains(a))) {
                        am = true;
                        break;
                    }
                }
                if (!wa.isEmpty() && !am) continue;
                int sc = (ti.equals(nt) ? 50 : 25) + (am ? 40 : 0);
                String path = r.optString("path", "").toLowerCase(Locale.ROOT);
                if (path.contains("translation") && !nt.contains("translation")) sc -= 30;
                if (path.matches(".*(türkçe|polskie-tlumaczenie|tracklist|album-art).*")) sc -= 45;
                String url = r.optString("url", "");
                if (sc > bs && !url.isEmpty()) {
                    bs = sc;
                    best = url;
                }
            }
        }
        return best;
    }

    private static String extractGeniusText(String page) {
        StringBuilder out = new StringBuilder();
        Matcher dm = GENIUS_DIV_RE.matcher(page);
        while (dm.find()) {
            int pos = dm.end();
            int depth = 1;
            int n = page.length();
            while (pos < n && depth > 0) {
                int open = page.indexOf("<div", pos);
                int close = page.indexOf("</div>", pos);
                if (close < 0) {
                    pos = n;
                    break;
                }
                if (open >= 0 && open < close) {
                    depth++;
                    pos = open + 4;
                } else {
                    depth--;
                    if (depth == 0) {
                        String inner = page.substring(dm.end(), close);
                        inner = inner.replaceAll("(?is)<(script|style|button)[^>]*>.*?</\\1>", "");
                        inner = inner.replaceAll("(?is)<br\\s*/?>", "\n");
                        inner = Html.fromHtml(inner, Html.FROM_HTML_MODE_LEGACY).toString();
                        out.append(inner).append('\n');
                    }
                    pos = close + 6;
                }
            }
        }
        return out.toString();
    }
}
