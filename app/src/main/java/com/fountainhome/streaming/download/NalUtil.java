package com.fountainhome.streaming.download;

import java.util.ArrayList;
import java.util.List;

/** H.264 helpers for the MP4 converter: start-code streams to length-prefixed samples, parameter sets, key pictures. */
final class NalUtil {
    private NalUtil() {}

    /** Splits an Annex-B byte stream into NAL units (offset, length pairs, without the start codes). */
    static List<int[]> split(byte[] a, int off, int len) {
        List<int[]> out = new ArrayList<>();
        int end = off + len;
        int i = off;
        int start = -1;
        while (i + 2 < end) {
            if (a[i] == 0 && a[i + 1] == 0 && a[i + 2] == 1) {
                if (start >= 0) out.add(new int[]{start, trim(a, start, i)});
                start = i + 3;
                i += 3;
            } else i++;
        }
        if (start >= 0 && start < end) out.add(new int[]{start, trim(a, start, end)});
        return out;
    }

    /** Length of the NAL that begins at start and stops before stop, dropping the zero bytes that belong to the next start code. */
    private static int trim(byte[] a, int start, int stop) {
        int e = stop;
        while (e > start && a[e - 1] == 0) e--;
        return e - start;
    }

    static boolean isAnnexB(byte[] a, int off, int len) {
        if (len >= 4 && a[off] == 0 && a[off + 1] == 0 && a[off + 2] == 0 && a[off + 3] == 1) return true;
        return len >= 3 && a[off] == 0 && a[off + 1] == 0 && a[off + 2] == 1;
    }

    /** Size of the length field of a length-prefixed sample (4 is the usual one), found by walking the NAL units. */
    static int lengthSize(byte[] a, int off, int len) {
        for (int ls : new int[]{4, 2, 3, 1}) {
            int p = off, end = off + len;
            boolean ok = true;
            int count = 0;
            while (p < end) {
                if (p + ls > end) { ok = false; break; }
                long n = 0;
                for (int i = 0; i < ls; i++) n = (n << 8) | (a[p + i] & 0xFF);
                if (n <= 0 || p + ls + n > end) { ok = false; break; }
                p += ls + (int) n;
                count++;
            }
            if (ok && count > 0) return ls;
        }
        return 4;
    }

    /**
     * Writes the sample as 4-byte-length NAL units into out (which must hold len + len / 3 + 16 bytes), dropping
     * access unit delimiters. Returns {bytes written, 1 when the sample holds a key picture}.
     */
    static int[] toLengthPrefixed(byte[] a, int off, int len, byte[] out) {
        int w = 0;
        boolean key = false;
        for (int[] nal : split(a, off, len)) {
            int type = a[nal[0]] & 0x1F;
            if (nal[1] <= 0 || type == 9) continue;
            if (type == 5) key = true;
            out[w++] = (byte) (nal[1] >> 24); out[w++] = (byte) (nal[1] >> 16); out[w++] = (byte) (nal[1] >> 8); out[w++] = (byte) nal[1];
            System.arraycopy(a, nal[0], out, w, nal[1]);
            w += nal[1];
        }
        return new int[]{w, key ? 1 : 0};
    }

    /** True when a length-prefixed sample holds a key picture. */
    static boolean hasKeyPicture(byte[] a, int off, int len, int ls) {
        int p = off, end = off + len;
        while (p + ls < end) {
            long n = 0;
            for (int i = 0; i < ls; i++) n = (n << 8) | (a[p + i] & 0xFF);
            if (n <= 0 || p + ls + n > end) return false;
            if ((a[p + ls] & 0x1F) == 5) return true;
            p += ls + (int) n;
        }
        return false;
    }

    /** Finds the first NAL of the wanted type in an Annex-B blob (codec config). */
    static byte[] find(byte[] a, int off, int len, int wanted) {
        for (int[] nal : split(a, off, len)) {
            if ((a[nal[0]] & 0x1F) == wanted && nal[1] > 3) {
                byte[] o = new byte[nal[1]];
                System.arraycopy(a, nal[0], o, 0, nal[1]);
                return o;
            }
        }
        return null;
    }

    /** Rewrites a length-prefixed sample whose length fields are ls bytes long into 4-byte lengths. Returns the new size. */
    static int relength(byte[] a, int off, int len, int ls, byte[] out) {
        int p = off, end = off + len, w = 0;
        while (p + ls < end) {
            long n = 0;
            for (int i = 0; i < ls; i++) n = (n << 8) | (a[p + i] & 0xFF);
            if (n <= 0 || p + ls + n > end) break;
            out[w++] = (byte) (n >> 24); out[w++] = (byte) (n >> 16); out[w++] = (byte) (n >> 8); out[w++] = (byte) n;
            System.arraycopy(a, p + ls, out, w, (int) n);
            w += (int) n;
            p += ls + (int) n;
        }
        return w;
    }

    /** True when the whole sample is one clean run of NAL units with ls-byte lengths (nothing left over, no zero length). */
    static boolean walks(byte[] a, int off, int len, int ls) {
        int p = off, end = off + len, count = 0;
        while (p < end) {
            if (p + ls > end) return false;
            long n = 0;
            for (int i = 0; i < ls; i++) n = (n << 8) | (a[p + i] & 0xFF);
            if (n <= 0 || p + ls + n > end) return false;
            if ((a[p + ls] & 0x80) != 0) return false;           // forbidden_zero_bit: not a NAL header
            p += ls + (int) n;
            count++;
        }
        return count > 0;
    }

    static boolean startsWithStartCode(byte[] a, int off, int len) { return isAnnexB(a, off, len); }
}
