package com.fountainhome.streaming.stream;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Opens AES-128 encrypted video pieces for the playback gateway.
 *
 * Why this exists: the player works out the starting value (IV) of each piece from its position in the playlist. Some
 * sites encrypt with a different starting value (for example always zero). With the wrong value only the first 16 bytes
 * of a piece come out as garbage, which the player survives while it plays on in one go (it already knows the tracks)
 * but not after a jump, where it needs the first packets of the piece to find the video and audio. So the gateway opens the
 * pieces itself: it tries the usual starting values and keeps the one that makes the piece start with a proper
 * transport-stream packet, then hands the player a plain piece.
 */
final class SegmentCrypto {
    private SegmentCrypto() { }

    private static final Pattern NUMBER = Pattern.compile("(\\d+)");

    /** The number after "segment-" (or the last number) in a file name, or -1. */
    static long numberIn(String name) {
        if (name == null) return -1;
        Matcher m = Pattern.compile("(?:segment|seg|chunk|frag|part)[-_]?(\\d+)", Pattern.CASE_INSENSITIVE).matcher(name);
        if (m.find()) { try { return Long.parseLong(m.group(1)); } catch (NumberFormatException ignored) { } }
        Matcher n = NUMBER.matcher(name);
        long last = -1;
        while (n.find()) { try { last = Long.parseLong(n.group(1)); } catch (NumberFormatException ignored) { } }
        return last;
    }

    static byte[] iv(long v) {
        byte[] b = new byte[16];
        for (int i = 15; i >= 8; i--) { b[i] = (byte) (v & 0xff); v >>= 8; }
        return b;
    }

    static byte[] ivFromHex(String hex) {
        if (hex == null) return null;
        String h = hex.trim();
        if (h.startsWith("0x") || h.startsWith("0X")) h = h.substring(2);
        if (h.isEmpty() || h.length() > 32 || !h.matches("[0-9a-fA-F]+")) return null;
        while (h.length() < 32) h = "0" + h;
        byte[] b = new byte[16];
        for (int i = 0; i < 16; i++) b[i] = (byte) Integer.parseInt(h.substring(i * 2, i * 2 + 2), 16);
        return b;
    }

    /** Result of opening a piece; label says which starting value was used. */
    static final class Opened {
        final byte[] data;
        final String label;
        Opened(byte[] data, String label) { this.data = data; this.label = label; }
    }

    /**
     * @param enc    the piece as the site sent it
     * @param key    the 16 byte key
     * @param ivHex  the starting value the playlist names, or null
     * @param seq    the piece's position as the player counts it (media sequence + index)
     * @param name   the piece's file name, for numbering
     */
    static Opened open(byte[] enc, byte[] key, String ivHex, long seq, String name) throws IOException {
        try {
            if (key == null || key.length != 16) throw new IOException("the key is not 16 bytes");
            int n = enc.length - enc.length % 16;
            if (n < 16 * 13) return new Opened(enc, "too short to open");
            SecretKeySpec ks = new SecretKeySpec(key, "AES");
            Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
            ecb.init(Cipher.DECRYPT_MODE, ks);
            byte[] d0 = ecb.doFinal(enc, 0, 16);

            // does the key itself work? the packet at byte 188 does not depend on the starting value
            byte[] d11 = ecb.doFinal(enc, 176, 16);
            boolean keyOk = ((d11[12] ^ enc[172]) & 0xff) == 0x47;

            List<byte[]> ivs = new ArrayList<>();
            List<String> names = new ArrayList<>();
            byte[] named = ivFromHex(ivHex);
            if (named != null) { ivs.add(named); names.add("named"); }
            ivs.add(iv(seq)); names.add("position");
            ivs.add(new byte[16]); names.add("zero");
            long num = numberIn(name);
            if (num >= 0) {
                ivs.add(iv(num)); names.add("file number");
                if (num > 0) { ivs.add(iv(num - 1)); names.add("file number - 1"); }
            }
            ivs.add(iv(seq + 1)); names.add("position + 1");
            if (seq > 0) { ivs.add(iv(seq - 1)); names.add("position - 1"); }

            int pick = -1;
            // best: the piece opens with a table packet whose checksum is right: only the true starting value does that
            byte[] head = new byte[64];
            for (int i = 0; i < ivs.size() && pick < 0; i++) {
                Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
                c.init(Cipher.DECRYPT_MODE, ks, new IvParameterSpec(ivs.get(i)));
                if (patOk(c.doFinal(enc, 0, 64))) pick = i;
            }
            for (int i = 0; i < ivs.size() && pick < 0; i++) {
                byte[] p = xor(d0, ivs.get(i));
                if ((p[0] & 0xff) == 0x47 && (p[1] & 0x1f) == 0 && p[2] == 0) pick = i;
            }
            for (int i = 0; i < ivs.size() && pick < 0; i++) {
                if ((xor(d0, ivs.get(i))[0] & 0xff) == 0x47) pick = i;
            }
            String label = pick < 0 ? (named != null ? "named (nothing matched)" : "position (nothing matched)") : names.get(pick);
            if (pick < 0) pick = 0;
            if (!keyOk) label += ", key looks wrong";

            Cipher cbc = Cipher.getInstance("AES/CBC/NoPadding");
            cbc.init(Cipher.DECRYPT_MODE, ks, new IvParameterSpec(ivs.get(pick)));
            byte[] plain = cbc.doFinal(enc, 0, n);
            int len = plain.length;
            if (n == enc.length) {
                int pad = plain[n - 1] & 0xff;
                if (pad >= 1 && pad <= 16 && pad <= n) {
                    boolean same = true;
                    for (int i = n - pad; i < n; i++) if ((plain[i] & 0xff) != pad) { same = false; break; }
                    if (same) len = n - pad;
                }
            }
            if (len != plain.length) plain = java.util.Arrays.copyOf(plain, len);
            return new Opened(plain, label);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("could not open the piece: " + e.getMessage());
        }
    }

    /** True when the first packet carries a table (program, program map or service table) whose checksum is right. */
    static boolean patOk(byte[] b) {
        if (b.length < 40 || (b[0] & 0xff) != 0x47 || (b[1] & 0x40) == 0 || (b[3] & 0x30) != 0x10) return false;
        int ss = 5 + (b[4] & 0xff);
        if (ss + 3 > b.length) return false;
        int table = b[ss] & 0xff;   // program table, program map, service tables
        if (table != 0x00 && table != 0x02 && table != 0x42 && table != 0x46) return false;
        int len = ((b[ss + 1] & 0x0f) << 8) | (b[ss + 2] & 0xff);
        int end = ss + 3 + len;
        if (len < 9 || end > b.length || end > 188) return false;
        int crc = 0xffffffff;
        for (int i = ss; i < end - 4; i++) {
            crc ^= (b[i] & 0xff) << 24;
            for (int k = 0; k < 8; k++) crc = (crc & 0x80000000) != 0 ? (crc << 1) ^ 0x04c11db7 : crc << 1;
        }
        int want = ((b[end - 4] & 0xff) << 24) | ((b[end - 3] & 0xff) << 16) | ((b[end - 2] & 0xff) << 8) | (b[end - 1] & 0xff);
        return crc == want;
    }

    private static byte[] xor(byte[] a, byte[] b) {
        byte[] r = new byte[16];
        for (int i = 0; i < 16; i++) r[i] = (byte) (a[i] ^ b[i]);
        return r;
    }
}
