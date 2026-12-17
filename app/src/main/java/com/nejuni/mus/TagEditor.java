package com.nejuni.mus;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure zero-dependency binary audio tag writer over Android SAF URIs.
 * Embeds lyrics into MP3 (ID3v2 USLT), FLAC (VorbisComment LYRICS), M4A/MP4/M4B (©lyr atom),
 * WAV (RIFF id3 chunk), DSF (ID3 trailer), and OGG/Opus (comment header + CRC),
 * removing any previous lyrics first, matching rc-dsd.pyw embed_mutagen().
 */
final class TagEditor {
    static final class WriteResult {
        final boolean ok;
        final boolean permissionError;
        final String message;

        WriteResult(boolean ok, boolean permissionError, String message) {
            this.ok = ok;
            this.permissionError = permissionError;
            this.message = message;
        }
    }

    private TagEditor() {
    }

    static WriteResult embedLyrics(Context ctx, String uriString, String extHint, String lyricsText) {
        if (ctx == null || uriString == null || uriString.isEmpty()) {
            return new WriteResult(false, false, "Missing track URI");
        }
        Uri uri = Uri.parse(uriString);
        ContentResolver cr = ctx.getContentResolver();

        File tmpSrc = null;
        File tmpDst = null;
        try {
            tmpSrc = File.createTempFile("tag_in_", ".tmp", ctx.getCacheDir());
            try (ParcelFileDescriptor pfdIn = cr.openFileDescriptor(uri, "r")) {
                if (pfdIn == null) return new WriteResult(false, false, "Cannot open file for reading");
                copyFdToFile(pfdIn, tmpSrc);
            }

            String ext = extHint == null ? "" : extHint.trim().toLowerCase(Locale.ROOT);
            tmpDst = File.createTempFile("tag_out_", ".tmp", ctx.getCacheDir());

            String clean = lyricsText == null ? "" : lyricsText.replace("\r\n", "\n").replace('\r', '\n');
            byte[] head = readHead(tmpSrc, 16);

            boolean patched = false;
            if (isMp3(ext, head)) {
                patched = patchMp3(tmpSrc, tmpDst, clean);
            } else if (isFlac(ext, head)) {
                patched = patchFlac(tmpSrc, tmpDst, clean);
            } else if (isMp4(ext, head)) {
                patched = patchMp4(tmpSrc, tmpDst, clean);
            } else if (isWav(ext, head)) {
                patched = patchWav(tmpSrc, tmpDst, clean);
            } else if (isDsf(ext, head)) {
                patched = patchDsf(tmpSrc, tmpDst, clean);
            } else if (isOgg(ext, head)) {
                patched = patchOgg(tmpSrc, tmpDst, clean);
            } else {
                return new WriteResult(false, false, "Unsupported audio format for tag embedding: " + ext);
            }

            if (!patched || tmpDst.length() == 0) {
                return new WriteResult(false, false, "Could not update tags in " + (ext.isEmpty() ? "audio file" : ext));
            }

            try (ParcelFileDescriptor pfdOut = cr.openFileDescriptor(uri, "rw")) {
                if (pfdOut == null) {
                    return new WriteResult(false, true, "No write access to this file");
                }
                copyFileToFd(tmpDst, pfdOut);
            } catch (SecurityException se) {
                return new WriteResult(false, true, "Write permission denied by folder provider");
            } catch (Exception e) {
                // Retry with "wt" truncate mode if provider rejects "rw"
                try (ParcelFileDescriptor pfdOut = cr.openFileDescriptor(uri, "wt")) {
                    if (pfdOut == null) return new WriteResult(false, true, "No write access to this file");
                    copyFileToFd(tmpDst, pfdOut);
                } catch (SecurityException se2) {
                    return new WriteResult(false, true, "Write permission denied by folder provider");
                }
            }

            Lyrics.invalidate(uriString);
            return new WriteResult(true, false, "Embedded into audio file");
        } catch (SecurityException se) {
            return new WriteResult(false, true, "Folder needs write permission");
        } catch (Exception e) {
            String msg = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            return new WriteResult(false, false, msg);
        } finally {
            if (tmpSrc != null) tmpSrc.delete();
            if (tmpDst != null) tmpDst.delete();
        }
    }

    // ------------------------------------------------------------------ Format detection

    private static boolean isMp3(String ext, byte[] h) {
        return "mp3".equals(ext) || (h.length >= 3 && h[0] == 'I' && h[1] == 'D' && h[2] == '3'
                && !"wav".equals(ext) && !"dsf".equals(ext) && !"dff".equals(ext));
    }

    private static boolean isFlac(String ext, byte[] h) {
        return "flac".equals(ext) || (h.length >= 4 && h[0] == 'f' && h[1] == 'L' && h[2] == 'a' && h[3] == 'C');
    }

    private static boolean isMp4(String ext, byte[] h) {
        return "m4a".equals(ext) || "mp4".equals(ext) || "m4b".equals(ext)
                || (h.length >= 8 && h[4] == 'f' && h[5] == 't' && h[6] == 'y' && h[7] == 'p');
    }

    private static boolean isWav(String ext, byte[] h) {
        return "wav".equals(ext) || (h.length >= 12 && h[0] == 'R' && h[1] == 'I' && h[2] == 'F' && h[3] == 'F'
                && h[8] == 'W' && h[9] == 'A' && h[10] == 'V' && h[11] == 'E');
    }

    private static boolean isDsf(String ext, byte[] h) {
        return "dsf".equals(ext) || (h.length >= 4 && h[0] == 'D' && h[1] == 'S' && h[2] == 'D' && h[3] == ' ');
    }

    private static boolean isOgg(String ext, byte[] h) {
        return "ogg".equals(ext) || "opus".equals(ext) || "oga".equals(ext)
                || (h.length >= 4 && h[0] == 'O' && h[1] == 'g' && h[2] == 'g' && h[3] == 'S');
    }

    // ------------------------------------------------------------------ MP3 (ID3v2)

    private static boolean patchMp3(File src, File dst, String lyrics) throws IOException {
        byte[] head = readHead(src, 10);
        long audioStart = 0;
        byte[] newTag;
        if (head.length == 10 && head[0] == 'I' && head[1] == 'D' && head[2] == '3') {
            int ver = head[3] & 0xFF;
            int flags = head[5] & 0xFF;
            int tagSize = syncsafeInt(head, 6);
            audioStart = 10L + tagSize;
            if ((flags & 0x10) != 0) audioStart += 10L; // footer
            byte[] existingTag = readSlice(src, 0, (int) Math.min(audioStart, 32 << 20));
            newTag = rebuildId3Tag(existingTag, ver, lyrics, true);
        } else {
            newTag = buildId3Tag(3, Collections.<byte[]>emptyList(), lyrics, 512);
        }

        try (FileOutputStream fos = new FileOutputStream(dst); FileInputStream fis = new FileInputStream(src)) {
            fos.write(newTag);
            copyStreamTail(fis, fos, audioStart);
        }
        return true;
    }

    private static byte[] rebuildId3Tag(byte[] oldTag, int origVer, String lyrics, boolean withPadding) throws IOException {
        ArrayList<byte[]> keptFrames = new ArrayList<>();
        int targetVer = origVer == 4 ? 4 : 3;
        if (oldTag != null && oldTag.length >= 10 && oldTag[0] == 'I' && oldTag[1] == 'D' && oldTag[2] == '3') {
            int ver = oldTag[3] & 0xFF;
            int flags = oldTag[5] & 0xFF;
            int size = syncsafeInt(oldTag, 6);
            int pos = 10;
            int end = Math.min(oldTag.length, 10 + size);
            if ((flags & 0x40) != 0 && pos + 4 <= end) { // extended header
                int extSz = ver == 4 ? syncsafeInt(oldTag, pos) : beInt(oldTag, pos);
                pos += Math.max(4, ver == 4 ? extSz : extSz + 4);
            }
            if (ver == 3 || ver == 4) {
                while (pos + 10 <= end) {
                    if (oldTag[pos] == 0) break; // padding
                    String id = new String(oldTag, pos, 4, StandardCharsets.ISO_8859_1);
                    int fSize = ver == 4 ? syncsafeInt(oldTag, pos + 4) : beInt(oldTag, pos + 4);
                    if (fSize <= 0 || pos + 10 + fSize > end) break;
                    int fFlags = ((oldTag[pos + 8] & 0xFF) << 8) | (oldTag[pos + 9] & 0xFF);
                    boolean keep = !"USLT".equals(id) && !"SYLT".equals(id);
                    if (keep && "TXXX".equals(id)) {
                        String desc = readId3TxxxDesc(oldTag, pos + 10, fSize);
                        if ("LYRICS".equalsIgnoreCase(desc) || "SYNCEDLYRICS".equalsIgnoreCase(desc)
                                || "UNSYNCEDLYRICS".equalsIgnoreCase(desc)) {
                            keep = false;
                        }
                    }
                    if (keep) {
                        byte[] rawFrame = Arrays.copyOfRange(oldTag, pos, pos + 10 + fSize);
                        if (ver != targetVer) {
                            // Normalize frame size encoding if version changed
                            writeIntForVer(rawFrame, 4, fSize, targetVer == 4);
                        }
                        if ((fFlags & 0x80) == 0) keptFrames.add(rawFrame);
                    }
                    pos += 10 + fSize;
                }
            }
        }
        return buildId3Tag(targetVer, keptFrames, lyrics, withPadding ? 256 : 0);
    }

    private static byte[] buildId3Tag(int ver, List<byte[]> keptFrames, String lyrics, int padBytes) throws IOException {
        ByteArrayOutputStream frames = new ByteArrayOutputStream();
        for (byte[] f : keptFrames) frames.write(f);
        byte[] uslt = buildUsltFrame(ver, lyrics);
        frames.write(uslt);
        if (padBytes > 0) frames.write(new byte[padBytes]);
        byte[] body = frames.toByteArray();

        ByteArrayOutputStream out = new ByteArrayOutputStream(10 + body.length);
        out.write('I');
        out.write('D');
        out.write('3');
        out.write(ver);
        out.write(0);
        out.write(0);
        out.write((body.length >> 21) & 0x7F);
        out.write((body.length >> 14) & 0x7F);
        out.write((body.length >> 7) & 0x7F);
        out.write(body.length & 0x7F);
        out.write(body);
        return out.toByteArray();
    }

    private static byte[] buildUsltFrame(int ver, String lyrics) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        if (ver == 4) {
            payload.write(3); // UTF-8
            payload.write('e');
            payload.write('n');
            payload.write('g');
            payload.write(0); // empty description NUL
            payload.write(lyrics.getBytes(StandardCharsets.UTF_8));
        } else {
            // ID3v2.3: UTF-16LE with BOM
            payload.write(1);
            payload.write('e');
            payload.write('n');
            payload.write('g');
            payload.write(0xFF);
            payload.write(0xFE);
            payload.write(0);
            payload.write(0); // empty desc NUL
            payload.write(0xFF);
            payload.write(0xFE);
            payload.write(lyrics.getBytes(StandardCharsets.UTF_16LE));
        }
        byte[] p = payload.toByteArray();
        ByteArrayOutputStream f = new ByteArrayOutputStream(10 + p.length);
        f.write("USLT".getBytes(StandardCharsets.ISO_8859_1));
        byte[] sz = new byte[4];
        writeIntForVer(sz, 0, p.length, ver == 4);
        f.write(sz);
        f.write(0);
        f.write(0);
        f.write(p);
        return f.toByteArray();
    }

    private static String readId3TxxxDesc(byte[] buf, int off, int len) {
        if (len < 2) return "";
        int enc = buf[off] & 0xFF;
        int start = off + 1;
        int end = off + len;
        if (enc == 1 || enc == 2) {
            int i = start;
            while (i + 1 < end && (buf[i] != 0 || buf[i + 1] != 0)) i += 2;
            Charset cs = enc == 1 ? StandardCharsets.UTF_16 : StandardCharsets.UTF_16BE;
            return new String(buf, start, Math.max(0, i - start), cs);
        } else {
            int i = start;
            while (i < end && buf[i] != 0) i++;
            return new String(buf, start, Math.max(0, i - start),
                    enc == 3 ? StandardCharsets.UTF_8 : StandardCharsets.ISO_8859_1);
        }
    }

    // ------------------------------------------------------------------ WAV (RIFF id3 chunk)

    private static boolean patchWav(File src, File dst, String lyrics) throws IOException {
        byte[] all = readAll(src);
        if (all.length < 12) return false;
        ByteArrayOutputStream out = new ByteArrayOutputStream(all.length + 2048);
        out.write(all, 0, 12);
        byte[] oldId3 = null;
        int pos = 12;
        while (pos + 8 <= all.length) {
            String cid = new String(all, pos, 4, StandardCharsets.ISO_8859_1);
            int csz = leInt(all, pos + 4);
            if (csz < 0 || pos + 8L + csz > all.length) break;
            int step = 8 + csz + (csz & 1);
            if ("id3 ".equalsIgnoreCase(cid)) {
                oldId3 = Arrays.copyOfRange(all, pos + 8, pos + 8 + csz);
            } else {
                out.write(all, pos, Math.min(step, all.length - pos));
            }
            pos += step;
        }
        int ver = (oldId3 != null && oldId3.length >= 4 && oldId3[3] == 4) ? 4 : 3;
        byte[] newId3 = rebuildId3Tag(oldId3, ver, lyrics, false);
        out.write("id3 ".getBytes(StandardCharsets.ISO_8859_1));
        out.write(leBytes(newId3.length));
        out.write(newId3);
        if ((newId3.length & 1) != 0) out.write(0);

        byte[] res = out.toByteArray();
        byte[] riffSize = leBytes(res.length - 8);
        System.arraycopy(riffSize, 0, res, 4, 4);
        writeAll(dst, res);
        return true;
    }

    // ------------------------------------------------------------------ DSF (ID3 trailer)

    private static boolean patchDsf(File src, File dst, String lyrics) throws IOException {
        byte[] hdr = readHead(src, 28);
        if (hdr.length < 28) return false;
        long totalLen = src.length();
        long metaOff = leLong(hdr, 20);
        long audioEnd = (metaOff >= 28 && metaOff < totalLen) ? metaOff : totalLen;
        byte[] oldId3 = metaOff >= 28 && metaOff < totalLen
                ? readSlice(src, (int) metaOff, (int) Math.min(totalLen - metaOff, 16 << 20)) : null;
        int ver = (oldId3 != null && oldId3.length >= 4 && oldId3[3] == 4) ? 4 : 3;
        byte[] newId3 = rebuildId3Tag(oldId3, ver, lyrics, false);

        try (FileInputStream fis = new FileInputStream(src); FileOutputStream fos = new FileOutputStream(dst)) {
            copyStreamCount(fis, fos, audioEnd);
            fos.write(newId3);
        }
        long newTotal = audioEnd + newId3.length;
        try (FileChannel ch = FileChannel.open(dst.toPath(),
                java.nio.file.StandardOpenOption.READ, java.nio.file.StandardOpenOption.WRITE)) {
            ByteBuffer bb = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
            bb.putLong(newTotal);
            bb.putLong(audioEnd);
            bb.flip();
            ch.position(12);
            while (bb.hasRemaining()) ch.write(bb);
        }
        return true;
    }

    // ------------------------------------------------------------------ FLAC (VorbisComment)

    private static boolean patchFlac(File src, File dst, String lyrics) throws IOException {
        try (FileInputStream fis = new FileInputStream(src)) {
            byte[] magic = new byte[4];
            if (fis.read(magic) != 4 || magic[0] != 'f' || magic[1] != 'L' || magic[2] != 'a' || magic[3] != 'C') {
                return false;
            }
            ArrayList<byte[]> keptBlocks = new ArrayList<>();
            ArrayList<Integer> keptTypes = new ArrayList<>();
            byte[] oldVc = null;

            boolean last = false;
            long metaEnd = 4;
            while (!last) {
                byte[] bh = new byte[4];
                if (fis.read(bh) != 4) return false;
                int b0 = bh[0] & 0xFF;
                last = (b0 & 0x80) != 0;
                int type = b0 & 0x7F;
                int sz = ((bh[1] & 0xFF) << 16) | ((bh[2] & 0xFF) << 8) | (bh[3] & 0xFF);
                byte[] body = new byte[sz];
                if (!readFully(fis, body)) return false;
                metaEnd += 4 + sz;
                if (type == 4) {
                    oldVc = body;
                } else if (type != 1) { // strip PADDING and old VORBIS_COMMENT
                    keptTypes.add(type);
                    keptBlocks.add(body);
                }
            }

            byte[] newVc = buildVorbisComment(oldVc, lyrics);
            keptTypes.add(4);
            keptBlocks.add(newVc);
            keptTypes.add(1);
            keptBlocks.add(new byte[256]); // padding

            try (FileOutputStream fos = new FileOutputStream(dst)) {
                fos.write(magic);
                for (int i = 0; i < keptBlocks.size(); i++) {
                    boolean isLast = (i == keptBlocks.size() - 1);
                    byte[] body = keptBlocks.get(i);
                    int type = keptTypes.get(i);
                    fos.write((isLast ? 0x80 : 0) | (type & 0x7F));
                    fos.write((body.length >> 16) & 0xFF);
                    fos.write((body.length >> 8) & 0xFF);
                    fos.write(body.length & 0xFF);
                    fos.write(body);
                }
                byte[] buf = new byte[32768];
                int n;
                while ((n = fis.read(buf)) >= 0) fos.write(buf, 0, n);
            }
        }
        return true;
    }

    private static byte[] buildVorbisComment(byte[] oldVc, String lyrics) throws IOException {
        String vendor = "mus";
        ArrayList<String> comments = new ArrayList<>();
        if (oldVc != null && oldVc.length >= 8) {
            int vlen = leInt(oldVc, 0);
            if (vlen >= 0 && 4 + vlen + 4 <= oldVc.length) {
                vendor = new String(oldVc, 4, vlen, StandardCharsets.UTF_8);
                int pos = 4 + vlen;
                int count = leInt(oldVc, pos);
                pos += 4;
                for (int i = 0; i < count && pos + 4 <= oldVc.length; i++) {
                    int clen = leInt(oldVc, pos);
                    pos += 4;
                    if (clen < 0 || pos + clen > oldVc.length) break;
                    String entry = new String(oldVc, pos, clen, StandardCharsets.UTF_8);
                    pos += clen;
                    int eq = entry.indexOf('=');
                    String k = eq > 0 ? entry.substring(0, eq).toUpperCase(Locale.ROOT) : "";
                    if (!"LYRICS".equals(k) && !"UNSYNCEDLYRICS".equals(k) && !"SYNCEDLYRICS".equals(k)) {
                        comments.add(entry);
                    }
                }
            }
        }
        comments.add("LYRICS=" + lyrics);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] vb = vendor.getBytes(StandardCharsets.UTF_8);
        out.write(leBytes(vb.length));
        out.write(vb);
        out.write(leBytes(comments.size()));
        for (String c : comments) {
            byte[] cb = c.getBytes(StandardCharsets.UTF_8);
            out.write(leBytes(cb.length));
            out.write(cb);
        }
        return out.toByteArray();
    }

    // ------------------------------------------------------------------ OGG / OPUS (VorbisComment packet)

    private static boolean patchOgg(File src, File dst, String lyrics) throws IOException {
        byte[] all = readAll(src);
        if (all.length < 32) return false;
        // Parse page 0 and page 1 (which contains the comment header in Vorbis & Opus)
        OggPage p0 = parseOggPage(all, 0);
        if (p0 == null) return false;
        OggPage p1 = parseOggPage(all, p0.endOffset);
        if (p1 == null || p1.body == null) return false;

        byte[] body = p1.body;
        boolean isOpus = startsWith(body, "OpusTags".getBytes(StandardCharsets.US_ASCII));
        boolean isVorbis = body.length >= 7 && body[0] == 3 && startsWithOffset(body, 1, "vorbis".getBytes(StandardCharsets.US_ASCII));
        if (!isOpus && !isVorbis) return false;

        int hdrLen = isOpus ? 8 : 7;
        byte[] oldVc = Arrays.copyOfRange(body, hdrLen, body.length);
        byte[] newVc = buildVorbisComment(oldVc, lyrics);

        ByteArrayOutputStream newBody = new ByteArrayOutputStream(hdrLen + newVc.length + 1);
        newBody.write(body, 0, hdrLen);
        newBody.write(newVc);
        if (isVorbis) newBody.write(1); // Vorbis framing bit
        byte[] commentBody = newBody.toByteArray();

        // Build new Ogg pages for commentBody (splits automatically if > 255*255 bytes)
        byte[] commentPages = buildOggPacketPages(commentBody, p1.serial, p1.seqNo);
        int extraPages = countOggPages(commentPages) - 1;

        try (FileOutputStream fos = new FileOutputStream(dst)) {
            fos.write(all, 0, p0.endOffset);
            fos.write(commentPages);
            int off = p1.endOffset;
            while (off < all.length) {
                OggPage pg = parseOggPage(all, off);
                if (pg == null) {
                    fos.write(all, off, all.length - off);
                    break;
                }
                if (extraPages == 0) {
                    fos.write(all, off, pg.endOffset - off);
                } else {
                    byte[] clone = Arrays.copyOfRange(all, off, pg.endOffset);
                    writeLeInt(clone, 18, pg.seqNo + extraPages);
                    writeLeInt(clone, 22, 0);
                    writeLeInt(clone, 22, oggCrc(clone));
                    fos.write(clone);
                }
                off = pg.endOffset;
            }
        }
        return true;
    }

    private static final class OggPage {
        int endOffset, serial, seqNo;
        byte[] body;
    }

    private static OggPage parseOggPage(byte[] d, int off) {
        if (off + 27 > d.length || d[off] != 'O' || d[off + 1] != 'g' || d[off + 2] != 'g' || d[off + 3] != 'S') {
            return null;
        }
        int segs = d[off + 26] & 0xFF;
        if (off + 27 + segs > d.length) return null;
        int bodyLen = 0;
        for (int i = 0; i < segs; i++) bodyLen += (d[off + 27 + i] & 0xFF);
        int bodyOff = off + 27 + segs;
        if (bodyOff + bodyLen > d.length) return null;
        OggPage p = new OggPage();
        p.serial = leInt(d, off + 14);
        p.seqNo = leInt(d, off + 18);
        p.endOffset = bodyOff + bodyLen;
        p.body = Arrays.copyOfRange(d, bodyOff, p.endOffset);
        return p;
    }

    private static byte[] buildOggPacketPages(byte[] packet, int serial, int firstSeq) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int maxPerPage = 250 * 255;
        int pos = 0, seq = firstSeq;
        while (pos < packet.length || pos == 0) {
            int chunk = Math.min(maxPerPage, packet.length - pos);
            boolean continued = pos > 0;
            boolean endsPacket = (pos + chunk >= packet.length);
            ArrayList<Integer> laces = new ArrayList<>();
            int rem = chunk;
            while (rem >= 255) {
                laces.add(255);
                rem -= 255;
            }
            if (endsPacket) laces.add(rem);

            byte[] page = new byte[27 + laces.size() + chunk];
            page[0] = 'O';
            page[1] = 'g';
            page[2] = 'g';
            page[3] = 'S';
            page[4] = 0;
            page[5] = continued ? (byte) 1 : (byte) 0;
            // granule = 0
            writeLeInt(page, 14, serial);
            writeLeInt(page, 18, seq++);
            page[26] = (byte) laces.size();
            for (int i = 0; i < laces.size(); i++) page[27 + i] = (byte) (int) laces.get(i);
            System.arraycopy(packet, pos, page, 27 + laces.size(), chunk);
            writeLeInt(page, 22, oggCrc(page));
            out.write(page);
            pos += chunk;
            if (chunk == 0) break;
        }
        return out.toByteArray();
    }

    private static int countOggPages(byte[] pages) {
        int c = 0, off = 0;
        while (off < pages.length) {
            OggPage p = parseOggPage(pages, off);
            if (p == null) break;
            c++;
            off = p.endOffset;
        }
        return c;
    }

    private static final int[] OGG_CRC_TABLE = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int r = i << 24;
            for (int j = 0; j < 8; j++) r = (r & 0x80000000) != 0 ? ((r << 1) ^ 0x04C11DB7) : (r << 1);
            OGG_CRC_TABLE[i] = r;
        }
    }

    private static int oggCrc(byte[] data) {
        int crc = 0;
        for (byte b : data) {
            crc = (crc << 8) ^ OGG_CRC_TABLE[((crc >>> 24) & 0xFF) ^ (b & 0xFF)];
        }
        return crc;
    }

    // ------------------------------------------------------------------ MP4 / M4A (©lyr atom)

    private static boolean patchMp4(File src, File dst, String lyrics) throws IOException {
        byte[] all = readAll(src);
        if (all.length < 16) return false;
        int moovStart = -1, moovLen = -1;
        int mdatStart = -1;
        int pos = 0;
        while (pos + 8 <= all.length) {
            int sz = beInt(all, pos);
            if (sz < 8 || pos + (long) sz > all.length) break;
            String type = new String(all, pos + 4, 4, StandardCharsets.ISO_8859_1);
            if ("moov".equals(type)) {
                moovStart = pos;
                moovLen = sz;
            } else if ("mdat".equals(type) && mdatStart < 0) {
                mdatStart = pos;
            }
            pos += sz;
        }
        if (moovStart < 0) return false;

        byte[] newMoov = rebuildMoovWithLyrics(Arrays.copyOfRange(all, moovStart, moovStart + moovLen), lyrics);
        if (newMoov == null) return false;

        int delta = newMoov.length - moovLen;
        if (delta != 0 && mdatStart > moovStart) {
            shiftMp4ChunkOffsets(newMoov, 8, newMoov.length, delta);
        }

        try (FileOutputStream fos = new FileOutputStream(dst)) {
            fos.write(all, 0, moovStart);
            fos.write(newMoov);
            fos.write(all, moovStart + moovLen, all.length - (moovStart + moovLen));
        }
        return true;
    }

    private static byte[] rebuildMoovWithLyrics(byte[] moov, String lyrics) throws IOException {
        byte[] lyrAtom = buildMp4LyrAtom(lyrics);
        byte[] udtaOld = findChildAtom(moov, 8, moov.length, "udta");
        byte[] newUdta;
        if (udtaOld == null) {
            byte[] ilst = wrapAtom("ilst", lyrAtom);
            byte[] meta = wrapMetaAtom(ilst);
            newUdta = wrapAtom("udta", meta);
        } else {
            byte[] metaOld = findChildAtom(udtaOld, 8, udtaOld.length, "meta");
            byte[] newMeta;
            if (metaOld == null) {
                byte[] ilst = wrapAtom("ilst", lyrAtom);
                newMeta = wrapMetaAtom(ilst);
            } else {
                byte[] ilstOld = findChildAtom(metaOld, 12, metaOld.length, "ilst");
                ByteArrayOutputStream newIlstBody = new ByteArrayOutputStream();
                if (ilstOld != null) {
                    int p = 8;
                    while (p + 8 <= ilstOld.length) {
                        int asz = beInt(ilstOld, p);
                        if (asz < 8 || p + asz > ilstOld.length) break;
                        boolean isLyr = (ilstOld[p + 4] & 0xFF) == 0xA9 && ilstOld[p + 5] == 'l'
                                && ilstOld[p + 6] == 'y' && ilstOld[p + 7] == 'r';
                        if (!isLyr) newIlstBody.write(ilstOld, p, asz);
                        p += asz;
                    }
                }
                newIlstBody.write(lyrAtom);
                byte[] newIlst = wrapAtom("ilst", newIlstBody.toByteArray());
                newMeta = replaceOrAddChildAtom(metaOld, 12, "ilst", newIlst);
            }
            newUdta = replaceOrAddChildAtom(udtaOld, 8, "meta", newMeta);
        }
        return replaceOrAddChildAtom(moov, 8, "udta", newUdta);
    }

    private static byte[] buildMp4LyrAtom(String lyrics) throws IOException {
        byte[] utf8 = lyrics.getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream data = new ByteArrayOutputStream(16 + utf8.length);
        data.write(beBytes(16 + utf8.length));
        data.write("data".getBytes(StandardCharsets.ISO_8859_1));
        data.write(new byte[]{0, 0, 0, 1}); // type 1 = UTF-8
        data.write(new byte[]{0, 0, 0, 0}); // locale
        data.write(utf8);
        byte[] db = data.toByteArray();

        ByteArrayOutputStream out = new ByteArrayOutputStream(8 + db.length);
        out.write(beBytes(8 + db.length));
        out.write(0xA9);
        out.write('l');
        out.write('y');
        out.write('r');
        out.write(db);
        return out.toByteArray();
    }

    private static byte[] findChildAtom(byte[] parent, int startOff, int endOff, String name) {
        int p = startOff;
        while (p + 8 <= endOff) {
            int sz = beInt(parent, p);
            if (sz < 8 || p + sz > endOff) break;
            if (name.equals(new String(parent, p + 4, 4, StandardCharsets.ISO_8859_1))) {
                return Arrays.copyOfRange(parent, p, p + sz);
            }
            p += sz;
        }
        return null;
    }

    private static byte[] replaceOrAddChildAtom(byte[] parent, int headerLen, String childName, byte[] newChild) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(parent, 0, headerLen);
        boolean replaced = false;
        int p = headerLen;
        while (p + 8 <= parent.length) {
            int sz = beInt(parent, p);
            if (sz < 8 || p + sz > parent.length) break;
            String nm = new String(parent, p + 4, 4, StandardCharsets.ISO_8859_1);
            if (childName.equals(nm)) {
                if (!replaced) {
                    out.write(newChild);
                    replaced = true;
                }
            } else {
                out.write(parent, p, sz);
            }
            p += sz;
        }
        if (!replaced) out.write(newChild);
        byte[] res = out.toByteArray();
        System.arraycopy(beBytes(res.length), 0, res, 0, 4);
        return res;
    }

    private static byte[] wrapAtom(String name, byte[] body) throws IOException {
        byte[] res = new byte[8 + body.length];
        System.arraycopy(beBytes(res.length), 0, res, 0, 4);
        System.arraycopy(name.getBytes(StandardCharsets.ISO_8859_1), 0, res, 4, 4);
        System.arraycopy(body, 0, res, 8, body.length);
        return res;
    }

    private static byte[] wrapMetaAtom(byte[] body) {
        byte[] res = new byte[12 + body.length];
        System.arraycopy(beBytes(res.length), 0, res, 0, 4);
        System.arraycopy("meta".getBytes(StandardCharsets.ISO_8859_1), 0, res, 4, 4);
        // 4 bytes version/flags = 0
        System.arraycopy(body, 0, res, 12, body.length);
        return res;
    }

    private static void shiftMp4ChunkOffsets(byte[] buf, int start, int end, int delta) {
        int p = start;
        while (p + 8 <= end) {
            int sz = beInt(buf, p);
            if (sz < 8 || p + sz > end) break;
            String nm = new String(buf, p + 4, 4, StandardCharsets.ISO_8859_1);
            if ("stco".equals(nm) && sz >= 16) {
                int count = beInt(buf, p + 12);
                for (int i = 0; i < count && p + 16 + i * 4 + 4 <= p + sz; i++) {
                    int off = p + 16 + i * 4;
                    int val = beInt(buf, off) + delta;
                    System.arraycopy(beBytes(val), 0, buf, off, 4);
                }
            } else if ("co64".equals(nm) && sz >= 16) {
                int count = beInt(buf, p + 12);
                for (int i = 0; i < count && p + 16 + i * 8 + 8 <= p + sz; i++) {
                    int off = p + 16 + i * 8;
                    long val = beLong(buf, off) + delta;
                    ByteBuffer bb = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(val);
                    System.arraycopy(bb.array(), 0, buf, off, 8);
                }
            } else if ("trak".equals(nm) || "mdia".equals(nm) || "minf".equals(nm) || "stbl".equals(nm)) {
                shiftMp4ChunkOffsets(buf, p + 8, p + sz, delta);
            }
            p += sz;
        }
    }

    // ------------------------------------------------------------------ IO & Byte helpers

    private static void copyFdToFile(ParcelFileDescriptor pfd, File dst) throws IOException {
        try (FileInputStream fis = new FileInputStream(pfd.getFileDescriptor());
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = fis.read(buf)) >= 0) fos.write(buf, 0, n);
        }
    }

    private static void copyFileToFd(File src, ParcelFileDescriptor pfd) throws IOException {
        try (FileChannel inCh = new FileInputStream(src).getChannel();
             FileChannel outCh = new FileOutputStream(pfd.getFileDescriptor()).getChannel()) {
            outCh.position(0);
            long size = inCh.size();
            long pos = 0;
            while (pos < size) {
                pos += inCh.transferTo(pos, size - pos, outCh);
            }
            outCh.truncate(size);
        }
    }

    private static void copyStreamTail(FileInputStream fis, FileOutputStream fos, long skip) throws IOException {
        long rem = skip;
        while (rem > 0) {
            long s = fis.skip(rem);
            if (s <= 0) {
                if (fis.read() < 0) break;
                rem--;
            } else {
                rem -= s;
            }
        }
        byte[] buf = new byte[65536];
        int n;
        while ((n = fis.read(buf)) >= 0) fos.write(buf, 0, n);
    }

    private static void copyStreamCount(FileInputStream fis, FileOutputStream fos, long count) throws IOException {
        byte[] buf = new byte[65536];
        long rem = count;
        while (rem > 0) {
            int n = fis.read(buf, 0, (int) Math.min(buf.length, rem));
            if (n < 0) break;
            fos.write(buf, 0, n);
            rem -= n;
        }
    }

    private static byte[] readHead(File f, int max) throws IOException {
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] b = new byte[max];
            int tot = 0;
            while (tot < max) {
                int n = fis.read(b, tot, max - tot);
                if (n < 0) break;
                tot += n;
            }
            return tot == max ? b : Arrays.copyOf(b, tot);
        }
    }

    private static byte[] readSlice(File f, int off, int len) throws IOException {
        try (FileInputStream fis = new FileInputStream(f)) {
            long rem = off;
            while (rem > 0) {
                long s = fis.skip(rem);
                if (s <= 0) break;
                rem -= s;
            }
            byte[] b = new byte[len];
            int tot = 0;
            while (tot < len) {
                int n = fis.read(b, tot, len - tot);
                if (n < 0) break;
                tot += n;
            }
            return tot == len ? b : Arrays.copyOf(b, tot);
        }
    }

    private static byte[] readAll(File f) throws IOException {
        long sz = f.length();
        if (sz > (128L << 20)) throw new IOException("File too large to rewrite safely (>128 MB)");
        return readSlice(f, 0, (int) sz);
    }

    private static void writeAll(File f, byte[] d) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(d);
        }
    }

    private static boolean readFully(FileInputStream fis, byte[] dst) throws IOException {
        int tot = 0;
        while (tot < dst.length) {
            int n = fis.read(dst, tot, dst.length - tot);
            if (n < 0) return false;
            tot += n;
        }
        return true;
    }

    private static boolean startsWith(byte[] d, byte[] p) {
        return startsWithOffset(d, 0, p);
    }

    private static boolean startsWithOffset(byte[] d, int off, byte[] p) {
        if (d.length - off < p.length) return false;
        for (int i = 0; i < p.length; i++) if (d[off + i] != p[i]) return false;
        return true;
    }

    private static int syncsafeInt(byte[] b, int o) {
        return ((b[o] & 0x7F) << 21) | ((b[o + 1] & 0x7F) << 14) | ((b[o + 2] & 0x7F) << 7) | (b[o + 3] & 0x7F);
    }

    private static int beInt(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static long beLong(byte[] b, int o) {
        return (((long) beInt(b, o)) << 32) | (beInt(b, o + 4) & 0xFFFFFFFFL);
    }

    private static int leInt(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    private static long leLong(byte[] b, int o) {
        return (leInt(b, o) & 0xFFFFFFFFL) | (((long) leInt(b, o + 4)) << 32);
    }

    private static byte[] leBytes(int v) {
        return new byte[]{(byte) v, (byte) (v >> 8), (byte) (v >> 16), (byte) (v >> 24)};
    }

    private static byte[] beBytes(int v) {
        return new byte[]{(byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v};
    }

    private static void writeLeInt(byte[] b, int o, int v) {
        b[o] = (byte) v;
        b[o + 1] = (byte) (v >> 8);
        b[o + 2] = (byte) (v >> 16);
        b[o + 3] = (byte) (v >> 24);
    }

    private static void writeIntForVer(byte[] b, int o, int v, boolean syncsafe) {
        if (syncsafe) {
            b[o] = (byte) ((v >> 21) & 0x7F);
            b[o + 1] = (byte) ((v >> 14) & 0x7F);
            b[o + 2] = (byte) ((v >> 7) & 0x7F);
            b[o + 3] = (byte) (v & 0x7F);
        } else {
            b[o] = (byte) (v >> 24);
            b[o + 1] = (byte) (v >> 16);
            b[o + 2] = (byte) (v >> 8);
            b[o + 3] = (byte) v;
        }
    }
}
