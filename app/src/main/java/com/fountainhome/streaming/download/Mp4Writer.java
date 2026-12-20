package com.fountainhome.streaming.download;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Writes a normal, seekable MP4 (ftyp, mdat, moov with full sample tables) from already-compressed samples.
 * Nothing here knows about Android, so it can be checked on a computer with ffprobe.
 *
 * How timing is kept right:
 *  - every sample arrives with its presentation time; decoding times are the same times in sorted order, moved back
 *    by the largest amount needed so that no composition offset is negative (this is what lets B-frames work);
 *  - that move is written as the start of an edit list, so the picture still starts exactly where it did and the sound
 *    (which has no such move) stays in step with it;
 *  - when a track starts later than another one, the gap is an empty edit, so both keep their real offset.
 */
final class Mp4Writer implements Closeable {
    private static final int CHUNK_US = 1_000_000;
    private static final int CHUNK_BYTES = 1 << 20;
    private static final long JUMP_BACK_US = 3_000_000L;
    private static final long JUMP_FORWARD_US = 30_000_000L;

    static final class Track {
        final boolean video;
        final int index;
        final int timescale;
        final byte[] entry;               // the finished sample entry box (avc1 / mp4a) inside stsd
        final int width, height;
        final String lang;

        long[] pts = new long[1024];
        int[] size = new int[1024];
        long[] syncBits = new long[16];
        int n;
        long totalBytes;

        long adj, maxPts = Long.MIN_VALUE, lastPts = Long.MIN_VALUE, lastGap;
        long[] chunkOff = new long[64];
        int[] chunkCnt = new int[64];
        int chunks;
        ByteArrayOutputStream pend = new ByteArrayOutputStream(1 << 16);
        int pendCount;
        long pendFirstPts;

        Track(boolean video, int index, int timescale, byte[] entry, int w, int h, String lang) {
            this.video = video; this.index = index; this.timescale = timescale; this.entry = entry; this.width = w; this.height = h; this.lang = lang;
        }

        boolean isSync(int i) { return (syncBits[i >> 6] & (1L << (i & 63))) != 0; }
        int syncCount() { int c = 0; for (int i = 0; i < n; i++) if (isSync(i)) c++; return c; }
    }

    private final RandomAccessFile raf;
    private final FileChannel ch;
    private final List<Track> tracks = new ArrayList<>();
    private long mdatStart;
    private boolean finished;

    /** When set on this thread, long forward jumps of the stream's clock are kept as they are (a real gap) instead of being closed up. */
    static final ThreadLocal<Boolean> KEEP_GAPS = new ThreadLocal<>();

    Mp4Writer(File out) throws IOException {
        raf = new RandomAccessFile(out, "rw");
        raf.setLength(0);
        ch = raf.getChannel();
        write(box("ftyp", cat(ascii("isom"), u32(512), ascii("isom"), ascii("iso2"), ascii("avc1"), ascii("mp41"))));
        mdatStart = ch.position();
        write(cat(u32(1), ascii("mdat"), u64(0)));        // 64-bit size, filled in at the end
    }

    // ------------------------------------------------------------------ tracks

    /** sps / pps without start codes. */
    int addAvc(int width, int height, byte[] sps, byte[] pps) {
        ByteArrayOutputStream c = new ByteArrayOutputStream();
        c.write(1); c.write(sps[1]); c.write(sps[2]); c.write(sps[3]);
        c.write(0xFF);                                            // 4-byte NAL lengths
        c.write(0xE1); c.write(sps.length >> 8); c.write(sps.length); c.write(sps, 0, sps.length);
        c.write(1); c.write(pps.length >> 8); c.write(pps.length); c.write(pps, 0, pps.length);
        byte[] avcC = box("avcC", c.toByteArray());
        byte[] name = new byte[32];
        byte[] e = box("avc1", cat(new byte[6], u16(1), new byte[16], u16(width), u16(height), u32(0x00480000), u32(0x00480000),
            u32(0), u16(1), name, u16(0x18), u16(0xFFFF), avcC));
        Track t = new Track(true, tracks.size(), 90000, e, width, height, "und");
        tracks.add(t);
        return t.index;
    }

    int addAac(int channels, int sampleRate, byte[] asc, String lang) {
        ByteArrayOutputStream d = new ByteArrayOutputStream();
        d.write(0x40); d.write(0x15); d.write(0); d.write(0); d.write(0);       // object type AAC, audio stream, buffer size
        d.write(new byte[8], 0, 8);                                              // max / average bit rate unknown
        d.write(0x05); d.write(asc.length); d.write(asc, 0, asc.length);         // decoder specific info
        byte[] dec = d.toByteArray();
        ByteArrayOutputStream es = new ByteArrayOutputStream();
        es.write(0); es.write(0); es.write(0);                                  // ES_ID, flags
        es.write(0x04); es.write(dec.length); es.write(dec, 0, dec.length);
        es.write(0x06); es.write(1); es.write(2);                                // SL config
        byte[] esb = es.toByteArray();
        byte[] esds = box("esds", cat(u32(0), new byte[]{0x03, (byte) esb.length}, esb));
        byte[] e = box("mp4a", cat(new byte[6], u16(1), new byte[8], u16(channels), u16(16), u16(0), u16(0), u32((long) sampleRate << 16), esds));
        Track t = new Track(false, tracks.size(), Math.max(8000, sampleRate), e, 0, 0, lang == null ? "und" : lang);
        tracks.add(t);
        return t.index;
    }

    // ------------------------------------------------------------------ samples

    /** One compressed sample (for H.264: already in 4-byte-length form). ptsUs is its presentation time. */
    void sample(int ti, byte[] buf, int off, int len, long ptsUs, boolean sync) throws IOException {
        Track t = tracks.get(ti);
        long p = ptsUs + t.adj;
        if (t.n > 0) {
            long nominal = t.lastGap > 0 ? t.lastGap : (t.video ? 40_000L : 21_333L);
            if (p < t.maxPts - JUMP_BACK_US || (p > t.maxPts + JUMP_FORWARD_US && !Boolean.TRUE.equals(KEEP_GAPS.get()))) {
                // the stream's clock jumped (two pieces joined): carry on from where this track was
                jumps++; if (p > t.maxPts) jumpedUs += p - t.maxPts - nominal;
                t.adj += (t.maxPts + nominal) - p;
                p = t.maxPts + nominal;
                t.maxPts = Long.MIN_VALUE;
            }
        }
        if (t.lastPts != Long.MIN_VALUE && p > t.lastPts && p - t.lastPts < 1_000_000L) t.lastGap = p - t.lastPts;
        t.lastPts = p;
        if (p > t.maxPts) t.maxPts = p;

        if (t.n == t.pts.length) { t.pts = Arrays.copyOf(t.pts, t.n * 2); t.size = Arrays.copyOf(t.size, t.n * 2); }
        if ((t.n >> 6) >= t.syncBits.length) t.syncBits = Arrays.copyOf(t.syncBits, t.syncBits.length * 2);
        t.pts[t.n] = p;
        t.size[t.n] = len;
        if (sync) t.syncBits[t.n >> 6] |= 1L << (t.n & 63);
        t.n++;
        t.totalBytes += len;

        if (t.pendCount == 0) t.pendFirstPts = p;
        t.pend.write(buf, off, len);
        t.pendCount++;
        if (p - t.pendFirstPts >= CHUNK_US || t.pend.size() >= CHUNK_BYTES) flush(t);
    }

    private void flush(Track t) throws IOException {
        if (t.pendCount == 0) return;
        if (t.chunks == t.chunkOff.length) { t.chunkOff = Arrays.copyOf(t.chunkOff, t.chunks * 2); t.chunkCnt = Arrays.copyOf(t.chunkCnt, t.chunks * 2); }
        t.chunkOff[t.chunks] = ch.position();
        t.chunkCnt[t.chunks] = t.pendCount;
        t.chunks++;
        write(t.pend.toByteArray());
        t.pend.reset();
        t.pendCount = 0;
    }

    int sampleCount(int ti) { return tracks.get(ti).n; }
    int syncCount(int ti) { return tracks.get(ti).syncCount(); }
    int trackCount() { return tracks.size(); }
    long lastPtsUs(int ti) { Track t = tracks.get(ti); return t.n == 0 ? 0 : t.maxPts; }

    // ------------------------------------------------------------------ finishing

    private int jumps;
    private long jumpedUs;
    int jumps() { return jumps; }
    /** Describes the clock jumps when they add up to a large part of the video (the result would be much shorter than the source), else null. */
    String bigGaps() {
        long out = durationUs();
        if (jumpedUs <= 60_000_000L || jumpedUs * 10 < out + jumpedUs) return null;
        StringBuilder d = new StringBuilder();
        for (Track t : tracks) if (t.n > 0) d.append(t.video ? " video " : " sound ").append(t.n).append(" frames;");
        return "the video's clock jumps " + jumps + " times, skipping " + (jumpedUs / 1000000) + " s; the new file would be " + (out / 1000000) + " s instead of " + ((out + jumpedUs) / 1000000) + " s (" + d + ")";
    }
    long jumpedUs() { return jumpedUs; }
    /** Length of the longest track as it would be written. */
    long durationUs() {
        long best = 0;
        for (Track t : tracks) {
            if (t.n == 0) continue;
            long lo = Long.MAX_VALUE, hi = Long.MIN_VALUE;
            for (int i = 0; i < t.n; i++) { if (t.pts[i] < lo) lo = t.pts[i]; if (t.pts[i] > hi) hi = t.pts[i]; }
            best = Math.max(best, hi - lo);
        }
        return best;
    }

    void finish() throws IOException {
        if (finished) return;
        finished = true;
        for (Track t : tracks) flush(t);
        long end = ch.position();
        ByteBuffer sz = ByteBuffer.allocate(8);
        sz.putLong(end - mdatStart);
        sz.flip();
        ch.write(sz, mdatStart + 8);
        write(moov());
        ch.force(false);
    }

    @Override public void close() throws IOException {
        try { ch.close(); } finally { raf.close(); }
    }

    private byte[] moov() {
        long origin = Long.MAX_VALUE;
        for (Track t : tracks) if (t.n > 0) origin = Math.min(origin, minPts(t));
        if (origin == Long.MAX_VALUE) origin = 0;
        long movieDur = 0;
        List<byte[]> traks = new ArrayList<>();
        for (Track t : tracks) {
            if (t.n == 0) continue;
            byte[][] r = trak(t, origin);
            traks.add(r[0]);
            movieDur = Math.max(movieDur, ((ByteBuffer.wrap(r[1])).getLong()));
        }
        byte[] mvhd = box("mvhd", cat(u32(0), u32(0), u32(0), u32(1000), u32(movieDur), u32(0x00010000), u16(0x0100), new byte[10], matrix(),
            new byte[24], u32(tracks.size() + 1)));
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(mvhd, 0, mvhd.length);
        for (byte[] b : traks) o.write(b, 0, b.length);
        return box("moov", o.toByteArray());
    }

    private static long minPts(Track t) {
        long m = Long.MAX_VALUE;
        for (int i = 0; i < t.n; i++) if (t.pts[i] < m) m = t.pts[i];
        return m;
    }

    /** Returns {trak box, 8 bytes: this track's length on the movie timeline in milliseconds}. */
    private byte[][] trak(Track t, long origin) {
        int n = t.n;
        long[] sorted = Arrays.copyOf(t.pts, n);
        Arrays.sort(sorted);
        long base = sorted[0];
        long[] dts = new long[n];
        long[] ptsT = new long[n];
        long shift = 0;
        for (int i = 0; i < n; i++) {
            dts[i] = ticks(sorted[i] - base, t.timescale);
            ptsT[i] = ticks(t.pts[i] - base, t.timescale);
            shift = Math.max(shift, dts[i] - ptsT[i]);
        }
        long[] delta = new long[n];
        for (int i = 0; i + 1 < n; i++) delta[i] = Math.max(1, dts[i + 1] - dts[i]);
        long nominal = n > 1 ? delta[n - 2] : (t.video ? t.timescale / 25 : 1024);
        delta[n - 1] = nominal;
        long mediaDur = dts[n - 1] + nominal;

        // stts
        ByteArrayOutputStream stts = new ByteArrayOutputStream();
        int entries = 0;
        for (int i = 0; i < n; ) {
            int j = i;
            while (j < n && delta[j] == delta[i]) j++;
            stts.write(u32(j - i), 0, 4); stts.write(u32(delta[i]), 0, 4);
            entries++;
            i = j;
        }
        byte[] sttsBox = box("stts", cat(u32(0), u32(entries), stts.toByteArray()));

        // ctts
        byte[] cttsBox = new byte[0];
        boolean anyOffset = false;
        for (int i = 0; i < n; i++) if (ptsT[i] - dts[i] + shift != 0) { anyOffset = true; break; }
        if (anyOffset) {
            ByteArrayOutputStream c = new ByteArrayOutputStream();
            int ce = 0;
            for (int i = 0; i < n; ) {
                long v = ptsT[i] - dts[i] + shift;
                int j = i;
                while (j < n && ptsT[j] - dts[j] + shift == v) j++;
                c.write(u32(j - i), 0, 4); c.write(u32(v), 0, 4);
                ce++;
                i = j;
            }
            cttsBox = box("ctts", cat(u32(0), u32(ce), c.toByteArray()));
        }

        // stss (video only)
        byte[] stssBox = new byte[0];
        if (t.video) {
            ByteArrayOutputStream s = new ByteArrayOutputStream();
            int se = 0;
            for (int i = 0; i < n; i++) if (t.isSync(i)) { s.write(u32(i + 1), 0, 4); se++; }
            if (se == 0) { s.write(u32(1), 0, 4); se = 1; }
            stssBox = box("stss", cat(u32(0), u32(se), s.toByteArray()));
        }

        // stsc (run-length of samples per chunk)
        ByteArrayOutputStream sc = new ByteArrayOutputStream();
        int sce = 0, prev = -1;
        for (int c = 0; c < t.chunks; c++) {
            if (t.chunkCnt[c] != prev) { sc.write(u32(c + 1), 0, 4); sc.write(u32(t.chunkCnt[c]), 0, 4); sc.write(u32(1), 0, 4); sce++; prev = t.chunkCnt[c]; }
        }
        byte[] stscBox = box("stsc", cat(u32(0), u32(sce), sc.toByteArray()));

        // stsz
        ByteBuffer z = ByteBuffer.allocate(12 + n * 4);
        z.putInt(0).putInt(0).putInt(n);
        for (int i = 0; i < n; i++) z.putInt(t.size[i]);
        byte[] stszBox = box("stsz", z.array());

        // co64
        ByteBuffer co = ByteBuffer.allocate(8 + t.chunks * 8);
        co.putInt(0).putInt(t.chunks);
        for (int c = 0; c < t.chunks; c++) co.putLong(t.chunkOff[c]);
        byte[] co64 = box("co64", co.array());

        byte[] stsd = box("stsd", cat(u32(0), u32(1), t.entry));
        byte[] stbl = box("stbl", stsd, sttsBox, cttsBox, stssBox, stscBox, stszBox, co64);

        byte[] mhd = t.video ? box("vmhd", cat(u32(1), new byte[8])) : box("smhd", new byte[8]);
        byte[] dinf = box("dinf", box("dref", cat(u32(0), u32(1), box("url ", u32(1)))));
        byte[] minf = box("minf", mhd, dinf, stbl);
        byte[] hdlr = box("hdlr", cat(u32(0), u32(0), ascii(t.video ? "vide" : "soun"), new byte[12], (t.video ? "VideoHandler" : "SoundHandler").getBytes(), new byte[1]));
        byte[] mdhd = box("mdhd", cat(u32(0), u32(0), u32(0), u32(t.timescale), u32(mediaDur), u16(lang(t.lang)), u16(0)));
        byte[] mdia = box("mdia", mdhd, hdlr, minf);

        // edit list: an empty edit for a late start, then the media starting after the decoding offset
        long gapMs = Math.round((base - origin) / 1000.0);
        long segMs = Math.max(1, Math.round((mediaDur - shift) * 1000.0 / t.timescale));
        ByteArrayOutputStream el = new ByteArrayOutputStream();
        int ee = 0;
        if (gapMs > 0) { el.write(u32(gapMs), 0, 4); el.write(u32(0xFFFFFFFFL), 0, 4); el.write(u16(1), 0, 2); el.write(u16(0), 0, 2); ee++; }
        el.write(u32(segMs), 0, 4); el.write(u32(shift), 0, 4); el.write(u16(1), 0, 2); el.write(u16(0), 0, 2); ee++;
        byte[] edts = box("edts", box("elst", cat(u32(0), u32(ee), el.toByteArray())));

        long trackMs = Math.max(0, gapMs) + segMs;
        byte[] tkhd = box("tkhd", cat(u32(3), u32(0), u32(0), u32(t.index + 1), u32(0), u32(trackMs), new byte[8], u16(0), u16(0),
            u16(t.video ? 0 : 0x0100), u16(0), matrix(), u32((long) t.width << 16), u32((long) t.height << 16)));
        byte[] trak = box("trak", tkhd, edts, mdia);
        return new byte[][]{trak, ByteBuffer.allocate(8).putLong(trackMs).array()};
    }

    private static long ticks(long us, int timescale) { return Math.round(us * (double) timescale / 1_000_000.0); }

    private static int lang(String l) {
        if (l == null || l.length() != 3) return 0x55C4;
        int v = 0;
        for (int i = 0; i < 3; i++) {
            int c = Character.toLowerCase(l.charAt(i)) - 0x60;
            if (c < 1 || c > 26) return 0x55C4;
            v = (v << 5) | c;
        }
        return v;
    }

    private static byte[] matrix() {
        return cat(u32(0x00010000), u32(0), u32(0), u32(0), u32(0x00010000), u32(0), u32(0), u32(0), u32(0x40000000));
    }

    private void write(byte[] b) throws IOException {
        ByteBuffer bb = ByteBuffer.wrap(b);
        while (bb.hasRemaining()) ch.write(bb);
    }

    // ------------------------------------------------------------------ box helpers

    static byte[] box(String type, byte[]... kids) {
        int n = 8;
        for (byte[] k : kids) n += k.length;
        ByteBuffer b = ByteBuffer.allocate(n);
        b.putInt(n).put(ascii(type));
        for (byte[] k : kids) b.put(k);
        return b.array();
    }

    static byte[] cat(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] o = new byte[n];
        int at = 0;
        for (byte[] p : parts) { System.arraycopy(p, 0, o, at, p.length); at += p.length; }
        return o;
    }

    static byte[] ascii(String s) { byte[] b = new byte[4]; for (int i = 0; i < 4; i++) b[i] = (byte) s.charAt(i); return b; }
    static byte[] u16(int v) { return new byte[]{(byte) (v >> 8), (byte) v}; }
    static byte[] u32(long v) { return new byte[]{(byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v}; }
    static byte[] u64(long v) { return ByteBuffer.allocate(8).putLong(v).array(); }
}
