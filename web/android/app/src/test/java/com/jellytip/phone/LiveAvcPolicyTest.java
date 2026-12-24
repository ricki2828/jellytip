package com.jellytip.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import androidx.annotation.OptIn;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

@OptIn(markerClass = UnstableApi.class)
public class LiveAvcPolicyTest {

    @Test
    public void tsExtractorDropsDetectAccessUnitsButKeepsNonIdrKeyframes() {
        assertTrue((LiveAvcPolicy.TS_EXTRACTOR_FLAGS & DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES) != 0);
        assertEquals(0, LiveAvcPolicy.TS_EXTRACTOR_FLAGS & DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
    }

    @Test
    public void codecSelectorKeepsHardwareOrderUntilFallbackActivates() {
        List<String> codecs = Arrays.asList("c2.exynos.h264.decoder", "OMX.google.h264.decoder", "c2.android.avc.decoder");
        assertEquals(codecs, LiveAvcPolicy.orderDecoders(codecs, s -> s, false));
        assertEquals(
            Arrays.asList("c2.android.avc.decoder", "OMX.google.h264.decoder", "c2.exynos.h264.decoder"),
            LiveAvcPolicy.orderDecoders(codecs, s -> s, true)
        );
    }

    @Test
    public void codecSelectorFallsBackSafelyWhenNoSoftwareCodecExists() {
        List<String> hwOnly = Collections.singletonList("c2.exynos.h264.decoder");
        assertEquals(hwOnly, LiveAvcPolicy.orderDecoders(hwOnly, s -> s, true));
    }

    @Test
    public void softwareAvcPreferenceIsStrictlyScopedToLiveH264() {
        LiveAvcPolicy p = new LiveAvcPolicy();
        // Before escalation: tries HW H.264 cleanly first
        assertFalse(p.shouldPreferSoftwareAvc(true, false, MimeTypes.VIDEO_H264));

        p.activateSwFallback("deadbe11:579826");
        // Live H.264 switches to SW AVC
        assertTrue(p.shouldPreferSoftwareAvc(true, false, MimeTypes.VIDEO_H264));
        // HEVC / 4K stays on hardware decode
        assertFalse(p.shouldPreferSoftwareAvc(true, false, MimeTypes.VIDEO_H265));
        // VOD stays on hardware decode
        assertFalse(p.shouldPreferSoftwareAvc(false, false, MimeTypes.VIDEO_H264));
        // Catch-up / From kick-off archive stays on hardware decode
        assertFalse(p.shouldPreferSoftwareAvc(true, true, MimeTypes.VIDEO_H264));
    }

    @Test
    public void escalationFiresOncePerChannelOnHardwareAvcAndBlocksLoops() {
        LiveAvcPolicy p = new LiveAvcPolicy();
        // Hardware Exynos H.264 on relayed live stream escalates once
        assertTrue(p.canEscalateToSwAvc(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder"));
        p.activateSwFallback("ch1");
        // Anti-loop: never escalates a second time while SW fallback is active
        assertFalse(p.canEscalateToSwAvc(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder"));
        assertFalse(p.canEscalateToSwAvc(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.android.avc.decoder"));

        // Same channel reload/retry keeps SW fallback active
        assertFalse(p.onChannelChanged("ch1"));
        assertTrue(p.isSwFallbackActive());

        // Switching to a different channel clears SW fallback so the new channel tries HW first
        assertTrue(p.onChannelChanged("ch2"));
        assertFalse(p.isSwFallbackActive());
        assertNull(p.swFallbackChannel());
        assertTrue(p.canEscalateToSwAvc(true, false, true, "ch2", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder"));
    }

    @Test
    public void nonAvcOrSoftwareOrVodOrDirectNeverEscalate() {
        LiveAvcPolicy p = new LiveAvcPolicy();
        // 4K HEVC never escalates
        assertFalse(p.canEscalateToSwAvc(true, false, true, "ch-hevc", MimeTypes.VIDEO_H265, "hvc1.2.4.L153.B0", "c2.exynos.hevc.decoder"));
        // Already on SW AVC never escalates
        assertFalse(p.canEscalateToSwAvc(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.android.avc.decoder"));
        assertFalse(p.canEscalateToSwAvc(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "OMX.google.h264.decoder"));
        // No decoder initialized yet never escalates
        assertFalse(p.canEscalateToSwAvc(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "none"));
        // VOD, catch-up, direct (non-relayed) never escalate
        assertFalse(p.canEscalateToSwAvc(false, false, true, "vod1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder"));
        assertFalse(p.canEscalateToSwAvc(true, true, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder"));
        assertFalse(p.canEscalateToSwAvc(true, false, false, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder"));
        // Null sampleMimeType falls back to codecs prefix (avc1/avc3 only)
        assertTrue(p.canEscalateToSwAvc(true, false, true, "ch1", null, "avc1.4D402A", "c2.exynos.h264.decoder"));
        assertFalse(p.canEscalateToSwAvc(true, false, true, "ch1", null, "hvc1.2.4.L153.B0", "c2.exynos.hevc.decoder"));
    }

    @Test
    public void resetClearsActiveFallbackState() {
        LiveAvcPolicy p = new LiveAvcPolicy();
        p.activateSwFallback("ch1");
        assertTrue(p.isSwFallbackActive());
        p.reset();
        assertFalse(p.isSwFallbackActive());
        assertNull(p.swFallbackChannel());
    }

    @Test
    public void swStormFallsThroughToBoundedReloadAndRetryStuckRestoresHw() {
        LiveAvcPolicy p = new LiveAvcPolicy();
        // Initial live H.264 freeze/storm on Exynos HW escalates once to SW AVC
        assertEquals(
            LiveAvcPolicy.RecoveryAction.ESCALATE_SW_AVC,
            p.decideLiveRecovery(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder")
        );
        p.activateSwFallback("ch1");
        boolean playerSwAvc = true;
        // Same-channel reload keeps SW active without redundant rebuild
        assertFalse(p.onChannelChanged("ch1"));
        assertFalse(p.needsPlayerRebuild(true, false, playerSwAvc));

        // If SW AVC itself hits a drop storm or freeze, do NOT oscillate back to HW: use bounded RELOAD_LIVE -> stuck card
        assertEquals(
            LiveAvcPolicy.RecoveryAction.RELOAD_LIVE,
            p.decideLiveRecovery(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.android.avc.decoder")
        );

        // User taps Retry on stuck card -> retryStuck() calls reset() -> switchTo() sees needsPlayerRebuild -> restores HW
        p.reset();
        assertTrue(p.needsPlayerRebuild(true, false, playerSwAvc));
        playerSwAvc = false;
        assertFalse(p.needsPlayerRebuild(true, false, playerSwAvc));
        // Clean HW retry has one-shot SW escalation re-armed
        assertEquals(
            LiveAvcPolicy.RecoveryAction.ESCALATE_SW_AVC,
            p.decideLiveRecovery(true, false, true, "ch1", MimeTypes.VIDEO_H264, "avc1.4D402A", "c2.exynos.h264.decoder")
        );
    }

    @Test
    public void kickOffRoundTripAndChannelSwitchTriggerExpectedPlayerRebuilds() {
        LiveAvcPolicy p = new LiveAvcPolicy();
        p.activateSwFallback("ch1");
        boolean playerSwAvc = true;

        // Entering From kick-off (catch-up archive) rebuilds back to HW decode
        assertTrue(p.needsPlayerRebuild(true, true, playerSwAvc));
        playerSwAvc = false;

        // Returning to live on the same channel restores SW AVC cleanly without re-hitting HW freeze
        assertFalse(p.onChannelChanged("ch1"));
        assertTrue(p.needsPlayerRebuild(true, false, playerSwAvc));
        playerSwAvc = true;

        // Switching to a different channel clears SW fallback and rebuilds back to HW so the new channel tries HW first
        assertTrue(p.onChannelChanged("ch2"));
        assertTrue(p.needsPlayerRebuild(true, false, playerSwAvc));
    }

    @Test
    public void queueRatioFormatsCleanly() {
        assertEquals("-", LiveAvcPolicy.formatQueueRatio(0, 10));
        assertEquals("1.00", LiveAvcPolicy.formatQueueRatio(502, 502));
        assertEquals("2.01", LiveAvcPolicy.formatQueueRatio(502, 1010));
    }
}
