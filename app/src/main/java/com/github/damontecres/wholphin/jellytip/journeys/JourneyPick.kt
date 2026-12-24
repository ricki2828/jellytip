package com.github.damontecres.wholphin.jellytip.journeys

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.random.Random

/*
 * The film a journey offers. Ricki 24-Dec: "journeys can be watched in shuffled order, doesnt always need to be the same one
 * watched next": another unseen film each visit, a started one first. One rule for web (lib/journeyPick.ts), phone and TV.
 *
 * JourneyPick is the rule (pure, random passed in). JourneyPicks holds this visit's answer per person and journey: the Home
 * slide, the ribbon slot, the Journeys page's hero and cards, the marked step on the path page and Play all read that one.
 */

object JourneyPick {
    /** What can be offered, in strip order: unseen, playable, not skipped. Only skipped ones left: those. */
    fun candidates(strip: List<JvEntry>): List<JvEntry> {
        val left = strip.filter { !it.step.seen && it.step.source.playable }
        return left.filter { !it.step.skipped }.ifEmpty { left }
    }

    /**
     * The key ([JourneyOrder.keys]) of the step to offer; null = nothing left. A started film ([JvStep.resume]: only the server's
     * word: at least 5 minutes in, played in the last 7 days, so a film given up long ago can't hold the journey) goes first, the newest. With his own
     * order ([saved]) the first of it, never shuffled. Else the visit's film ([pinned]) while it can still be offered. Else a random
     * one that is not among the last offered ([recent], newest last; at most half of what is left, so there is always a choice).
     */
    fun choose(
        steps: List<JvStep>,
        saved: List<String>?,
        pinned: String?,
        recent: List<String>,
        random: Random,
    ): String? {
        val can = candidates(JourneyOrder.partition(steps, saved).strip)
        if (can.isEmpty()) return null
        can.filter { it.step.resume && !it.step.skipped }.maxByOrNull { it.step.resumeAt ?: 0L }?.let { return it.key }
        if (!saved.isNullOrEmpty()) return can.first().key
        if (pinned != null && can.any { it.key == pinned }) return pinned
        val lately = lately(recent, can).toSet()
        return can.filter { it.key !in lately }.ifEmpty { can }.random(random).key
    }

    /** The last offered of [recent] that can still be offered (a film seen since takes no place), at most half of [can]. */
    private fun lately(
        recent: List<String>,
        can: List<JvEntry>,
    ): List<String> {
        val keys = can.map { it.key }.toSet()
        return recent.filter { it in keys }.takeLast(can.size / 2)
    }

    /** What to remember after offering [key]: the last offered ones, [key] the newest. */
    fun remember(
        recent: List<String>,
        key: String,
        steps: List<JvStep>,
    ): List<String> = lately(recent.filter { it != key } + key, candidates(JourneyOrder.partition(steps, null).strip))
}

/** What a journey offers this visit, as the cards and the slide show it ([shown]: film, picture, "n of m seen"). */
data class JvOffer(
    val key: String?,
    val shown: JvSummary,
    val visit: Int,
    /** The films that can still be played: here and not seen. */
    val left: Set<String> = emptySet(),
)

/**
 * This visit's film per person (Jellyfin user id) and journey. A visit is an app start (this lives in memory), or a return to Home
 * after more than [AWAY_MS] away. The films offered before are kept on this device, per person and journey.
 */
class JourneyPicks(
    private val prefs: SharedPreferences,
    private val userId: () -> String?,
    private val random: Random = Random.Default,
    /** Counts on while the TV sleeps. */
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private val _offers = MutableStateFlow<Map<String, JvOffer>>(emptyMap())

    /** By "<user>|<journey>": read through [of] and [slide], which look only at the signed-in person's. */
    val offers: StateFlow<Map<String, JvOffer>> = _offers.asStateFlow()

    private val _visit = MutableStateFlow(0)

    /** Goes up when a new visit starts: Home asks again. */
    val visit: StateFlow<Int> = _visit.asStateFlow()

    /** The visit each person is in, and when each last left Home. */
    private val visitOf = HashMap<String, Int>()
    private val leftAt = HashMap<String, Long>()
    private var atHome: String? = null

    fun user(): String? = userId()?.takeIf { it.isNotBlank() }

    @Synchronized
    fun homeShown() {
        val u = user() ?: return
        // Someone else was on Home until now: they left it here
        atHome?.takeIf { it != u }?.let { leftAt[it] = clock() }
        atHome = u
        val left = leftAt.remove(u) ?: return
        if (clock() - left <= AWAY_MS) return
        visitOf[u] = _visit.value + 1
        _visit.value += 1
    }

    @Synchronized
    fun homeLeft() {
        val u = atHome ?: user() ?: return
        leftAt[u] = clock()
        atHome = null
    }

    /** [j] with this visit's film ([JvJourney.pick]) for [user], picked now when there is none that can still be offered. */
    @Synchronized
    fun offer(
        user: String?,
        j: JvJourney,
        saved: List<String>?,
    ): JvJourney {
        // Nobody known yet: the journey's own order, and nothing is kept
        user ?: return j.copy(pick = JourneyPick.choose(j.steps, saved ?: JourneyOrder.keys(j.steps), null, emptyList(), random))
        val id = j.summary.id
        val k = "$user|$id"
        val v = visitOf[user] ?: 0
        val pinned = _offers.value[k]?.takeIf { it.visit == v }?.key
        val recent = JourneyOrder.decode(prefs.getString(recentKey(user, id), null)).orEmpty()
        val key = JourneyPick.choose(j.steps, saved, pinned, recent, random)
        if (key != null && key != pinned && saved.isNullOrEmpty()) {
            prefs.edit().putString(recentKey(user, id), JourneyOrder.encode(JourneyPick.remember(recent, key, j.steps))).apply()
        }
        val out = j.copy(pick = key)
        val left = JourneyOrder.keys(j.steps).filterIndexed { i, _ -> !j.steps[i].seen && j.steps[i].source.playable }.toSet()
        _offers.update { it + (k to JvOffer(key, JourneyOrder.offered(j.summary, out), v, left)) }
        return out
    }

    /** What journey [id] offers the signed-in person this visit; null = not known yet (its steps were not loaded). */
    @Synchronized
    fun of(id: String): JvOffer? {
        val u = user() ?: return null
        return _offers.value["$u|$id"]?.takeIf { it.visit == (visitOf[u] ?: 0) }
    }

    /** [j], loaded earlier, with the film the journey offers now: a page coming back never shows the one before. */
    fun current(j: JvJourney): JvJourney = of(j.summary.id)?.key?.let { j.copy(pick = it) } ?: j

    /**
     * A card: the film and picture offered. While they are not known no film name, and on an active journey no poster: the server's
     * are its first unseen film's, which is another one. A journey not started keeps its poster, as its cover.
     */
    fun card(s: JvSummary): JvSummary =
        of(s.id)?.let { put(s, it) }
            ?: s.copy(nowIndex = null, nowTitle = null, nowKey = null, poster = s.poster.takeIf { s.status != "active" || s.nowIndex == null })

    /**
     * The Home slide of [s]; null = none (its film is not known yet, or nothing is left). The film of the visit before stays up
     * until this visit's answer is there, and Play plays the one shown.
     */
    fun slide(s: JvSummary): JvSummary? {
        val u = user() ?: return null
        return _offers.value["$u|${s.id}"]?.let { put(s, it) }?.takeIf { it.nowKey != null && it.nowTitle != null }
    }

    /** False once the film [s] shows was seen or went away. */
    fun stillThere(s: JvSummary): Boolean {
        val u = user() ?: return false
        return _offers.value["$u|${s.id}"]?.let { s.nowKey in it.left } == true
    }

    private fun put(
        s: JvSummary,
        o: JvOffer,
    ) = with(o.shown) { s.copy(done = done, total = total, poster = poster, backdrop = backdrop, nowIndex = nowIndex, nowTitle = nowTitle, nowKey = nowKey) }

    companion object {
        const val AWAY_MS = 30 * 60_000L

        fun recentKey(
            userId: String,
            journeyId: String,
        ) = "offered.$userId.$journeyId"
    }
}
