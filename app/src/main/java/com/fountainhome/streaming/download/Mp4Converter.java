package com.fountainhome.streaming.download;

import android.media.MediaExtractor;
import android.media.MediaFormat;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Turns a downloaded video into a normal MP4 that seeks properly (a full sample index, key pictures marked, sound and
 * picture timing kept exactly). Nothing is re-encoded: the compressed pictures and sound are copied as they are, by
 * {@link Mp4Writer}.
 *
 * The original file is only replaced after the new one has been read back and passes three checks: every picture and
 * sound frame is there, the file has a key-picture index, and jumping to the middle really lands on a key picture.
 * Anything it can't handle (another picture format than H.264, sound other than AAC) is left exactly as downloaded.
 */
public final class Mp4Converter {
    private Mp4Converter() {}

    public interface Progress { void onProgress(int percent); }

    public static final class Result {
        public final File file;       // the file to use from now on (the original when nothing changed)
        public final String error;    // null when the conversion worked
        Result(File f, String e) { file = f; error = e; }
        public boolean ok() { return error == null; }
    }

    private static final int BUF = 8 * 1024 * 1024;

    // ------------------------------------------------------------------ what can be converted

    /** A raw transport stream, a "fragmented" MP4, or a video that keeps its sound in a separate file. */
    public static boolean canConvert(File f) {
        if (f == null || !f.isFile() || f.length() == 0) return false;
        String n = f.getName().toLowerCase();
        if (DownloadManager2.audioSidecar(f) != null) return true;
        if (n.endsWith(".ts") || n.endsWith(".m2ts") || n.endsWith(".mts")) return true;
        if (n.endsWith(".mp4") || n.endsWith(".m4v") || n.endsWith(".mov")) return isFragmented(f);
        return false;
    }

    /** Walks the top-level boxes: a "moof" means fragments, and no "moov" before the data is fine, but fragments seek badly. */
    static boolean isFragmented(File f) {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            long pos = 0, len = r.length();
            byte[] h = new byte[16];
            int guard = 0;
            while (pos + 8 <= len && guard++ < 400) {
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

    // ------------------------------------------------------------------ entry points

    /** Converts one download (joining its separate sound file when it has one). The original is replaced only if every check passes. */
    private static String readAll(File in, File side, File tmp, Progress p, AtomicBoolean cancel) {
        String err;
        try { err = run(side == null ? new File[]{in} : new File[]{in, side}, tmp, p, cancel); }
        catch (Throwable t) { err = "Conversion failed: " + describe(t); }
        // Android's reader sometimes gives up on a transport stream after a few seconds; the player's own reader does not
        String firstErr = err;
        if (err != null && side == null && !"Cancelled".equals(err) && !err.contains("can't be stored") && !err.contains("does not need") && !err.contains("clock jumps")) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            try { err = ExoConvert.run(in, tmp, p, cancel); }
            catch (Throwable t) { err = "Conversion failed: " + describe(t); }
            if (err != null && !err.contains("clock jumps")) err = firstErr + "\nSecond reader: " + err;
        }
        return err;
    }

    public static Result convert(File in, Progress p, AtomicBoolean cancel, boolean keepOriginal) {
        if (!canConvert(in)) return new Result(in, "This file does not need converting");
        File side = DownloadManager2.audioSidecar(in);
        String name = in.getName();
        boolean mp4 = name.toLowerCase().endsWith(".mp4") || name.toLowerCase().endsWith(".m4v") || name.toLowerCase().endsWith(".mov");
        File dir = in.getParentFile();
        String stem = name.substring(0, name.lastIndexOf('.'));
        File tmp = new File(dir, stem + ".convert.part");
        String err;
        err = readAll(in, side, tmp, p, cancel);
        // the picture's clock has long gaps (a 2 h 30 film that would come out 56 min): keep the gaps as they are rather than closing them up
        if (err != null && err.contains("clock jumps")) {
            Mp4Writer.KEEP_GAPS.set(true);
            try { err = readAll(in, side, tmp, p, cancel); } finally { Mp4Writer.KEEP_GAPS.remove(); }
        }
        if (err != null) { //noinspection ResultOfMethodCallIgnored
            tmp.delete(); return new Result(in, err); }

        File target = mp4 ? in : new File(dir, stem + ".mp4");
        String ext = name.substring(name.lastIndexOf('.'));
        // with "keep original" the file as downloaded stays beside the new one as "<name>.original.<ext>" (it is not listed anywhere)
        File kept = new File(dir, stem + ".original" + ext);
        if (mp4) {
            if (kept.exists()) kept.delete();
            if (!in.renameTo(kept)) { tmp.delete(); return new Result(in, "Could not replace the file"); }
            if (!tmp.renameTo(target)) { kept.renameTo(in); tmp.delete(); return new Result(in, "Could not replace the file"); }
            if (!keepOriginal) kept.delete();
        } else {
            if (target.exists() && !target.delete()) { tmp.delete(); return new Result(in, "Could not replace the file"); }
            if (!tmp.renameTo(target)) { tmp.delete(); return new Result(in, "Could not save the converted file"); }
            if (keepOriginal) {
                if (kept.exists()) kept.delete();
                if (!in.renameTo(kept)) in.delete();
            } else in.delete();
        }
        if (side != null) {
            if (keepOriginal) {
                String sn = side.getName();
                File sk = new File(dir, stem + ".original" + sn.substring(stem.length()));
                if (sk.exists()) sk.delete();
                if (!side.renameTo(sk)) side.delete();
            } else side.delete();
        }
        return new Result(target, null);
    }

    /** Joins a picture-only file and a sound-only file into one MP4 (a stream that keeps its sound apart). Null when it worked. */
    public static String merge(File video, File audio, File out, Progress p, AtomicBoolean cancel) {
        File tmp = new File(out.getPath() + ".merge.part");
        String err;
        try { err = run(new File[]{video, audio}, tmp, p, cancel); }
        catch (Throwable t) { err = "Joining sound and picture failed: " + describe(t); }
        if (err != null) { tmp.delete(); return err; }
        if (out.exists()) out.delete();
        if (!tmp.renameTo(out)) { tmp.delete(); return "Could not save the joined file"; }
        return null;
    }

    /** The exception and where it happened, so the Error log says exactly what went wrong. */
    private static String describe(Throwable t) {
        StringBuilder b = new StringBuilder(t.toString());
        int n = 0;
        for (StackTraceElement e : t.getStackTrace()) { if (n++ >= 6) break; b.append("\n  at ").append(e); }
        return b.toString();
    }

    // ------------------------------------------------------------------ the copy

    private static final class Pick {
        int in, track, out;
        boolean video;
        int annexB = -1;      // -1 not looked at yet, 1 start-code stream, 0 length-prefixed
        int lenSize = 4;
    }

    private static byte[] bytes(ByteBuffer b) {
        if (b == null) return null;
        ByteBuffer d = b.duplicate();
        d.rewind();
        byte[] o = new byte[d.remaining()];
        d.get(o);
        return o;
    }

    /** Copies the picture and sound of the inputs into out. Null on success, otherwise why not. */
    private static String run(File[] ins, File out, Progress progress, AtomicBoolean cancel) throws Exception {
        MediaExtractor[] ex = new MediaExtractor[ins.length];
        Mp4Writer w = null;
        try {
            long totalLen = 0;
            for (int i = 0; i < ins.length; i++) {
                ex[i] = new MediaExtractor();
                ex[i].setDataSource(ins[i].getAbsolutePath());
                totalLen += ins[i].length();
            }
            w = new Mp4Writer(out);

            List<Pick> picks = new ArrayList<>();
            boolean haveVideo = false;
            int audioSeen = 0, audioKept = 0;
            for (int i = 0; i < ins.length; i++) {
                for (int t = 0; t < ex[i].getTrackCount(); t++) {
                    MediaFormat f = ex[i].getTrackFormat(t);
                    String mime = f.getString(MediaFormat.KEY_MIME);
                    if (mime == null) continue;
                    if (mime.startsWith("video/")) {
                        if (haveVideo) continue;
                        if (!"video/avc".equals(mime)) return "Not converted: this video's picture format (" + mime.substring(6) + ") can't be stored yet. The original was kept and plays normally.";
                        byte[] c0 = bytes(f.containsKey("csd-0") ? f.getByteBuffer("csd-0") : null);
                        byte[] c1 = bytes(f.containsKey("csd-1") ? f.getByteBuffer("csd-1") : null);
                        byte[] sps = null, pps = null;
                        if (c0 != null) { sps = NalUtil.find(c0, 0, c0.length, 7); pps = NalUtil.find(c0, 0, c0.length, 8); }
                        if (c1 != null) { if (sps == null) sps = NalUtil.find(c1, 0, c1.length, 7); if (pps == null) pps = NalUtil.find(c1, 0, c1.length, 8); }
                        if (sps == null || pps == null) return "Could not read this video's picture settings";
                        Pick p = new Pick();
                        p.in = i; p.track = t; p.video = true;
                        p.out = w.addAvc(f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT), sps, pps);
                        picks.add(p);
                        haveVideo = true;
                    } else if (mime.startsWith("audio/")) {
                        audioSeen++;
                        if (audioKept >= 4 || !"audio/mp4a-latm".equals(mime)) continue;
                        byte[] asc = bytes(f.containsKey("csd-0") ? f.getByteBuffer("csd-0") : null);
                        if (asc == null || asc.length < 2 || asc.length > 60) continue;
                        Pick p = new Pick();
                        p.in = i; p.track = t;
                        String lang = f.containsKey(MediaFormat.KEY_LANGUAGE) ? f.getString(MediaFormat.KEY_LANGUAGE) : null;
                        p.out = w.addAac(f.getInteger(MediaFormat.KEY_CHANNEL_COUNT), f.getInteger(MediaFormat.KEY_SAMPLE_RATE), asc, lang);
                        picks.add(p);
                        audioKept++;
                    }
                }
            }
            if (!haveVideo) return "No picture found in the file";
            if (audioSeen > 0 && audioKept == 0) return "Not converted: this video's sound format can't be stored yet. The original was kept and plays normally.";
            Pick[][] map = new Pick[ins.length][];
            for (int i = 0; i < ins.length; i++) map[i] = new Pick[ex[i].getTrackCount()];
            for (Pick p : picks) { map[p.in][p.track] = p; ex[p.in].selectTrack(p.track); }

            byte[] arr = new byte[BUF];
            ByteBuffer bb = ByteBuffer.wrap(arr);
            byte[] conv = new byte[BUF + BUF / 3 + 64];
            long[] cur = new long[ins.length];
            for (int i = 0; i < ins.length; i++) cur[i] = ex[i].getSampleTime();
            long done = 0;
            long lastUs = 0, srcDur = 0;
            String endedBy = "end of data";
            for (int i = 0; i < ins.length; i++) for (int t = 0; t < ex[i].getTrackCount(); t++) {
                MediaFormat f = ex[i].getTrackFormat(t);
                if (f.containsKey(MediaFormat.KEY_DURATION)) srcDur = Math.max(srcDur, f.getLong(MediaFormat.KEY_DURATION));
            }
            int lastPct = -1;
            while (true) {
                if (cancel != null && cancel.get()) return "Cancelled";
                int pick = -1;
                for (int i = 0; i < ins.length; i++) if (cur[i] >= 0 && (pick < 0 || cur[i] < cur[pick])) pick = i;
                if (pick < 0) break;
                int tr = ex[pick].getSampleTrackIndex();
                bb.clear();
                int size = ex[pick].readSampleData(bb, 0);
                if (size < 0) { cur[pick] = -1; endedBy = "unreadable data at " + (lastUs / 1000000) + " s"; continue; }
                Pick p = tr >= 0 && tr < map[pick].length ? map[pick][tr] : null;
                long us = cur[pick];
                if (us > lastUs) lastUs = us;
                boolean flagSync = (ex[pick].getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                if (p != null && size > 0) {
                    if (!p.video) {
                        w.sample(p.out, arr, 0, size, us, true);
                    } else {
                        // what the sample really is decides how it is copied; anything unrecognised stops the conversion
                        // (a wrong guess would give a broken picture that still has the right number of frames)
                        if (NalUtil.walks(arr, 0, size, 4)) {
                            w.sample(p.out, arr, 0, size, us, flagSync || NalUtil.hasKeyPicture(arr, 0, size, 4));
                        } else if (NalUtil.startsWithStartCode(arr, 0, size)) {
                            int[] r = NalUtil.toLengthPrefixed(arr, 0, size, conv);
                            if (r[0] > 0) w.sample(p.out, conv, 0, r[0], us, r[1] == 1 || flagSync);
                        } else {
                            int ls = NalUtil.lengthSize(arr, 0, size);
                            if (ls == 4 || !NalUtil.walks(arr, 0, size, ls)) return "Not converted: the picture data of this video is in a form the converter does not recognise. The original was kept.";
                            int n = NalUtil.relength(arr, 0, size, ls, conv);
                            if (n > 0) w.sample(p.out, conv, 0, n, us, flagSync || NalUtil.hasKeyPicture(conv, 0, n, 4));
                        }
                    }
                    done += size;
                }
                boolean more = ex[pick].advance();
                cur[pick] = more ? ex[pick].getSampleTime() : -1;
                if (!more) endedBy = "reader stopped at " + (lastUs / 1000000) + " s";
                if (progress != null && totalLen > 0) {
                    int pct = (int) Math.min(97, done * 100 / totalLen);
                    if (pct != lastPct) { lastPct = pct; progress.onProgress(pct); }
                }
            }
            for (Pick p : picks) if (w.sampleCount(p.out) == 0) return "A track in this file had no data";
            // the new file is only checked against what was written, so a reader that stops early would pass: compare with the source
            if (totalLen > 0 && (done < totalLen / 2 || (srcDur > 60_000_000L && lastUs < srcDur * 8 / 10)))
                return "Not converted: only " + (lastUs / 1000000) + " s of " + (srcDur / 1000000) + " s could be read (" + (done >> 20) + " of " + (totalLen >> 20) + " MB, " + endedBy + "). The original was kept.";
            String gaps = w.bigGaps();
            if (gaps != null) return "Not converted: " + gaps + ". The original was kept.";
            w.finish();
            w.close();
            int[] counts = new int[picks.size()];
            for (Pick p : picks) counts[p.out] = w.sampleCount(p.out);
            w = null;
            for (int i = 0; i < ex.length; i++) { ex[i].release(); ex[i] = null; }
            String bad = verify(out, counts, picks.size());
            if (bad == null && progress != null) progress.onProgress(100);
            return bad;
        } finally {
            for (MediaExtractor e : ex) if (e != null) try { e.release(); } catch (Throwable ignored) { }
            if (w != null) try { w.close(); } catch (Throwable ignored) { }
        }
    }

    /** Reads the new file back: same number of tracks and frames, and a jump to the middle must land on a key picture. */
    static String verify(File out, int[] expected, int tracks) {
        MediaExtractor x = new MediaExtractor();
        try {
            x.setDataSource(out.getAbsolutePath());
            if (x.getTrackCount() != tracks) return "Check failed: wrong number of tracks";
            long duration = 0;
            int videoTrack = -1;
            for (int t = 0; t < tracks; t++) {
                MediaFormat f = x.getTrackFormat(t);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/") && videoTrack < 0) videoTrack = t;
                if (f.containsKey(MediaFormat.KEY_DURATION)) duration = Math.max(duration, f.getLong(MediaFormat.KEY_DURATION));
                x.selectTrack(t);
            }
            int[] got = new int[tracks];
            while (true) {
                int t = x.getSampleTrackIndex();
                if (t < 0) break;
                if (t < tracks) got[t]++;
                if (!x.advance()) break;
            }
            for (int t = 0; t < tracks; t++) if (got[t] != expected[t]) return "Check failed: picture or sound frames missing (" + got[t] + " of " + expected[t] + ")";
        } catch (Throwable t) {
            return "Check failed: the new file could not be read";
        } finally {
            try { x.release(); } catch (Throwable ignored) { }
        }
        // seek test on a fresh reader
        MediaExtractor s = new MediaExtractor();
        try {
            s.setDataSource(out.getAbsolutePath());
            long duration = 0;
            int video = -1;
            for (int t = 0; t < s.getTrackCount(); t++) {
                MediaFormat f = s.getTrackFormat(t);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("video/") && video < 0) video = t;
                if (f.containsKey(MediaFormat.KEY_DURATION)) duration = Math.max(duration, f.getLong(MediaFormat.KEY_DURATION));
            }
            if (video < 0) return "Check failed: no picture in the new file";
            if (duration > 30_000_000L) {
                s.selectTrack(video);
                long want = duration / 2;
                s.seekTo(want, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                long at = s.getSampleTime();
                boolean key = (s.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                if (at < 0 || at > want + 1_000_000L || at < want - 60_000_000L || !key) return "Check failed: jumping to the middle did not work";
            }
            return null;
        } catch (Throwable t) {
            return "Check failed: could not test jumping in the new file";
        } finally {
            try { s.release(); } catch (Throwable ignored) { }
        }
    }
}
