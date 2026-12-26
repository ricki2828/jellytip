package com.github.damontecres.wholphin.util

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.github.damontecres.wholphin.jellytip.playback.JellytipSaveHold
import com.github.damontecres.wholphin.ui.launchIO
import com.github.damontecres.wholphin.ui.playback.CurrentPlayback
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withContext
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.hlsSegmentApi
import org.jellyfin.sdk.api.client.extensions.playStateApi
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.PlaybackOrder
import org.jellyfin.sdk.model.api.PlaybackProgressInfo
import org.jellyfin.sdk.model.api.PlaybackStartInfo
import org.jellyfin.sdk.model.api.PlaybackStopInfo
import org.jellyfin.sdk.model.api.RepeatMode
import org.jellyfin.sdk.model.extensions.inWholeTicks
import timber.log.Timber
import java.util.Timer
import java.util.TimerTask
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Listens to playback and periodically saves playback activity to the server
 *
 * [onChannel] (Jellytip): My Channels is showing the title. Every report writes the person's history (a start alone counts a
 * play, sets the last played date and clears the watched mark), so none is sent. What the reports also did for a transcode is
 * done without them: a ping at the same moments keeps it running, and leaving ends it.
 *
 * [hold] (Jellytip): the title started without its saved place being known; the same silence until the hold opens.
 */
@OptIn(UnstableApi::class)
class TrackActivityPlaybackListener internal constructor(
    private val api: ApiClient,
    private val player: Player,
    private val onChannel: Boolean = false,
    private val hold: JellytipSaveHold? = null,
    /** What My Channels is showing; null = not a title of the channel (an intro before the film): its place is not kept. */
    private val channelItem: com.github.damontecres.wholphin.jellytip.channels.ChanItem? = null,
    private val getState: () -> PlaybackItemState?,
) : Player.Listener {
    private val coroutineScope = CoroutineScope(WholphinDispatchers.Main)
    private val task: TimerTask =
        object : TimerTask() {
            override fun run() {
                try {
                    saveActivity(-1L)
                } catch (ex: Exception) {
                    Timber.w(ex, "Exception during track activity timer")
                }
            }
        }

    @Volatile
    private var initialized = false

    /** With a [hold]: the start report has gone out. */
    private val started = AtomicBoolean(false)

    /** Left. With a [hold] the answer about the place can come after that: nothing is written then any more. */
    @Volatile
    private var released = false

    private suspend fun mayWrite(): Boolean = hold == null || hold.mayWrite(withContext(WholphinDispatchers.Main) { player.currentPosition })

    fun init() {
        launch("reportPlaybackStart") {
            getState.invoke()?.let { state ->
                if (!onChannel && mayWrite()) reportStart(state)

                val delay = 5.seconds.inWholeMilliseconds
                // Every x seconds, check if the video is playing
                TIMER.schedule(task, delay, delay)
                initialized = true
            }
        }
    }

    private suspend fun reportStart(state: PlaybackItemState) {
        val isPaused = withContext(WholphinDispatchers.Main) { !player.isPlaying }
        if (hold != null && released) return
        if (!started.compareAndSet(false, true)) return
        Timber.v("reportPlaybackStart for ${state.itemId}")
        api.playStateApi.reportPlaybackStart(
            PlaybackStartInfo(
                canSeek = true,
                itemId = state.itemId,
                isPaused = isPaused,
                playMethod = state.playMethod,
                repeatMode = RepeatMode.REPEAT_NONE,
                playbackOrder = PlaybackOrder.DEFAULT,
                isMuted = false,
                audioStreamIndex = state.audioStreamIndex,
                subtitleStreamIndex = state.subtitleStreamIndex,
                playSessionId = state.playSessionId,
                liveStreamId = state.liveStreamId,
            ),
        )
    }

    fun release() {
//        player.removeListener(this)
        released = true
        task.cancel()
        TIMER.purge()
        if (onChannel) noteChannelPlace(player.currentPosition, player.duration)
        if (onChannel || hold?.open == false) {
            launch("stopEncodingProcess") {
                getState.invoke()?.transcodeSession()?.let { api.hlsSegmentApi.stopEncodingProcess(api.deviceInfo.id, it) }
            }
            return
        }
        // Home's Continue Watching / Next Up changed, however short the playback was. Bumped now (in case the report
        // fails) and again once the server has the stop, so a refresh started in between still sees the final state
        com.github.damontecres.wholphin.jellytip.home.HomeStaleSignal.bump()
        val position = player.currentPosition.milliseconds
        launch("reportPlaybackStopped") {
            getState.invoke()?.let { state ->
                Timber.v("reportPlaybackStopped for ${state.itemId} at $position")
                if (position < Duration.ZERO) {
                    Timber.w("Negative position when reporting playback stopped: %s", position)
                }
                api.playStateApi.reportPlaybackStopped(
                    PlaybackStopInfo(
                        itemId = state.itemId,
                        positionTicks = position.inWholeTicks.takeIf { it >= 0 },
                        failed = false,
                        playSessionId = state.playSessionId,
                        liveStreamId = state.liveStreamId,
                    ),
                )
                com.github.damontecres.wholphin.jellytip.home.HomeStaleSignal.bump()
            }
        }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (initialized) {
            saveActivity(-1)
        } else if (isPlaying) {
            init()
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED) {
            Timber.v("onPlaybackStateChanged STATE_ENDED")
            saveActivity(player.duration)
        }
    }

    /** Jellytip: the place on the channel (this TV only), never the person's place in the title. */
    private fun noteChannelPlace(
        positionMs: Long,
        durationMs: Long,
    ) {
        val item = channelItem ?: return
        com.github.damontecres.wholphin.jellytip.channels.JellytipChannelPlaces
            .note(item.id, positionMs, durationMs, item)
    }

    private fun saveActivity(position: Long) {
        if (onChannel) {
            launch("channelPlace") {
                val (at, run) = withContext(WholphinDispatchers.Main) { (if (position >= 0) position else player.currentPosition) to player.duration }
                if (!released) noteChannelPlace(at, run)
            }
            launch("pingPlaybackSession") {
                getState.invoke()?.transcodeSession()?.let { api.playStateApi.pingPlaybackSession(it) }
            }
            return
        }
        launch("saveActivity") {
            getState.invoke()?.let { state ->
                val calcPosition =
                    withContext(WholphinDispatchers.Main) {
                        (if (position >= 0) position else player.currentPosition)
                    }
                if (hold != null) {
                    if (!hold.mayWrite(calcPosition)) {
                        state.transcodeSession()?.let { api.playStateApi.pingPlaybackSession(it) }
                        return@let
                    }
                    if (released) return@let
                    reportStart(state)
                }
                if (calcPosition > 0) {
                    val isPaused = withContext(WholphinDispatchers.Main) { !player.isPlaying }
                    Timber.v("saveActivity: itemId=${state.itemId}, pos=$calcPosition")
                    api.playStateApi.reportPlaybackProgress(
                        PlaybackProgressInfo(
                            itemId = state.itemId,
                            positionTicks = calcPosition.milliseconds.inWholeTicks,
                            canSeek = true,
                            isPaused = isPaused,
                            isMuted = false,
                            playMethod = state.playMethod,
                            repeatMode = RepeatMode.REPEAT_NONE,
                            playbackOrder = PlaybackOrder.DEFAULT,
                            audioStreamIndex = state.audioStreamIndex,
                            subtitleStreamIndex = state.subtitleStreamIndex,
                            playSessionId = state.playSessionId,
                            liveStreamId = state.liveStreamId,
                        ),
                    )
                }
            }
        }
    }

    private fun launch(
        name: String,
        block: suspend CoroutineScope.() -> Unit,
    ) {
        coroutineScope.launchIO {
            try {
                block.invoke(this)
            } catch (ex: Exception) {
                Timber.w(ex, "Exception during %s", name)
            }
        }
    }

    companion object {
        private const val TAG = "TrackActivityPlaybackListener"

        private val TIMER by lazy { Timer("$TAG-timer", true) }
    }
}

data class PlaybackItemState(
    val itemId: UUID,
    val playMethod: PlayMethod,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val playSessionId: String? = null,
    val liveStreamId: String? = null,
) {
    /** The server's transcode (or remux) of this play; null when the file is played directly. A blank id would end every one of this device. */
    fun transcodeSession(): String? = playSessionId?.takeIf { it.isNotBlank() && playMethod != PlayMethod.DIRECT_PLAY }

    constructor(
        playback: CurrentPlayback,
    ) : this(
        itemId = playback.item.id,
        playMethod = playback.playMethod,
        audioStreamIndex = playback.audioIndex.takeIf { it >= 0 },
        subtitleStreamIndex = playback.subtitleIndex.takeIf { it >= 0 },
        playSessionId = playback.playSessionId,
        liveStreamId = playback.liveStreamId,
    )
}
