package com.github.damontecres.wholphin.jellytip.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.media3.common.Player

/**
 * Tells Android that a film, episode or channel is heard now, so that a music app behind Jellytip (Spotify) stops. Without it both
 * were heard at once (2-Jan). A muted preview takes nothing. Jellytip's own player is never paused or made softer by this.
 * One request for the whole app, given back when no player needs it any more. Main thread only, like the players.
 */
internal class JellytipSoundFocus(
    private val manager: AudioManager,
) {
    private val users = mutableSetOf<Player>()
    private val nothing = AudioManager.OnAudioFocusChangeListener { }
    private val request: Any? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            null
        } else {
            AudioFocusRequest
                .Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes
                        .Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                ).setOnAudioFocusChangeListener(nothing)
                .build()
        }

    /** Asks each time the sound of [player] begins. A pause or a rebuffer keeps it; the end and a stop give it back. */
    fun follow(player: Player) =
        player.addListener(
            object : Player.Listener {
                private var heard = false

                override fun onEvents(
                    player: Player,
                    events: Player.Events,
                ) {
                    val state = player.playbackState
                    val meant = player.playWhenReady && player.volume > 0f
                    val now = meant && state == Player.STATE_READY
                    if (now && !heard) {
                        users += player
                        ask()
                    }
                    // A rebuffer is no new beginning: another app may have been given the sound since
                    heard = now || (heard && meant && state == Player.STATE_BUFFERING)
                    if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) done(player)
                }
            },
        )

    /** Before a player is released without being stopped: its listeners hear nothing of that. */
    fun done(player: Player) {
        if (users.remove(player) && users.isEmpty()) giveBack()
    }

    @Suppress("DEPRECATION")
    private fun ask() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.requestAudioFocus(request as AudioFocusRequest)
        } else {
            manager.requestAudioFocus(nothing, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        }
    }

    @Suppress("DEPRECATION")
    private fun giveBack() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.abandonAudioFocusRequest(request as AudioFocusRequest)
        } else {
            manager.abandonAudioFocus(nothing)
        }
    }

    companion object {
        private var shared: JellytipSoundFocus? = null

        fun follow(
            context: Context,
            player: Player,
        ) {
            val focus = shared ?: context.applicationContext.getSystemService(AudioManager::class.java)?.let { JellytipSoundFocus(it) } ?: return
            shared = focus
            focus.follow(player)
        }

        fun done(player: Player) = shared?.done(player) ?: Unit
    }
}
