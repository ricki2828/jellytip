package com.jellytip.phone;

import android.content.DialogInterface;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.OptIn;
import androidx.appcompat.app.AlertDialog;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.PlayerView;
import androidx.media3.ui.SubtitleView;
import com.getcapacitor.JSObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Native subtitle display, picker rows, and "Find subtitles" dialog for {@link PlayerActivity}.
 * Network, session rules, and persistence stay on the web side (IptvSubSession); this class only draws cues on
 * PlayerView's existing SubtitleView, enforces one subtitle at a time, and sends button presses back with openId.
 */
@OptIn(markerClass = UnstableApi.class)
final class IptvSubController {

    private static final long TIMING_FLUSH_MS = 1_500L;
    private static final long AUTO_MATCH_TICK_MS = 1_000L;

    static final class SavedPlayback {
        long positionMs;
        long durationMs;
        boolean playWhenReady = true;
        TrackSelectionParameters trackParams;
        PlaybackParameters playbackParams = PlaybackParameters.DEFAULT;
        float volume = 1f;
    }

    static final class LangChoice {
        final String code;
        final String label;

        LangChoice(String code, String label) {
            this.code = code;
            this.label = label;
        }
    }

    static final class SearchItem {
        final String id;
        final String name;
        final String meta;

        SearchItem(String id, String name, String meta) {
            this.id = id;
            this.name = name;
            this.meta = meta;
        }
    }

    private final PlayerActivity activity;
    private final Handler handler;
    private final String openId;
    private final boolean supported;
    private final boolean autoMatchSupported;
    private long startOffsetMs;

    private ExoPlayer player;
    private PlayerView playerView;

    private boolean visible = true;
    private boolean closing;

    private String subId;
    private String extLabel;
    private boolean active;
    private boolean restoring;
    private boolean userPickedOff;
    private long shiftMs;
    private boolean busy;
    private boolean unavailable;
    private boolean autoMatchUnavailable;
    private int pendingLocalShifts;

    // Pause-and-listen auto-match UI state (decisions live in AutoMatchPolicy; network lives on the web side)
    private final AutoMatchPolicy autoMatchPolicy = new AutoMatchPolicy();
    private SavedPlayback savedPlayback;
    private FrameLayout autoMatchOverlay;
    private LinearLayout autoMatchCard;
    private ProgressBar autoMatchBar;
    private TextView autoMatchEtaView;
    private TextView autoMatchCancelBtn;

    private IptvSubCues.Index cueIndex = IptvSubCues.Index.EMPTY;
    private List<IptvSubCues.TimedCue> lastRenderedTimed;
    private List<Cue> lastRenderedMedia3 = Collections.emptyList();

    // Native "Find subtitles" dialog state
    private AlertDialog searchDialog;
    private boolean[] searchDialogCancelHandled;
    private HorizontalScrollView searchLangScroll;
    private LinearLayout searchLangRow;
    private TextView searchStatusView;
    private LinearLayout searchListContainer;
    private TextView searchRetryButton;
    private String searchLanguage = "eng";
    private int searchSeq;
    private boolean searchDownloading;

    private final Runnable cueTick =
        new Runnable() {
            @Override
            public void run() {
                refreshCues(false);
            }
        };

    private final Runnable timingFlushTick =
        new Runnable() {
            @Override
            public void run() {
                if (!closing && supported) {
                    emitAction("flushTiming", 0, null, null);
                }
            }
        };

    // Keeps the web state machine's clock ticking even when WebView JS timers are asleep behind PlayerActivity,
    // and checks the phone's own 80 s monotonic watchdog so the viewer is never trapped.
    private final Runnable autoMatchTick =
        new Runnable() {
            @Override
            public void run() {
                if (closing || !autoMatchPolicy.isActive()) return;
                if (checkAutoMatchWatchdog()) return;
                emitAction("autoMatchTick", 0, null, null);
                handler.postDelayed(this, AUTO_MATCH_TICK_MS);
            }
        };

    private final Runnable autoMatchWatchdog =
        new Runnable() {
            @Override
            public void run() {
                if (!closing && autoMatchPolicy.isActive()) {
                    checkAutoMatchWatchdog();
                }
            }
        };

    private final Player.Listener playerListener =
        new Player.Listener() {
            @Override
            public void onTracksChanged(@NonNull Tracks tracks) {
                enforceExclusivity(tracks);
            }

            @Override
            public void onCues(@NonNull CueGroup cueGroup) {
                // Registered after PlayerView.setPlayer so this runs after PlayerView's ComponentListener.
                if (active && visible && !closing) {
                    applyToSubtitleView(lastRenderedMedia3);
                } else if (restoring && visible && !closing) {
                    applyToSubtitleView(Collections.<Cue>emptyList());
                }
            }

            @Override
            public void onEvents(@NonNull Player p, @NonNull Player.Events events) {
                if (
                    events.containsAny(
                        Player.EVENT_IS_PLAYING_CHANGED,
                        Player.EVENT_POSITION_DISCONTINUITY,
                        Player.EVENT_PLAYBACK_STATE_CHANGED,
                        Player.EVENT_PLAYBACK_PARAMETERS_CHANGED
                    )
                ) {
                    refreshCues(true);
                }
            }
        };

    IptvSubController(
        PlayerActivity activity,
        Handler handler,
        String openId,
        boolean live,
        boolean catchUp,
        boolean growing,
        boolean bridgeSupported,
        boolean autoMatchSupported,
        boolean initialRestoring,
        long startOffsetMs
    ) {
        this.activity = activity;
        this.handler = handler;
        this.openId = openId == null ? "" : openId;
        this.supported = IptvSubPolicy.isAllowedTitle(live, catchUp, growing, bridgeSupported);
        this.autoMatchSupported = this.supported && autoMatchSupported;
        this.startOffsetMs = Math.max(0L, startOffsetMs);
        this.restoring = this.supported && initialRestoring;
    }

    boolean isSupported() {
        return supported;
    }

    boolean isAutoMatchActive() {
        return autoMatchPolicy.isActive();
    }

    long getSavedPositionMs() {
        if (autoMatchPolicy.hasSavedPlayback()) return autoMatchPolicy.savedPositionMs();
        return savedPlayback != null ? savedPlayback.positionMs : 0L;
    }

    long getSavedDurationMs() {
        if (autoMatchPolicy.hasSavedPlayback()) return autoMatchPolicy.savedDurationMs();
        return savedPlayback != null ? savedPlayback.durationMs : 0L;
    }

    void setStartOffsetMs(long offsetMs) {
        this.startOffsetMs = Math.max(0L, offsetMs);
    }

    boolean handleBackPressed() {
        AutoMatchPolicy.BackDecision d = autoMatchPolicy.onBackPressed();
        if (d == AutoMatchPolicy.BackDecision.PASS_THROUGH) return false;
        if (d == AutoMatchPolicy.BackDecision.SEND_CANCEL) {
            updateAutoMatchOverlay(-1, "Cancelling...", false, true);
            emitAction("autoMatchCancel", 0, null, null);
            return true;
        }
        // Second Back while cancelling: always let the viewer out immediately without opening a stream.
        activity.closeFromAutoMatchBack();
        return true;
    }

    /** True while a found subtitle is active or restoring so automatic language rules never enable embedded subs. */
    boolean shouldBlockAutoSubtitles() {
        return supported && (active || restoring);
    }

    /** Attach after PlayerView.setPlayer(player) so onCues runs after PlayerView's own ComponentListener. */
    void onPlayerAttached(ExoPlayer newPlayer, PlayerView newView) {
        detachPlayer();
        this.player = newPlayer;
        this.playerView = newView;
        if (this.player != null) {
            this.player.addListener(playerListener);
            enforceExclusivity(this.player.getCurrentTracks());
            refreshCues(true);
        }
    }

    void detachPlayer() {
        stopCueTimer();
        if (this.player != null) {
            this.player.removeListener(playerListener);
            this.player = null;
        }
        this.playerView = null;
    }

    /** Tells the web side this openId's activity is up and ready to receive subtitle state. */
    void notifyReady() {
        if (supported && !closing) {
            emitAction("ready", 0, null, null);
        }
    }

    /** Activity visibility (onStart=true, onStop=false). Stays true in Picture-in-Picture so subtitles keep drawing. */
    void setVisible(boolean isVisible) {
        this.visible = isVisible;
        if (!isVisible) {
            stopCueTimer();
        } else {
            refreshCues(true);
        }
    }

    void onPipChanged(boolean pip) {
        if (pip) {
            dismissSearchDialog(true);
            if (autoMatchPolicy.isActive()) {
                hideAutoMatchOverlay();
                onTapCancelAutoMatch();
            }
        } else if (AutoMatchPolicy.shouldShowAutoMatchOverlay(autoMatchPolicy.isActive(), false) && autoMatchOverlay != null) {
            updateAutoMatchCardWidth();
            autoMatchOverlay.setVisibility(View.VISIBLE);
            autoMatchOverlay.bringToFront();
        }
        refreshCues(true);
    }

    void onConfigurationChanged() {
        updateAutoMatchCardWidth();
    }

    void onClose() {
        closing = true;
        boolean shouldAbort = autoMatchPolicy.onClose();
        stopCueTimer();
        handler.removeCallbacks(timingFlushTick);
        handler.removeCallbacks(autoMatchTick);
        handler.removeCallbacks(autoMatchWatchdog);
        hideAutoMatchOverlay();
        dismissSearchDialog(false);
        if (shouldAbort) {
            emitAction("autoMatchAbort", 0, null, null);
        }
    }

    /** Applies subtitle state pushed from the web IptvSubSession via PlayerPlugin.setSubtitles. */
    void applyState(
        String nextSubId,
        String nextLabel,
        boolean nextActive,
        boolean nextRestoring,
        boolean hasShift,
        long nextShiftMs,
        boolean nextBusy,
        boolean nextUnavailable,
        boolean nextAutoMatchUnavailable,
        List<IptvSubCues.TimedCue> nextCues
    ) {
        if (!supported || closing) return;
        IptvSubCues.Index builtCues = null;
        if (nextSubId != null && !nextSubId.isEmpty() && nextCues != null) {
            builtCues = IptvSubCues.Index.tryCreate(nextCues);
            if (builtCues == null) {
                onSubtitleRefused(IptvSubCues.TOO_LARGE_MESSAGE);
                return;
            }
        }
        boolean wasRestoring = this.restoring;
        boolean wasDrawingExternal = this.active || this.restoring;
        boolean trackChanged =
            (nextSubId == null && this.subId != null)
                || (nextSubId != null && !nextSubId.equals(this.subId));

        this.unavailable = nextUnavailable;
        if (nextAutoMatchUnavailable) this.autoMatchUnavailable = true;
        this.busy = nextBusy;
        this.restoring = nextRestoring;

        if (nextSubId == null || nextSubId.isEmpty()) {
            this.subId = null;
            this.extLabel = null;
            this.cueIndex = IptvSubCues.Index.EMPTY;
            this.active = false;
            this.pendingLocalShifts = 0;
        } else {
            this.subId = nextSubId;
            if (nextLabel != null && !nextLabel.isEmpty()) {
                this.extLabel = nextLabel;
            }
            if (nextCues != null) {
                this.cueIndex = builtCues;
            } else if (trackChanged) {
                this.cueIndex = IptvSubCues.Index.EMPTY;
            }
            this.active = nextActive && !this.cueIndex.isEmpty();
        }

        if (trackChanged) {
            this.pendingLocalShifts = 0;
        }
        if (hasShift) {
            if (pendingLocalShifts > 0) {
                pendingLocalShifts--;
            }
            if (pendingLocalShifts == 0) {
                this.shiftMs = IptvSubCues.clampShiftMs(nextShiftMs);
            }
        }

        IptvSubPolicy.RestoreEnd restoreEnd = IptvSubPolicy.resolveRestoreEnd(
            wasRestoring,
            this.active,
            this.restoring,
            this.userPickedOff,
            activity.isAlwaysSubsOn(),
            activity.hasSubtitleLangs()
        );

        if (this.active || this.restoring) {
            if (this.active) {
                this.userPickedOff = false;
                activity.markLanguagePrefsDone();
            }
            disableEmbeddedText();
        } else if (restoreEnd.enableEmbedded) {
            stopCueTimer();
            lastRenderedTimed = null;
            lastRenderedMedia3 = Collections.emptyList();
            applyToSubtitleView(Collections.<Cue>emptyList());
            activity.restoreOwnSubtitlesAfterFailedRestore(restoreEnd.applyAlwaysSubs, restoreEnd.checkForeignAudio);
        } else if (wasDrawingExternal) {
            stopCueTimer();
            lastRenderedTimed = null;
            lastRenderedMedia3 = Collections.emptyList();
            applyToSubtitleView(Collections.<Cue>emptyList());
        }

        if (nextCues != null && this.active && searchDownloading && searchDialog != null && searchDialog.isShowing()) {
            dismissSearchDialog(false);
        }

        refreshCues(true);
        activity.onSubtitleMenuStateChanged();
    }

    /** Refuses an oversized subtitle file without disturbing whatever subtitle is already on screen. */
    void onSubtitleRefused(String message) {
        if (!supported || closing) return;
        boolean wasRestoring = this.restoring;
        this.restoring = false;
        this.busy = false;
        this.searchDownloading = false;
        IptvSubPolicy.RestoreEnd restoreEnd = IptvSubPolicy.resolveRestoreEnd(
            wasRestoring,
            this.active,
            false,
            this.userPickedOff,
            activity.isAlwaysSubsOn(),
            activity.hasSubtitleLangs()
        );
        if (restoreEnd.enableEmbedded) {
            stopCueTimer();
            lastRenderedTimed = null;
            lastRenderedMedia3 = Collections.emptyList();
            applyToSubtitleView(Collections.<Cue>emptyList());
            activity.restoreOwnSubtitlesAfterFailedRestore(restoreEnd.applyAlwaysSubs, restoreEnd.checkForeignAudio);
        }
        String text = message != null && !message.isEmpty() ? message : IptvSubCues.TOO_LARGE_MESSAGE;
        if (searchDialog != null && searchDialog.isShowing() && searchStatusView != null) {
            searchStatusView.setText(text);
            searchStatusView.setTextColor(0xFFFF8A80);
            setListRowsEnabled(true);
        } else {
            activity.notice(text, false);
        }
        activity.onSubtitleMenuStateChanged();
    }

    /** Updates the native "Find subtitles" dialog with results or errors from the web side. */
    void applySearchResults(
        int seq,
        String language,
        List<LangChoice> languages,
        String status,
        List<SearchItem> results,
        String error,
        boolean isUnavailable
    ) {
        if (!supported || closing) return;
        if (isUnavailable) {
            this.unavailable = true;
            activity.onSubtitleMenuStateChanged();
        }
        if (searchDialog == null || !searchDialog.isShowing()) return;
        if (seq > 0 && seq < searchSeq) return;
        if (seq > 0) searchSeq = seq;
        if (language != null && !language.isEmpty()) searchLanguage = language;
        if (!"downloading".equals(status)) searchDownloading = false;

        renderLanguageBar(languages, isUnavailable);
        renderSearchBody(status, results, error, isUnavailable);
    }

    /**
     * Populates the Subtitles section of PlayerActivity's tracksMenu using {@link IptvSubPolicy#buildMenuRows}.
     * Returns true if any embedded or found subtitle track exists.
     */
    boolean buildSubtitleMenu(LinearLayout menu, Tracks tracks, TrackSelectionParameters params) {
        if (menu == null || player == null) return false;
        final List<Tracks.Group> textGroups = new ArrayList<>();
        List<IptvSubPolicy.EmbeddedOption> embedded = new ArrayList<>();
        int sequence = 0;
        Set<String> usedNames = new HashSet<>();

        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            int gIdx = textGroups.size();
            textGroups.add(group);
            for (int i = 0; i < group.length; i++) {
                if (!group.isTrackSupported(i)) continue;
                Format format = group.getTrackFormat(i);
                sequence++;
                String language =
                    format.language != null && !format.language.isEmpty() && !"und".equals(format.language)
                        ? Locale.forLanguageTag(format.language).getDisplayLanguage(Locale.getDefault())
                        : "";
                String name =
                    format.label != null && !format.label.isEmpty()
                        ? format.label
                        : !language.isEmpty()
                            ? language
                            : "Track " + sequence;
                if (!usedNames.add(name)) name += " \u00b7 Track " + sequence;
                embedded.add(new IptvSubPolicy.EmbeddedOption(gIdx, i, name, group.isTrackSelected(i)));
            }
        }

        boolean embeddedDisabled = params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT);
        IptvSubPolicy.MenuState state =
            new IptvSubPolicy.MenuState(
                supported,
                unavailable,
                busy,
                extLabel,
                active,
                shiftMs,
                embeddedDisabled,
                embedded,
                autoMatchSupported,
                autoMatchUnavailable,
                activity.isInPipMode()
            );
        List<IptvSubPolicy.MenuRow> rows = IptvSubPolicy.buildMenuRows(state);

        for (int i = 0; i < rows.size(); i++) {
            final IptvSubPolicy.MenuRow row = rows.get(i);
            switch (row.kind) {
                case OFF: {
                    TextView v = activity.createMenuPill(row.label + (row.checked ? " \u2713" : ""), 0xCC333333);
                    v.setOnClickListener(view -> onPickOff());
                    menu.addView(v, menuRowParams());
                    break;
                }
                case EMBEDDED: {
                    TextView v = activity.createMenuPill(row.label + (row.checked ? " \u2713" : ""), 0xCC333333);
                    v.setOnClickListener(view -> onPickEmbedded(textGroups.get(row.groupIndex), row.trackIndex));
                    menu.addView(v, menuRowParams());
                    break;
                }
                case EXTERNAL: {
                    TextView v = activity.createMenuPill(row.label + (row.checked ? " \u2713" : ""), 0xCC333333);
                    v.setOnClickListener(view -> onPickExternal());
                    menu.addView(v, menuRowParams());
                    break;
                }
                case EMPTY_MESSAGE:
                case TIMING_HEADING: {
                    menu.addView(activity.createMenuLabel(row.label));
                    break;
                }
                case GET_SUBTITLES: {
                    TextView v = activity.createMenuPill(row.label, row.enabled ? 0xCC333333 : 0x80333333);
                    v.setEnabled(row.enabled);
                    v.setAlpha(row.enabled ? 1f : 0.65f);
                    v.setOnClickListener(view -> onTapGetSubtitles());
                    menu.addView(v, menuRowParams());
                    break;
                }
                case FIND_SUBTITLES: {
                    TextView v = activity.createMenuPill(row.label, 0xCC333333);
                    v.setOnClickListener(view -> onTapFindSubtitles());
                    menu.addView(v, menuRowParams());
                    break;
                }
                case AUTO_MATCH: {
                    menu.addView(createAutoMatchRow(), menuRowParams());
                    break;
                }
                case TIMING_CONTROLS: {
                    addTimingControls(menu);
                    break;
                }
            }
        }
        return !embedded.isEmpty() || (supported && extLabel != null && !extLabel.isEmpty());
    }

    private View createAutoMatchRow() {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xCC333333);
        box.setPadding(dp(14), dp(9), dp(14), dp(9));
        box.setMinimumHeight(dp(48));
        box.setFocusable(true);
        box.setClickable(true);
        box.setContentDescription("Auto-match timing. Pauses the film for up to a minute");

        TextView title = new TextView(activity);
        title.setText("Auto-match timing");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(title);

        TextView hint = new TextView(activity);
        hint.setText("Pauses the film for up to a minute");
        hint.setTextColor(0xB8F2F0EC);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        box.addView(hint);

        box.setOnClickListener(v -> onTapAutoMatch());
        return box;
    }

    private void onTapAutoMatch() {
        long nowMs = SystemClock.elapsedRealtime();
        AutoMatchPolicy.StartDecision start = autoMatchPolicy.begin(
            autoMatchSupported,
            autoMatchUnavailable,
            active,
            closing,
            activity.isInPipMode(),
            PlayerPlugin.current != null,
            nowMs
        );
        if (start == AutoMatchPolicy.StartDecision.IGNORE) return;
        if (start == AutoMatchPolicy.StartDecision.REJECT_NO_BRIDGE) {
            activity.notice("Auto-match isn't available right now.", false);
            return;
        }
        activity.closeTracksMenuForSubtitles();
        SavedPlayback snap = new SavedPlayback();
        // Synchronously closes ExoPlayer and its HTTP stream before notifying the web state machine.
        activity.suspendForAutoMatch(snap);
        autoMatchPolicy.recordSavedPlayback(snap.positionMs, snap.durationMs);
        savedPlayback = snap;
        showAutoMatchOverlay(0, "Starting...", true, false);
        handler.removeCallbacks(autoMatchTick);
        handler.removeCallbacks(autoMatchWatchdog);
        handler.postDelayed(autoMatchTick, AUTO_MATCH_TICK_MS);
        handler.postDelayed(autoMatchWatchdog, AutoMatchPolicy.WATCHDOG_MS);
        emitAutoMatchStart(snap.positionMs, snap.durationMs);
    }

    private void onTapCancelAutoMatch() {
        if (closing) return;
        if (autoMatchPolicy.onTapCancel() != AutoMatchPolicy.CancelDecision.SEND_CANCEL) return;
        updateAutoMatchOverlay(-1, "Cancelling...", false, true);
        emitAction("autoMatchCancel", 0, null, null);
    }

    private boolean checkAutoMatchWatchdog() {
        AutoMatchPolicy.WatchdogDecision d = autoMatchPolicy.checkWatchdog(
            SystemClock.elapsedRealtime(),
            savedPlayback != null && activity.hasSavedMediaItem()
        );
        if (d == AutoMatchPolicy.WatchdogDecision.WAIT) return false;
        handler.removeCallbacks(autoMatchTick);
        handler.removeCallbacks(autoMatchWatchdog);
        hideAutoMatchOverlay();
        if (d == AutoMatchPolicy.WatchdogDecision.REOPEN_ONCE) {
            emitAction("autoMatchAbort", 0, null, null);
            SavedPlayback snap = savedPlayback;
            savedPlayback = null;
            if (snap != null) {
                activity.reopenAfterAutoMatch(null, null, startOffsetMs, snap);
                autoMatchPolicy.onReopenCompleted();
                activity.notice(AutoMatchPolicy.TIMEOUT_RESUME_NOTE, false);
                return true;
            }
        }
        // Keep savedPositionMs/savedDurationMs intact so close("error") preserves watching position.
        activity.closeFromAutoMatchError(AutoMatchPolicy.TRY_AGAIN_ERROR);
        return true;
    }

    // Receives state updates and reopen/close commands from the web state machine via PlayerPlugin.setAutoMatch.
    void applyAutoMatch(
        String phase,
        double progress,
        String etaText,
        boolean canCancel,
        boolean cancelling,
        String url,
        String mime,
        long newStartOffsetMs,
        String error
    ) {
        if (!autoMatchSupported || closing) return;
        AutoMatchPolicy.ServerCommandDecision d = autoMatchPolicy.onServerUpdate(phase, cancelling);
        if (d == AutoMatchPolicy.ServerCommandDecision.IGNORE) return;
        if (d == AutoMatchPolicy.ServerCommandDecision.REOPEN) {
            handler.removeCallbacks(autoMatchTick);
            handler.removeCallbacks(autoMatchWatchdog);
            hideAutoMatchOverlay();
            SavedPlayback snap = savedPlayback;
            savedPlayback = null;
            if (snap != null) {
                activity.reopenAfterAutoMatch(url, mime, newStartOffsetMs, snap);
                autoMatchPolicy.onReopenCompleted();
            }
            return;
        }
        if (d == AutoMatchPolicy.ServerCommandDecision.CLOSE_WITH_ERROR) {
            handler.removeCallbacks(autoMatchTick);
            handler.removeCallbacks(autoMatchWatchdog);
            hideAutoMatchOverlay();
            // Do NOT clear savedPlayback/autoMatchPolicy saved position before close() reads it.
            activity.closeFromAutoMatchError(error);
            return;
        }
        int pct = (int) Math.round(Math.max(0.0, Math.min(1.0, progress)) * 100.0);
        updateAutoMatchOverlay(pct, etaText, canCancel, autoMatchPolicy.isCancelling() || cancelling);
    }

    private void showAutoMatchOverlay(int pct, String etaText, boolean canCancel, boolean cancelling) {
        FrameLayout root = activity.getOverlayRoot();
        if (root == null) return;
        if (autoMatchOverlay == null) {
            FrameLayout backdrop = new FrameLayout(activity);
            backdrop.setBackgroundColor(0x9408080A);
            backdrop.setClickable(true);
            backdrop.setFocusable(false);

            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xF016161C);
            bg.setCornerRadius(dp(14));
            bg.setStroke(dp(1), 0x24FFFFFF);
            card.setBackground(bg);
            card.setPadding(dp(22), dp(20), dp(22), dp(20));

            TextView heading = new TextView(activity);
            heading.setText("Matching subtitles to the sound...");
            heading.setTextColor(0xFFF2F0EC);
            heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(heading);

            autoMatchBar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            autoMatchBar.setIndeterminate(false);
            autoMatchBar.setMax(100);
            autoMatchBar.setProgress(Math.max(4, pct));
            autoMatchBar.setContentDescription("Auto-match progress");
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8));
            barLp.topMargin = dp(14);
            card.addView(autoMatchBar, barLp);

            autoMatchEtaView = new TextView(activity);
            autoMatchEtaView.setTextColor(0xADF2F0EC);
            autoMatchEtaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            autoMatchEtaView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            LinearLayout.LayoutParams etaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            etaLp.topMargin = dp(10);
            card.addView(autoMatchEtaView, etaLp);

            LinearLayout actions = new LinearLayout(activity);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.END);
            LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            actLp.topMargin = dp(16);

            autoMatchCancelBtn = activity.createMenuPill("Cancel", 0xFFF2F0EC);
            autoMatchCancelBtn.setTextColor(0xFF08080A);
            autoMatchCancelBtn.setTypeface(Typeface.DEFAULT_BOLD);
            autoMatchCancelBtn.setGravity(Gravity.CENTER);
            autoMatchCancelBtn.setMinWidth(dp(108));
            autoMatchCancelBtn.setMinHeight(dp(44));
            autoMatchCancelBtn.setFocusable(true);
            autoMatchCancelBtn.setFocusableInTouchMode(true);
            autoMatchCancelBtn.setContentDescription("Cancel auto-match");
            autoMatchCancelBtn.setOnClickListener(v -> onTapCancelAutoMatch());
            actions.addView(autoMatchCancelBtn);
            card.addView(actions, actLp);

            autoMatchCard = card;
            int cardWidth = AutoMatchPolicy.calmCardWidthPx(
                activity.getResources().getDisplayMetrics().widthPixels,
                dp(340),
                dp(20)
            );
            FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(cardWidth, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
            cardLp.leftMargin = dp(20);
            cardLp.rightMargin = dp(20);
            backdrop.addView(card, cardLp);
            root.addView(backdrop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            autoMatchOverlay = backdrop;
        }
        updateAutoMatchCardWidth();
        updateAutoMatchOverlay(pct, etaText, canCancel, cancelling);
        if (AutoMatchPolicy.shouldShowAutoMatchOverlay(autoMatchPolicy.isActive(), activity.isInPipMode())) {
            autoMatchOverlay.setVisibility(View.VISIBLE);
            autoMatchOverlay.bringToFront();
            if (autoMatchCancelBtn != null) {
                autoMatchCancelBtn.requestFocus();
            }
        }
    }

    private void updateAutoMatchCardWidth() {
        if (autoMatchCard == null) return;
        ViewGroup.LayoutParams raw = autoMatchCard.getLayoutParams();
        if (!(raw instanceof FrameLayout.LayoutParams)) return;
        int want = AutoMatchPolicy.calmCardWidthPx(
            activity.getResources().getDisplayMetrics().widthPixels,
            dp(340),
            dp(20)
        );
        if (raw.width != want) {
            raw.width = want;
            autoMatchCard.setLayoutParams(raw);
        }
    }

    private void updateAutoMatchOverlay(int pct, String etaText, boolean canCancel, boolean cancelling) {
        if (autoMatchBar != null && pct >= 0) {
            autoMatchBar.setProgress(Math.max(4, Math.min(100, pct)));
        }
        if (autoMatchEtaView != null && etaText != null && !etaText.isEmpty()) {
            autoMatchEtaView.setText(etaText);
        }
        if (autoMatchCancelBtn != null) {
            autoMatchCancelBtn.setEnabled(canCancel);
            autoMatchCancelBtn.setAlpha(canCancel ? 1f : 0.6f);
            autoMatchCancelBtn.setText(cancelling ? "Cancelling..." : "Cancel");
        }
    }

    private void hideAutoMatchOverlay() {
        if (autoMatchOverlay != null) {
            autoMatchOverlay.setVisibility(View.GONE);
        }
    }

    private void emitAutoMatchStart(long positionMs, long durationMs) {
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null) return;
        JSObject o = new JSObject();
        o.put("openId", openId);
        o.put("action", "autoMatchStart");
        o.put("positionMs", Math.max(0L, positionMs));
        o.put("durationMs", Math.max(0L, durationMs));
        p.emit("subtitleAction", o);
    }

    private void addTimingControls(LinearLayout menu) {
        LinearLayout nudgeRow = new LinearLayout(activity);
        nudgeRow.setOrientation(LinearLayout.HORIZONTAL);

        TextView minus = activity.createMenuPill("\u22120.5 s", 0xCC333333);
        minus.setGravity(Gravity.CENTER);
        minus.setContentDescription("Subtitles 0.5 seconds earlier");
        minus.setOnClickListener(v -> onTapNudge(-1));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mp.rightMargin = dp(6);
        nudgeRow.addView(minus, mp);

        TextView plus = activity.createMenuPill("+0.5 s", 0xCC333333);
        plus.setGravity(Gravity.CENTER);
        plus.setContentDescription("Subtitles 0.5 seconds later");
        plus.setOnClickListener(v -> onTapNudge(1));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nudgeRow.addView(plus, pp);

        menu.addView(nudgeRow, menuRowParams());

        TextView reset = activity.createMenuPill("Reset timing", 0xCC333333);
        reset.setGravity(Gravity.CENTER);
        reset.setOnClickListener(v -> onTapResetTiming());
        menu.addView(reset, menuRowParams());
    }

    private LinearLayout.LayoutParams menuRowParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        return lp;
    }

    private void onPickOff() {
        if (player == null) return;
        userPickedOff = true;
        disableEmbeddedText();
        activity.markLanguagePrefsDone();
        boolean hadExt = active || restoring;
        active = false;
        restoring = false;
        busy = false;
        stopCueTimer();
        handler.removeCallbacks(timingFlushTick);
        if (hadExt) {
            lastRenderedTimed = null;
            lastRenderedMedia3 = Collections.emptyList();
            applyToSubtitleView(Collections.<Cue>emptyList());
        }
        if (supported) emitAction("off", 0, null, null);
        activity.onSubtitleMenuStateChanged();
    }

    private void onPickEmbedded(Tracks.Group group, int index) {
        if (player == null) return;
        userPickedOff = false;
        boolean hadExt = active || restoring;
        active = false;
        restoring = false;
        busy = false;
        stopCueTimer();
        handler.removeCallbacks(timingFlushTick);
        if (hadExt) {
            lastRenderedTimed = null;
            lastRenderedMedia3 = Collections.emptyList();
            applyToSubtitleView(Collections.<Cue>emptyList());
        }
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon();
        b.clearOverridesOfType(C.TRACK_TYPE_TEXT);
        b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false);
        b.addOverride(new TrackSelectionOverride(group.getMediaTrackGroup(), index));
        activity.markLanguagePrefsDone();
        player.setTrackSelectionParameters(b.build());
        if (supported) emitAction("embedded", 0, null, null);
        activity.onSubtitleMenuStateChanged();
    }

    private void onPickExternal() {
        if (!supported || player == null || subId == null || cueIndex.isEmpty()) return;
        userPickedOff = false;
        disableEmbeddedText();
        activity.markLanguagePrefsDone();
        restoring = false;
        active = true;
        refreshCues(true);
        emitAction("external", 0, null, null);
        activity.onSubtitleMenuStateChanged();
    }

    private void onTapGetSubtitles() {
        if (!supported || busy || unavailable) return;
        busy = true;
        activity.onSubtitleMenuStateChanged();
        emitAction("get", 0, null, null);
    }

    private void onTapFindSubtitles() {
        if (!supported || unavailable) return;
        activity.closeTracksMenuForSubtitles();
        openSearchDialog();
        emitAction("search", 0, null, null);
    }

    private void onTapNudge(int dir) {
        if (!supported || !active) return;
        long next = IptvSubCues.stepShiftMs(shiftMs, dir);
        if (next != shiftMs) {
            shiftMs = next;
            pendingLocalShifts++;
        }
        refreshCues(true);
        activity.onSubtitleMenuStateChanged();
        emitAction("nudge", dir, null, null);
        scheduleTimingFlush();
    }

    private void onTapResetTiming() {
        if (!supported || !active) return;
        if (shiftMs != 0L) {
            shiftMs = 0L;
            pendingLocalShifts++;
        }
        refreshCues(true);
        activity.onSubtitleMenuStateChanged();
        emitAction("reset", 0, null, null);
        scheduleTimingFlush();
    }

    private void scheduleTimingFlush() {
        handler.removeCallbacks(timingFlushTick);
        handler.postDelayed(timingFlushTick, TIMING_FLUSH_MS);
    }

    private void openSearchDialog() {
        dismissSearchDialog(false);
        searchDownloading = false;

        LinearLayout box = new LinearLayout(activity) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int screenH = activity.getResources().getDisplayMetrics().heightPixels;
                int maxH = Math.min(dp(560), Math.max(dp(220), screenH - dp(32)));
                int mode = MeasureSpec.getMode(heightMeasureSpec);
                int size = MeasureSpec.getSize(heightMeasureSpec);
                int capped = (mode == MeasureSpec.UNSPECIFIED) ? maxH : Math.min(size, maxH);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST));
            }
        };
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(0xFF1A1A1A);
        box.setPadding(dp(14), dp(10), dp(14), dp(10));

        TextView heading = new TextView(activity);
        heading.setText("Find subtitles");
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setSingleLine(true);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(heading);

        searchLangScroll = new HorizontalScrollView(activity);
        searchLangScroll.setHorizontalScrollBarEnabled(false);
        searchLangScroll.setVisibility(View.GONE);
        searchLangRow = new LinearLayout(activity);
        searchLangRow.setOrientation(LinearLayout.HORIZONTAL);
        searchLangScroll.addView(searchLangRow);
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lslp.topMargin = dp(6);
        box.addView(searchLangScroll, lslp);

        searchStatusView = new TextView(activity);
        searchStatusView.setText("Searching for subtitles\u2026");
        searchStatusView.setTextColor(0xFFCCCCCC);
        searchStatusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchStatusView.setMaxLines(2);
        searchStatusView.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(6);
        box.addView(searchStatusView, slp);

        ScrollView listScroll = new ScrollView(activity);
        searchListContainer = new LinearLayout(activity);
        searchListContainer.setOrientation(LinearLayout.VERTICAL);
        listScroll.addView(searchListContainer);
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        listLp.topMargin = dp(6);
        box.addView(listScroll, listLp);

        LinearLayout footer = new LinearLayout(activity);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.topMargin = dp(8);

        searchRetryButton = activity.createMenuPill("Try again", 0xCC333333);
        searchRetryButton.setSingleLine(true);
        searchRetryButton.setVisibility(View.GONE);
        searchRetryButton.setOnClickListener(v -> startLanguageSearch(searchLanguage));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.rightMargin = dp(8);
        footer.addView(searchRetryButton, rlp);

        TextView closeBtn = activity.createMenuPill("Close", 0xCC333333);
        closeBtn.setSingleLine(true);
        closeBtn.setOnClickListener(v -> dismissSearchDialog(true));
        footer.addView(closeBtn);
        box.addView(footer, flp);

        final boolean[] cancelHandled = new boolean[] { false };
        final AlertDialog dialog = new AlertDialog.Builder(activity).setView(box).setCancelable(true).create();
        dialog.setOnDismissListener(
            new DialogInterface.OnDismissListener() {
                @Override
                public void onDismiss(DialogInterface d) {
                    if (searchDialog == dialog) {
                        clearSearchDialogState();
                    }
                    if (!cancelHandled[0] && !closing) {
                        cancelHandled[0] = true;
                        emitAction("cancelSearch", 0, null, null);
                    }
                }
            }
        );
        searchDialog = dialog;
        searchDialogCancelHandled = cancelHandled;
        dialog.show();
    }

    private void clearSearchDialogState() {
        searchDialog = null;
        searchDialogCancelHandled = null;
        searchLangScroll = null;
        searchLangRow = null;
        searchStatusView = null;
        searchListContainer = null;
        searchRetryButton = null;
        searchDownloading = false;
    }

    private void dismissSearchDialog(boolean notifyCancel) {
        AlertDialog d = searchDialog;
        boolean[] handled = searchDialogCancelHandled;
        if (d == null) return;
        clearSearchDialogState();
        if (handled != null) {
            handled[0] = true;
        }
        try {
            if (d.isShowing()) d.dismiss();
        } catch (IllegalArgumentException ignored) {
            // Window already detached
        }
        if (notifyCancel && !closing) {
            emitAction("cancelSearch", 0, null, null);
        }
    }

    private void startLanguageSearch(String langCode) {
        if (searchDialog == null || !searchDialog.isShowing() || searchDownloading) return;
        searchLanguage = langCode;
        if (searchStatusView != null) {
            searchStatusView.setText("Searching for subtitles\u2026");
            searchStatusView.setTextColor(0xFFCCCCCC);
        }
        if (searchListContainer != null) searchListContainer.removeAllViews();
        if (searchRetryButton != null) searchRetryButton.setVisibility(View.GONE);
        emitAction("search", 0, langCode, null);
    }

    private void renderLanguageBar(List<LangChoice> languages, boolean isUnavailable) {
        if (searchLangRow == null) return;
        searchLangRow.removeAllViews();
        if (isUnavailable || languages == null || languages.isEmpty()) {
            if (searchLangScroll != null) searchLangScroll.setVisibility(View.GONE);
            return;
        }
        if (searchLangScroll != null) searchLangScroll.setVisibility(View.VISIBLE);
        for (int i = 0; i < languages.size(); i++) {
            final LangChoice lc = languages.get(i);
            boolean selected = lc.code.equals(searchLanguage);
            TextView chip = activity.createMenuPill(lc.label, selected ? 0xFF2E7D32 : 0xCC333333);
            chip.setSingleLine(true);
            chip.setEnabled(!searchDownloading);
            chip.setOnClickListener(v -> {
                if (!lc.code.equals(searchLanguage)) startLanguageSearch(lc.code);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.leftMargin = dp(6);
            searchLangRow.addView(chip, lp);
        }
    }

    private void renderSearchBody(String status, List<SearchItem> results, String error, boolean isUnavailable) {
        if (searchStatusView == null || searchListContainer == null || searchRetryButton == null) return;
        searchListContainer.removeAllViews();
        if ("searching".equals(status)) {
            searchStatusView.setText("Searching for subtitles\u2026");
            searchStatusView.setTextColor(0xFFCCCCCC);
            searchRetryButton.setVisibility(View.GONE);
            return;
        }
        if ("downloading".equals(status)) {
            searchStatusView.setText("Loading subtitle\u2026");
            searchStatusView.setTextColor(0xFFCCCCCC);
            searchRetryButton.setVisibility(View.GONE);
            return;
        }
        if ("empty".equals(status)) {
            searchStatusView.setText("No subtitles found for this language.");
            searchStatusView.setTextColor(0xFFCCCCCC);
            searchRetryButton.setVisibility(View.VISIBLE);
            return;
        }
        if ("error".equals(status)) {
            searchStatusView.setText(error != null && !error.isEmpty() ? error : "Couldn't load subtitles right now.");
            searchStatusView.setTextColor(0xFFFF8A80);
            searchRetryButton.setVisibility(isUnavailable ? View.GONE : View.VISIBLE);
            return;
        }

        // "results"
        int count = results == null ? 0 : results.size();
        searchStatusView.setText(count == 1 ? "1 subtitle found" : count + " subtitles found");
        searchStatusView.setTextColor(0xFFCCCCCC);
        searchRetryButton.setVisibility(View.GONE);
        if (results == null) return;

        for (int i = 0; i < results.size(); i++) {
            final SearchItem item = results.get(i);
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setBackgroundColor(0xCC2C2C2C);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setMinimumHeight(dp(48));

            TextView name = new TextView(activity);
            name.setText(item.name);
            name.setTextColor(Color.WHITE);
            name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            row.addView(name);

            if (item.meta != null && !item.meta.isEmpty()) {
                TextView meta = new TextView(activity);
                meta.setText(item.meta);
                meta.setTextColor(0xFFB0B0B0);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                row.addView(meta);
            }

            row.setOnClickListener(v -> {
                if (searchDownloading) return;
                searchDownloading = true;
                searchStatusView.setText("Loading subtitle\u2026");
                searchStatusView.setTextColor(0xFFCCCCCC);
                setListRowsEnabled(false);
                emitAction("pick", 0, searchLanguage, item.id);
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) lp.topMargin = dp(6);
            searchListContainer.addView(row, lp);
        }
    }

    private void setListRowsEnabled(boolean enabled) {
        if (searchListContainer == null) return;
        for (int i = 0; i < searchListContainer.getChildCount(); i++) {
            View child = searchListContainer.getChildAt(i);
            child.setEnabled(enabled);
            child.setAlpha(enabled ? 1f : 0.55f);
        }
    }

    private void enforceExclusivity(Tracks tracks) {
        if (!supported || player == null) return;
        IptvSubPolicy.Exclusivity ex = IptvSubPolicy.resolve(active, restoring, hasSelectedText(tracks));
        if (ex.disableEmbedded) {
            disableEmbeddedText();
        }
    }

    private void disableEmbeddedText() {
        if (player == null) return;
        TrackSelectionParameters cur = player.getTrackSelectionParameters();
        if (!cur.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
            player.setTrackSelectionParameters(cur.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build());
        }
    }

    private static boolean hasSelectedText(Tracks tracks) {
        if (tracks == null) return false;
        for (Tracks.Group group : tracks.getGroups()) {
            if (group.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < group.length; i++) {
                if (group.isTrackSelected(i)) return true;
            }
        }
        return false;
    }

    private void stopCueTimer() {
        handler.removeCallbacks(cueTick);
    }

    private void refreshCues(boolean forceApply) {
        stopCueTimer();
        if (!IptvSubPolicy.shouldRenderExternal(active, !cueIndex.isEmpty(), visible, closing)) {
            if (restoring && visible && !closing) {
                applyToSubtitleView(Collections.<Cue>emptyList());
            }
            return;
        }
        if (player == null) return;
        long posMs = player.getCurrentPosition();
        IptvSubCues.Evaluation eval = cueIndex.evaluate(posMs, startOffsetMs, shiftMs);
        if (forceApply || !eval.active.equals(lastRenderedTimed)) {
            lastRenderedTimed = eval.active;
            lastRenderedMedia3 = toMedia3Cues(eval.active);
            applyToSubtitleView(lastRenderedMedia3);
        }
        if (IptvSubPolicy.shouldScheduleWake(active, !cueIndex.isEmpty(), player.isPlaying(), visible, closing)) {
            float speed = player.getPlaybackParameters().speed;
            Long delay = IptvSubCues.wakeDelayMs(eval.nextChangeInMs, speed);
            if (delay != null) {
                handler.postDelayed(cueTick, delay.longValue());
            }
        }
    }

    private void applyToSubtitleView(List<Cue> cues) {
        if (playerView == null) return;
        SubtitleView sv = playerView.getSubtitleView();
        if (sv != null) {
            sv.setCues(cues);
        }
    }

    private static List<Cue> toMedia3Cues(List<IptvSubCues.TimedCue> timed) {
        if (timed == null || timed.isEmpty()) return Collections.emptyList();
        List<Cue> out = new ArrayList<>(timed.size());
        for (int i = 0; i < timed.size(); i++) {
            IptvSubCues.TimedCue c = timed.get(i);
            CharSequence cs;
            if (c.italics.isEmpty()) {
                cs = c.text;
            } else {
                SpannableString span = new SpannableString(c.text);
                int len = span.length();
                for (int k = 0; k < c.italics.size(); k++) {
                    IptvSubCues.ItalicSpan sp = c.italics.get(k);
                    int s = Math.max(0, Math.min(len, sp.start));
                    int e = Math.max(s, Math.min(len, sp.end));
                    if (e > s) {
                        span.setSpan(new StyleSpan(Typeface.ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    }
                }
                cs = span;
            }
            out.add(new Cue.Builder().setText(cs).build());
        }
        return out;
    }

    private void emitAction(String action, int delta, String language, String remoteId) {
        PlayerPlugin p = PlayerPlugin.current;
        if (p == null) return;
        JSObject o = new JSObject();
        o.put("openId", openId);
        o.put("action", action);
        if (delta != 0) o.put("delta", delta);
        if (language != null && !language.isEmpty()) o.put("language", language);
        if (remoteId != null && !remoteId.isEmpty()) o.put("remoteId", remoteId);
        p.emit("subtitleAction", o);
    }

    private int dp(int v) {
        return Math.round(v * activity.getResources().getDisplayMetrics().density);
    }
}
