package com.fountainhome.streaming.download;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;

/**
 * Gives a downloaded fragmented MP4 a seek index ("sidx" box) without rewriting or converting it.
 * Room for the box is reserved (as a "free" box, which every player ignores) right after the init data,
 * and filled in once all segment sizes are known. Nothing else in the file changes.
 */
final class Fmp4Index {
    private Fmp4Index() {}

    static int sidxSize(int segments) { return 40 + 12 * segments; }

    static byte[] freeBox(int size) {
        ByteBuffer b = ByteBuffer.allocate(size);
        b.putInt(size);
        b.put(new byte[]{'f', 'r', 'e', 'e'});
        return b.array();
    }

    /**
     * @param file        the finished download
     * @param firstOffset where the first fragment starts (init + reserved room)
     * @param sizes       byte length of each fragment
     * @param durations   duration of each fragment in seconds
     */
    static void fill(File file, long firstOffset, long[] sizes, double[] durations) throws IOException {
        int n = sizes.length;
        int room = sidxSize(n);
        long initLen = firstOffset - room;
        if (n == 0 || initLen <= 8 || initLen > 8 * 1024 * 1024) throw new IOException("bad layout");

        byte[] init = new byte[(int) initLen];
        long firstFragLen = Math.min(sizes[0], 2 * 1024 * 1024L);
        byte[] frag = new byte[(int) firstFragLen];
        try (RandomAccessFile r = new RandomAccessFile(file, "r")) {
            r.readFully(init);
            r.seek(firstOffset);
            r.readFully(frag);
        }

        // Which track and what clock: the first video track in the init data (else the first track).
        int tracks = 0;
        int bestId = -1; long bestScale = 0; boolean bestVideo = false;
        int moov = find(init, 0, init.length, "moov");
        if (moov < 0) throw new IOException("no moov");
        int moovEnd = moov + u32(init, moov);
        int p = moov + 8;
        while (p + 8 <= moovEnd) {
            int sz = u32(init, p);
            if (sz < 8) break;
            if (type(init, p).equals("trak")) {
                int tkhd = find(init, p + 8, p + sz, "tkhd");
                int mdia = find(init, p + 8, p + sz, "mdia");
                if (tkhd >= 0 && mdia >= 0) {
                    int ver = init[tkhd + 8] & 0xFF;
                    int id = u32(init, tkhd + (ver == 1 ? 28 : 20));
                    int mdhd = find(init, mdia + 8, mdia + u32(init, mdia), "mdhd");
                    int hdlr = find(init, mdia + 8, mdia + u32(init, mdia), "hdlr");
                    if (mdhd >= 0) {
                        int mver = init[mdhd + 8] & 0xFF;
                        long scale = u32(init, mdhd + (mver == 1 ? 28 : 20)) & 0xFFFFFFFFL;
                        boolean video = hdlr >= 0 && type4(init, hdlr + 16).equals("vide");
                        if (bestId < 0 || (video && !bestVideo)) { bestId = id; bestScale = scale; bestVideo = video; }
                        tracks++;
                    }
                }
            }
            p += sz;
        }
        if (bestId < 0 || bestScale <= 0) throw new IOException("no track clock");

        // Where the first fragment really starts on the clock (usually 0, but not always).
        long earliestUs = 0;
        int moof = find(frag, 0, frag.length, "moof");
        if (moof >= 0) {
            int moofEnd = Math.min(frag.length, moof + u32(frag, moof));
            int q = moof + 8;
            while (q + 8 <= moofEnd) {
                int sz = u32(frag, q);
                if (sz < 8) break;
                if (type(frag, q).equals("traf")) {
                    int tfhd = find(frag, q + 8, q + sz, "tfhd");
                    int tfdt = find(frag, q + 8, q + sz, "tfdt");
                    if (tfhd >= 0 && tfdt >= 0) {
                        int id = u32(frag, tfhd + 12);
                        int ver = frag[tfdt + 8] & 0xFF;
                        long base = ver == 1 ? u64(frag, tfdt + 12) : (u32(frag, tfdt + 12) & 0xFFFFFFFFL);
                        if (id == bestId || earliestUs == 0) earliestUs = base * 1_000_000L / bestScale;
                        if (id == bestId) break;
                    }
                }
                q += sz;
            }
        }

        ByteBuffer b = ByteBuffer.allocate(room);
        b.putInt(room);
        b.put(new byte[]{'s', 'i', 'd', 'x'});
        b.putInt(0x01000000);               // version 1, no flags
        b.putInt(bestId);
        b.putInt(1_000_000);                // timescale: microseconds
        b.putLong(earliestUs);
        b.putLong(0);                       // first fragment follows the box directly
        b.putShort((short) 0);
        b.putShort((short) n);
        for (int i = 0; i < n; i++) {
            b.putInt((int) (sizes[i] & 0x7FFFFFFFL));
            b.putInt((int) Math.max(1, Math.round(durations[i] * 1_000_000d)));
            b.putInt(0x90000000);           // starts with a keyframe
        }
        try (RandomAccessFile w = new RandomAccessFile(file, "rw")) {
            w.seek(initLen);
            w.write(b.array());
        }
    }

    // ---- tiny box helpers

    private static int u32(byte[] a, int o) {
        return ((a[o] & 0xFF) << 24) | ((a[o + 1] & 0xFF) << 16) | ((a[o + 2] & 0xFF) << 8) | (a[o + 3] & 0xFF);
    }

    private static long u64(byte[] a, int o) {
        return ((u32(a, o) & 0xFFFFFFFFL) << 32) | (u32(a, o + 4) & 0xFFFFFFFFL);
    }

    private static String type(byte[] a, int boxStart) { return type4(a, boxStart + 4); }

    private static String type4(byte[] a, int o) {
        return new String(new char[]{(char) (a[o] & 0xFF), (char) (a[o + 1] & 0xFF), (char) (a[o + 2] & 0xFF), (char) (a[o + 3] & 0xFF)});
    }

    /** Offset of the first direct child box of the given type between from and to, or -1. */
    private static int find(byte[] a, int from, int to, String type) {
        int p = from;
        while (p + 8 <= to && p + 8 <= a.length) {
            int sz = u32(a, p);
            if (sz < 8) return -1;
            if (type(a, p).equals(type)) return p;
            p += sz;
        }
        return -1;
    }
}
