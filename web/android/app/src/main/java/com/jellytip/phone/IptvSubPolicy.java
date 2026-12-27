package com.jellytip.phone;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure-Java rules for IPTV external subtitles in the phone player:
 * title eligibility, one-subtitle-at-a-time exclusivity, wake scheduling gates, and subtitle picker menu rows.
 */
final class IptvSubPolicy {

    private IptvSubPolicy() {}

    /**
     * External IPTV subtitles are ONLY for films and series episodes when the web side supports them.
     * Never allowed for live channels, catch-up, recordings (growing), or old web versions without support.
     */
    static boolean isAllowedTitle(boolean live, boolean catchUp, boolean growing, boolean bridgeSupported) {
        return !live && !catchUp && !growing && bridgeSupported;
    }

    enum RenderSource {
        NONE,
        EMBEDDED,
        EXTERNAL
    }

    /** Single-subtitle decision across own (embedded) tracks and the found (external) track. */
    static final class Exclusivity {
        final RenderSource source;
        /** True when ExoPlayer's own text tracks must be disabled (including tracks that arrive late). */
        final boolean disableEmbedded;
        /** True when automatic language/foreign-audio rules must not enable an embedded text track. */
        final boolean blockAutoTracks;

        Exclusivity(RenderSource source, boolean disableEmbedded, boolean blockAutoTracks) {
            this.source = source;
            this.disableEmbedded = disableEmbedded;
            this.blockAutoTracks = blockAutoTracks;
        }
    }

    /**
     * Enforces at most one subtitle at a time in every arrival order.
     * While a found subtitle is active or restoring from the server, own tracks must stay off.
     */
    static Exclusivity resolve(boolean externalActive, boolean externalRestoring, boolean embeddedSelected) {
        if (externalActive) {
            return new Exclusivity(RenderSource.EXTERNAL, embeddedSelected, true);
        }
        if (externalRestoring) {
            return new Exclusivity(RenderSource.NONE, embeddedSelected, true);
        }
        if (embeddedSelected) {
            return new Exclusivity(RenderSource.EMBEDDED, false, false);
        }
        return new Exclusivity(RenderSource.NONE, false, false);
    }

    /** Decision for own (embedded) subtitles when a remembered-subtitle restore finishes. */
    static final class RestoreEnd {
        /** Re-enable C.TRACK_TYPE_TEXT so default/forced embedded subtitles work as if no restore happened. */
        final boolean enableEmbedded;
        /** Apply the user's "Always subtitles" preferred text languages (when alwaysSubsOn and subLangs exist). */
        final boolean applyAlwaysSubs;
        /** Run foreign-audio auto-subtitle check against current tracks (when alwaysSubsOn did not apply). */
        final boolean checkForeignAudio;

        RestoreEnd(boolean enableEmbedded, boolean applyAlwaysSubs, boolean checkForeignAudio) {
            this.enableEmbedded = enableEmbedded;
            this.applyAlwaysSubs = applyAlwaysSubs;
            this.checkForeignAudio = checkForeignAudio;
        }
    }

    private static final RestoreEnd RESTORE_END_KEEP = new RestoreEnd(false, false, false);

    /**
     * Decides what happens to own subtitles when a restore ends.
     * - If the viewer chose Off, Off stays off.
     * - If the found subtitle activated, still restores, or no restore was running, leave own tracks alone.
     * - If the remembered subtitle failed before any viewer Off pick, leave the film exactly as if there had
     *   been no remembered subtitle: re-enable text tracks and run alwaysSubs or foreign-audio rules.
     */
    static RestoreEnd resolveRestoreEnd(
        boolean wasRestoring,
        boolean nextExternalActive,
        boolean nextRestoring,
        boolean userPickedOff,
        boolean alwaysSubsOn,
        boolean hasSubLangs
    ) {
        if (!wasRestoring || nextExternalActive || nextRestoring || userPickedOff) {
            return RESTORE_END_KEEP;
        }
        boolean applyAlways = alwaysSubsOn && hasSubLangs;
        return new RestoreEnd(true, applyAlways, !applyAlways);
    }

    /** True when the current paused/playing frame should render external cues (stops when hidden or closing). */
    static boolean shouldRenderExternal(boolean externalActive, boolean hasCues, boolean activityVisible, boolean closing) {
        return externalActive && hasCues && activityVisible && !closing;
    }

    /** True when a future wake-up timer may be scheduled (never while paused, hidden, or closing; works in PiP). */
    static boolean shouldScheduleWake(
        boolean externalActive,
        boolean hasCues,
        boolean isPlaying,
        boolean activityVisible,
        boolean closing
    ) {
        return externalActive && hasCues && isPlaying && activityVisible && !closing;
    }

    // Auto-match timing row is offered ONLY for allowed films/episodes with an active found subtitle,
    // when both web and native APK support it, the server has not marked it unavailable, and not in PiP.
    static boolean canOfferAutoMatch(
        boolean titleAllowed,
        boolean extActive,
        boolean autoMatchSupported,
        boolean autoMatchUnavailable,
        boolean inPip
    ) {
        return titleAllowed && extActive && autoMatchSupported && !autoMatchUnavailable && !inPip;
    }

    // ---- Subtitle picker menu rows ----

    enum RowKind {
        OFF,
        EMBEDDED,
        EXTERNAL,
        EMPTY_MESSAGE,
        GET_SUBTITLES,
        FIND_SUBTITLES,
        TIMING_HEADING,
        AUTO_MATCH,
        TIMING_CONTROLS
    }

    static final class EmbeddedOption {
        final int groupIndex;
        final int trackIndex;
        final String label;
        final boolean selected;

        EmbeddedOption(int groupIndex, int trackIndex, String label, boolean selected) {
            this.groupIndex = groupIndex;
            this.trackIndex = trackIndex;
            this.label = label;
            this.selected = selected;
        }
    }

    static final class MenuState {
        final boolean supported;
        final boolean unavailable;
        final boolean busy;
        final String extLabel;
        final boolean extActive;
        final long shiftMs;
        final boolean embeddedDisabled;
        final List<EmbeddedOption> embedded;
        final boolean autoMatchSupported;
        final boolean autoMatchUnavailable;
        final boolean inPip;

        MenuState(
            boolean supported,
            boolean unavailable,
            boolean busy,
            String extLabel,
            boolean extActive,
            long shiftMs,
            boolean embeddedDisabled,
            List<EmbeddedOption> embedded
        ) {
            this(supported, unavailable, busy, extLabel, extActive, shiftMs, embeddedDisabled, embedded, false, false, false);
        }

        MenuState(
            boolean supported,
            boolean unavailable,
            boolean busy,
            String extLabel,
            boolean extActive,
            long shiftMs,
            boolean embeddedDisabled,
            List<EmbeddedOption> embedded,
            boolean autoMatchSupported,
            boolean autoMatchUnavailable,
            boolean inPip
        ) {
            this.supported = supported;
            this.unavailable = unavailable;
            this.busy = busy;
            this.extLabel = extLabel;
            this.extActive = extActive;
            this.shiftMs = shiftMs;
            this.embeddedDisabled = embeddedDisabled;
            this.embedded = embedded == null ? Collections.<EmbeddedOption>emptyList() : embedded;
            this.autoMatchSupported = autoMatchSupported;
            this.autoMatchUnavailable = autoMatchUnavailable;
            this.inPip = inPip;
        }
    }

    static final class MenuRow {
        final RowKind kind;
        final String label;
        final boolean checked;
        final boolean enabled;
        final int groupIndex;
        final int trackIndex;

        MenuRow(RowKind kind, String label, boolean checked, boolean enabled, int groupIndex, int trackIndex) {
            this.kind = kind;
            this.label = label;
            this.checked = checked;
            this.enabled = enabled;
            this.groupIndex = groupIndex;
            this.trackIndex = trackIndex;
        }

        static MenuRow of(RowKind kind, String label, boolean checked, boolean enabled) {
            return new MenuRow(kind, label, checked, enabled, -1, -1);
        }
    }

    /**
     * Builds the Subtitles section rows in the native picker's order:
     * Off, own tracks, the found one (when loaded), Get subtitles (busy: "Searching for subtitles…"),
     * Find subtitles…, and Timing while a found one is on.
     */
    static List<MenuRow> buildMenuRows(MenuState s) {
        List<MenuRow> rows = new ArrayList<>();
        boolean hasExtTrack = s.supported && s.extLabel != null && !s.extLabel.trim().isEmpty();
        boolean extActive = hasExtTrack && s.extActive;

        boolean anyEmbeddedSelected = false;
        if (!s.embeddedDisabled && !extActive) {
            for (int i = 0; i < s.embedded.size(); i++) {
                if (s.embedded.get(i).selected) {
                    anyEmbeddedSelected = true;
                    break;
                }
            }
        }

        boolean offChecked = !extActive && !anyEmbeddedSelected;
        rows.add(MenuRow.of(RowKind.OFF, "Off", offChecked, true));

        for (int i = 0; i < s.embedded.size(); i++) {
            EmbeddedOption opt = s.embedded.get(i);
            boolean checked = !extActive && !s.embeddedDisabled && opt.selected;
            rows.add(new MenuRow(RowKind.EMBEDDED, opt.label, checked, true, opt.groupIndex, opt.trackIndex));
        }

        if (hasExtTrack) {
            rows.add(MenuRow.of(RowKind.EXTERNAL, s.extLabel.trim(), extActive, true));
        }

        boolean showActions = s.supported && !s.unavailable;
        if (s.embedded.isEmpty() && !hasExtTrack && !showActions) {
            rows.add(MenuRow.of(RowKind.EMPTY_MESSAGE, "No selectable subtitle tracks.", false, false));
        }

        if (showActions) {
            rows.add(
                MenuRow.of(
                    RowKind.GET_SUBTITLES,
                    s.busy ? "Searching for subtitles\u2026" : "Get subtitles",
                    false,
                    !s.busy
                )
            );
            rows.add(MenuRow.of(RowKind.FIND_SUBTITLES, "Find subtitles\u2026", false, true));
        }

        if (extActive) {
            rows.add(MenuRow.of(RowKind.TIMING_HEADING, "Timing \u00b7 " + IptvSubCues.formatShift(s.shiftMs), false, false));
            if (canOfferAutoMatch(showActions, true, s.autoMatchSupported, s.autoMatchUnavailable, s.inPip)) {
                rows.add(MenuRow.of(RowKind.AUTO_MATCH, "Auto-match timing", false, true));
            }
            rows.add(MenuRow.of(RowKind.TIMING_CONTROLS, "", false, true));
        }

        return Collections.unmodifiableList(rows);
    }
}
