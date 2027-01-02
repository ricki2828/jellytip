package com.github.damontecres.wholphin.jellytip.playback

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.media3.common.Player

/**
 * Tells Android that a film, episode or channel is heard now, so that a music app behind Jellytip (Spotify) stops. Without it both
 * were heard at once (2-Jan). A muted preview takes nothing. Jellytip's own player is never paused or made softer by this.
 */
@RequiresApi(Build.VERSION_CODES.O)
internal class JellytipSoundFocus(
    private val manager: AudioManager,
) : Player.Listener {
    private var heard = false
    private val request =
        AudioFocusRequest
            .Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setOnAudioFocusChangeListener { }
            .build()

    override fun onEvents(
        player: Player,
        events: Player.Events,
    ) = hear(player.playWhenReady && player.playbackState == Player.STATE_READY && player.volume > 0f, player.playbackState == Player.STATE_IDLE)

    /** Asked for once each time sound begins. A pause or a rebuffer keeps it; [over] gives it back. */
    fun hear(
        now: Boolean,
        over: Boolean,
    ) {
        if (now && !heard) manager.requestAudioFocus(request)
        if (over) manager.abandonAudioFocusRequest(request)
        heard = now
    }

    companion object {
        fun follow(
            context: Context,
            player: Player,
        ) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            context.getSystemService(AudioManager::class.java)?.let { player.addListener(JellytipSoundFocus(it)) }
        }
    }
}
