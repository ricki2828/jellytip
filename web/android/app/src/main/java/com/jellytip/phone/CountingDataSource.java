package com.jellytip.phone;

import android.net.Uri;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.OptIn;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.TransferListener;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Delegates to the real data source and counts how many are open: incremented when open() starts (a connect in
 * flight already holds a provider connection), decremented when open() fails or close() runs, once each. The
 * player waits for the count to reach 0 before it opens another stream (one provider connection per account).
 */
@OptIn(markerClass = UnstableApi.class)
final class CountingDataSource implements DataSource {
    static final class Factory implements DataSource.Factory {
        private final DataSource.Factory fast;
        private final DataSource.Factory slow;
        private final AtomicBoolean useSlow;
        private final AtomicInteger open;

        /** [useSlow] picks the factory each time a data source is created; all of them share the one counter [open]. */
        Factory(DataSource.Factory fast, DataSource.Factory slow, AtomicBoolean useSlow, AtomicInteger open) {
            this.fast = fast;
            this.slow = slow;
            this.useSlow = useSlow;
            this.open = open;
        }

        @NonNull
        @Override
        public DataSource createDataSource() {
            return new CountingDataSource((useSlow.get() ? slow : fast).createDataSource(), open);
        }
    }

    private final DataSource inner;
    private final AtomicInteger open;
    private boolean counted;

    private CountingDataSource(DataSource inner, AtomicInteger open) {
        this.inner = inner;
        this.open = open;
    }

    @Override
    public void addTransferListener(@NonNull TransferListener listener) {
        inner.addTransferListener(listener);
    }

    @Override
    public long open(@NonNull DataSpec dataSpec) throws IOException {
        synchronized (this) {
            if (!counted) {
                counted = true;
                open.incrementAndGet();
            }
        }
        try {
            return inner.open(dataSpec);
        } catch (IOException | RuntimeException e) {
            release();
            throw e;
        }
    }

    @Override
    public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
        return inner.read(buffer, offset, length);
    }

    @Nullable
    @Override
    public Uri getUri() {
        return inner.getUri();
    }

    @NonNull
    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return inner.getResponseHeaders();
    }

    @Override
    public void close() throws IOException {
        try {
            inner.close();
        } finally {
            release();
        }
    }

    private void release() {
        synchronized (this) {
            if (!counted) return;
            counted = false;
        }
        open.decrementAndGet();
    }
}
