package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/*
 * What a film or episode offers when its stream has failed for good: the library's own copy, another try, and three similar
 * library titles. Pure (tested). Only what is known is said; what is not known is left out.
 */

/** The library's own copy of what failed. */
data class HelpCopy(
    val id: UUID,
    val runtimeMs: Long?,
    /** Jellyfin's saved place in it, ms; 0 = none. */
    val placeMs: Long,
    /** "English audio and subtitles"; null = not known. */
    val languages: String?,
    val art: String? = null,
)

/** A similar title in the library. A film plays; a series ([film] false) opens its page. */
data class HelpTitle(
    val id: UUID,
    val title: String,
    val film: Boolean,
    val year: Int?,
    val runtimeMs: Long?,
    val placeMs: Long,
    val genres: List<String>,
    val tmdbId: Int? = null,
    val art: String? = null,
)

data class StreamHelpText(
    /** The orange words: what happened. */
    val kicker: String,
    val title: String,
    val why: String,
)

/** What a question was answered with; without an [Answer] it is not known (timeout, error, no id to ask with). */
class Answer<out T>(
    val value: T,
)

/**
 * One question that is asked until it is really answered: one that failed (the network was down) is asked again on the next
 * [ask], one at a time. [question] returns whether it was answered.
 */
class UntilAnswered(
    private val scope: CoroutineScope,
    private val question: suspend () -> Boolean,
) {
    private var job: Job? = null
    private var again = false
    private var answered = false

    fun ask() {
        if (answered) return
        if (job?.isActive == true) {
            again = true
            return
        }
        job =
            scope.launch {
                do {
                    again = false
                    answered = question()
                } while (!answered && again)
            }
    }

    fun cancel() {
        job?.cancel()
    }
}

object StreamHelp {
    const val MAX_TITLES = 3
    private const val MIN_PLACE_MS = 60_000L
    private const val HALF_HOUR_SEC = 1_800L

    /** A film or episode the person chose. Live TV, catch-up, recordings and My Channels keep their own line. */
    fun covers(t: IptvTarget): Boolean = (t.vodId != null || t.episodeId != null) && t.recordingId == null && !t.onChannel

    fun shows(
        state: IptvPlayState,
        target: IptvTarget,
    ): Boolean = covers(target) && state is IptvPlayState.Failed && state.target == target

    /**
     * The failure to show. It stays while the player is idle: the screensaver or the Home key stops the player, and whoever
     * comes back finds the same screen, not a black page.
     */
    fun standing(
        last: IptvPlayState.Failed?,
        state: IptvPlayState,
        target: IptvTarget,
    ): IptvPlayState.Failed? =
        when {
            shows(state, target) -> state as IptvPlayState.Failed
            state is IptvPlayState.Idle -> last?.takeIf { it.target == target }
            else -> null
        }

    /** "Signal Road"; an episode as "Harbour Watch S2 E5". */
    fun nameOf(
        label: String,
        detail: IptvVodDetail?,
        episodeId: String?,
    ): String {
        val title = UpNextTiming.searchTitle(detail?.item?.title ?: label.substringBefore(" · "))
        val ep = episodeId?.let { NextEpisode.iptvEpisode(detail?.seasons.orEmpty(), it) }
        return if (ep != null) "$title ${ep.code}" else title
    }

    fun text(
        name: String,
        cause: FailCause,
        message: String,
        /** It had been playing before it failed. */
        played: Boolean,
        offline: Boolean,
        ownCopy: Boolean,
    ): StreamHelpText {
        val title = if (played) "$name stopped playing" else "$name could not load from internet TV"
        if (offline) return StreamHelpText("No connection", title, "This TV is offline. Check its internet connection, then try again.")
        val kicker =
            when (cause) {
                FailCause.GAVE_UP -> "Internet TV did not answer"
                FailCause.BLOCKED -> "Internet TV is busy"
                FailCause.AUTH -> "Internet TV refused the login"
                FailCause.DENIED -> "Not in this internet TV account"
                FailCause.MISSING -> "Not found on internet TV"
                FailCause.LINK -> "The internet TV link has run out"
                FailCause.RATE -> "Internet TV is limiting connections"
                FailCause.NO_CATCHUP, FailCause.OTHER -> "Internet TV problem"
            }
        // The recovery's own line ends in "try again or go back", which the buttons already say
        val why = if (cause == FailCause.GAVE_UP) "The stream did not answer after several tries." else message.trim()
        return StreamHelpText(kicker, title, if (ownCopy) "$why Play your library copy instead." else why)
    }

    /**
     * Where the library copy starts. The place reached in the failed stream when there is one, so nobody starts over; the place
     * asked for when it never played; else null = the library's own saved place.
     */
    fun startAt(
        reachedMs: Long,
        askedMs: Long,
        played: Boolean,
        copy: HelpCopy,
    ): Long? {
        val at = if (played) reachedMs else askedMs
        if (at < MIN_PLACE_MS) return null
        // Past the end of a shorter copy: its own place is the better guess
        val len = copy.runtimeMs
        return at.takeIf { len == null || it < len - MIN_PLACE_MS }
    }

    /** "2h 04m · Ends at 10:04 pm · English audio and subtitles". */
    fun copyLine(
        copy: HelpCopy,
        startMs: Long?,
        nowMs: Long,
        zone: ZoneId,
    ): String {
        val from = startMs ?: copy.placeMs
        val left = copy.runtimeMs?.let { it - from }
        return listOfNotNull(
            JellytipStageRules.runtime(minutes(copy.runtimeMs)),
            place(from),
            JellytipStageRules.endsAt(nowMs, left, zone),
            copy.languages,
        ).joinToString(" · ")
    }

    private fun minutes(ms: Long?): Int? = ms?.let { (it / 60_000L).toInt() }

    private fun place(ms: Long): String? = if (ms >= MIN_PLACE_MS) "From ${JellytipStageRules.runtime(minutes(ms))}" else null

    fun leftMs(t: HelpTitle): Long? = t.runtimeMs?.takeIf { t.film }?.let { it - t.placeMs }?.takeIf { it > 0 }

    /** "1h 48m · Ends at 9:48 pm", "1h 12m left · Ends at 9:12 pm"; "Series" for a series. */
    fun timeLine(
        t: HelpTitle,
        nowMs: Long,
        zone: ZoneId,
    ): String {
        if (!t.film) return "Series"
        val left = leftMs(t)
        val length = JellytipStageRules.runtime(minutes(left))?.let { if (t.placeMs >= MIN_PLACE_MS) "$it left" else it }
        return listOfNotNull(length, JellytipStageRules.endsAt(nowMs, left, zone)).joinToString(" · ")
    }

    /** "Resume from 42m · Thriller", "Mystery, Noir · Seen by Ana". What was not seen is never said: a view the server can't match is not in that data. */
    fun factLine(
        t: HelpTitle,
        me: String?,
        others: List<String>,
        /** Seen elsewhere (Plex): the library itself says "not played". */
        watched: Boolean = false,
    ): String {
        val genres = t.genres.take(2).joinToString(", ").takeIf { it.isNotEmpty() }
        if (t.placeMs >= MIN_PLACE_MS) return listOfNotNull("Resume from ${JellytipStageRules.runtime(minutes(t.placeMs))}", genres).joinToString(" · ")
        return listOfNotNull(genres, if (t.film) Household.line(others, me.takeIf { watched }, true) else null).joinToString(" · ")
    }

    /** "All finish by 10:30 pm" (the next half hour); null unless every one of them is a film with a known length. */
    fun allFinishBy(
        titles: List<HelpTitle>,
        nowMs: Long,
        zone: ZoneId,
    ): String? {
        if (titles.size < 2) return null
        val ends = titles.map { nowMs + (leftMs(it) ?: return null) }
        val local = Instant.ofEpochMilli(ends.max()).atZone(zone)
        val sec = local.toLocalTime().toSecondOfDay() % HALF_HOUR_SEC
        val by = if (sec == 0L) local else local.plusSeconds(HALF_HOUR_SEC - sec)
        return "All finish by ${JellytipClock.text(by.toLocalTime())}"
    }

    /** "English audio and subtitles" from the file's own tracks (ISO codes); null when English audio is not known. */
    fun languages(
        audio: List<String?>,
        subtitles: List<String?>,
    ): String? {
        fun english(l: String?) = l?.lowercase() in setOf("eng", "en")
        if (audio.none { english(it) }) return null
        return if (subtitles.any { english(it) }) "English audio and subtitles" else "English audio"
    }
}
