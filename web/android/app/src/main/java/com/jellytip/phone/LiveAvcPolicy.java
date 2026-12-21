package com.jellytip.phone;

import androidx.annotation.OptIn;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;

/**
 * Live MPEG-TS H.264 framing and Exynos hardware-decoder fallback policy (2026-12-20 diagnosis).
 *
 * <ul>
 *   <li>Drops {@code FLAG_DETECT_ACCESS_UNITS} so multi-slice / PAFF broadcast H.264 stays 1.0x queued-to-rendered
 *       instead of splitting every frame into 2-3 input buffers.</li>
 *   <li>Tries hardware H.264 cleanly first; if a relayed live H.264 stream still hits a drop storm or video freeze on
 *       a hardware AVC decoder (e.g. {@code c2.exynos.h264.decoder}), escalates once for that channel to software AVC
 *       ({@code c2.android.avc.decoder}).</li>
 *   <li>Strictly scoped to live H.264 ({@code video/avc}): HEVC/4K, catch-up archives, and VOD stay untouched on HW.</li>
 * </ul>
 */
@OptIn(markerClass = UnstableApi.class)
final class LiveAvcPolicy {

    /** Keep non-IDR keyframe detection, drop FLAG_DETECT_ACCESS_UNITS (caused 2x-3.1x H.264 input splitting). */
    static final int TS_EXTRACTOR_FLAGS = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES;

    static final String PREFERRED_SW_AVC = "c2.android.avc.decoder";

    private boolean swFallbackActive;
    private String swFallbackChannel;

    static boolean isSoftwareDecoderName(String name) {
        if (name == null || name.isEmpty()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals(PREFERRED_SW_AVC)
            || lower.startsWith("c2.android.")
            || lower.startsWith("omx.google.")
            || lower.contains(".sw.");
    }

    static boolean isAvcFormat(String sampleMimeType, String codecs) {
        if (MimeTypes.VIDEO_H264.equalsIgnoreCase(sampleMimeType)) return true;
        if (sampleMimeType != null && !sampleMimeType.isEmpty()) return false;
        if (codecs == null) return false;
        String lower = codecs.toLowerCase(Locale.ROOT).trim();
        return lower.startsWith("avc1") || lower.startsWith("avc3");
    }

    static boolean isHardwareAvc(String sampleMimeType, String codecs, String decoderName) {
        if (!isAvcFormat(sampleMimeType, codecs)) return false;
        if (decoderName == null || decoderName.isEmpty() || "none".equals(decoderName)) return false;
        return !isSoftwareDecoderName(decoderName);
    }

    boolean isSwFallbackActive() {
        return swFallbackActive;
    }

    String swFallbackChannel() {
        return swFallbackChannel;
    }

    /**
     * Recovery decision on a live drop storm or video freeze:
     * <ul>
     *   <li>{@link #ESCALATE_SW_AVC}: once per channel visit when a relayed live H.264 stream fails on a HW AVC codec.</li>
     *   <li>{@link #RELOAD_LIVE}: bounded same-link reload (leads to stuck card). If SW AVC itself storms/freezes, it
     *       never oscillates back to HW automatically; user-initiated Retry calls {@link #reset()} to try HW again.</li>
     * </ul>
     */
    enum RecoveryAction {
        ESCALATE_SW_AVC,
        RELOAD_LIVE
    }

    /** True only when the MediaCodecSelector should prefer c2.android.avc.decoder for this MIME type. */
    boolean shouldPreferSoftwareAvc(boolean live, boolean fromKickOff, String mimeType) {
        return live && !fromKickOff && swFallbackActive && MimeTypes.VIDEO_H264.equalsIgnoreCase(mimeType);
    }

    /** True when the active ExoPlayer instance's SW-AVC selector mode differs from the desired policy mode. */
    boolean needsPlayerRebuild(boolean live, boolean fromKickOff, boolean currentPlayerSwAvc) {
        return shouldPreferSoftwareAvc(live, fromKickOff, MimeTypes.VIDEO_H264) != currentPlayerSwAvc;
    }

    /**
     * Reorders candidate decoders when SW AVC fallback is active: {@code c2.android.avc.decoder} first,
     * then other software decoders, then remaining codecs as a safety net. Never mutates {@code candidates}.
     */
    static <T> List<T> orderDecoders(List<T> candidates, Function<T, String> nameOf, boolean preferSwAvc) {
        if (!preferSwAvc || candidates == null || candidates.isEmpty()) return candidates;
        List<T> preferred = new ArrayList<>();
        List<T> otherSw = new ArrayList<>();
        List<T> rest = new ArrayList<>();
        for (T c : candidates) {
            String name = nameOf.apply(c);
            if (name != null && PREFERRED_SW_AVC.equalsIgnoreCase(name)) {
                preferred.add(c);
            } else if (isSoftwareDecoderName(name)) {
                otherSw.add(c);
            } else {
                rest.add(c);
            }
        }
        if (preferred.isEmpty() && otherSw.isEmpty()) return candidates;
        List<T> ordered = new ArrayList<>(candidates.size());
        ordered.addAll(preferred);
        ordered.addAll(otherSw);
        ordered.addAll(rest);
        return ordered;
    }

    /**
     * True at most once per live H.264 channel when a relayed stream stalls/freezes on a hardware AVC decoder.
     * HEVC, VOD, catch-up, direct streams, and already-fallen-back sessions always return false (anti-loop).
     */
    boolean canEscalateToSwAvc(
        boolean live,
        boolean fromKickOff,
        boolean relayed,
        String channelId,
        String sampleMimeType,
        String codecs,
        String activeDecoder
    ) {
        if (!live || fromKickOff || !relayed) return false;
        if (swFallbackActive) return false;
        return isHardwareAvc(sampleMimeType, codecs, activeDecoder);
    }

    RecoveryAction decideLiveRecovery(
        boolean live,
        boolean fromKickOff,
        boolean relayed,
        String channelId,
        String sampleMimeType,
        String codecs,
        String activeDecoder
    ) {
        return canEscalateToSwAvc(live, fromKickOff, relayed, channelId, sampleMimeType, codecs, activeDecoder)
            ? RecoveryAction.ESCALATE_SW_AVC
            : RecoveryAction.RELOAD_LIVE;
    }

    void activateSwFallback(String channelId) {
        swFallbackActive = true;
        swFallbackChannel = channelId;
    }

    /**
     * Call on channel switch. Clears SW fallback when moving to a different channel so the new channel tries HW first.
     * Returns true if SW fallback was active and just cleared.
     */
    boolean onChannelChanged(String newChannelId) {
        if (!swFallbackActive) return false;
        if (Objects.equals(swFallbackChannel, newChannelId)) return false;
        swFallbackActive = false;
        swFallbackChannel = null;
        return true;
    }

    void reset() {
        swFallbackActive = false;
        swFallbackChannel = null;
    }

    /** Queued-input-to-rendered-output ratio for telemetry (healthy ~1.00; split H.264 was 2.00-3.10). */
    static String formatQueueRatio(long rendered, long queued) {
        if (rendered <= 0) return "-";
        return String.format(Locale.ROOT, "%.2f", (double) queued / rendered);
    }
}
