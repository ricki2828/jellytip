package com.jellytip.phone;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;

public class IptvSubPolicyTest {

    @Test
    public void onlyFilmsAndEpisodesWithBridgeSupportAllowExternalSubtitles() {
        // Film or episode on new web + new APK
        assertTrue(IptvSubPolicy.isAllowedTitle(false, false, false, true));
        // Live channel
        assertFalse(IptvSubPolicy.isAllowedTitle(true, false, false, true));
        // Catch-up
        assertFalse(IptvSubPolicy.isAllowedTitle(false, true, false, true));
        // Growing recording
        assertFalse(IptvSubPolicy.isAllowedTitle(false, false, true, true));
        // Old web version without subtitlesSupported
        assertFalse(IptvSubPolicy.isAllowedTitle(false, false, false, false));
    }

    @Test
    public void singleSubtitleRuleDisablesLateOwnTracksWhileExternalActiveOrRestoring() {
        // External active, late own track arrived selected -> disable embedded, draw external
        IptvSubPolicy.Exclusivity activeLate = IptvSubPolicy.resolve(true, false, true);
        assertEquals(IptvSubPolicy.RenderSource.EXTERNAL, activeLate.source);
        assertTrue(activeLate.disableEmbedded);
        assertTrue(activeLate.blockAutoTracks);

        // External active, embedded already off
        IptvSubPolicy.Exclusivity activeClean = IptvSubPolicy.resolve(true, false, false);
        assertEquals(IptvSubPolicy.RenderSource.EXTERNAL, activeClean.source);
        assertFalse(activeClean.disableEmbedded);
        assertTrue(activeClean.blockAutoTracks);

        // Remembered external subtitle still restoring while own track appears -> hold embedded off
        IptvSubPolicy.Exclusivity restoringLate = IptvSubPolicy.resolve(false, true, true);
        assertEquals(IptvSubPolicy.RenderSource.NONE, restoringLate.source);
        assertTrue(restoringLate.disableEmbedded);
        assertTrue(restoringLate.blockAutoTracks);

        // No external subtitle active or restoring -> embedded plays normally
        IptvSubPolicy.Exclusivity embeddedOnly = IptvSubPolicy.resolve(false, false, true);
        assertEquals(IptvSubPolicy.RenderSource.EMBEDDED, embeddedOnly.source);
        assertFalse(embeddedOnly.disableEmbedded);
        assertFalse(embeddedOnly.blockAutoTracks);

        // Everything off
        IptvSubPolicy.Exclusivity none = IptvSubPolicy.resolve(false, false, false);
        assertEquals(IptvSubPolicy.RenderSource.NONE, none.source);
        assertFalse(none.disableEmbedded);
        assertFalse(none.blockAutoTracks);
    }

    @Test
    public void restoreEndFallsBackToOwnSubtitlesUnlessViewerPickedOffOrExternalActivated() {
        // Failed restore with alwaysSubs off: re-enable embedded and run foreign-audio check
        IptvSubPolicy.RestoreEnd failedDefault = IptvSubPolicy.resolveRestoreEnd(true, false, false, false, false, true);
        assertTrue(failedDefault.enableEmbedded);
        assertFalse(failedDefault.applyAlwaysSubs);
        assertTrue(failedDefault.checkForeignAudio);

        // Failed restore with alwaysSubs on and subtitle languages configured: re-enable embedded and apply alwaysSubs
        IptvSubPolicy.RestoreEnd failedAlways = IptvSubPolicy.resolveRestoreEnd(true, false, false, false, true, true);
        assertTrue(failedAlways.enableEmbedded);
        assertTrue(failedAlways.applyAlwaysSubs);
        assertFalse(failedAlways.checkForeignAudio);

        // Failed restore with alwaysSubs on but no subtitle languages: re-enable embedded and fall back to foreign-audio check
        IptvSubPolicy.RestoreEnd failedAlwaysNoLangs = IptvSubPolicy.resolveRestoreEnd(true, false, false, false, true, false);
        assertTrue(failedAlwaysNoLangs.enableEmbedded);
        assertFalse(failedAlwaysNoLangs.applyAlwaysSubs);
        assertTrue(failedAlwaysNoLangs.checkForeignAudio);

        // Viewer's own "Off" stays off even if a restore ends
        IptvSubPolicy.RestoreEnd viewerOff = IptvSubPolicy.resolveRestoreEnd(true, false, false, true, true, true);
        assertFalse(viewerOff.enableEmbedded);
        assertFalse(viewerOff.applyAlwaysSubs);
        assertFalse(viewerOff.checkForeignAudio);

        // Restore succeeded (external active): own subtitles stay off
        IptvSubPolicy.RestoreEnd succeeded = IptvSubPolicy.resolveRestoreEnd(true, true, false, false, true, true);
        assertFalse(succeeded.enableEmbedded);
        assertFalse(succeeded.applyAlwaysSubs);
        assertFalse(succeeded.checkForeignAudio);

        // Still restoring or never restoring: leave own subtitles alone
        IptvSubPolicy.RestoreEnd stillRestoring = IptvSubPolicy.resolveRestoreEnd(true, false, true, false, true, true);
        assertFalse(stillRestoring.enableEmbedded);
        IptvSubPolicy.RestoreEnd notRestoring = IptvSubPolicy.resolveRestoreEnd(false, false, false, false, true, true);
        assertFalse(notRestoring.enableEmbedded);
    }

    @Test
    public void schedulerStopsWhenPausedOrHiddenAndRunsWhenVisibleIncludingPip() {
        // Playing and visible (full screen or PiP): render and schedule next wake
        assertTrue(IptvSubPolicy.shouldRenderExternal(true, true, true, false));
        assertTrue(IptvSubPolicy.shouldScheduleWake(true, true, true, true, false));

        // Paused while visible: render current cue (for seeks/nudges), do NOT schedule wake timer
        assertTrue(IptvSubPolicy.shouldRenderExternal(true, true, true, false));
        assertFalse(IptvSubPolicy.shouldScheduleWake(true, true, false, true, false));

        // Hidden (onStop): neither render nor schedule wake
        assertFalse(IptvSubPolicy.shouldRenderExternal(true, true, false, false));
        assertFalse(IptvSubPolicy.shouldScheduleWake(true, true, true, false, false));

        // Closing or inactive or empty cues: neither render nor schedule wake
        assertFalse(IptvSubPolicy.shouldScheduleWake(true, true, true, true, true));
        assertFalse(IptvSubPolicy.shouldScheduleWake(false, true, true, true, false));
        assertFalse(IptvSubPolicy.shouldScheduleWake(true, false, true, true, false));
    }

    @Test
    public void menuRowsForLiveCatchUpRecordingAndOldWebOmitAllExternalOptions() {
        List<IptvSubPolicy.EmbeddedOption> own = Collections.singletonList(
            new IptvSubPolicy.EmbeddedOption(0, 0, "English", true)
        );
        IptvSubPolicy.MenuState liveState = new IptvSubPolicy.MenuState(
            false, false, false, "Harbour.Fog.2024", true, 500L, false, own
        );
        List<IptvSubPolicy.MenuRow> rows = IptvSubPolicy.buildMenuRows(liveState);

        assertEquals(2, rows.size());
        assertEquals(IptvSubPolicy.RowKind.OFF, rows.get(0).kind);
        assertFalse(rows.get(0).checked);
        assertEquals(IptvSubPolicy.RowKind.EMBEDDED, rows.get(1).kind);
        assertTrue(rows.get(1).checked);

        // Live with no tracks at all preserves the empty message and shows no Get/Find rows
        IptvSubPolicy.MenuState liveEmpty = new IptvSubPolicy.MenuState(
            false, false, false, null, false, 0L, true, Collections.<IptvSubPolicy.EmbeddedOption>emptyList()
        );
        List<IptvSubPolicy.MenuRow> emptyRows = IptvSubPolicy.buildMenuRows(liveEmpty);
        assertEquals(2, emptyRows.size());
        assertEquals(IptvSubPolicy.RowKind.OFF, emptyRows.get(0).kind);
        assertTrue(emptyRows.get(0).checked);
        assertEquals(IptvSubPolicy.RowKind.EMPTY_MESSAGE, emptyRows.get(1).kind);
    }

    @Test
    public void menuRowsForFilmIdleBusyAndUnavailable() {
        // Film idle, no embedded tracks: Off (checked), Get subtitles, Find subtitles…
        IptvSubPolicy.MenuState idle = new IptvSubPolicy.MenuState(
            true, false, false, null, false, 0L, true, Collections.<IptvSubPolicy.EmbeddedOption>emptyList()
        );
        List<IptvSubPolicy.MenuRow> rows = IptvSubPolicy.buildMenuRows(idle);
        assertEquals(3, rows.size());
        assertEquals(IptvSubPolicy.RowKind.OFF, rows.get(0).kind);
        assertTrue(rows.get(0).checked);
        assertEquals(IptvSubPolicy.RowKind.GET_SUBTITLES, rows.get(1).kind);
        assertEquals("Get subtitles", rows.get(1).label);
        assertTrue(rows.get(1).enabled);
        assertEquals(IptvSubPolicy.RowKind.FIND_SUBTITLES, rows.get(2).kind);
        assertEquals("Find subtitles\u2026", rows.get(2).label);

        // Busy: Get subtitles becomes disabled "Searching for subtitles…"
        IptvSubPolicy.MenuState busy = new IptvSubPolicy.MenuState(
            true, false, true, null, false, 0L, true, Collections.<IptvSubPolicy.EmbeddedOption>emptyList()
        );
        List<IptvSubPolicy.MenuRow> busyRows = IptvSubPolicy.buildMenuRows(busy);
        assertEquals("Searching for subtitles\u2026", busyRows.get(1).label);
        assertFalse(busyRows.get(1).enabled);

        // Server unavailable: Get and Find hidden
        IptvSubPolicy.MenuState unavail = new IptvSubPolicy.MenuState(
            true, true, false, null, false, 0L, true, Collections.<IptvSubPolicy.EmbeddedOption>emptyList()
        );
        List<IptvSubPolicy.MenuRow> unavailRows = IptvSubPolicy.buildMenuRows(unavail);
        assertEquals(2, unavailRows.size());
        assertEquals(IptvSubPolicy.RowKind.OFF, unavailRows.get(0).kind);
        assertEquals(IptvSubPolicy.RowKind.EMPTY_MESSAGE, unavailRows.get(1).kind);
    }

    @Test
    public void menuRowsForActiveFoundSubtitleOffAndSwitchedToEmbedded() {
        List<IptvSubPolicy.EmbeddedOption> own = Arrays.asList(
            new IptvSubPolicy.EmbeddedOption(0, 0, "English", true),
            new IptvSubPolicy.EmbeddedOption(0, 1, "Spanish", false)
        );

        // Found subtitle active: Off and embedded are unchecked (even if own track reported selected), Timing shown
        IptvSubPolicy.MenuState extOn = new IptvSubPolicy.MenuState(
            true, false, false, "Pinewood.S02E03.WEB-DL", true, -1_500L, false, own
        );
        List<IptvSubPolicy.MenuRow> onRows = IptvSubPolicy.buildMenuRows(extOn);
        assertEquals(8, onRows.size());
        assertEquals(IptvSubPolicy.RowKind.OFF, onRows.get(0).kind);
        assertFalse(onRows.get(0).checked);
        assertEquals(IptvSubPolicy.RowKind.EMBEDDED, onRows.get(1).kind);
        assertFalse(onRows.get(1).checked);
        assertEquals(IptvSubPolicy.RowKind.EMBEDDED, onRows.get(2).kind);
        assertFalse(onRows.get(2).checked);
        assertEquals(IptvSubPolicy.RowKind.EXTERNAL, onRows.get(3).kind);
        assertEquals("Pinewood.S02E03.WEB-DL", onRows.get(3).label);
        assertTrue(onRows.get(3).checked);
        assertEquals(IptvSubPolicy.RowKind.GET_SUBTITLES, onRows.get(4).kind);
        assertEquals(IptvSubPolicy.RowKind.FIND_SUBTITLES, onRows.get(5).kind);
        assertEquals(IptvSubPolicy.RowKind.TIMING_HEADING, onRows.get(6).kind);
        assertEquals("Timing \u00b7 \u22121.5 s", onRows.get(6).label);
        assertEquals(IptvSubPolicy.RowKind.TIMING_CONTROLS, onRows.get(7).kind);

        // User switched to Off while found subtitle remains loaded: Off checked, found unchecked, Timing hidden
        IptvSubPolicy.MenuState off = new IptvSubPolicy.MenuState(
            true, false, false, "Pinewood.S02E03.WEB-DL", false, -1_500L, true, own
        );
        List<IptvSubPolicy.MenuRow> offRows = IptvSubPolicy.buildMenuRows(off);
        assertEquals(6, offRows.size());
        assertTrue(offRows.get(0).checked);
        assertFalse(offRows.get(1).checked);
        assertFalse(offRows.get(3).checked);

        // User switched to own English track: English checked, Off & found unchecked, Timing hidden
        IptvSubPolicy.MenuState embOn = new IptvSubPolicy.MenuState(
            true, false, false, "Pinewood.S02E03.WEB-DL", false, -1_500L, false, own
        );
        List<IptvSubPolicy.MenuRow> embRows = IptvSubPolicy.buildMenuRows(embOn);
        assertEquals(6, embRows.size());
        assertFalse(embRows.get(0).checked);
        assertTrue(embRows.get(1).checked);
        assertFalse(embRows.get(3).checked);
    }

    @Test
    public void autoMatchRowShownOnlyForAllowedActiveFoundSubtitleOutsidePipWhenSupportedAndAvailable() {
        List<IptvSubPolicy.EmbeddedOption> own = Collections.singletonList(
            new IptvSubPolicy.EmbeddedOption(0, 0, "English", false)
        );

        // Allowed film with active found subtitle, supported, available, not in PiP -> AUTO_MATCH row right under TIMING_HEADING
        IptvSubPolicy.MenuState offered = new IptvSubPolicy.MenuState(
            true, false, false, "Lantern.Bay.2024.WEB-DL", true, 0L, true, own, true, false, false
        );
        List<IptvSubPolicy.MenuRow> rows = IptvSubPolicy.buildMenuRows(offered);
        assertEquals(IptvSubPolicy.RowKind.TIMING_HEADING, rows.get(5).kind);
        assertEquals(IptvSubPolicy.RowKind.AUTO_MATCH, rows.get(6).kind);
        assertEquals("Auto-match timing", rows.get(6).label);
        assertTrue(rows.get(6).enabled);
        assertEquals(IptvSubPolicy.RowKind.TIMING_CONTROLS, rows.get(7).kind);

        // In Picture-in-Picture (small window) -> AUTO_MATCH row MUST NOT be offered
        assertFalse(IptvSubPolicy.canOfferAutoMatch(true, true, true, false, true));
        IptvSubPolicy.MenuState pip = new IptvSubPolicy.MenuState(
            true, false, false, "Lantern.Bay.2024.WEB-DL", true, 0L, true, own, true, false, true
        );
        for (IptvSubPolicy.MenuRow r : IptvSubPolicy.buildMenuRows(pip)) {
            assertFalse(r.kind == IptvSubPolicy.RowKind.AUTO_MATCH);
        }

        // Old web (autoMatchSupported = false) -> hidden
        assertFalse(IptvSubPolicy.canOfferAutoMatch(true, true, false, false, false));

        // Server 404/503 unavailable -> hidden for session
        assertFalse(IptvSubPolicy.canOfferAutoMatch(true, true, true, true, false));
        IptvSubPolicy.MenuState serverUnavail = new IptvSubPolicy.MenuState(
            true, false, false, "Lantern.Bay.2024.WEB-DL", true, 0L, true, own, true, true, false
        );
        for (IptvSubPolicy.MenuRow r : IptvSubPolicy.buildMenuRows(serverUnavail)) {
            assertFalse(r.kind == IptvSubPolicy.RowKind.AUTO_MATCH);
        }

        // Embedded subtitle active (extActive = false) or live/catch-up/recording (titleAllowed = false) -> hidden
        assertFalse(IptvSubPolicy.canOfferAutoMatch(true, false, true, false, false));
        assertFalse(IptvSubPolicy.canOfferAutoMatch(false, true, true, false, false));
    }
}
