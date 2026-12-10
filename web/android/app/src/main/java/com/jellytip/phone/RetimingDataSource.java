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

    private final DataSource upstream;
    private final Runnable onJump;
    private TsRetimer retimer;
    private int seen;

    RetimingDataSource(DataSource upstream, Runnable onJump) {
        this.upstream = upstream;
        this.onJump = onJump;
    }

    @Override
    public void addTransferListener(@NonNull TransferListener listener) {
        upstream.addTransferListener(listener);
    }

    @Override
    public long open(@NonNull DataSpec spec) throws IOException {
        String path = spec.uri.getPath();
        retimer = path != null && path.endsWith(".ts") && spec.position == 0
            ? new TsRetimer((b, o, l) -> {
                int n = upstream.read(b, o, l);
                return n == C.RESULT_END_OF_INPUT ? -1 : n;
            })
            : null;
        seen = 0;
        return upstream.open(spec);
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
        if (retimer == null) return upstream.read(buffer, offset, length);
        int n = retimer.read(buffer, offset, length);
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
        retimer = null;
        upstream.close();
    }
}
