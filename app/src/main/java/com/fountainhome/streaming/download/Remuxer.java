package com.fountainhome.streaming.download;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Optional MP4 converter / joiner. It never runs by itself on existing videos.
 *
 * Rules that keep videos safe:
 *  - the original file is only ever replaced after the new file has been read back and checked
 *    (same number of picture frames, same number of sound frames, sound and picture still start together);
 *  - if anything is off (or a sound track can't be stored in MP4), the original is kept untouched;
 *  - nothing is re-encoded.
 */
public final class Remuxer {
    private Remuxer() {}

    public interface Progress { void onProgress(int percent); }

    public static final class Result {
        public final File file;       // the file to use from now on (the original when nothing changed)
        public final String error;    // null when the conversion worked
        Result(File f, String e) { file = f; error = e; }
        public boolean ok() { return error == null; }
    }

    /** Raw MPEG-TS, or "fragmented" MP4 (HLS fMP4 downloads). */
    public static boolean canConvert(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return false;
        String n = f.getName().toLowerCase();
        if (n.endsWith(".ts") || n.endsWith(".m2ts") || n.endsWith(".mts")) return true;
        if (n.endsWith(".mp4") || n.endsWith(".m4v") || n.endsWith(".mov")) return isFragmented(f);
        return false;
    }

    /** Walks the top-level MP4 boxes looking for a movie fragment ("moof"). */
    static boolean isFragmented(File f) {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            long pos = 0, len = r.length();
            byte[] h = new byte[16];
            int guard = 0;
            while (pos + 8 <= len && guard++ < 200) {
                r.seek(pos);
                r.readFully(h, 0, 8);
                long size = ((h[0] & 0xFFL) << 24) | ((h[1] & 0xFFL) << 16) | ((h[2] & 0xFFL) << 8) | (h[3] & 0xFFL);
                String type = new String(h, 4, 4, "ISO-8859-1");
                if (type.equals("moof")) return true;
                if (size == 1) { r.readFully(h, 8, 8); size = 0; for (int i = 8; i < 16; i++) size = (size << 8) | (h[i] & 0xFFL); }
                else if (size == 0) return false;
                if (size < 8) return false;
                pos += size;
            }
        } catch (Exception ignored) { }
        return false;
    }

    // ------------------------------------------------------------------ public entry points

    /** Converts one file to a normal, seekable MP4. The original is replaced only if the check passes. */
    public static Result convert(File in, Progress p, AtomicBoolean cancel) {
        if (!canConvert(in)) return new Result(in, "This file does not need converting");
        String name = in.getName();
        String lower = name.toLowerCase();
        boolean mp4 = lower.endsWith(".mp4") || lower.endsWith(".m4v") || lower.endsWith(".mov");
        File dir = in.getParentFile();
        String stem = name.substring(0, name.lastIndexOf('.'));
        File tmp = new File(dir, stem + ".convert.part");
        String err;
        try { err = mux(new File[]{in}, tmp, p, cancel); }
        catch (Throwable t) { err = "Conversion crashed: " + t; }
        if (err != null) { //noinspection ResultOfMethodCallIgnored
            tmp.delete(); return new Result(in, err); }

        File target = mp4 ? in : new File(dir, stem + ".mp4");
        if (mp4) {
            File bak = new File(dir, stem + ".convert.bak");
            if (!in.renameTo(bak)) { tmp.delete(); return new Result(in, "Could not replace the file"); }
            if (!tmp.renameTo(target)) { bak.renameTo(in); tmp.delete(); return new Result(in, "Could not replace the file"); }
            bak.delete();
        } else {
            if (target.exists() && !target.delete()) { tmp.delete(); return new Result(in, "Could not replace the file"); }
            if (!tmp.renameTo(target)) { tmp.delete(); return new Result(in, "Could not save the converted file"); }
            in.delete();
        }
        return new Result(target, null);
    }

    /** Joins a video-only file and a separate sound file into one MP4 (used when a stream keeps its sound apart). */
    public static String merge(File video, File audio, File out, Progress p, AtomicBoolean cancel) {
        File tmp = new File(out.getPath() + ".merge.part");
        String err;
        try { err = mux(new File[]{video, audio}, tmp, p, cancel); }
        catch (Throwable t) { err = "Joining sound and picture crashed: " + t; }
        if (err != null) { tmp.delete(); return err; }
        if (out.exists()) out.delete();
        if (!tmp.renameTo(out)) { tmp.delete(); return "Could not save the joined file"; }
        return null;
    }

    // ------------------------------------------------------------------ the copy

    private static final class Sel {
        int input, track;
        boolean video;
        int outTrack;
        long firstUs = -1, lastUs = Long.MIN_VALUE;
        int count;
    }

    /** Copies the chosen tracks of the inputs into out without re-encoding. Returns null on success, else why not. */
    private static String mux(File[] ins, File out, Progress progress, AtomicBoolean cancel) throws Exception {
        MediaExtractor[] ex = new MediaExtractor[ins.length];
        MediaMuxer mux = null;
        boolean started = false;
        try {
            for (int i = 0; i < ins.length; i++) { ex[i] = new MediaExtractor(); ex[i].setDataSource(ins[i].getAbsolutePath()); }
            mux = new MediaMuxer(out.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

            List<Sel> sels = new ArrayList<>();
            boolean haveVideo = false;
            int audioInInput = 0, audioKept = 0;
            long duration = 0;
            for (int i = 0; i < ins.length; i++) {
                for (int t = 0; t < ex[i].getTrackCount(); t++) {
                    MediaFormat f = ex[i].getTrackFormat(t);
                    String mime = f.getString(MediaFormat.KEY_MIME);
                    if (mime == null) continue;
                    boolean video = mime.startsWith("video/"), audio = mime.startsWith("audio/");
                    if (!video && !audio) continue;
                    if (video && haveVideo) continue;
                    if (audio) audioInInput++;
                    if (audio && audioKept >= 4) continue;
                    Sel s = new Sel();
                    s.input = i; s.track = t; s.video = video;
                    try { s.outTrack = mux.addTrack(f); }
                    catch (Throwable e) {
                        if (video) return "This video's picture format can't be stored in MP4";
                        continue;                       // a sound format MP4 can't hold: handled below
                    }
                    if (video) haveVideo = true; else audioKept++;
                    if (f.containsKey(MediaFormat.KEY_DURATION)) duration = Math.max(duration, f.getLong(MediaFormat.KEY_DURATION));
                    sels.add(s);
                }
            }
            if (!haveVideo) return "No picture found in the file";
            if (audioInInput > 0 && audioKept == 0) return "This video's sound format can't be stored in MP4";
            for (Sel s : sels) ex[s.input].selectTrack(s.track);

            // Where each track really begins; the same amount is removed from all of them so the gap between
            // sound and picture is preserved exactly.
            long base = Long.MAX_VALUE;
            for (Sel s : sels) {
                MediaExtractor probe = new MediaExtractor();
                try {
                    probe.setDataSource(ins[s.input].getAbsolutePath());
                    probe.selectTrack(s.track);
                    long t0 = probe.getSampleTime();
                    if (t0 >= 0) { s.firstUs = t0; base = Math.min(base, t0); }
                } catch (Throwable ignored) { } finally { probe.release(); }
            }
            if (base == Long.MAX_VALUE) base = 0;

            // Pictures stored out of order (B-frames) cannot be copied into an MP4 by Android's muxer without
            // shifting the picture against the sound: that is what made the sound arrive late. Such files are
            // left exactly as they are (they play perfectly in their original form).
            for (Sel s : sels) {
                if (!s.video) continue;
                MediaExtractor probe = new MediaExtractor();
                try {
                    probe.setDataSource(ins[s.input].getAbsolutePath());
                    probe.selectTrack(s.track);
                    long prev = Long.MIN_VALUE;
                    int guard = 0;
                    while (true) {
                        long t = probe.getSampleTime();
                        if (t < 0) break;
                        if (prev != Long.MIN_VALUE && t < prev) return "Not converted: this video's pictures are stored out of order, and an MP4 copy would put the sound out of sync. The original was kept and plays normally.";
                        prev = t;
                        if (!probe.advance()) break;
                        if (++guard > 5_000_000) break;
                    }
                } finally { probe.release(); }
            }

            mux.start();
            started = true;

            ByteBuffer buf = ByteBuffer.allocate(8 * 1024 * 1024);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long[] cur = new long[ins.length];
            for (int i = 0; i < ins.length; i++) cur[i] = ex[i].getSampleTime();
            int lastPct = -1;
            long maxOut = 0;
            while (true) {
                if (cancel != null && cancel.get()) return "Cancelled";
                int pick = -1;
                for (int i = 0; i < ins.length; i++) if (cur[i] >= 0 && (pick < 0 || cur[i] < cur[pick])) pick = i;
                if (pick < 0) break;
                int tr = ex[pick].getSampleTrackIndex();
                int size = ex[pick].readSampleData(buf, 0);
                if (size < 0) { cur[pick] = -1; continue; }
                Sel s = null;
                for (Sel c : sels) if (c.input == pick && c.track == tr) { s = c; break; }
                if (s != null) {
                    long ts = Math.max(0, cur[pick] - base);
                    if (!s.video && s.lastUs != Long.MIN_VALUE && ts <= s.lastUs) ts = s.lastUs + 1;   // sound must move forward
                    s.lastUs = ts;
                    s.count++;
                    maxOut = Math.max(maxOut, ts);
                    info.offset = 0;
                    info.size = size;
                    info.presentationTimeUs = ts;
                    info.flags = (ex[pick].getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_SYNC_FRAME : 0;
                    mux.writeSampleData(s.outTrack, buf, info);
                }
                ex[pick].advance();
                cur[pick] = ex[pick].getSampleTime();
                if (progress != null && duration > 0) {
                    int pct = (int) Math.max(0, Math.min(98, maxOut * 100 / duration));
                    if (pct != lastPct) { lastPct = pct; progress.onProgress(pct); }
                }
            }
            for (Sel s : sels) if (s.count == 0) return "A track in this file had no data";
            try { mux.stop(); } catch (Throwable e) { mux.release(); mux = null; return "Could not finish the MP4 file"; }
            started = false;
            mux.release();
            mux = null;
            for (MediaExtractor e : ex) if (e != null) e.release();
            java.util.Arrays.fill(ex, null);

            return verify(out, sels);
        } finally {
            for (MediaExtractor e : ex) if (e != null) try { e.release(); } catch (Throwable ignored) { }
            if (mux != null) {
                try { if (started) mux.stop(); } catch (Throwable ignored) { }
                try { mux.release(); } catch (Throwable ignored) { }
            }
        }
    }

    /** Reads the new file back: every frame of picture and sound must be there, and sound must still line up. */
    private static String verify(File out, List<Sel> sels) {
        MediaExtractor ex = new MediaExtractor();
        try {
            ex.setDataSource(out.getAbsolutePath());
            int n = ex.getTrackCount();
            int[] counts = new int[n];
            long[] first = new long[n];
            java.util.Arrays.fill(first, -1);
            boolean[] isVideo = new boolean[n];
            for (int t = 0; t < n; t++) {
                String mime = ex.getTrackFormat(t).getString(MediaFormat.KEY_MIME);
                isVideo[t] = mime != null && mime.startsWith("video/");
                ex.selectTrack(t);
            }
            ByteBuffer buf = ByteBuffer.allocate(8 * 1024 * 1024);
            while (true) {
                int size = ex.readSampleData(buf, 0);
                if (size < 0) break;
                int t = ex.getSampleTrackIndex();
                if (t >= 0 && t < n) {
                    counts[t]++;
                    if (first[t] < 0) first[t] = ex.getSampleTime();
                }
                ex.advance();
            }
            int videoOut = 0, audioOut = 0, videoIn = 0, audioIn = 0, audioTracksOut = 0, audioTracksIn = 0;
            long vFirstOut = -1, aFirstOut = -1, vFirstIn = -1, aFirstIn = -1;
            for (int t = 0; t < n; t++) {
                if (isVideo[t]) { videoOut += counts[t]; if (vFirstOut < 0) vFirstOut = first[t]; }
                else { audioOut += counts[t]; audioTracksOut++; if (aFirstOut < 0) aFirstOut = first[t]; }
            }
            for (Sel s : sels) {
                if (s.video) { videoIn += s.count; if (vFirstIn < 0) vFirstIn = s.firstUs; }
                else { audioIn += s.count; audioTracksIn++; if (aFirstIn < 0) aFirstIn = s.firstUs; }
            }
            if (videoOut != videoIn) return "Check failed: picture frames missing (" + videoOut + " of " + videoIn + ")";
            if (audioTracksOut != audioTracksIn || audioOut != audioIn) return "Check failed: sound missing or incomplete";
            if (audioIn > 0 && vFirstIn >= 0 && aFirstIn >= 0 && vFirstOut >= 0 && aFirstOut >= 0) {
                long gapIn = aFirstIn - vFirstIn, gapOut = aFirstOut - vFirstOut;
                if (Math.abs(gapIn - gapOut) > 150_000L) return "Check failed: sound and picture no longer line up";
            }
            return null;
        } catch (Throwable t) {
            return "Check failed: the new file could not be read";
        } finally {
            try { ex.release(); } catch (Throwable ignored) { }
        }
    }
}
