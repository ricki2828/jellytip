package com.jellytip.phone;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.IOException;
import java.util.List;
import java.util.Map;

/** Runs a live .ts stream through {@link TsRetimer}; everything else is passed straight on. */
@UnstableApi
final class RetimingDataSource implements DataSource {

    interface Gate {
        /** True while the player is on the live picture (not a catch-up archive or a growing recording). */
        boolean live();
    }

    private final DataSource upstream;
    private final Gate gate;
    private final Runnable onJump;
    /** One per data source, so a load the player retries keeps the corrections already made. */
    private final TsRetimer retimer;
    private boolean active;
    private int seen;

    /** Bytes handed to the player, for the debug report. */
    private final java.util.concurrent.atomic.AtomicLong bytes;

    RetimingDataSource(DataSource upstream, Gate gate, Runnable onJump, java.util.concurrent.atomic.AtomicLong bytes) {
        this.bytes = bytes;
        this.upstream = upstream;
        this.gate = gate;
        this.onJump = onJump;
        retimer = new TsRetimer((b, o, l) -> {
            int n = upstream.read(b, o, l);
            return n == C.RESULT_END_OF_INPUT ? -1 : n;
        });
    }

    @Override
    public void addTransferListener(@NonNull TransferListener listener) {
        upstream.addTransferListener(listener);
    }

    @Override
    public long open(@NonNull DataSpec spec) throws IOException {
        long length = upstream.open(spec);
        String path = spec.uri.getPath();
        // Asked of the player, not the length: some providers claim a length on live. Archives are seeked by clocks this does not rewrite
        active = path != null && path.endsWith(".ts") && gate.live();
        retimer.reopened();
        return length;
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
        int n = active ? retimer.read(buffer, offset, length) : upstream.read(buffer, offset, length);
        if (n > 0) bytes.addAndGet(n);
        if (!active) return n;
        if (retimer.jumps != seen) {
            seen = retimer.jumps;
            onJump.run();
        }
        return n < 0 ? C.RESULT_END_OF_INPUT : n;
    }

    @Override
    public Uri getUri() {
        return upstream.getUri();
    }

    @NonNull
    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return upstream.getResponseHeaders();
    }

    @Override
    public void close() throws IOException {
        upstream.close();
    }
}
