package com.github.damontecres.wholphin.jellytip.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.damontecres.wholphin.data.model.BaseItem
import java.util.UUID

/** What an OK (click) on a trailer does. */
enum class TrailerOk { SOUND_ON, START_WITH_SOUND, OPEN_DETAILS }

/**
 * State of the home hero trailer, shared between the hero (plays it) and the home specials that take the player over.
 * One home page is on screen at a time, so a process-wide holder is enough.
 */
object JellytipTrailerControl {
    /** Item the hero is playing a trailer for, with the stream [url] and the trailer's own item id. */
    var itemId by mutableStateOf<UUID?>(null)
        private set
    var url by mutableStateOf<String?>(null)
        private set
    private var trailerItemId: UUID? = null

    /** The hero trailer started by itself (opens past the rating card / studio logo); false = the Trailer button asked for it (0:00). */
    var autoplay = false
        private set

    /** The companion's start for an autoplayed hero trailer (ms), null = not known: the fixed skip. */
    var startMs: Long? = null
        private set

    /** Where its end cards begin (ms); null = plays to the end. */
    var endMs: Long? = null
        private set

    /**
     * Somebody asked for this trailer (its Trailer button, an OK on the tile, the Sound button): it runs to its own end, end cards
     * included. A preview already playing goes on from where it is, it does not jump back to the rating card.
     */
    var playWhole = false
        private set

    /** Counts starts: the player loads again even when the same address is started twice (an OK that lost the race to the autoplay). */
    var run by mutableStateOf(0)
        private set

    var sound by mutableStateOf(false)

    /** The hero buttons have focus: Back returns to the tile (MainActivity must not take it as "mute"). */
    var heroButtonsFocused = false

    /** The hero's own trailer is playing (not a special's video). */
    val isHeroPlaying get() = url != null && owner == null

    /** The hero Sound button: sound for the trailer playing now; the next hero trailer starts from the setting again. */
    fun toggleHeroSound() {
        if (isHeroPlaying) {
            sound = !sound
            if (sound) playWhole = true
            heroSoundChoice = sound
        } else {
            // No trailer yet: the choice applies to the next hero trailers (this run of the app), flipping what they'd do now
            heroSoundChoice = !(heroSoundChoice ?: heroSoundSetting)
        }
        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.player("hero", "sound toggle -> playing=$isHeroPlaying sound=$sound choice=$heroSoundChoice")
    }

    /** The hero Sound button's choice for this run (null = not touched: the settings decide). */
    var heroSoundChoice by mutableStateOf<Boolean?>(null)
        private set

    /** ui.heroSound or the trailer-sound setting (published by the hero): what a hero trailer does without a choice. */
    var heroSoundSetting by mutableStateOf(false)

    /** A special's clip that autoplays on focus (Four favourites, Closet picks) starts as the hero would: Sound button, else ui.heroSound / trailer sound. */
    fun clipAutoSound(): Boolean = heroSoundChoice ?: heroSoundSetting

    /**
     * OK on a special's clip (web Specials.tsx: first press = sound, again = mute): the sound it should have now.
     * Not playing (autoplay off, or ended): start it with sound.
     */
    fun clipOkSound(
        playing: Boolean,
        sound: Boolean,
    ): Boolean = if (playing) !sound else true

    /**
     * OK on a trailer (Ricki 22-Nov): the focus preview stays muted, an explicit OK means sound. Playing muted = sound on;
     * not playing = start it with sound; already playing with sound = the next OK opens the details (Trailer Break).
     */
    fun trailerOk(
        playing: Boolean,
        sound: Boolean,
    ): TrailerOk =
        when {
            !playing -> TrailerOk.START_WITH_SOUND
            !sound -> TrailerOk.SOUND_ON
            else -> TrailerOk.OPEN_DETAILS
        }

    /** OK on [owner]'s trailer tile (Trailer Break): turns the sound on itself; the caller starts / opens for the others. */
    fun specialOk(owner: String): TrailerOk {
        val answer = trailerOk(isPlayingForOwner(owner), sound)
        if (answer == TrailerOk.SOUND_ON) {
            sound = true
            playWhole = true
        }
        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.player("special:$owner", "OK -> $answer")
        return answer
    }

    /** The hero's trailer may play at all: the page has focus (no drawer), Home is resumed, no video special has the player. */
    fun heroMayPlay(
        pageFocused: Boolean,
        resumed: Boolean,
        specialFocused: Boolean,
    ): Boolean = pageFocused && resumed && !specialFocused

    /** A playing hero trailer of this item ([mine]) with sound stays when the autoplay rule flips (the carousel's hold). */
    fun keepHeroTrailer(
        mine: Boolean,
        sound: Boolean,
        mayPlay: Boolean,
    ): Boolean = mine && sound && mayPlay

    /** The hero found a trailer for this item (its Trailer button shows). */
    var heroTrailerFor by mutableStateOf<UUID?>(null)

    /**
     * Items the hero has found a local trailer for, this process. [heroTrailerFor] follows the hero's item (a lower row's tile
     * takes it over), so the stage's Trailer button reads this instead: once found for the pick it stays.
     */
    val trailerFound = mutableStateMapOf<UUID, Boolean>()

    /** The hero found a trailer for [id]: its Trailer button shows, and keeps showing after the hero moves on. */
    fun noteHeroTrailer(id: UUID) {
        heroTrailerFor = id
        if (trailerFound[id] != true) trailerFound[id] = true
    }

    /** The stage's Trailer button for [id]: a trailer was found for it, or its trailer is the one playing. */
    fun stageHasTrailer(id: UUID): Boolean = trailerFound[id] == true || heroTrailerFor == id || (isHeroPlaying && itemId == id)

    /** The hero's Trailer button asked for this item's trailer with sound (the hero starts it). */
    var heroTrailerRequest by mutableStateOf<UUID?>(null)

    /** OK on the hero's Trailer button for [itemId]: sound on now, or a start with sound; with sound already, nothing. */
    fun heroTrailerOk(itemId: UUID): TrailerOk {
        val answer = trailerOk(isHeroPlaying && this.itemId == itemId, sound)
        when (answer) {
            TrailerOk.SOUND_ON -> {
                sound = true
                playWhole = true
            }
            TrailerOk.START_WITH_SOUND -> heroTrailerRequest = itemId
            TrailerOk.OPEN_DETAILS -> playWhole = true
        }
        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.player("hero", "trailer OK $itemId -> $answer")
        return answer
    }

    /** What the Sound button shows: the playing trailer's sound, else the choice / setting the next trailer will use. */
    fun heroSoundShown(): Boolean = if (isHeroPlaying) sound else heroSoundChoice ?: heroSoundSetting
    /**
     * Who shows the video: null = the hero; otherwise a home "special" (Trailer Break, Closet Picks) that took the one
     * home player over. Only the owner draws a PlayerSurface for it.
     */
    var owner by mutableStateOf<String?>(null)
        private set

    /** The one home ExoPlayer (created by the hero on first use), so a special can draw it in its own frame. */
    var player by mutableStateOf<androidx.media3.common.Player?>(null)

    /**
     * Id of the video special (Trailer Break, Closet Picks) that holds focus, or null. While set, the hero must not start
     * (or keep) its own trailer. An id, not a flag, so moving straight from one video special to another cannot clear it.
     */
    var focusedSpecial by mutableStateOf<String?>(null)

    val specialVideoFocused get() = focusedSpecial != null

    val playing get() = url != null

    /**
     * Back while the hero trailer plays with sound on = mute (trailer keeps playing, focus and drawer untouched).
     * Consumes both key events of the press, or neither: the key-up is taken only when this press's key-down was.
     * (29-Oct P0: a trailer that started with sound between the key-down and key-up of a Back press took only the
     * key-up; the system's predictive back had already started on the key-down and never finished, which froze the
     * screen on the previous page while the back stack moved on.)
     */
    fun onBackKey(event: android.view.KeyEvent): Boolean {
        if (event.keyCode != android.view.KeyEvent.KEYCODE_BACK || heroButtonsFocused) return false
        return when (event.action) {
            android.view.KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) muteOnUp = playing && sound
                muteOnUp
            }

            android.view.KeyEvent.ACTION_UP -> {
                if (!muteOnUp) return false
                muteOnUp = false
                sound = false
                // Back-mute on the hero's trailer also mutes the next ones (the Sound button turns it back on)
                if (isHeroPlaying && heroSoundChoice == true) heroSoundChoice = false
                true
            }

            else -> muteOnUp
        }
    }

    private var muteOnUp = false

    /** When the hero trailer started (uptime ms): the carousel holds its rotation from here. */
    @Volatile
    var startedAt = 0L
        private set

    fun start(
        item: BaseItem,
        url: String,
        trailerItemId: UUID,
        sound: Boolean,
        autoplay: Boolean,
        startMs: Long? = null,
        endMs: Long? = null,
    ) {
        // Before [url]: the player reads them when the url changes
        this.autoplay = autoplay
        this.startMs = startMs
        this.endMs = endMs
        this.playWhole = !autoplay
        this.run++
        this.itemId = item.id
        this.url = url
        this.trailerItemId = trailerItemId
        this.sound = sound
        this.owner = null
        this.startedAt = android.os.SystemClock.uptimeMillis()
        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.player("hero", "start ${item.id} ${item.name} sound=$sound autoplay=$autoplay startMs=$startMs endMs=$endMs")
    }

    /** A special takes the home player over for [url] (its frame draws the surface; the hero shows its still). */
    fun startSpecial(
        owner: String,
        url: String,
        sound: Boolean,
        itemId: UUID? = null,
        /** true = a film trailer that started by itself (Trailer break on focus): trimmed like the hero's. */
        autoplay: Boolean = false,
        startMs: Long? = null,
        endMs: Long? = null,
    ) {
        this.autoplay = autoplay
        this.startMs = startMs
        this.endMs = endMs
        this.playWhole = !autoplay
        this.run++
        this.itemId = itemId
        this.url = url
        this.trailerItemId = null
        this.sound = sound
        this.owner = owner
        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.player("special:$owner", "start $itemId sound=$sound")
    }

    /** True while [owner]'s video is playing. */
    fun isPlayingForOwner(owner: String) = url != null && this.owner == owner

    /** Stop only if [owner] (null = hero) currently holds the player, so the hero never stops a special's video. */
    fun stopIfOwner(owner: String?) {
        if (this.owner == owner) stop()
    }

    /** Focus moved or page left: stop and reset to the default sound state next time. */
    fun stop() {
        if (url != null) {
            com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.player(owner?.let { "special:$it" } ?: "hero", "stop $itemId")
        }
        itemId = null
        url = null
        trailerItemId = null
        owner = null
        // The player's volume only follows changes of [sound]: reset it so the next start with sound is a real change (fades in)
        sound = false
    }
}
