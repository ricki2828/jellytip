package com.github.damontecres.wholphin.jellytip.splash

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import androidx.annotation.RawRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Plays the pre-rendered splash sounds (see tools/jellytip-sounds/render.py).
 *
 * The player outlives the composable that started it: the Rhodes tail is allowed to ring on after the
 * visuals end. [stop] fades it out quickly, used when the user skips.
 *
 * Uses its own audio [HandlerThread] ([looper]) so ExoPlayer's media-clock message at [CARD_SOUND_AT_MS]
 * fires without waiting on the main thread.
 */
object JellytipSound {
    private val lock = Any()
    private val audioThread: HandlerThread by lazy {
        HandlerThread("jellytip-sound", Process.THREAD_PRIORITY_AUDIO).apply { start() }
    }
    val looper: Looper
        get() = audioThread.looper
    private val handler: Handler by lazy { Handler(looper) }
    private var current: MediaPlayer? = null
    private var stopGeneration: Long = 0L

    /** Current stop generation; pass to [start] so a sound queued just as [stop] ran is discarded instead of started. */
    fun generation(): Long = synchronized(lock) { stopGeneration }

    internal fun isGenerationCurrent(
        expectedGeneration: Long?,
        currentGeneration: Long,
    ): Boolean = expectedGeneration == null || expectedGeneration == currentGeneration

    /** Decode the asset ahead of time so [start] is instant. Call off the main thread. */
    suspend fun prepare(
        context: Context,
        @RawRes resId: Int,
    ): MediaPlayer? =
        withContext(Dispatchers.IO) {
            try {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes
                            .Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    )
                    context.resources.openRawResourceFd(resId).use { afd ->
                        setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    }
                    prepare()
                    // Cancelled while decoding: nobody will own this player, so release it here
                    if (!isActive) {
                        safeRelease(this)
                        throw CancellationException("prepare cancelled")
                    }
                }
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                Timber.w(ex, "Jellytip: could not prepare sound %s", resId)
                null
            }
        }

    /** Start a prepared player unless [expectedGeneration] was invalidated by [stop]; releases it when done. */
    fun start(
        player: MediaPlayer?,
        expectedGeneration: Long? = null,
    ): Boolean {
        if (player == null) return false
        var previous: MediaPlayer? = null
        return try {
            val stale =
                synchronized(lock) {
                    if (!isGenerationCurrent(expectedGeneration, stopGeneration)) {
                        true
                    } else {
                        previous = current
                        current = player
                        false
                    }
                }
            if (stale) {
                safeRelease(player)
                return false
            }
            previous?.let { if (it !== player) safeRelease(it) }
            player.setOnCompletionListener { completed ->
                synchronized(lock) {
                    if (current === completed) current = null
                }
                safeRelease(completed)
            }
            player.start()
            true
        } catch (ex: Exception) {
            Timber.w(ex, "Jellytip: could not start sound")
            synchronized(lock) {
                if (current === player) current = null
            }
            safeRelease(player)
            false
        }
    }

    /** Throw away a prepared player that was never started. */
    fun discard(player: MediaPlayer?) {
        if (player == null) return
        val shouldRelease =
            synchronized(lock) {
                player !== current
            }
        if (shouldRelease) safeRelease(player)
    }

    /** Fade out and release whatever is playing, and invalidate any concurrently queued [start]. */
    fun stop() {
        val p =
            synchronized(lock) {
                stopGeneration++
                val active = current ?: return
                current = null
                active
            }
        var step = 0
        val steps = 6
        val tick =
            object : Runnable {
                override fun run() {
                    step++
                    try {
                        val v = (1f - step / steps.toFloat()).coerceAtLeast(0f)
                        p.setVolume(v, v)
                    } catch (_: Exception) {
                        // player already released
                    }
                    if (step >= steps) safeRelease(p) else handler.postDelayed(this, 30)
                }
            }
        handler.post(tick)
    }

    private fun safeRelease(p: MediaPlayer) {
        try {
            p.setOnCompletionListener(null)
            p.setOnErrorListener(null)
            p.release()
        } catch (ex: Exception) {
            Timber.v(ex, "Jellytip: release failed")
        }
    }
}
