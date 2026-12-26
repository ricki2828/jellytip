package com.github.damontecres.wholphin.jellytip.movienight

import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

/*
 * The quick version of Movie night: people in one room, one remote. Who is watching, when it must finish, three library
 * films nobody chosen has seen. Pure rules: every step takes a state and answers the next one; the clock and the zone come in.
 *
 * What is claimed: the signed-in person's own marks come with the films. Anybody else counts only when the household answer
 * knows them AND their profile is known to be a grown-up's; everyone else cannot be chosen.
 */

/** One library film with the facts the cards show. */
data class QuickFilm(
    /** Dashless hex. */
    val id: String,
    val uuid: UUID,
    val name: String,
    val year: Int?,
    /** 0 = not known: such a film is never said to end in time. */
    val runMs: Long,
    /** 0 to 10. */
    val rating: Float?,
    val genres: List<String>,
    val tmdb: Int?,
    /** The signed-in person has played it or started it. */
    val mine: Boolean,
    val hasBackdrop: Boolean = true,
)

enum class QuickLoad { LOADING, READY, FAILED }

/** What the button of a place without a film does. */
enum class QuickAction { WAIT, RETRY, AGAIN, ANY_TIME, ONLY_ME }

data class QuickState(
    /** The signed-in person's id (dashless hex). */
    val me: String,
    val now: Long,
    /** Fixed when the page opens, so the order does not change at midnight. */
    val day: Long,
    val zone: ZoneId,
    val load: QuickLoad = QuickLoad.LOADING,
    /** Best first ([QuickNight.rank]). */
    val films: List<QuickFilm> = emptyList(),
    val people: List<HouseholdPerson> = emptyList(),
    /** The household question was answered (also with "no answer"). */
    val asked: Boolean = false,
    val seen: HouseholdSeen? = null,
    /** Profiles whose rules were read: true = a grown-up's, false = a kid's. Not in here = not known. */
    val adults: Map<String, Boolean> = emptyMap(),
    val chosen: Set<String> = setOf(me),
    /** Chosen people who could no longer be checked and were taken off. */
    val dropped: List<String> = emptyList(),
    val choices: List<Long> = emptyList(),
    /** Epoch ms; null = any time. */
    val finishBy: Long? = null,
    val finishTouched: Boolean = false,
    val passed: Set<String> = emptySet(),
    /** The films nobody chosen has seen, best first, whatever the time. */
    val pool: List<QuickFilm> = emptyList(),
    val slots: List<String?> = List(QuickNight.SLOTS) { null },
    /** The place acted on last: it keeps the button when no film is left. */
    val anchor: Int = 0,
) {
    private val byId: Map<String, QuickFilm> by lazy { films.associateBy { it.id } }

    fun film(slot: Int): QuickFilm? = slots.getOrNull(slot)?.let { byId[it] }

    val shown: List<QuickFilm> get() = slots.mapNotNull { id -> id?.let { byId[it] } }
}

object QuickNight {
    const val SLOTS = 3

    /** A finish time is chosen at the start only when it leaves this many films. */
    const val ENOUGH = 3

    /** The first finish time leaves room for a film of this length. */
    const val ROOM_MS = 105 * 60_000L
    private const val HALF_HOUR_MS = 30 * 60_000L

    /** A different genre is looked for among this many of the best films left, so it never costs much rating. */
    const val LOOKAHEAD = 12

    /** The day's nudge: up to this many rating points, so another day starts with other films. */
    const val DAY_NUDGE = 1.5f

    /** A film without a rating is ranked as if it had this one (it is never shown). */
    const val NO_RATING = 5.5f

    fun open(
        me: String,
        now: Long,
        zone: ZoneId,
    ): QuickState =
        QuickState(
            me = me,
            now = now,
            day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay(),
            zone = zone,
            choices = finishChoices(now, zone),
        )

    // ---- the clock ----

    /** Two half-hour times: the first that leaves room for a film of [ROOM_MS], and the next one. */
    fun finishChoices(
        now: Long,
        zone: ZoneId,
    ): List<Long> {
        val at = Instant.ofEpochMilli(now + ROOM_MS).atZone(zone)
        val hour = at.truncatedTo(ChronoUnit.HOURS)
        val past = at.toInstant().toEpochMilli() - hour.toInstant().toEpochMilli()
        val halves = (past + HALF_HOUR_MS - 1) / HALF_HOUR_MS
        val first = hour.toInstant().toEpochMilli() + halves * HALF_HOUR_MS
        return listOf(first, first + HALF_HOUR_MS)
    }

    fun endsAt(
        f: QuickFilm,
        now: Long,
    ): Long? = if (f.runMs > 0) now + f.runMs else null

    fun fits(
        f: QuickFilm,
        now: Long,
        finishBy: Long?,
    ): Boolean = finishBy == null || (endsAt(f, now)?.let { it <= finishBy } ?: false)

    /**
     * Every 30 s. The films on screen stay (somebody may be about to press Play); one that no longer ends in time says so
     * ([late]). New finish times are offered only while none is chosen, and a chosen one that has passed becomes any time.
     */
    fun tick(
        q: QuickState,
        now: Long,
    ): QuickState {
        val over = q.finishBy != null && q.finishBy <= now
        val n = q.copy(now = now, finishBy = if (over) null else q.finishBy, finishTouched = q.finishTouched || over)
        val c = if (n.finishBy == null) n.copy(choices = finishChoices(now, q.zone)) else n
        return if (over) refill(c) else c
    }

    // ---- what comes in ----

    /**
     * Best first: the rating, plus a nudge of up to [DAY_NUDGE] that is fixed for a film on one day. So the order holds still
     * while the page is open and another day begins with other good films.
     */
    fun rank(
        films: List<QuickFilm>,
        day: Long,
    ): List<QuickFilm> =
        films
            .distinctBy { it.id }
            .map { it to (it.rating ?: NO_RATING) + DAY_NUDGE * nudge(it.id, day) }
            .sortedWith(compareByDescending<Pair<QuickFilm, Float>> { it.second }.thenBy { it.first.id })
            .map { it.first }

    /** 0 to 1, the same for one film on one day. */
    private fun nudge(
        id: String,
        day: Long,
    ): Float {
        var x = id.hashCode().toLong() * 0x1E3779B97F4A7C15L + day * 0x2545F4914F6CDD1DL
        x = (x xor (x ushr 32)) * 0x3F58476D1CE4E5B9L
        x = (x xor (x ushr 29)) * 0x14D049BB133111EBL
        x = x xor (x ushr 32)
        return (x and 0xFFFFFF).toFloat() / 0xFFFFFF
    }

    fun withPeople(
        q: QuickState,
        people: List<HouseholdPerson>,
    ): QuickState = settle(q.copy(people = people))

    fun withFilms(
        q: QuickState,
        films: List<QuickFilm>,
    ): QuickState = settle(q.copy(load = QuickLoad.READY, films = rank(films, q.day)))

    /** The films could not be loaded. What was there before stays. */
    fun failed(q: QuickState): QuickState = if (q.films.isEmpty()) q.copy(load = QuickLoad.FAILED) else q.copy(load = QuickLoad.READY)

    /** The household's answer ([seen] null = there is none) and the profiles' rules. */
    fun withSeen(
        q: QuickState,
        seen: HouseholdSeen?,
        adults: Map<String, Boolean>,
    ): QuickState = settle(q.copy(asked = true, seen = seen, adults = adults))

    // ---- who is watching ----

    /** Kids' profiles are not offered: which films are allowed for them is only known to the server. */
    fun chips(q: QuickState): List<HouseholdPerson> = q.people.filter { it.id == q.me || q.adults[it.id] != false }

    fun canChoose(
        q: QuickState,
        id: String,
    ): Boolean = id == q.me || (q.seen?.known(id) == true && q.adults[id] == true)

    fun toggle(
        q: QuickState,
        id: String,
    ): QuickState {
        if (!canChoose(q, id)) return q
        val next = if (id in q.chosen) q.chosen - id else q.chosen + id
        return if (next.isEmpty()) q else settle(q.copy(chosen = next, dropped = emptyList()))
    }

    private fun name(
        q: QuickState,
        id: String,
    ): String? = q.people.firstOrNull { it.id == id }?.name

    /** The chosen names in the order of the chips. */
    fun names(q: QuickState): List<String> = q.people.filter { it.id in q.chosen }.map { it.name }

    /**
     * Nobody chosen has seen it. The signed-in person's own marks count while they are chosen, also when the household answer
     * lacks them. Once they are not watching, a film only they saw or started counts again: the number is about who is ticked.
     */
    private fun unseen(
        q: QuickState,
        f: QuickFilm,
        others: List<String>,
    ): Boolean {
        if (q.me in q.chosen && (f.mine || q.seen?.saw(q.me, f.id, f.tmdb) == true)) return false
        return others.isEmpty() || q.seen?.unseenByAll(others, f.id, f.tmdb) == true
    }

    // ---- the three films ----

    /** After any change of films or people: who still counts, the films left, the finish time at the start, the cards. */
    private fun settle(q: QuickState): QuickState {
        val gone = q.chosen.filterNot { canChoose(q, it) }
        val chosen = (q.chosen - gone.toSet()).ifEmpty { setOf(q.me) }
        val c = q.copy(chosen = chosen, dropped = q.dropped + gone.mapNotNull { name(q, it) })
        val others = chosen.filter { it != c.me }
        val p = c.copy(pool = c.films.filter { unseen(c, it, others) })
        if (p.load != QuickLoad.READY || p.finishTouched) return refill(p)
        val by = p.choices.lastOrNull()?.takeIf { t -> p.pool.count { fits(it, p.now, t) } >= ENOUGH }
        return refill(p.copy(finishBy = by, choices = if (by == null) finishChoices(p.now, p.zone) else p.choices))
    }

    /** Films that still qualify keep their place; the place acted on last is filled first, then the others. */
    private fun refill(q: QuickState): QuickState {
        val ok = q.pool.filter { it.id !in q.passed && fits(it, q.now, q.finishBy) }
        val okIds = ok.map { it.id }.toSet()
        val slots = q.slots.map { id -> id?.takeIf { it in okIds } }.toMutableList()
        val order = listOf(q.anchor) + slots.indices.filter { it != q.anchor }
        for (i in order) {
            if (slots[i] != null) continue
            slots[i] = pick(ok, slots.filterNotNull().toSet())?.id ?: break
        }
        return q.copy(slots = slots)
    }

    /** The best film left whose genres differ from the films beside it, looked for among the first [LOOKAHEAD]; else the best. */
    private fun pick(
        ok: List<QuickFilm>,
        beside: Set<String>,
    ): QuickFilm? {
        val left = ok.filter { it.id !in beside }.take(LOOKAHEAD)
        val near = ok.filter { it.id in beside }
        val taken = near.flatMap { it.genres }.toSet()
        val first = near.mapNotNull { it.genres.firstOrNull() }.toSet()
        return left.firstOrNull { f -> f.genres.isNotEmpty() && f.genres.none { it in taken } }
            ?: left.firstOrNull { f -> f.genres.isNotEmpty() && f.genres.first() !in first }
            ?: left.firstOrNull()
    }

    fun finish(
        q: QuickState,
        by: Long?,
    ): QuickState {
        // A time that went by while another one was chosen: nothing can end by then, new times are offered instead
        val t = by?.takeIf { it > q.now }
        return refill(q.copy(finishBy = t, finishTouched = true, choices = if (t == null) finishChoices(q.now, q.zone) else q.choices))
    }

    /** Not this one now. Only for this visit: nothing is sent or kept. */
    fun pass(
        q: QuickState,
        slot: Int,
    ): QuickState {
        val id = q.slots.getOrNull(slot) ?: return q
        // Only this card changes: the other two stay, also one that has become too late
        val gone = q.copy(passed = q.passed + id, anchor = slot)
        val beside = q.slots.filterIndexed { i, s -> i != slot && s != null }.filterNotNull().toSet()
        val ok = gone.pool.filter { it.id in beside || (it.id !in gone.passed && fits(it, q.now, q.finishBy)) }
        val next = pick(ok, beside)?.id
        return gone.copy(slots = q.slots.mapIndexed { i, s -> if (i == slot) next else s })
    }

    /** What a place without a film offers; null = nothing to do there (the films beside it are all there is). */
    fun action(q: QuickState): QuickAction? =
        when {
            q.load == QuickLoad.LOADING -> QuickAction.WAIT
            q.load == QuickLoad.FAILED -> QuickAction.RETRY
            q.pool.any { it.id in q.passed && fits(it, q.now, q.finishBy) } -> QuickAction.AGAIN
            q.finishBy != null && q.pool.any { it.id !in q.slots && !fits(it, q.now, q.finishBy) } -> QuickAction.ANY_TIME
            q.shown.isNotEmpty() -> null
            q.chosen != setOf(q.me) -> QuickAction.ONLY_ME
            else -> QuickAction.RETRY
        }

    /** The button of an empty place: [slot] gets a film first, so the focus stays on a button there. */
    fun act(
        q: QuickState,
        slot: Int,
    ): QuickState {
        val a = q.copy(anchor = slot)
        return when (action(q)) {
            QuickAction.AGAIN -> refill(a.copy(passed = emptySet()))
            // The films passed on come back too: without them this place could stay empty
            QuickAction.ANY_TIME -> finish(a.copy(passed = emptySet()), null)
            QuickAction.ONLY_ME -> settle(a.copy(chosen = setOf(q.me), dropped = emptyList()))
            QuickAction.RETRY -> if (q.load == QuickLoad.FAILED) a.copy(load = QuickLoad.LOADING) else a
            QuickAction.WAIT, null -> q
        }
    }

    fun actionLabel(
        q: QuickState,
        a: QuickAction,
    ): String =
        when (a) {
            QuickAction.WAIT -> "Loading…"
            QuickAction.RETRY -> if (q.load == QuickLoad.FAILED) "Try again" else "Check again"
            QuickAction.AGAIN -> "Start again"
            QuickAction.ANY_TIME -> "Any time"
            QuickAction.ONLY_ME -> name(q, q.me)?.let { "Only $it" } ?: "Only me"
        }

    /** Title and explanation of a place without a film. */
    fun emptyText(q: QuickState): Pair<String, String> {
        val some = q.shown.isNotEmpty()
        val by = q.finishBy?.let { JellytipClock.ofMs(it, q.zone) }
        return when (action(q)) {
            QuickAction.WAIT -> "Looking through your films…" to "This takes a moment."
            QuickAction.AGAIN -> "No more films" to "You passed on the rest. Start again to see them once more."
            QuickAction.ANY_TIME ->
                (if (some) "Nothing else ends by $by" else "Nothing ends by $by") to "There is more to choose from with any time."
            QuickAction.RETRY ->
                if (q.load == QuickLoad.FAILED) {
                    "Your films did not load" to "The server did not answer. Try again in a moment."
                } else {
                    "Nothing left to offer" to "There is no film in the library that is new for ${name(q, q.me) ?: "you"}."
                }
            QuickAction.ONLY_ME -> "Nothing new for everybody" to "Somebody here has seen every film. Choose fewer people above."
            null -> "That is all" to "There are no other films to choose from."
        }
    }

    // ---- the words ----

    /** "neither has seen", "Ana, Bo and Cy have not seen"; null without a name. */
    fun seenWords(names: List<String>): String? =
        when (names.size) {
            0 -> null
            1 -> "${names[0]} has not seen"
            2 -> "neither has seen"
            3 -> "${names[0]}, ${names[1]} and ${names[2]} have not seen"
            else -> "${names[0]}, ${names[1]} and ${names.size - 2} others have not seen"
        }

    fun fitting(q: QuickState): Int = q.pool.count { fits(it, q.now, q.finishBy) }

    /** The counts line in pieces; true = strong. "18 films neither has seen · 12 finish by 10:30 pm · Showing 3 of 12". */
    fun countParts(q: QuickState): List<Pair<String, Boolean>> {
        if (q.load != QuickLoad.READY) return emptyList()
        val all = q.pool.size
        val out = ArrayList<Pair<String, Boolean>>()
        out += "${number(all)} film${if (all == 1) "" else "s"}" to true
        out += " ${seenWords(names(q)) ?: "you have not seen"}" to false
        var of = all
        if (q.finishBy != null) {
            of = fitting(q)
            out += " · " to false
            out += number(of) to true
            out += " finish${if (of == 1) "es" else ""} by ${JellytipClock.ofMs(q.finishBy, q.zone)}" to false
        }
        val on = q.shown.count { fits(it, q.now, q.finishBy) }
        if (on > 0) out += " · Showing $on of ${number(of)}" to false
        return out
    }

    fun counts(q: QuickState): String = countParts(q).joinToString("") { it.first }

    private fun number(n: Int): String = String.format(Locale.US, "%,d", n)

    /** Films that would come next. */
    fun more(q: QuickState): Int = q.pool.count { it.id !in q.passed && it.id !in q.slots && fits(it, q.now, q.finishBy) }

    /** The right-hand line: first whatever limits the claim, then how many are left. */
    fun note(q: QuickState): String? {
        if (q.load != QuickLoad.READY) return null
        if (q.dropped.isNotEmpty()) return "Could not check ${join(q.dropped.distinct())}"
        val others = chips(q).filter { it.id != q.me }
        if (others.isNotEmpty()) {
            if (!q.asked) return "Checking the others…"
            val not = others.filterNot { canChoose(q, it.id) }
            if (not.size == others.size) return "Only checked for ${name(q, q.me) ?: "you"}"
            if (not.isNotEmpty()) return "Could not check ${join(not.map { it.name })}"
        }
        val n = more(q)
        return if (n > 0) "Own library · ${number(n)} more ready" else "Own library"
    }

    private fun join(names: List<String>): String =
        when (names.size) {
            1 -> names[0]
            2 -> "${names[0]} and ${names[1]}"
            else -> "${names[0]} and ${names.size - 1} others"
        }

    /** "2h 04m", "48m"; null when not known. */
    fun runtime(ms: Long): String? {
        val m = ms / 60_000
        if (m <= 0) return null
        return if (m < 60) "${m}m" else "${m / 60}h ${(m % 60).toString().padStart(2, '0')}m"
    }

    fun rating(r: Float?): String? = r?.takeIf { it > 0f }?.let { String.format(Locale.US, "%.1f", it) }

    fun ends(
        f: QuickFilm,
        q: QuickState,
    ): String? = endsAt(f, q.now)?.let { "Ends at ${JellytipClock.ofMs(it, q.zone)}" }

    /** A film on screen that no longer ends in time: "After 10:30 pm". */
    fun late(
        f: QuickFilm,
        q: QuickState,
    ): String? = q.finishBy?.takeIf { !fits(f, q.now, it) }?.let { "After ${JellytipClock.ofMs(it, q.zone)}" }
}
