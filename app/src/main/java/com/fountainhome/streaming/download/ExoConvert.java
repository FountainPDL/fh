package com.fountainhome.streaming.download;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.ParsableByteArray;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.FileDataSource;
import androidx.media3.extractor.DefaultExtractorInput;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.SeekMap;
import androidx.media3.extractor.TrackOutput;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The second way of reading a transport stream: with the same reader the player uses (which copes with streams
 * Android's MediaExtractor gives up on after a few seconds). Used only when the first reader stopped early.
 */
final class ExoConvert {
    private ExoConvert() {}

    private static final class Tr implements TrackOutput {
        final Mp4Writer w;
        final int id;
        int out = -1;
        boolean video, skip, audioSeen;
        byte[] buf = new byte[1 << 16];
        int len;
        byte[] conv = new byte[1 << 16];
        long written;
        String error;
        Tr(Mp4Writer w, int id) { this.w = w; this.id = id; }

        @Override public void format(Format f) {
            if (out >= 0 || skip) return;
            String mime = f.sampleMimeType;
            try {
                if (MimeTypes.VIDEO_H264.equals(mime)) {
                    byte[] sps = null, pps = null;
                    for (byte[] d : f.initializationData) {
                        if (sps == null) sps = NalUtil.find(d, 0, d.length, 7);
                        if (pps == null) pps = NalUtil.find(d, 0, d.length, 8);
                    }
                    if (sps == null || pps == null) return; // wait for a later format that has them
                    out = w.addAvc(f.width, f.height, sps, pps);
                    video = true;
                } else if (MimeTypes.AUDIO_AAC.equals(mime) && !f.initializationData.isEmpty()) {
                    audioSeen = true;
                    byte[] asc = f.initializationData.get(0);
                    if (asc.length < 2 || asc.length > 60) { skip = true; return; }
                    out = w.addAac(f.channelCount, f.sampleRate, asc, f.language);
                } else if (MimeTypes.isAudio(mime)) {
                    audioSeen = true; skip = true;
                } else if (MimeTypes.isVideo(mime)) {
                    error = "Not converted: this video's picture format can't be stored yet. The original was kept and plays normally.";
                    skip = true;
                } else skip = true;
            } catch (Throwable t) { error = "Conversion failed: " + t; }
        }

        private void room(int add) { if (len + add > buf.length) buf = Arrays.copyOf(buf, Math.max(buf.length * 2, len + add)); }

        @Override public int sampleData(androidx.media3.common.DataReader in, int length, boolean allowEnd, int part) throws IOException {
            room(length);
            int n = in.read(buf, len, length);
            if (n == C.RESULT_END_OF_INPUT) { if (allowEnd) return C.RESULT_END_OF_INPUT; throw new java.io.EOFException(); }
            len += n;
            return n;
        }

        @Override public void sampleData(ParsableByteArray data, int length, int part) {
            room(length);
            data.readBytes(buf, len, length);
            len += length;
        }

        @Override public void sampleMetadata(long timeUs, int flags, int size, int offset, TrackOutput.CryptoData crypto) {
            int start = len - offset - size;
            try {
                if (start >= 0 && out >= 0 && error == null) {
                    boolean key = (flags & C.BUFFER_FLAG_KEY_FRAME) != 0;
                    if (!video) w.sample(out, buf, start, size, timeUs, true);
                    else if (NalUtil.startsWithStartCode(buf, start, size)) {
                        if (conv.length < size + size / 3 + 64) conv = new byte[size + size / 3 + 64];
                        // toLengthPrefixed reads from offset 0 of the array it is given
                        byte[] one = Arrays.copyOfRange(buf, start, start + size);
                        int[] r = NalUtil.toLengthPrefixed(one, 0, size, conv);
                        if (r[0] > 0) w.sample(out, conv, 0, r[0], timeUs, r[1] == 1 || key);
                    } else if (NalUtil.walks(buf, start, size, 4)) {
                        w.sample(out, buf, start, size, timeUs, key || NalUtil.hasKeyPicture(buf, start, size, 4));
                    } else {
                        error = "Not converted: the picture data of this video is in a form the converter does not recognise. The original was kept.";
                    }
                    written += size;
                }
            } catch (Throwable t) { error = "Conversion failed: " + t; }
            // keep any bytes that belong to the next sample
            if (offset > 0) System.arraycopy(buf, len - offset, buf, 0, offset);
            len = offset;
        }
    }

    static String run(File in, File out, Mp4Converter.Progress progress, AtomicBoolean cancel) throws Exception {
        final Mp4Writer w = new Mp4Writer(out);
        final Map<Integer, Tr> tracks = new HashMap<>();
        final List<Tr> order = new ArrayList<>();
        final long[] srcDur = {0};
        FileDataSource ds = null;
        try {
            ExtractorOutput eo = new ExtractorOutput() {
                @Override public TrackOutput track(int id, int type) {
                    Tr t = tracks.get(id);
                    if (t == null) { t = new Tr(w, id); tracks.put(id, t); order.add(t); }
                    return t;
                }
                @Override public void endTracks() {}
                @Override public void seekMap(SeekMap m) { if (m.getDurationUs() != C.TIME_UNSET) srcDur[0] = m.getDurationUs(); }
            };
            long total = in.length();
            ds = new FileDataSource();
            long opened = ds.open(new DataSpec(Uri.fromFile(in)));
            DefaultExtractorInput input = new DefaultExtractorInput(ds, 0, opened);
            Extractor ex = null;
            Extractor[] all = new DefaultExtractorsFactory()
                .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS)
                .createExtractors();
            for (Extractor e : all) {
                try { if (e.sniff(input)) { ex = e; break; } } catch (IOException ignored) { }
                input.resetPeekPosition();
            }
            if (ex == null) return "Conversion failed: the file's format was not recognised";
            ex.init(eo);
            PositionHolder ph = new PositionHolder();
            int lastPct = -1;
            while (true) {
                if (cancel != null && cancel.get()) return "Cancelled";
                int r = ex.read(input, ph);
                for (Tr t : order) if (t.error != null) return t.error;
                if (r == Extractor.RESULT_END_OF_INPUT) break;
                if (r == Extractor.RESULT_SEEK) {
                    ds.close();
                    opened = ds.open(new DataSpec(Uri.fromFile(in), ph.position, C.LENGTH_UNSET));
                    input = new DefaultExtractorInput(ds, ph.position, opened == C.LENGTH_UNSET ? C.LENGTH_UNSET : ph.position + opened);
                }
                if (progress != null && total > 0) {
                    int pct = (int) Math.min(97, input.getPosition() * 100 / total);
                    if (pct != lastPct) { lastPct = pct; progress.onProgress(pct); }
                }
            }
            long dataBytes = 0;
            boolean audioSeen = false, audioKept = false;
            for (Tr t : order) { dataBytes += t.written; if (t.audioSeen) audioSeen = true; if (t.out >= 0 && !t.video) audioKept = true; }
            if (audioSeen && !audioKept) return "Not converted: this video's sound format can't be stored yet. The original was kept and plays normally.";
            if (dataBytes < total / 2) return "Not converted: the second reader only found " + (dataBytes >> 20) + " of " + (total >> 20) + " MB of picture and sound. The original was kept.";
            if (input.getPosition() < total * 9 / 10) return "Not converted: the second reader also stopped early (" + (input.getPosition() >> 20) + " of " + (total >> 20) + " MB). The original was kept.";
            boolean video = false;
            List<Integer> outs = new ArrayList<>();
            for (Tr t : order) {
                if (t.out < 0) continue;
                outs.add(t.out);
                if (t.video) video = true;
                if (w.sampleCount(t.out) == 0) return "A track in this file had no data";
            }
            if (!video) return "No picture found in the file";
            long outDur = w.durationUs();
            if (srcDur[0] > 60_000_000L && outDur < srcDur[0] * 8 / 10) {
                StringBuilder d = new StringBuilder();
                for (Tr t : order) if (t.out >= 0) d.append(t.video ? " video " : " sound ").append(w.sampleCount(t.out)).append(" frames ").append(t.written >> 20).append(" MB;");
                return "Not converted: the new file would be " + (outDur / 1000000) + " s long but the original is " + (srcDur[0] / 1000000) + " s (" + d + " clock jumps fixed: " + w.jumps() + ", " + (w.jumpedUs() / 1000000) + " s skipped). The original was kept.";
            }
            String gaps = w.bigGaps();
            if (gaps != null) return "Not converted: " + gaps + ". The original was kept.";
            w.finish();
            w.close();
            int[] counts = new int[outs.size()];
            for (Tr t : order) if (t.out >= 0) counts[t.out] = w.sampleCount(t.out);
            String bad = Mp4Converter.verify(out, counts, outs.size());
            if (bad == null && progress != null) progress.onProgress(100);
            return bad;
        } finally {
            if (ds != null) try { ds.close(); } catch (Throwable ignored) { }
            try { w.close(); } catch (Throwable ignored) { }
        }
    }
}
