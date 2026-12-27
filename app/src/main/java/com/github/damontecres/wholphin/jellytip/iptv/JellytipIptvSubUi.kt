package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import com.github.damontecres.wholphin.ui.AppColors
import com.github.damontecres.wholphin.ui.components.BasicDialog
import com.github.damontecres.wholphin.ui.playback.DownloadSubtitlesContent
import com.github.damontecres.wholphin.ui.playback.SubtitleDelay
import com.github.damontecres.wholphin.ui.playback.SubtitleSearchStatus
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.RemoteSubtitleInfo
import kotlin.time.Duration.Companion.milliseconds

/** Resolved subtitle output for `JellytipIptvPlayPage`: what goes to `SubtitleView` and whether the CC badge lights up. */
internal data class IptvSubRenderState(
    val cues: List<Cue>,
    val subtitlesOn: Boolean,
)

/** Replaces any in-flight subtitle toast so completion messages show immediately instead of queuing behind "Searching…". */
internal class IptvSubToaster(
    private val context: Context,
) {
    private var current: Toast? = null

    fun show(message: String) {
        current?.cancel()
        current = Toast.makeText(context, message, Toast.LENGTH_LONG).also { it.show() }
    }

    fun cancel() {
        current?.cancel()
        current = null
    }
}

/** Builds the player's [IptvSubSession] guarded so an exiting page never touches the shared player or shows a toast. */
internal fun createIptvSubSession(
    target: () -> IptvTarget,
    playback: JellytipIptvPlayback,
    transport: IptvSubTransport,
    sessionScope: CoroutineScope,
    persistScope: CoroutineScope,
    showNote: (String) -> Unit,
    parseDispatcher: CoroutineDispatcher = Dispatchers.Default,
): IptvSubSession {
    fun stillShown(): Boolean = target().let { playback.state.value.target == it && playback.holds(it) }
    return IptvSubSession(
        transport = transport,
        sessionScope = sessionScope,
        persistScope = persistScope,
        parseDispatcher = parseDispatcher,
        onDisableEmbedded = { if (stillShown()) playback.player?.let { IptvTracks.subtitlesOff(it) } },
        onNote = { if (stillShown()) showNote(it) },
        onUnavailable = { IptvSubAvailability.markUnavailable() },
        initialUnavailable = IptvSubAvailability.unavailable,
        initialTarget = target(),
    )
}

/** Restores overlay or page focus when the overlay toggles or after a subtitle dialog closes. */
@Composable
internal fun IptvOverlayFocusEffect(
    overlay: Boolean,
    subLayer: IptvSubLayer,
    failed: Boolean,
    playFocus: FocusRequester,
    pageFocus: FocusRequester,
    onOverlayHidden: () -> Unit,
) {
    LaunchedEffect(overlay, subLayer) {
        if (subLayer != IptvSubLayer.NONE) return@LaunchedEffect
        if (overlay) {
            withFrameNanos { }
            playFocus.tryRequestFocus()
        } else {
            onOverlayHidden()
            if (!failed) pageFocus.tryRequestFocus()
        }
    }
}

private fun hasSelectedTextTrack(tracks: Tracks?): Boolean =
    tracks?.groups?.any { it.type == C.TRACK_TYPE_TEXT && it.isSelected } == true

/**
 * Coordinates embedded vs found subtitles through [IptvSubExclusivity.resolve] and schedules found-subtitle cue
 * updates from cue timestamps (no fast polling; nothing runs while no found subtitle is on or while paused).
 */
@Composable
internal fun rememberIptvSubRenderState(
    target: IptvTarget,
    playback: JellytipIptvPlayback,
    player: Player?,
    playingThis: Boolean,
    embeddedCues: List<Cue>,
    extSnap: IptvSubSnapshot,
): IptvSubRenderState {
    var embeddedSelected by remember(target, player) {
        mutableStateOf(if (playback.holds(target)) hasSelectedTextTrack(player?.currentTracks) else false)
    }
    var isPlayingNow by remember(target, player) {
        mutableStateOf(player?.isPlaying == true)
    }
    var cuePulse by remember(target, player) { mutableIntStateOf(0) }
    var externalCues by remember(target) { mutableStateOf<List<Cue>>(emptyList()) }

    DisposableEffect(target, player) {
        val p = player
        val listener =
            object : Player.Listener {
                override fun onTracksChanged(tracks: Tracks) {
                    if (playback.state.value.target != target || !playback.holds(target)) return
                    embeddedSelected = hasSelectedTextTrack(tracks)
                }

                override fun onEvents(
                    player: Player,
                    events: Player.Events,
                ) {
                    if (events.containsAny(
                            Player.EVENT_IS_PLAYING_CHANGED,
                            Player.EVENT_POSITION_DISCONTINUITY,
                            Player.EVENT_PLAYBACK_STATE_CHANGED,
                            Player.EVENT_PLAYBACK_PARAMETERS_CHANGED,
                        )
                    ) {
                        isPlayingNow = player.isPlaying
                        cuePulse++
                    }
                }
            }
        p?.addListener(listener)
        onDispose { p?.removeListener(listener) }
    }

    val decision =
        IptvSubExclusivity.resolve(
            externalActive = extSnap.active,
            externalRestoring = extSnap.restoring,
            embeddedSelected = embeddedSelected,
        )

    // Late-appearing embedded tracks while a found subtitle is on or restoring must be turned off immediately
    LaunchedEffect(decision.disableEmbedded, player, playingThis) {
        if (decision.disableEmbedded && player != null && playback.state.value.target == target && playback.holds(target)) {
            IptvTracks.subtitlesOff(player)
        }
    }

    // Exact next-change scheduler: exits immediately when no found subtitle is on, or after 1 frame when paused
    LaunchedEffect(extSnap.active, extSnap.track?.subId, extSnap.offsetMs, isPlayingNow, cuePulse, playingThis, player) {
        val track = extSnap.track
        if (!extSnap.active || track == null || !playingThis || !playback.holds(target)) {
            if (externalCues.isNotEmpty()) externalCues = emptyList()
            return@LaunchedEffect
        }
        var lastTimed: List<TimedCue>? = null
        while (true) {
            val eval = track.index.evaluate(playback.positionMs(), extSnap.offsetMs)
            if (eval.active != lastTimed) {
                lastTimed = eval.active
                externalCues = eval.active.map { it.toMedia3Cue() }
            }
            if (!isPlayingNow) break
            val speed = player?.playbackParameters?.speed ?: 1f
            val waitMs = IptvCueSchedule.delayMs(eval.nextChangeInMs, speed) ?: break
            delay(waitMs)
        }
    }

    val shownCues =
        when (decision.render) {
            IptvSubExclusivity.ActiveSource.EXTERNAL -> externalCues
            IptvSubExclusivity.ActiveSource.EMBEDDED -> embeddedCues
            IptvSubExclusivity.ActiveSource.NONE -> emptyList()
        }
    return IptvSubRenderState(
        cues = shownCues,
        subtitlesOn = decision.render != IptvSubExclusivity.ActiveSource.NONE,
    )
}

/**
 * Stacked IPTV subtitle dialogs: Audio | Subtitles menu -> More subtitles… (library `DownloadSubtitlesContent`)
 * and Subtitle timing (library `SubtitleDelay`). Back closes only the top layer and returns focus.
 */
@Composable
internal fun IptvSubtitleDialogs(
    layer: IptvSubLayer,
    player: Player?,
    target: IptvTarget,
    extSnap: IptvSubSnapshot,
    subSession: IptvSubSession,
    preferredLanguage: suspend () -> String,
    returnFocusKey: String?,
    onReturnFocusKey: (String?) -> Unit,
    onLayerChange: (IptvSubLayer) -> Unit,
    onCloseToPlayer: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val supported = remember(target) { IptvSubRules.targetOf(target) != null }
    val externalState =
        remember(supported, extSnap) {
            IptvTrackColumns.ExternalState(
                supported = supported,
                trackLabel = extSnap.track?.let { IptvSubRules.trackLabel(it.label, it.language) },
                active = extSnap.active,
                offsetMs = extSnap.offsetMs,
                busy = extSnap.busy,
                unavailable = extSnap.unavailable,
            )
        }

    when (layer) {
        IptvSubLayer.NONE -> {}

        IptvSubLayer.MENU -> {
            if (player != null) {
                IptvTrackMenu(
                    player = player,
                    onDismiss = {
                        onReturnFocusKey(null)
                        onLayerChange(IptvSubLayer.NONE)
                        onCloseToPlayer()
                    },
                    external = externalState,
                    actions =
                        IptvTrackMenuActions(
                            onPickOff = { subSession.pickOff() },
                            onPickEmbedded = { subSession.pickEmbedded() },
                            onPickExternal = { subSession.pickExternal() },
                            onGetSubtitles = {
                                scope.launch {
                                    val lang = preferredLanguage()
                                    subSession.quickGet(lang)
                                }
                            },
                            onMoreSubtitles = {
                                onReturnFocusKey(IptvTrackColumns.KEY_MORE)
                                onLayerChange(IptvSubLayer.SEARCH)
                            },
                            onTiming = {
                                onReturnFocusKey(IptvTrackColumns.KEY_TIMING)
                                onLayerChange(IptvSubLayer.TIMING)
                            },
                        ),
                    initialSubtitleFocusKey = returnFocusKey,
                )
            }
        }

        IptvSubLayer.SEARCH -> {
            IptvMoreSubtitlesDialog(
                subSession = subSession,
                preferredLanguage = preferredLanguage,
                onBackToMenu = { onLayerChange(IptvSubLayer.SEARCH.back()) },
                onPicked = {
                    onReturnFocusKey(null)
                    onLayerChange(IptvSubLayer.NONE)
                    onCloseToPlayer()
                },
            )
        }

        IptvSubLayer.TIMING -> {
            Dialog(
                onDismissRequest = { onLayerChange(IptvSubLayer.TIMING.back()) },
                properties = DialogProperties(usePlatformDefaultWidth = false),
            ) {
                val dialogWindowProvider = LocalView.current.parent as? DialogWindowProvider
                dialogWindowProvider?.window?.setDimAmount(0f)

                Box(
                    modifier =
                        Modifier
                            .wrapContentSize()
                            .background(
                                AppColors.TransparentBlack50,
                                shape = RoundedCornerShape(16.dp),
                            ),
                ) {
                    SubtitleDelay(
                        delay = extSnap.offsetMs.milliseconds,
                        onChangeDelay = { delta -> subSession.shiftBy(delta.inWholeMilliseconds) },
                        modifier = Modifier.padding(8.dp),
                        maxDelay = IPTV_SUB_OFFSET_MAX_MS.milliseconds,
                    )
                }
            }
        }
    }
}

@Composable
private fun IptvMoreSubtitlesDialog(
    subSession: IptvSubSession,
    preferredLanguage: suspend () -> String,
    onBackToMenu: () -> Unit,
    onPicked: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<SubtitleSearchStatus>(SubtitleSearchStatus.Searching) }
    var language by remember { mutableStateOf("eng") }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    fun runSearch(lang: String) {
        activeJob?.cancel()
        val norm = IptvSubRules.normalizeLanguage(lang)
        language = norm
        status = SubtitleSearchStatus.Searching
        activeJob =
            scope.launch {
                val (results, err) = subSession.search(norm)
                when {
                    err != null -> status = SubtitleSearchStatus.Error(err.message, null)
                    results != null -> status = SubtitleSearchStatus.Success(results)
                    else -> onBackToMenu()
                }
            }
    }

    LaunchedEffect(Unit) {
        val lang = preferredLanguage()
        runSearch(lang)
    }

    DisposableEffect(Unit) {
        onDispose { activeJob?.cancel() }
    }

    BasicDialog(
        onDismissRequest = onBackToMenu,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        IptvSubtitleListBody(
            state = status,
            language = language,
            onSearch = { runSearch(it) },
            onClickDownload = { picked ->
                activeJob?.cancel()
                status = SubtitleSearchStatus.Downloading
                activeJob =
                    scope.launch {
                        val err = subSession.pickRemote(picked, language)
                        if (err != null) {
                            status = SubtitleSearchStatus.Error(err.message, null)
                        } else {
                            onPicked()
                        }
                    }
            },
        )
    }
}

/** Padded container for `DownloadSubtitlesContent` (reused by [IptvMoreSubtitlesDialog] and Roborazzi picture tests). */
@Composable
internal fun IptvSubtitleListBody(
    state: SubtitleSearchStatus,
    language: String,
    onSearch: (String) -> Unit,
    onClickDownload: (RemoteSubtitleInfo) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.padding(24.dp)) {
        DownloadSubtitlesContent(
            state = state,
            language = language,
            onSearch = onSearch,
            onClickDownload = onClickDownload,
            modifier =
                Modifier
                    .widthIn(max = 640.dp)
                    .heightIn(max = 400.dp),
        )
    }
}
