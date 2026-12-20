package com.fountainhome.streaming.player;

import android.net.Uri;
import androidx.media3.extractor.Extractor;
import androidx.media3.extractor.ExtractorInput;
import androidx.media3.extractor.ExtractorOutput;
import androidx.media3.extractor.ExtractorsFactory;
import androidx.media3.extractor.PositionHolder;
import androidx.media3.extractor.ts.TsExtractor;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * Transport-stream files carry no list of key pictures, so a seek lands in the middle of a group of pictures:
 * the sound starts at once but the picture waits (1 to 2 s) for the next key picture. This starts reading a
 * little BEFORE the requested time; the player then decodes from that earlier key picture and silently drops
 * everything before the target, so picture and sound start together at the exact spot.
 */
public final class PrerollExtractors implements ExtractorsFactory {
    private static final long PREROLL_US = 4_000_000L;
    private final ExtractorsFactory inner;

    public PrerollExtractors(ExtractorsFactory inner) { this.inner = inner; }

    @Override public Extractor[] createExtractors() {
        Extractor[] all = inner.createExtractors();
        for (int i = 0; i < all.length; i++) if (all[i] instanceof TsExtractor) all[i] = new Early(all[i]);
        return all;
    }

    @Override public Extractor[] createExtractors(Uri uri, Map<String, List<String>> headers) {
        Extractor[] all = inner.createExtractors(uri, headers);
        for (int i = 0; i < all.length; i++) if (all[i] instanceof TsExtractor) all[i] = new Early(all[i]);
        return all;
    }

    private static final class Early implements Extractor {
        private final Extractor d;
        Early(Extractor d) { this.d = d; }
        @Override public boolean sniff(ExtractorInput in) throws IOException { return d.sniff(in); }
        @Override public void init(ExtractorOutput out) { d.init(out); }
        @Override public int read(ExtractorInput in, PositionHolder p) throws IOException { return d.read(in, p); }
        @Override public void seek(long position, long timeUs) {
            d.seek(position, timeUs > PREROLL_US ? timeUs - PREROLL_US : (timeUs > 0 ? 0 : timeUs));
        }
        @Override public void release() { d.release(); }
        @Override public Extractor getUnderlyingImplementation() { return d.getUnderlyingImplementation(); }
    }
}
