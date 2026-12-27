@file:OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.jellyfin.sdk.model.api.BaseItemKind

private const val CONTROLS_MS = 4_000L
private const val SAVE_EVERY_MS = 30_000L

/**
 * A recording, IPTV film or series episode full screen. OK / Up / Down show one overlay (title, progress, [Play/Pause]
 * [Audio & subtitles] [More]); Left / Right seek while it's hidden (hold to go faster) and move between its buttons while
 * it's shown; Back hides it, else leaves. Resume point saved every 30 s and on leaving; the stream is released when the
 * page goes.
 */
@Composable
fun JellytipIptvPlayPage(
    target: IptvTarget,
    modifier: Modifier = Modifier,
    viewModel: JellytipLiveTvPlayerViewModel = hiltViewModel(),
    help: JellytipStreamHelpModel = hiltViewModel(),
) {
    val playback = viewModel.playback
    val playState by playback.state.collectAsState()
    val focus = remember { FocusRequester() }
    var controlsTick by remember { mutableIntStateOf(1) }
    var controlsVisible by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }
    val watch = remember(target) { com.github.damontecres.wholphin.jellytip.signals.WatchSession() }
    // Ramped seeking (web b662f0bc): a pending target that grows while Left/Right are pressed or held, seeked once settled
    var pendingSeek by remember(target) { mutableStateOf<SeekRamp.State?>(null) }
    var seekHeld by remember(target) { mutableStateOf(false) }
    // The overlay's scrub bar has focus (Left / Right seek there, Ricki 22-Nov)
    var scrubFocused by remember(target) { mutableStateOf(false) }
    var lastSeekRefusedAt by remember(target) { androidx.compose.runtime.mutableLongStateOf(0L) }
    val playingThis = (playState as? IptvPlayState.Playing)?.target == target
    // Failed for good: a full screen with the library's own copy and similar films (JellytipStreamHelpScreen)
    val lastFailed = remember(target) { arrayOfNulls<IptvPlayState.Failed>(1) }
    val failed = StreamHelp.standing(lastFailed[0], playState, target)
    androidx.compose.runtime.SideEffect { lastFailed[0] = failed }
    val netDown by playback.netDown.collectAsState()
    val helpState by help.state.collectAsState()
    // How far it got before it failed (a failed player is empty and says 0)
    var reachedMs by remember(target) { mutableLongStateOf(0L) }
    var hasPlayed by remember(target) { mutableStateOf(false) }
    LaunchedEffect(playingThis, position) {
        if (playingThis && playback.holds(target)) {
            hasPlayed = true
            if (position > 0) reachedMs = position
        }
    }
    LaunchedEffect(playingThis) {
        if (playingThis) {
            delay(3_000) // (a container's seek index can arrive a moment after READY)
            val p = playback.player
            JellytipTrace.player("iptv", "seekable ${target.channelId}: exo=${p?.isCurrentMediaItemSeekable} remux=${playback.isRemux} dur=${playback.durationMs() / 1000} s")
        }
    }
    // Auto-match state (single-owner state machine in IptvSubSync.kt; page only shows it and stops background loops)
    val playbackAutoMatch by playback.autoMatchActive.collectAsState()
    LaunchedEffect(pendingSeek != null, playbackAutoMatch) {
        if (playbackAutoMatch) {
            pendingSeek = null
            seekHeld = false
            return@LaunchedEffect
        }
        while (pendingSeek != null) {
            delay(100)
            val s = pendingSeek ?: break
            if (SeekRamp.commitDue(s, System.currentTimeMillis(), seekHeld)) {
                val to = (s.target * 1000).toLong()
                JellytipTrace.player("iptv", "seek ${target.channelId} ${(to - playback.positionMs()) / 1000} s -> ${to / 1000} s (${if (playback.isRemux) "remux" else "direct"})")
                playback.seekTo(to)
                watch.seeked()
                position = to
                pendingSeek = null
            }
        }
    }
    // A recording's own times (length when the file can't say; still recording = jump to live), refreshed each minute
    // while it records (gap row fb816e09 6f62ba3e)
    var recMeta by remember { mutableStateOf<IptvRecording?>(null) }
    var recMenu by remember { mutableStateOf(false) }
    var recConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(target.recordingId) {
        val id = target.recordingId ?: return@LaunchedEffect
        while (true) {
            val m = viewModel.service.peekRecordings()?.firstOrNull { it.id == id }?.takeIf { it.state != "recording" }
                ?: viewModel.service.recordings()?.second?.firstOrNull { it.id == id }
            recMeta = m
            playback.recordingMeta = m
            if (m?.state != "recording") return@LaunchedEffect
            delay(60_000)
        }
    }
    DisposableEffect(Unit) { onDispose { playback.recordingMeta = null } }
    val inProgress = recMeta?.state == "recording"
    val context = androidx.compose.ui.platform.LocalContext.current

    // A seek key on a stream that can't seek (Ricki 22-Nov, Celebrity Traitors S2E2: Right x15, nothing happened and nothing in
    // the trace): say so, and trace why, once per burst (presses within 3 s count as one)
    fun seekRefused() {
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastSeekRefusedAt > 3_000) {
            val p = playback.player
            JellytipTrace.player(
                "iptv",
                "seek ignored ${target.channelId}: not seekable (exo=${p?.isCurrentMediaItemSeekable} remux=${playback.isRemux} dur=${playback.durationMs() / 1000} s)",
            )
            android.widget.Toast.makeText(context, "This stream can't be skipped through yet", android.widget.Toast.LENGTH_SHORT).show()
        }
        lastSeekRefusedAt = nowMs
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // "Play both": the second film's saved place is read while this one ends
    LaunchedEffect(target, playbackAutoMatch) {
        if (playbackAutoMatch) return@LaunchedEffect
        val vodId = target.vodId ?: return@LaunchedEffect
        com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill.keepPlaceReady(
            second = {
                com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill
                    .secondAfterIptv(vodId)
            },
            leftMs = {
                val total = playback.durationMs()
                if (playback.holds(target) && playback.player?.isPlaying == true && total > 0) total - playback.positionMs() else null
            },
        )
    }

    // One owner per page: a copy swap (old page fading out while the new one opens) must not detach the new page
    val owner = remember { "item:" + java.util.UUID.randomUUID() }
    // Taste signals (web 4a830873): this IPTV film / episode's real playing time; closed when the page goes or it ends
    DisposableEffect(target) {
        val t =
            target.vodId?.let { com.github.damontecres.wholphin.jellytip.signals.TasteTarget("movie", iptvId = it) }
                ?: target.seriesId?.let { com.github.damontecres.wholphin.jellytip.signals.TasteTarget("series", iptvId = it) }
        watch.begin(t?.let { com.github.damontecres.wholphin.jellytip.signals.WatchMeta(it, isFilm = target.vodId != null) }, 0.0)
        onDispose {
            com.github.damontecres.wholphin.jellytip.signals.JellytipSignals
                .emit(watch.end(false, System.currentTimeMillis()))
            com.github.damontecres.wholphin.jellytip.signals.JellytipSignals
                .flushSoon()
        }
    }
    // Audio & subtitles (Up): the menu, external subtitles (films/episodes), and the person's languages asked for on open
    var subLayer by remember(target) { mutableStateOf(IptvSubLayer.NONE) }
    var subReturnKey by remember(target) { mutableStateOf<String?>(null) }
    val subToaster = remember(context) { IptvSubToaster(context) }
    val latestTarget by rememberUpdatedState(target)
    val subSession =
        remember {
            createIptvSubSession(
                target = { latestTarget },
                playback = playback,
                transport = viewModel.service.subtitleTransport(),
                sessionScope = scope,
                persistScope = viewModel.service.subPersistScope,
                showNote = { subToaster.show(it) },
            )
        }
    val extSub by subSession.state.collectAsState()
    val playSubtitle by playback.playSubtitle.collectAsState()
    LaunchedEffect(target, playSubtitle) {
        subSession.setTarget(target)
        val pair = playSubtitle
        if (pair != null && pair.first == target) {
            subSession.restoreFromPlay(pair.second)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            subSession.leave()
            subToaster.cancel()
        }
    }
    // The overlay (lane B, Ricki 21-Nov: one overlay like the library player): its buttons, the More list
    var overlay by remember { mutableStateOf(false) }
    var overlayTick by remember { mutableIntStateOf(0) }
    var moreOpen by remember { mutableStateOf(false) }
    val playFocus = remember { FocusRequester() }
    val autoMatch =
        rememberIptvAutoMatchHolder(
            target = target,
            fallbackPositionMs = { reachedMs.takeIf { it > 0L } ?: target.resumeMs },
            playback = playback,
            subSession = subSession,
            service = viewModel.service,
            onBeforeStart = {
                overlay = false
                controlsVisible = false
                subLayer = IptvSubLayer.NONE
                moreOpen = false
                pendingSeek = null
                seekHeld = false
            },
            onReopened = {
                watch.seeked()
                overlay = true
                overlayTick++
            },
        )
    val autoMatchSnap by autoMatch.controller.state.collectAsState()
    val autoMatchNote by autoMatch.note.collectAsState()
    val autoMatchActive = autoMatchSnap.active || playbackAutoMatch
    // The OK that opened the overlay: its key-up must not also press the Play/Pause button it focused
    var swallowOkUp by remember { mutableStateOf(false) }
    // The Up next card's OK went down (it plays on the key-up)
    var cardOkDown by remember { mutableStateOf(false) }
    val player0 = playback.player
    DisposableEffect(target, player0) {
        val p = player0
        val me = com.github.damontecres.wholphin.jellytip.me.JellytipMe.prefs.value
        val before = p?.let { IptvTracks.applyPrefs(it, me?.audioLangs.orEmpty(), owner) }
        if (p != null) playback.reapplyRestoredAudio(target, p)
        // Put back only while still this page's (a newer page, e.g. a copy swap, has set its own by then)
        onDispose {
            if (p != null && before != null && IptvTracks.appliedBy == owner) {
                runCatching { p.trackSelectionParameters = before }
                IptvTracks.appliedBy = null
            }
        }
    }
    // Subtitles (Ricki 22-Nov, Celebrity Traitors: "subtitles don't work"): the menu picked a text track but this page drew no
    // cues. The stream's cues for THIS page's player, drawn over the picture below; cleared when the target or player changes.
    // Only once the player holds this page's own stream: while it opens, the previous stream (Live TV) still plays and must
    // not caption the "Opening…" screen.
    var subtitleCues by remember(target, player0) {
        mutableStateOf(if (playback.holds(target)) player0?.currentCues?.cues.orEmpty() else emptyList())
    }
    DisposableEffect(target, player0) {
        val p = player0
        val listener =
            object : androidx.media3.common.Player.Listener {
                override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                    subtitleCues = if (playback.state.value.target == target && playback.holds(target)) cueGroup.cues else emptyList()
                }
            }
        p?.addListener(listener)
        onDispose {
            p?.removeListener(listener)
            subtitleCues = emptyList()
        }
    }
    DisposableEffect(target) {
        playback.attach(owner)
        playback.setVolume(1f)
        playback.play(target, "open ${target.label}")
        onDispose {
            playback.saveProgress(target)
            playback.detach(owner)
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        subSession.flushNudge()
        if (autoMatchActive) autoMatch.abandon(keepMounted = true)
        // Only this page's own stream: a page leaving behind a newer one (copy swap) must not stop it
        if (playback.state.value.target == target) {
            playback.saveProgress(target)
            playback.stop("app hidden (item)")
        }
    }
    LaunchedEffect(Unit) { focus.tryRequestFocus() }
    LaunchedEffect(controlsTick) {
        controlsVisible = true
        delay(CONTROLS_MS)
        controlsVisible = false
    }
    // The overlay hides itself after 5 s without a key (never while one of its menus is open)
    LaunchedEffect(overlay, overlayTick, subLayer, moreOpen, recMenu, autoMatchActive) {
        if (overlay && subLayer == IptvSubLayer.NONE && !moreOpen && !recMenu && !autoMatchActive) {
            delay(IptvPlayControls.HIDE_MS)
            overlay = false
        }
    }
    IptvOverlayFocusEffect(
        overlay = overlay,
        subLayer = subLayer,
        failed = failed != null,
        playFocus = playFocus,
        pageFocus = focus,
        onOverlayHidden = {
            scrubFocused = false
            swallowOkUp = false
        },
        autoMatchActive = autoMatchActive,
    )
    // A failed stream: hide the overlay so OK is "try again" again (the status card says so)
    LaunchedEffect(playState is IptvPlayState.Failed) {
        if (playState is IptvPlayState.Failed) {
            overlay = false
            subLayer = IptvSubLayer.NONE
            moreOpen = false
            pendingSeek = null // a skip still waiting would open the stream again
            seekHeld = false
        }
    }
    // Back: hides the overlay; with it hidden the page's own Back leaves the player
    androidx.activity.compose.BackHandler(enabled = overlay) { overlay = false }
    fun jumpToLive() {
        val m = recMeta ?: return
        if (!inProgress || m.channelId.isBlank()) return
        JellytipTrace.player("iptv", "recording ${m.id}: jump to live ${m.channelId}")
        playback.saveProgress(target)
        val ch = IptvChannel(m.channelId, m.channelId.substringBefore(':'), null, m.channel, m.logo, "", null, 0, false)
        playback.lineup = listOf(ch)
        playback.alternates = emptyMap()
        viewModel.navigationManager.replaceTop(Destination.JellytipLiveTvPlayer(ch.id))
        playback.play(IptvTarget(ch.id, ch.name), "recording: jump to live")
    }
    // Next episode (t5n 22-Nov, Ricki: "skip to the next episode"): a series episode only. The next comes from the IPTV
    // series and the library's copy of the show (split-series rule, NextEpisode); offered as an overlay button and as an
    // Up next card in the last 30 s (or at the end when the runtime is unknown) with the library player's countdown.
    var upNext by remember(target) { mutableStateOf<NextEpisodeLoader.UpNext?>(null) }
    var upNextCancelled by remember(target) { mutableStateOf(false) }
    var ended by remember(target) { mutableStateOf(false) }
    var countdown by remember(target) { mutableStateOf<Long?>(null) }
    // The film / series detail, loaded once: the title block (logo, "S2 E5 · title") and the next episode both read it
    var detail by remember(target) { mutableStateOf<IptvVodDetail?>(null) }
    var detailAnswered by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target) {
        val did = target.seriesId ?: target.vodId ?: return@LaunchedEffect
        detail =
            try {
                viewModel.vod.detail(did)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                JellytipTrace.log("player", "detail: lookup failed ${e.javaClass.simpleName}")
                null
            }
        detailAnswered = true
        val sid = target.seriesId ?: return@LaunchedEffect
        val eid = target.episodeId ?: return@LaunchedEffect
        upNext =
            try {
                detail?.takeIf { sid == did }?.let { d ->
                    NextEpisodeLoader.afterIptv(viewModel.jellyfin, viewModel.serverRepository.currentUser?.id, d, eid)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                JellytipTrace.log("player", "next episode: lookup failed ${e.javaClass.simpleName}")
                null
            }
        JellytipTrace.log("player", "next episode for ${target.label}: ${upNext?.let { "${it.ep.code} via ${it.ep.source.name.lowercase()}" } ?: "none"}")
    }
    // Looked up while it still reconnects, so the screen is complete when it gives up
    val struggling by playback.note.collectAsState()
    LaunchedEffect(target, detailAnswered, failed != null, struggling != null, netDown, autoMatchActive) {
        if (autoMatchActive || !detailAnswered || !StreamHelp.covers(target) || (failed == null && struggling == null)) return@LaunchedEffect
        if (detail == null && failed != null && !netDown) {
            // Not read at the start: once more, the copy and the similar titles are found with it
            detail =
                try {
                    viewModel.vod.detail(target.seriesId ?: target.vodId.orEmpty())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
        }
        help.load(target, detail)
    }
    LaunchedEffect(failed != null) {
        if (failed == null && !overlay) focus.tryRequestFocus() // the buttons are gone: the page has the keys again
    }

    /** Plays a library title in this page's place: Back from it goes to where this one was opened. */
    fun leaveFor(
        to: Destination,
        why: String,
    ) {
        if (viewModel.navigationManager.backStack.lastOrNull() !is Destination.JellytipIptvPlay) return
        playback.stop("stream help: $why")
        viewModel.navigationManager.replaceTop(to)
    }

    // The library player's next-up choices: auto play next + its seconds; "never show next up" = no card (the button stays)
    val upNextPrefs by androidx.compose.runtime.produceState<Pair<Boolean, Long>?>(null) {
        value =
            runCatching {
                viewModel.appPreferences.data
                    .first()
                    .playbackPreferences
                    .let { it.autoPlayNext to it.autoPlayNextDelaySeconds.toLong() }
            }.getOrNull() ?: (true to 15L)
    }
    val upNextNever by androidx.compose.runtime.produceState(false) {
        value =
            runCatching {
                viewModel.appPreferences.data
                    .first()
                    .playbackPreferences.showNextUpWhen == com.github.damontecres.wholphin.preferences.ShowNextUpWhen.NEXT_UP_NEVER
            }.getOrDefault(false)
    }

    // One episode end counts once (set when the end was counted, so a following OK on the up-next card is not a second count)
    val sleepCounted = remember(target) { booleanArrayOf(false) }
    // Sleep timer expiry: only ever STOPS this page's own stream, through the same stop + leave as the Back key (progress saved
    // once, stream closed and lease released by stop / dispose), then back to the page before. Never opens or retries anything.
    val sleepStop: () -> Unit = {
        com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.stoppedBySleep()
        if (playback.state.value.target == target) {
            playback.saveProgress(target)
            playback.stop("sleep timer")
        }
        val top = viewModel.navigationManager.backStack.lastOrNull() as? Destination.JellytipIptvPlay
        if (top != null && top.episodeId == target.episodeId) viewModel.navigationManager.goBack()
    }
    // The next episode's saved place, read in this one's last minute; asked for on the press before that
    val nextPlace = remember(target) { com.github.damontecres.wholphin.jellytip.playback.JellytipReadyPlace() }
    var opening by remember(target) { mutableStateOf<String?>(null) }
    LaunchedEffect(target, autoMatchActive) {
        if (autoMatchActive) return@LaunchedEffect
        com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace.keepReady(
            ready = nextPlace,
            next = {
                upNext
                    ?.takeIf { it.ep.source == NextEpisode.Source.IPTV && !com.github.damontecres.wholphin.jellytip.kids.JellytipKids.active }
                    ?.let { up ->
                        com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace.keyOf(up) to
                            suspend { com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace.read(up) }
                    }
            },
            leftMs = {
                val total = playback.durationMs()
                if (ended) 0L else if (playback.holds(target) && total > 0) total - playback.positionMs() else null
            },
        )
    }

    /** Leave for the next episode: an IPTV one replaces this page's target, a library one opens the library player. */
    fun playNext(how: String) {
        val up = upNext ?: return
        if (opening != null) return // the press before is still being answered
        // Sleep timer: a manual Next counts for the kids count (the auto advance at an episode's end was counted already)
        if (how != com.github.damontecres.wholphin.jellytip.channels.ChannelNext.BY_ITSELF && !sleepCounted[0] && com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.onManualNext()) {
            com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.off()
            sleepStop()
            return
        }
        // Only while this page still owns the stream and is on top (a newer page or a stopped app must not be replaced)
        if (playback.state.value.target != target) return
        val top = viewModel.navigationManager.backStack.lastOrNull() as? Destination.JellytipIptvPlay
        if (top == null || top.episodeId != target.episodeId) return
        NextEpisodeLoader.trace(up, how)
        playback.saveProgress(target)
        val channel = com.github.damontecres.wholphin.jellytip.channels.ChannelNext.stays(target.onChannel, how)
        when (up.ep.source) {
            NextEpisode.Source.IPTV -> {
                fun open(
                    ms: Long,
                    unsure: Boolean = false,
                ) =
                    viewModel.navigationManager.replaceTop(
                        com.github.damontecres.wholphin.jellytip.channels.ChannelNext.iptv(up, ms, unsure, channel),
                    )
                val known =
                    if (channel) {
                        0L
                    } else if (com.github.damontecres.wholphin.jellytip.kids.JellytipKids.active) {
                        up.resumeMs
                    } else {
                        nextPlace.take(com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace.keyOf(up))
                    }
                if (known != null) {
                    open(known)
                } else {
                    opening = up.ep.title
                    scope.launch {
                        val ms = com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace.read(up)
                        if (opening == null) return@launch // Back on the card meanwhile: he stays
                        opening = null
                        // Only while this page is still the one on top, with its own stream
                        val here = viewModel.navigationManager.backStack.lastOrNull() as? Destination.JellytipIptvPlay
                        if (here?.episodeId != target.episodeId || playback.state.value.target != target) return@launch
                        playback.saveProgress(target)
                        // Not readable now: the place it had when this episode started, and not saved over
                        open(ms ?: up.resumeMs, unsure = ms == null)
                    }
                }
            }

            NextEpisode.Source.LIBRARY -> {
                val id = runCatching { java.util.UUID.fromString(up.ep.id) }.getOrNull() ?: return
                // The IPTV stream stops now (not after the page's handover), so the library player starts alone
                playback.stop("next: library")
                viewModel.navigationManager.replaceTop(com.github.damontecres.wholphin.jellytip.channels.ChannelNext.library(id, up, channel))
            }
        }
    }
    val ownsStream = !autoMatchActive && playState.target == target && playback.holds(target)
    // Sleep timer: "end of this episode" (or the kids count's last one) means no up-next card and no auto-advance
    val sleepState by com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.state.collectAsState()
    val sleepNoNext = com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.suppressAutoNext(sleepState.mode)
    val cardShown = UpNextTiming.showCard(upNext != null && !upNextNever && !sleepNoNext, upNextCancelled, ownsStream, ended, position, duration)
    // One episode end counts once: keyed by the item, and by `ended` turning true only (not by ownsStream flapping)
    LaunchedEffect(ended, ownsStream) {
        if (ended && ownsStream && !sleepCounted[0]) {
            sleepCounted[0] = true
            if (!com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.onItemEnded()) return@LaunchedEffect
        } else {
            return@LaunchedEffect
        }
        run {
            com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.off()
            sleepStop()
        }
    }
    var sleepMenu by remember { mutableStateOf(false) }
    val sleepLive = target.vodId == null && target.episodeId == null && target.recordingId == null
    // Chapters + Intro / Recap / Credits skips from the file's named chapters (parity §5): the server reads them from the first
    // bytes it relays, so it is asked again while it says "not probed yet"
    var chapters by remember(target) { mutableStateOf<IptvChapters?>(null) }
    LaunchedEffect(target, autoMatchActive) {
        if (autoMatchActive || (target.vodId == null && target.episodeId == null)) return@LaunchedEffect
        var waited = 0L
        for (d in IptvChapterSkip.POLL_DELAYS_MS) {
            delay(d - waited)
            waited = d
            val c =
                try {
                    viewModel.vod.chapters(target)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            if (c?.chapters != null) {
                chapters = c
                JellytipTrace.log("player", "chapters ${target.label}: ${c.chapters.size}, skip ${c.skip.joinToString { "${it.kind} ${it.s.toInt()}-${it.e.toInt()} s" }.ifEmpty { "none" }}")
                break
            }
        }
    }
    val skipSeg = chapters?.let { IptvChapterSkip.active(it.skip, position) }
    val skipFirstSeen = remember(target) { mutableStateMapOf<String, Long>() }
    val skipDismissed = remember(target) { mutableStateMapOf<String, Boolean>() }
    LaunchedEffect(skipSeg?.kind) {
        val k = skipSeg?.kind ?: return@LaunchedEffect
        if (k !in skipFirstSeen) skipFirstSeen[k] = position
    }
    val skipShown =
        !overlay && !cardShown && ownsStream &&
            IptvChapterSkip.visible(skipSeg, position, skipSeg?.let { skipFirstSeen[it.kind] }, skipSeg?.let { skipDismissed[it.kind] } == true)
    var skipOkDown by remember { mutableStateOf(false) }

    fun doSkip(seg: IptvSkipSeg) {
        skipDismissed[seg.kind] = true
        when (val a = IptvChapterSkip.action(seg, upNext != null, duration)) {
            IptvChapterSkip.Action.Next -> {
                JellytipTrace.player("iptv", "skip ${seg.kind} -> next episode")
                playNext("skip credits")
            }

            is IptvChapterSkip.Action.Seek -> {
                if (!playback.canSkip()) {
                    seekRefused()
                    return
                }
                JellytipTrace.player("iptv", "skip ${seg.kind} ${position / 1000} s -> ${a.ms / 1000} s (${if (playback.isRemux) "remux" else "direct"})")
                playback.seekTo(a.ms)
                watch.seeked()
                position = a.ms
            }
        }
    }
    // Back on the skip button: it goes for this part and doesn't come back
    androidx.activity.compose.BackHandler(enabled = skipShown) {
        skipSeg?.let {
            skipDismissed[it.kind] = true
            JellytipTrace.player("iptv", "skip ${it.kind} dismissed")
        }
    }
    // Before the end the card counts the episode's time left (OK = play now); auto-advance only at ENDED (never cut the
    // ending: IPTV has no credit markers). Unknown runtime: the card first shows at ENDED with the library's countdown.
    var cardSeen by remember(target) { mutableStateOf(false) }
    LaunchedEffect(cardShown, ended) { if (cardShown && !ended) cardSeen = true }
    val atEnd = cardShown && ended && !autoMatchActive
    LaunchedEffect(atEnd, upNextPrefs, autoMatchActive) {
        countdown = null
        if (!atEnd || autoMatchActive) return@LaunchedEffect
        val prefs = upNextPrefs ?: return@LaunchedEffect
        var left = UpNextTiming.endCountdown(prefs.first, prefs.second, cardSeen) ?: return@LaunchedEffect
        countdown = left
        while (left > 0) {
            delay(1_000)
            left--
            countdown = left
        }
        if (!upNextCancelled) playNext(com.github.damontecres.wholphin.jellytip.channels.ChannelNext.BY_ITSELF)
    }
    // Back on the card (overlay hidden): cancel and stay; it doesn't come back for this episode
    androidx.activity.compose.BackHandler(enabled = cardShown && !overlay) {
        upNext?.let { NextEpisodeLoader.traceCancelled(it) }
        upNextCancelled = true
        opening = null
        countdown = null
    }
    LaunchedEffect(target, autoMatchActive) {
        if (autoMatchActive) return@LaunchedEffect
        var sinceSave = 0L
        while (true) {
            delay(500)
            if (playback.isAutoMatchActive) continue
            playback.player?.let {
                // A server remux begins at its start offset: the item's position, not the stream's
                position = playback.positionMs()
                duration = playback.durationMs()
                ended = it.playbackState == androidx.media3.common.Player.STATE_ENDED && playback.state.value.target == target
                playing = it.playWhenReady
                if (it.isPlaying && playback.state.value.target == target) {
                    watch.runtime(duration / 1000.0)
                    watch.tick(it.currentPosition / 1000.0, 1.5)
                }
                if (it.playbackState == androidx.media3.common.Player.STATE_ENDED && playback.state.value.target == target) {
                    com.github.damontecres.wholphin.jellytip.signals.JellytipSignals
                        .emit(watch.end(true, System.currentTimeMillis()))
                }
                // "Play both" from a double feature: this IPTV film ended, start the other half
                if (it.playbackState == androidx.media3.common.Player.STATE_ENDED && target.vodId != null &&
                    !com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.suppressAutoNext()
                ) {
                    val next =
                        com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill
                            .takeThenAfterIptv(target.vodId)
                    if (next != null) {
                        JellytipTrace.player("iptv", "play both: next after ${target.label}")
                        com.github.damontecres.wholphin.jellytip.specials.JellytipDoubleBill
                            .startSecond(next, viewModel.navigationManager, "play both second half")
                        return@LaunchedEffect
                    }
                }
            }
            sinceSave += 500
            if (sinceSave >= SAVE_EVERY_MS) {
                sinceSave = 0
                playback.saveProgress(target)
            }
        }
    }

    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .onPreviewKeyEvent { e ->
                // Sleep timer notice: OK keeps watching (the notice has no focus of its own); skipped during auto-match
                if (!autoMatchActive && com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepKeys.consume(e)) return@onPreviewKeyEvent true
                val isOk = e.key == Key.DirectionCenter || e.key == Key.Enter || e.key == Key.NumPadEnter
                // The Up next card's OK acts on its key-up (consumed here), so a library player opened by it never gets that key-up
                if (e.type == KeyEventType.KeyUp && isOk && cardOkDown) {
                    cardOkDown = false
                    swallowOkUp = false
                    if (cardShown) playNext("card ok")
                    return@onPreviewKeyEvent true
                }
                // The skip button's OK acts on its key-up too (consumed here, like the card's)
                if (e.type == KeyEventType.KeyUp && isOk && skipOkDown) {
                    skipOkDown = false
                    swallowOkUp = false
                    if (skipShown) skipSeg?.let { doSkip(it) }
                    return@onPreviewKeyEvent true
                }
                if (e.type == KeyEventType.KeyUp && isOk && swallowOkUp) {
                    swallowOkUp = false
                    return@onPreviewKeyEvent true
                }
                if (e.type == KeyEventType.KeyUp && (e.key == Key.DirectionLeft || e.key == Key.DirectionRight)) {
                    seekHeld = false
                    return@onPreviewKeyEvent pendingSeek != null
                }
                // While the auto-match calm panel is up, keys belong to its Cancel button and BackHandler
                if (autoMatchActive) return@onPreviewKeyEvent false
                // The failed-stream screen's own buttons have the keys
                if (failed != null) return@onPreviewKeyEvent false
                if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                overlayTick++
                val p = playback.player
                val seekable = playback.canSkip()
                // Remote media keys act directly, overlay or not
                when (e.key) {
                    Key.MediaPlayPause, Key.MediaPlay, Key.MediaPause -> {
                        if (p != null) {
                            p.playWhenReady = !p.playWhenReady
                            playing = p.playWhenReady
                            JellytipTrace.player("iptv", "${if (p.playWhenReady) "play" else "pause"} ${target.label}")
                        }
                        controlsTick++
                        return@onPreviewKeyEvent true
                    }

                    Key.MediaRewind, Key.MediaFastForward -> {
                        if (!seekable && e.nativeKeyEvent.repeatCount == 0) seekRefused()
                        if (seekable) {
                            val back = e.key == Key.MediaRewind
                            val to = (playback.positionMs() + if (back) -10_000 else 30_000).coerceAtLeast(0)
                            JellytipTrace.player("iptv", "seek ${target.channelId} ${if (back) -10 else 30} s -> ${to / 1000} s (media key, ${if (playback.isRemux) "remux" else "direct"})")
                            playback.seekTo(to)
                            watch.seeked()
                            position = to
                        }
                        controlsTick++
                        return@onPreviewKeyEvent true
                    }

                    else -> {}
                }
                val dir =
                    when {
                        isOk -> IptvPlayControls.Dir.OK
                        e.key == Key.DirectionUp -> IptvPlayControls.Dir.UP
                        e.key == Key.DirectionDown -> IptvPlayControls.Dir.DOWN
                        e.key == Key.DirectionLeft -> IptvPlayControls.Dir.LEFT
                        e.key == Key.DirectionRight -> IptvPlayControls.Dir.RIGHT
                        else -> IptvPlayControls.Dir.OTHER
                    }
                // The overlay's buttons have focus: the D-pad and OK are theirs (Back is the BackHandler); on the scrub bar
                // Left / Right seek as below
                if (overlay && !IptvPlayControls.scrubSeeks(overlay, scrubFocused, dir)) return@onPreviewKeyEvent false
                // The skip button is showing (overlay hidden): OK skips the intro / recap / credits
                if (!overlay && skipShown && isOk) {
                    if (e.nativeKeyEvent.repeatCount == 0) skipOkDown = true
                    return@onPreviewKeyEvent true
                }
                // The Up next card is showing (overlay hidden): OK plays the next episode now
                if (!overlay && cardShown && isOk) {
                    if (e.nativeKeyEvent.repeatCount == 0) cardOkDown = true
                    return@onPreviewKeyEvent true
                }
                // Stream recovery gave up: OK tries again at the same position
                val failedNow = playState as? IptvPlayState.Failed
                if (failedNow != null && failedNow.canRetry && isOk) {
                    if (e.nativeKeyEvent.repeatCount == 0) playback.retry()
                    return@onPreviewKeyEvent true
                }
                when (IptvPlayControls.hidden(dir)) {
                    IptvPlayControls.Hidden.SHOW -> {
                        if (e.nativeKeyEvent.repeatCount == 0) {
                            swallowOkUp = isOk
                            overlay = true
                        }
                        true
                    }

                    IptvPlayControls.Hidden.SEEK -> {
                        // Ramped seek (lane B) on t5j's remux-aware position/seek; the progress strip shows, not the buttons
                        if (!seekable && e.nativeKeyEvent.repeatCount == 0) seekRefused()
                        if (seekable) {
                            seekHeld = true
                            pendingSeek =
                                SeekRamp.advance(
                                    pendingSeek,
                                    if (e.key == Key.DirectionLeft) -1 else 1,
                                    System.currentTimeMillis(),
                                    e.nativeKeyEvent.repeatCount > 0,
                                    playback.positionMs() / 1000.0,
                                    (playback.durationMs().takeIf { d -> d > 0 } ?: Long.MAX_VALUE / 2) / 1000.0,
                                )
                        }
                        controlsTick++
                        true
                    }

                    IptvPlayControls.Hidden.NONE -> false
                }
            }.focusable(),
    ) {
        playback.player?.let { PlayerSurface(player = it, surfaceType = SURFACE_TYPE_SURFACE_VIEW, modifier = Modifier.fillMaxSize()) }
        val subRender =
            rememberIptvSubRenderState(
                target = target,
                playback = playback,
                player = player0,
                playingThis = playingThis,
                embeddedCues = subtitleCues,
                extSnap = extSub,
            )
        // Text and bitmap (PGS / DVB) cues alike, or found external cues (at most one at a time), in system caption style
        androidx.compose.ui.viewinterop.AndroidView(
            factory = {
                androidx.media3.ui.SubtitleView(it).apply {
                    setUserDefaultStyle()
                    setUserDefaultTextSize()
                }
            },
            update = { it.setCues(subRender.cues) },
            modifier = Modifier.fillMaxSize(),
        )
        val recoveryNote by playback.note.collectAsState()
        val status =
            recoveryNote ?: when (val s = playState) {
                is IptvPlayState.Opening -> "Opening ${target.label}…"
                is IptvPlayState.Full -> s.message
                is IptvPlayState.Failed -> if (s.canRetry) "${s.message}\nOK: try again" else s.message
                else -> null
            }
        status?.takeIf { failed == null && !autoMatchActive }?.let {
            Text(
                text = it,
                color = JellytipPalette.Vanilla,
                fontFamily = JellytipFontFamily,
                fontSize = 18.sp,
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        StreamBusyPopup(playState, playback)
        IptvSubtitleDialogs(
            layer = subLayer,
            player = playback.player,
            target = target,
            extSnap = extSub,
            subSession = subSession,
            preferredLanguage = { preferredIptvSubtitleLanguage(viewModel.appPreferences, viewModel.serverRepository) },
            returnFocusKey = subReturnKey,
            onReturnFocusKey = { subReturnKey = it },
            onLayerChange = { subLayer = it },
            onCloseToPlayer = { overlayTick++ },
            syncUnavailable = autoMatchSnap.unavailable,
            onAutoMatch = { extSub.track?.subId?.let { autoMatch.start(it) } },
        )
        if (failed == null && !autoMatchActive && subLayer != IptvSubLayer.TIMING && (overlay || controlsVisible)) {
            val tp2 = playback.player
            val block = remember(target, detail) { IptvTitleBlock.of(target.label, detail, target.episodeId) }
            block.logo?.let { logo ->
                // The library player's logo, top-left (240x120) inside the 5 % safe area
                coil3.compose.AsyncImage(
                    model = logo,
                    contentDescription = null,
                    alignment = Alignment.TopStart,
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier =
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 48.dp, top = 27.dp)
                            .size(width = 240.dp, height = 120.dp)
                            .testTag("iptv-logo"),
                )
            }
            IptvPlayOverlay(
                title = block.title,
                subtitle = block.subtitle,
                marks = remember(chapters, duration) { IptvChapterSkip.marks(chapters?.chapters, duration) },
                shownMs = pendingSeek?.let { (it.target * 1000).toLong() } ?: position,
                durationMs = duration,
                seeking = pendingSeek != null,
                playing = playing,
                nowMs = System.currentTimeMillis(),
                buttons = overlay,
                subtitlesOn = subRender.subtitlesOn,
                tracksEnabled = tp2 != null && playState is IptvPlayState.Playing,
                playFocus = playFocus,
                onPlayPause = {
                    tp2?.let {
                        it.playWhenReady = !it.playWhenReady
                        playing = it.playWhenReady
                        JellytipTrace.player("iptv", "${if (it.playWhenReady) "play" else "pause"} ${target.label} (overlay)")
                    }
                    overlayTick++
                },
                onTracks = {
                    subReturnKey = null
                    subLayer = IptvSubLayer.MENU
                },
                onMore = { moreOpen = true },
                onInteraction = { overlayTick++ },
                modifier = Modifier.align(Alignment.BottomStart),
                scrubbable = playback.canSkip() && duration > 0,
                onScrubFocus = { scrubFocused = it },
                nextLabel = upNext?.let { "Next: ${it.ep.code}" },
                onNext = { playNext("overlay") },
            )
        }
        if (skipShown && skipSeg != null) {
            IptvSkipButton(
                label = IptvChapterSkip.label(skipSeg.kind),
                // Above the seek strip while it shows (just after a seek), as the Up next card; else in the bottom safe area
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (controlsVisible) UP_NEXT_OVER_OVERLAY else 32.dp),
            )
        }
        if (failed != null) {
            val found = helpState.takeIf { it.target == target } ?: JellytipStreamHelpModel.State(target)
            JellytipStreamHelpScreen(
                name = remember(target, detail) { StreamHelp.nameOf(target.label, detail, target.episodeId) },
                facts = listOfNotNull(detail?.item?.year?.toString(), detail?.genres?.take(2)?.joinToString(", ")?.takeIf { it.isNotEmpty() }),
                failed = failed,
                played = hasPlayed,
                offline = netDown,
                found = found,
                startMs = found.own?.let { StreamHelp.startAt(reachedMs, target.resumeMs, hasPlayed, it) },
                me = help.me,
                myId = help.myId,
                art = detail?.item?.backdrop,
                onPlayOwn = { copy, startMs ->
                    // No place reached here: the player reads the library's own saved place itself (a kids profile takes the one passed)
                    val kind = if (target.vodId != null) BaseItemKind.MOVIE else BaseItemKind.EPISODE
                    leaveFor(if (startMs != null) Destination.Playback(copy.id, startMs) else Destination.Playback(copy.id, copy.placeMs, placeOf = kind), "library copy")
                },
                onRetry = {
                    val top = viewModel.navigationManager.backStack.lastOrNull() as? Destination.JellytipIptvPlay
                    when {
                        playState is IptvPlayState.Failed -> playback.retry()
                        // The player was stopped meanwhile (screensaver, Home key): open it again where it was
                        top != null && reachedMs > 0 && reachedMs != top.resumeMs -> viewModel.navigationManager.replaceTop(top.copy(resumeMs = reachedMs))
                        else -> playback.play(target, "try again after the app was hidden")
                    }
                },
                next = upNext?.takeIf { playState is IptvPlayState.Failed }?.ep?.code,
                onNext = { playNext("failed screen") },
                onHome = {
                    playback.stop("stream help: home")
                    viewModel.navigationManager.goToHome()
                },
                onTitle = { t ->
                    if (t.film) {
                        leaveFor(Destination.Playback(t.id, t.placeMs, placeOf = BaseItemKind.MOVIE), "similar film")
                    } else {
                        leaveFor(Destination.MediaItem(itemId = t.id, type = BaseItemKind.SERIES), "similar series")
                    }
                },
            )
        }
        com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepHost(onStop = sleepStop, paused = autoMatchActive)
        IptvAutoMatchOverlay(
            snap = autoMatchSnap,
            note = autoMatchNote,
            onClearNote = { autoMatch.clearNote() },
            onCancel = { autoMatch.cancel() },
            onLeavePage = {
                autoMatch.abandon(keepMounted = false)
                viewModel.navigationManager.goBack()
            },
        )
        com.github.damontecres.wholphin.jellytip.playback
            .JellytipOpeningNotice(opening, Modifier.align(Alignment.TopCenter))
        val up = upNext
        if (cardShown && up != null) {
            JellytipUpNextCard(
                up = up,
                secondsLeft =
                    if (ended) {
                        countdown
                    } else {
                        upNextPrefs?.let { p -> UpNextTiming.secondsLeft(p.first, position, duration) }
                    },
                crossover = up.ep.source == NextEpisode.Source.LIBRARY,
                modifier =
                    Modifier
                        .align(Alignment.BottomEnd)
                        // Above the overlay / progress strip while they show, else in the bottom safe area
                        .padding(end = 48.dp, bottom = if (overlay || controlsVisible) UP_NEXT_OVER_OVERLAY else 32.dp),
            )
        }
    }

    if (moreOpen) {
        val p = playback.player
        val items =
            IptvPlayControls.more(
                seekable = playback.canSkip(),
                recording = target.recordingId != null,
                inProgressWithChannel = inProgress && recMeta?.channelId?.isNotBlank() == true,
            )
        val close = {
            moreOpen = false
            overlayTick++
            if (overlay) playFocus.tryRequestFocus() else if (failed == null) focus.tryRequestFocus()
        }
        com.github.damontecres.wholphin.jellytip.JellytipDialog(
            showDialog = true,
            title = target.label,
            dialogItems =
                (
                    items.map { m ->
                        com.github.damontecres.wholphin.ui.components.DialogItem(m.label, dismissOnClick = true) {
                            JellytipTrace.player("iptv", "more: ${m.name} ${target.label}")
                            when (m) {
                                IptvPlayControls.More.START_OVER -> {
                                    playback.seekTo(0)
                                    watch.seeked()
                                    position = 0
                                }

                                IptvPlayControls.More.JUMP_TO_LIVE -> jumpToLive()

                                IptvPlayControls.More.DELETE_RECORDING -> {
                                    recConfirm = true
                                    recMenu = true
                                }
                            }
                        }
                    } +
                        com.github.damontecres.wholphin.ui.components.DialogItem(
                            "Sleep timer: " + com.github.damontecres.wholphin.jellytip.sleep.sleepMenuValue(target.vodId != null),
                            dismissOnClick = true,
                        ) { sleepMenu = true }
                ),
            onDismissRequest = { close() },
        )
    }

    if (sleepMenu) {
        com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepDialog(
            live = sleepLive,
            film = target.vodId != null,
            onDismissRequest = {
                sleepMenu = false
                overlayTick++
                if (overlay) playFocus.tryRequestFocus() else if (failed == null) focus.tryRequestFocus()
            },
        )
    }

    if (recMenu) {
        val id = target.recordingId
        com.github.damontecres.wholphin.jellytip.JellytipDialog(
            showDialog = true,
            title = if (recConfirm) "Delete this recording for good?" else target.label,
            dialogItems =
                listOf(
                    com.github.damontecres.wholphin.ui.components.DialogItem(if (recConfirm) "Delete for good" else "Delete recording", dismissOnClick = false) {
                        if (!recConfirm) {
                            recConfirm = true
                        } else if (id != null) {
                            recMenu = false
                            recConfirm = false
                            playback.stop("delete recording")
                            scope.launch {
                                val ok = viewModel.service.deleteRecording(id)
                                JellytipTrace.player("iptv", "recording $id deleted ok=$ok")
                                android.widget.Toast.makeText(context, if (ok) "Recording deleted" else "Couldn't delete it", android.widget.Toast.LENGTH_SHORT).show()
                                if (ok) {
                                    viewModel.service.recordings()
                                    viewModel.navigationManager.goBack()
                                } else {
                                    // Not deleted: back to watching it, never a black page
                                    playback.play(target, "delete failed: resume")
                                }
                            }
                        }
                    },
                ),
            onDismissRequest = {
                recMenu = false
                recConfirm = false
                overlayTick++
                if (overlay) playFocus.tryRequestFocus() else if (failed == null) focus.tryRequestFocus()
            },
            // The first pick only arms "Delete for good": the dialog must stay (DialogPopup dismisses before onClick)
            dismissOnClick = false,
        )
    }
}
