package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/*
 * Remind me on Search's live cards (pure; tested in SearchRemindTest; the web's rule is lib/liveReminder.ts). The reminders are the app's
 * own (JellytipReminders), so one set on the Sport page, the web or here is the same one.
 */

/** What OK on a programme's card does. */
enum class LiveAct { WATCH, REMIND, NONE }

/** [has]: this server has reminders for this person. Not on yet = nothing to watch. */
fun liveAct(
    o: IptvOnNow,
    now: Long,
    has: Boolean,
): LiveAct =
    when {
        o.start > now -> if (has) LiveAct.REMIND else LiveAct.NONE
        now < o.stop -> LiveAct.WATCH
        else -> LiveAct.NONE
    }

/** The game a reminder is for. A replay's game is over: only its airing can be waited for. */
private fun gameOf(o: IptvOnNow): String? = o.match?.id?.takeUnless { o.kind == "replay" || o.match.replay }

/** What the reminder store takes: the game when it is known, else this airing on its channel. */
fun upcomingOf(o: IptvOnNow): IptvUpcoming {
    val game = gameOf(o)
    return IptvUpcoming(
        key = o.eventKey ?: game ?: "${o.channel.id}:${o.start}",
        title = o.displayTitle,
        league = o.league ?: o.match?.league,
        favourite = false,
        start = o.startsAt?.takeIf { game != null && it in o.start until o.stop } ?: o.start,
        stop = o.stop,
        kind = o.kind,
        channel = o.channel,
        alternateChannels = o.alternates,
        recordable = false,
        recordingId = null,
        art = o.art,
        sportName = o.sportName,
        phase = o.phase,
        startsAt = o.startsAt,
        matchInfo = o.match?.takeIf { game != null },
        fid = o.fid,
        matchId = game,
    )
}

private val MARKS = Regex("\\p{M}")
private val NOT_WORD = Regex("[^\\p{L}\\p{N}]+")
private val VERSUS = Regex("\\s+(?:v|vs\\.?|at|@|-|–)\\s+", RegexOption.IGNORE_CASE)

private fun fold(s: String) = NOT_WORD.replace(MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFKD), "").lowercase(Locale.ROOT), " ").trim()

/** Both sides in one order, so "A v B" is "B at A". */
private fun pair(
    a: String,
    b: String,
) = listOf(fold(a), fold(b)).sorted().joinToString("|")

/** The two names in a title; null when it is not two names. */
private fun sidesIn(title: String): String? = title.split(VERSUS).takeIf { it.size == 2 && it.all { s -> fold(s).isNotEmpty() } }?.let { pair(it[0], it[1]) }

/** The same title, or the same two sides in either order. Nothing looser: "Storm Women" are not "Storm". */
private fun namesAgree(
    o: IptvOnNow,
    title: String,
): Boolean {
    val name = fold(title)
    if (name.isNotEmpty() && (fold(o.title) == name || fold(o.displayTitle) == name)) return true
    val theirs = sidesIn(title) ?: return false
    if (theirs == sidesIn(o.title)) return true
    val m = o.match ?: return false
    return !m.isEvent && m.home != null && m.away != null && theirs == pair(m.home.name, m.away.name)
}

private fun differ(
    a: String?,
    b: String?,
) = a != null && b != null && a != b

/**
 * This person's reminder for the card: by event key, fixture id or match id. The server may keep a game's reminder under ids this answer
 * doesn't have; then it is the one that starts during this airing, on one of its channels, with the same names. OK removes what is found
 * here, so when it isn't certain there is none.
 */
fun reminderOf(
    list: List<IptvUpcoming>?,
    o: IptvOnNow,
): IptvUpcoming? {
    list ?: return null
    val game = gameOf(o)

    fun IptvUpcoming.game() = matchId ?: matchInfo?.id
    // Only a place in the guide: the programme there may have changed since, so the names must agree as well
    val slots = setOf("${o.channel.id}:${o.start}", "${o.channel.id}@${o.start}")
    list
        .firstOrNull { r -> (o.eventKey != null && o.eventKey !in slots && r.key == o.eventKey) || (o.fid != null && r.fid == o.fid) || (game != null && r.game() == game) }
        ?.let { return it }
    val sure = list.filter { r -> !differ(game, r.game()) && !differ(o.fid, r.fid) }
    sure.firstOrNull { (game != null && it.key == game) || (it.key in slots && namesAgree(o, it.title)) }?.let { return it }
    val channels = (listOf(o.channel) + o.alternates).map { it.id }
    return sure
        .filter { r -> !r.noStream && r.start in o.start until o.stop && r.channel.id in channels && namesAgree(o, r.title) }
        .singleOrNull()
}

/** The card's own sheet looks a reminder up by ids: it gets the ids of the one found here, so it never offers a second. */
fun sheetOf(
    o: IptvOnNow,
    list: List<IptvUpcoming>?,
): IptvUpcoming {
    val u = upcomingOf(o)
    val r = reminderOf(list, o) ?: return u
    return u.copy(key = r.key, fid = r.fid ?: u.fid, matchId = r.matchId ?: u.matchId)
}

object RemindWords {
    const val SET = "Remind me"
    const val ON = "Reminder on"
    const val SAVING = "Saving…"
    const val REFUSED = "Couldn't set the reminder. Try again."
    const val NOT_REMOVED = "Couldn't remove the reminder. Try again."
    const val NOT_SURE = "Not sure that reminder was saved. Look under Your reminders on the Sport page."
}

/** "Today 7:40 pm", "Tomorrow 7:40 pm", "Sat 7:40 pm" within the week, else "12 Nov 7:40 pm". */
fun dayAndTime(
    at: Long,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): String {
    val day = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
    val name =
        when (ChronoUnit.DAYS.between(Instant.ofEpochSecond(now).atZone(zone).toLocalDate(), day)) {
            0L -> "Today"
            1L -> "Tomorrow"
            -1L -> "Yesterday"
            in 2L..6L -> day.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault()))
            else -> day.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
        }
    return "$name ${JellytipClock.ofSec(at, zone)}"
}
