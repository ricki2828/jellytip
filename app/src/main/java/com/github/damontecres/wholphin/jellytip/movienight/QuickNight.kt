package com.github.damontecres.wholphin.jellytip.movienight

import com.github.damontecres.wholphin.jellytip.JellytipClock
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdPicks
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.HouseholdWhyKind
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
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
 * knows them AND their profile is known to be a grown-up's that opens the whole library; everyone else cannot be chosen.
 * Nobody is said NOT to have seen a film without the household answer for them: their own marks alone are only "not marked".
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
    /** The other library entries of this film (an HD and a 4K one, say): seen, passed or played as one is as all. */
    val copies: List<String> = emptyList(),
) {
    val ids: List<String> get() = listOf(id) + copies
}

/** What a profile's rules say about choosing it. */
enum class QuickProfile {
    /** A grown-up's that opens the whole library. */
    FULL,

    /** A grown-up's that does not open every film: "not seen" could be a film it may not see. */
    LIMITED,
    KID,
}

enum class QuickLoad { LOADING, READY, FAILED }

/** What the button of a place without a film does. */
enum class QuickAction { WAIT, RETRY, AGAIN, ANY_TIME, ANY_LENGTH, ONLY_ME }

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
    /** Profiles whose rules were read. Not in here = not known. */
    val profiles: Map<String, QuickProfile> = emptyMap(),
    val chosen: Set<String> = setOf(me),
    /** Chosen people who could no longer be checked and were taken off. */
    val dropped: List<String> = emptyList(),
    val choices: List<Long> = emptyList(),
    /** Epoch ms; null = any time. */
    val finishBy: Long? = null,
    /** The time stands: a person chose it, or it was worked out for the first films shown. */
    val finishSet: Boolean = false,
    /** Only films under [QuickNight.SHORT_MIN] minutes. */
    val short: Boolean = false,
    val passed: Set<String> = emptySet(),
    /** Started from this page: not offered again in this visit, whoever is ticked, also after "Start again". */
    val played: Set<String> = emptySet(),
    /** The films nobody chosen has seen, best first, whatever the time. */
    val pool: List<QuickFilm> = emptyList(),
    val slots: List<String?> = List(QuickNight.SLOTS) { null },
    /** The place acted on last: it keeps the button when no film is left. */
    val anchor: Int = 0,
    /** Server picks for the exact set of [chosen] people; null when none, failed, timed out, or not an administrator. */
    val picks: HouseholdPicks? = null,
    /** Waiting for server picks for the current [chosen] set (up to 4 s). */
    val picking: Boolean = false,
    /** The 4 s wait for [chosen] already elapsed: a late answer must not move cards that are shown. */
    val picksTimedOut: Boolean = false,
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

    /** The "Under 100m" chip. */
    const val SHORT_MIN = 100
    private const val HALF_HOUR_MS = 30 * 60_000L

    /** A different genre is looked for among this many of the best films left, so it never costs much rating. */
    const val LOOKAHEAD = 12

    /** The day's nudge: up to this many rating points, so another day starts with other films. */
    const val DAY_NUDGE = 1.5f

    /** The day's nudge added to a server pick's score (0..1): at most 0.05. */
    const val PICK_NUDGE = 0.05f

    /** From here a film is a "strong match" for a person: above four in five of the films they could be offered. */
    const val STRONG_FIT = 0.8f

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

    /** Short enough for the "Under 100m" chip; a film without a known length never is. */
    fun lengthOk(
        runMs: Long,
        q: QuickState,
    ): Boolean = !q.short || (runMs > 0 && runMs < SHORT_MIN * 60_000L)

    /** What the two choices at the top leave: the finish time and the length. */
    private fun offered(
        f: QuickFilm,
        q: QuickState,
    ): Boolean = lengthOk(f.runMs, q) && fits(f, q.now, q.finishBy)

    /**
     * Every 30 s. The films on screen stay (somebody may be about to press Play); one that no longer ends in time says so
     * ([late]). New finish times are offered only while none is chosen, and a chosen one that has passed becomes any time.
     */
    fun tick(
        q: QuickState,
        now: Long,
    ): QuickState {
        val over = q.finishBy != null && q.finishBy <= now
        val n = q.copy(now = now, finishBy = if (over) null else q.finishBy, finishSet = q.finishSet || over)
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
        merged(films)
            .map { it to (it.rating ?: NO_RATING) + DAY_NUDGE * nudge(it.id, day) }
            .sortedWith(compareByDescending<Pair<QuickFilm, Float>> { it.second }.thenBy { it.first.id })
            .map { it.first }

    /**
     * One entry per film: library entries with the same TMDB id are one, with the marks of all. The entry that stays is always
     * the same one, whatever the order they come in. Without a TMDB id a film stands alone.
     */
    private fun merged(films: List<QuickFilm>): List<QuickFilm> =
        films
            .distinctBy { it.id }
            .groupBy { f -> f.tmdb?.takeIf { it > 0 }?.let { "tmdb $it" } ?: f.id }
            .values
            .map { same ->
                val all = same.sortedBy { it.id }
                all.first().copy(mine = all.any { it.mine }, copies = all.drop(1).map { it.id })
            }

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

    /** Returning to this screen: advance the clock, drop any old wait or time limit, and reload cleanly if picking was up. */
    fun revisit(
        q: QuickState,
        now: Long,
    ): QuickState {
        val t = tick(q, now)
        val reload = t.picking || t.load != QuickLoad.READY
        return t.copy(
            load = if (reload) QuickLoad.LOADING else t.load,
            picking = false,
            picksTimedOut = false,
        )
    }

    /** The films could not be loaded. What was there before stays. */
    fun failed(q: QuickState): QuickState =
        if (q.films.isEmpty()) q.copy(load = QuickLoad.FAILED, picking = false) else settle(q.copy(load = QuickLoad.READY, picking = false))

    /**
     * Films loaded, together with any household answer and server picks for [picksFor]. Shown cards that still qualify stay in
     * place and only empty places are filled from the new order.
     */
    fun loaded(
        q: QuickState,
        films: List<QuickFilm>,
        seen: Pair<HouseholdSeen?, Map<String, QuickProfile>>? = null,
        picksFor: Set<String>? = null,
        picks: HouseholdPicks? = null,
        picksTimedOut: Boolean = false,
    ): QuickState {
        var s = q.copy(load = QuickLoad.READY, films = rank(films, q.day))
        if (seen != null) s = s.copy(asked = true, seen = seen.first, profiles = seen.second)
        if (picksFor != null && picksFor == s.chosen) {
            s =
                when {
                    picks != null && picks.users == s.chosen && !s.picksTimedOut -> s.copy(picks = picks, picking = false)
                    picksTimedOut -> if (s.picks == null) s.copy(picking = false, picksTimedOut = true) else s.copy(picking = false)
                    else -> s.copy(picks = null, picking = false)
                }
        }
        return settle(s)
    }

    /** The household's answer ([seen] null = there is none) and the profiles' rules. */
    fun withSeen(
        q: QuickState,
        seen: HouseholdSeen?,
        profiles: Map<String, QuickProfile>,
    ): QuickState = settle(q.copy(asked = true, seen = seen, profiles = profiles))

    /** Play was pressed for this film (also one that won the vote). */
    fun withPlayed(
        q: QuickState,
        id: String,
    ): QuickState = settle(q.copy(played = q.played + id))

    /** Waiting for server picks for the current chosen set: clears the three places so they show the loading look. */
    fun startPicking(q: QuickState): QuickState =
        if (q.load != QuickLoad.READY || q.pool.isEmpty()) {
            q
        } else {
            q.copy(picking = true, picks = null, picksTimedOut = false, slots = List(SLOTS) { null })
        }

    /**
     * Server picks for the chosen people ([picks] null = failed or none).
     * An answer for another set of people is ignored; an answer arriving after [picksTimedOut] does not move shown cards.
     * With [replace] false, shown cards that still qualify keep their place.
     */
    fun withPicks(
        q: QuickState,
        picks: HouseholdPicks?,
        replace: Boolean = true,
    ): QuickState {
        if (picks != null && picks.users != q.chosen) return q
        if (picks != null && q.picksTimedOut) return q
        if (picks == q.picks && !q.picking) return q
        val clear = q.picking || (replace && picks != q.picks)
        return settle(
            q.copy(
                picks = picks,
                picking = false,
                slots = if (clear) List(SLOTS) { null } else q.slots,
            ),
        )
    }

    /** The 4 s wait ended without picks: show today's order and ignore any late answer for this set. */
    fun picksTimedOut(q: QuickState): QuickState {
        if (q.picks != null) return q
        return settle(q.copy(picking = false, picksTimedOut = true))
    }

    // ---- who is watching ----

    /** Kids' profiles are not offered: which films are allowed for them is only known to the server. */
    fun chips(q: QuickState): List<HouseholdPerson> = q.people.filter { it.id == q.me || q.profiles[it.id] != QuickProfile.KID }

    fun canChoose(
        q: QuickState,
        id: String,
    ): Boolean = id == q.me || (q.seen?.known(id) == true && q.profiles[id] == QuickProfile.FULL)

    fun toggle(
        q: QuickState,
        id: String,
    ): QuickState {
        if (!canChoose(q, id)) return q
        val next = if (id in q.chosen) q.chosen - id else q.chosen + id
        if (next.isEmpty()) return q
        val clear = q.picks != null || q.picking
        return settle(
            q.copy(
                chosen = next,
                dropped = emptyList(),
                picks = null,
                picking = false,
                picksTimedOut = false,
                slots = if (clear) List(SLOTS) { null } else q.slots,
            ),
        )
    }

    private fun name(
        q: QuickState,
        id: String,
    ): String? = q.people.firstOrNull { it.id == id }?.name

    /** The chosen names in the order of the chips. */
    fun names(q: QuickState): List<String> = q.people.filter { it.id in q.chosen }.map { it.name }

    /**
     * Nobody chosen has seen it, matched by library id and by TMDB id. The signed-in person's own marks ([mine]) count while
     * they are chosen, also when the household answer lacks them (only [mine] counts then). Anybody else chosen must have a
     * readable household answer and must not have seen it. Once the signed-in person is not watching, a film only they saw or
     * started counts again: the number is about who is ticked.
     */
    fun unseen(
        q: QuickState,
        ids: Collection<String>,
        tmdb: Int?,
        mine: Boolean,
    ): Boolean = unseen(q, ids, tmdb, mine, q.chosen.filter { it != q.me })

    private fun unseen(
        q: QuickState,
        ids: Collection<String>,
        tmdb: Int?,
        mine: Boolean,
        others: List<String>,
    ): Boolean {
        val check: Collection<String?> = if (ids.isEmpty()) listOf(null) else ids
        if (q.me in q.chosen && (mine || check.any { q.seen?.saw(q.me, it, tmdb) == true })) return false
        return others.isEmpty() || check.all { q.seen?.unseenByAll(others, it, tmdb) == true }
    }

    // ---- the three films ----

    /** With picks: score + day nudge of at most [PICK_NUDGE]; unscored films come after all scored ones, in today's order. */
    private fun order(
        films: List<QuickFilm>,
        picks: HouseholdPicks?,
        day: Long,
    ): List<QuickFilm> {
        if (picks == null) return films
        val scored = ArrayList<Pair<QuickFilm, Float>>()
        val rest = ArrayList<QuickFilm>()
        for (f in films) {
            val p = picks.forFilm(f.ids, f.tmdb)
            if (p != null) {
                scored += f to (p.score + PICK_NUDGE * nudge(f.id, day))
            } else {
                rest += f
            }
        }
        if (scored.isEmpty()) return films
        scored.sortWith(compareByDescending<Pair<QuickFilm, Float>> { it.second }.thenBy { it.first.id })
        return scored.map { it.first } + rest
    }

    /** After any change of films or people: who still counts, the films left, the finish time at the start, the cards. */
    private fun settle(q: QuickState): QuickState {
        val gone = q.chosen.filterNot { canChoose(q, it) }
        val chosen = (q.chosen - gone.toSet()).ifEmpty { setOf(q.me) }
        val changed = chosen != q.chosen
        val picks = q.picks?.takeIf { it.users == chosen }
        val clear = changed && (q.picks != null || q.picking)
        val c =
            q.copy(
                chosen = chosen,
                dropped = q.dropped + gone.filter { q.profiles[it] != QuickProfile.LIMITED }.mapNotNull { name(q, it) },
                picks = picks,
                picking = if (changed) false else q.picking,
                picksTimedOut = if (changed) false else q.picksTimedOut,
                slots = if (clear) List(SLOTS) { null } else q.slots,
            )
        val others = chosen.filter { it != c.me }
        val unseenFilms = c.films.filter { f -> f.ids.none { it in c.played } && unseen(c, f.ids, f.tmdb, f.mine, others) }
        val p = c.copy(pool = order(unseenFilms, c.picks, c.day))
        // Once, for the first films: after that only a person or the clock changes the time, not a tick or a late answer
        if (p.load != QuickLoad.READY || p.finishSet) return refill(p)
        val by = p.choices.lastOrNull()?.takeIf { t -> p.pool.count { offered(it, p.copy(finishBy = t)) } >= ENOUGH }
        return refill(p.copy(finishBy = by, finishSet = p.pool.isNotEmpty(), choices = if (by == null) finishChoices(p.now, p.zone) else p.choices))
    }

    /** Films that still qualify keep their place; the place acted on last is filled first, then the others. */
    private fun refill(q: QuickState): QuickState {
        if (q.picking) return q.copy(slots = List(SLOTS) { null })
        val ok = q.pool.filter { it.id !in q.passed && offered(it, q) }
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
        return refill(q.copy(finishBy = t, finishSet = true, choices = if (t == null) finishChoices(q.now, q.zone) else q.choices))
    }

    /** "Under 100m" on or off. Films on screen that still qualify stay. */
    fun short(
        q: QuickState,
        on: Boolean,
    ): QuickState = refill(q.copy(short = on))

    /** Not this one now. Only for this visit: nothing is sent or kept. */
    fun pass(
        q: QuickState,
        slot: Int,
    ): QuickState {
        val id = q.slots.getOrNull(slot) ?: return q
        // Only this card changes: the other two stay, also one that has become too late
        val gone = q.copy(passed = q.passed + id, anchor = slot)
        val beside = q.slots.filterIndexed { i, s -> i != slot && s != null }.filterNotNull().toSet()
        val ok = gone.pool.filter { it.id in beside || (it.id !in gone.passed && offered(it, q)) }
        val next = pick(ok, beside)?.id
        return gone.copy(slots = q.slots.mapIndexed { i, s -> if (i == slot) next else s })
    }

    /** What a place without a film offers; null = nothing to do there (the films beside it are all there is). */
    fun action(q: QuickState): QuickAction? =
        when {
            q.load == QuickLoad.LOADING || q.picking -> QuickAction.WAIT
            q.load == QuickLoad.FAILED -> QuickAction.RETRY
            q.pool.any { it.id in q.passed && offered(it, q) } -> QuickAction.AGAIN
            q.finishBy != null && q.pool.any { it.id !in q.slots && lengthOk(it.runMs, q) && !fits(it, q.now, q.finishBy) } -> QuickAction.ANY_TIME
            q.pool.any { it.id !in q.slots && !lengthOk(it.runMs, q) } -> QuickAction.ANY_LENGTH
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
            QuickAction.ANY_LENGTH -> short(a.copy(passed = emptySet()), false)
            QuickAction.ONLY_ME -> {
                val clear = q.picks != null || q.picking
                settle(
                    a.copy(
                        chosen = setOf(q.me),
                        dropped = emptyList(),
                        picks = null,
                        picking = false,
                        picksTimedOut = false,
                        slots = if (clear) List(SLOTS) { null } else a.slots,
                    ),
                )
            }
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
            QuickAction.ANY_LENGTH -> "Any length"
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
            QuickAction.ANY_LENGTH ->
                (if (some) "Nothing else under ${SHORT_MIN}m" else "Nothing under ${SHORT_MIN}m") to "There is more to choose from with any length."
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

    /**
     * Without the household answer for the signed-in person only their own marks were read; what they watched elsewhere is not
     * in them. So nobody is said not to have seen it: "not marked as seen by Ana", "… by Ana or Bo".
     */
    private fun claim(q: QuickState): String {
        val names = names(q)
        if (q.me !in q.chosen || q.seen?.known(q.me) == true) return seenWords(names) ?: "you have not seen"
        val who =
            when (names.size) {
                0 -> "you"
                1 -> names[0]
                2 -> "${names[0]} or ${names[1]}"
                3 -> "${names[0]}, ${names[1]} or ${names[2]}"
                else -> "${names[0]}, ${names[1]} or ${names.size - 2} others"
            }
        return "not marked as seen by $who"
    }

    fun fitting(q: QuickState): Int = q.pool.count { offered(it, q) }

    /** The counts line in pieces; true = strong. "18 films neither has seen · 12 finish by 10:30 pm · Showing 3 of 12". */
    fun countParts(q: QuickState): List<Pair<String, Boolean>> {
        if (q.load != QuickLoad.READY) return emptyList()
        val all = q.pool.size
        val out = ArrayList<Pair<String, Boolean>>()
        out += "${number(all)} film${if (all == 1) "" else "s"}" to true
        out += " ${claim(q)}" to false
        var of = all
        if (q.finishBy != null || q.short) {
            of = fitting(q)
            out += " · " to false
            out += number(of) to true
            if (q.short) out += " under ${SHORT_MIN}m" to false
            if (q.finishBy != null) out += " finish${if (of == 1) "es" else ""} by ${JellytipClock.ofMs(q.finishBy, q.zone)}" to false
        }
        val on = q.shown.count { offered(it, q) }
        if (on > 0) out += " · Showing $on of ${number(of)}" to false
        return out
    }

    private fun number(n: Int): String = String.format(Locale.US, "%,d", n)

    /** Films that would come next. */
    fun more(q: QuickState): Int = q.pool.count { it.id !in q.passed && it.id !in q.slots && offered(it, q) }

    /** The right-hand line: first whatever limits the claim, then how many are left. */
    fun note(q: QuickState): String? {
        if (q.load != QuickLoad.READY) return null
        if (q.dropped.isNotEmpty()) return "Could not check ${join(q.dropped.distinct())}"
        val others = chips(q).filter { it.id != q.me }
        if (others.isNotEmpty() && !q.asked) return "Checking the others…"
        val (limited, unread) = others.filterNot { canChoose(q, it.id) }.partition { q.profiles[it.id] == QuickProfile.LIMITED }
        // An answer that lacks the signed-in person, or a picks answer that could not read someone: named once
        val me = q.people.filter { it.id == q.me && it.id in q.chosen && q.seen?.known(it.id) == false }
        val picks = q.picks?.takeIf { it.users == q.chosen }
        val failedIds =
            (me.map { it.id } + unread.map { it.id } + picks?.failed?.filter { it in q.chosen }.orEmpty()).toSet()
        val failed = q.people.filter { it.id in failedIds }
        val unknown =
            picks
                ?.let { pk -> q.people.filter { it.id in q.chosen && it.id in pk.unknown && it.id !in failedIds && q.seen?.known(it.id) != false }.map { it.name } }
                .orEmpty()
        val why =
            listOfNotNull(
                failed.takeIf { it.isNotEmpty() }?.let { p -> "Could not check ${join(p.map { it.name })}" },
                limited.takeIf { it.isNotEmpty() }?.let { p -> "${join(p.map { it.name })} can't open every film" },
                unknown.takeIf { it.isNotEmpty() }?.let { p -> "Not enough history for ${join(p)} yet" },
            )
        if (why.isNotEmpty()) return why.joinToString(" · ")
        val n = more(q)
        return if (n > 0) "Own library · ${number(n)} more ready" else "Own library"
    }

    private fun join(names: List<String>): String =
        when (names.size) {
            1 -> names[0]
            2 -> "${names[0]} and ${names[1]}"
            else -> "${names[0]} and ${names.size - 1} others"
        }

    /** "2h 4m", "48m"; null when not known. */
    fun runtime(ms: Long): String? = JellytipStageRules.runtime((ms / 60_000).toInt())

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

    /** "Finding films for Ana and Bo", shown in the three places while waiting for picks. */
    fun pickingText(q: QuickState): String {
        val who = names(q)
        return when (who.size) {
            0 -> "Finding films…"
            1 -> "Finding films for ${who[0]}"
            2 -> "Finding films for ${who[0]} and ${who[1]}"
            3 -> "Finding films for ${who[0]}, ${who[1]} and ${who[2]}"
            else -> "Finding films for ${who[0]}, ${who[1]} and ${who.size - 2} others"
        }
    }

    /**
     * One-line reason on a card from the server's picks answer only; null without picks or without reasons.
     * "Fits you both: Crime, Mystery" (2), "Fits all three: …" (3), "Fits everyone: …" (4+),
     * "Ana: Crime · Bo: Comedy", "On Ana's list", "For Ana: Crime".
     */
    fun why(
        f: QuickFilm,
        q: QuickState,
    ): String? {
        val picks = q.picks?.takeIf { it.users == q.chosen } ?: return null
        val pick = picks.forFilm(f.ids, f.tmdb) ?: return null
        val known = q.people.filter { it.id in q.chosen && it.id !in picks.unknown && it.id !in picks.failed }
        if (known.isEmpty()) return null
        val knownIds = known.map { it.id }.toSet()
        if (known.size == 1) {
            val p = known[0]
            if (pick.why.any { it.kind == HouseholdWhyKind.LIST && p.id in it.forUsers }) {
                return "On ${possessive(p.name)} list"
            }
            val items =
                pick.why
                    .filter { it.kind != HouseholdWhyKind.LIST && p.id in it.forUsers && it.name.isNotEmpty() }
                    .map { it.name }
                    .distinct()
                    .take(3)
            return if (items.isEmpty()) null else "For ${p.name}: ${items.joinToString(", ")}"
        }
        val common =
            pick.why
                .filter { it.kind != HouseholdWhyKind.LIST && it.name.isNotEmpty() && knownIds.all { id -> id in it.forUsers } }
                .map { it.name }
                .distinct()
                .take(3)
        if (common.isNotEmpty()) {
            val head =
                if (known.size == q.chosen.size) {
                    when (known.size) {
                        2 -> "Fits you both"
                        3 -> "Fits all three"
                        else -> "Fits everyone"
                    }
                } else {
                    "Fits ${join(known.map { it.name })}"
                }
            return "$head: ${common.joinToString(", ")}"
        }
        if (known.all { p -> pick.why.any { it.kind == HouseholdWhyKind.LIST && p.id in it.forUsers } }) {
            return when {
                known.size == 2 && q.chosen.size == 2 -> "On both lists"
                known.size == q.chosen.size -> "On everyone's list"
                known.size == 2 -> "On ${possessive(known[0].name)} and ${possessive(known[1].name)} lists"
                else -> "On ${possessive(known[0].name)} and ${known.size - 1} others' lists"
            }
        }
        val parts =
            known.mapNotNull { p ->
                if (pick.why.any { it.kind == HouseholdWhyKind.LIST && p.id in it.forUsers }) {
                    "On ${possessive(p.name)} list"
                } else {
                    pick.why
                        .firstOrNull { it.kind != HouseholdWhyKind.LIST && p.id in it.forUsers && it.name.isNotEmpty() }
                        ?.let { "${p.name}: ${it.name}" }
                }
            }
        // Not a reason for each of them, but the film is high for all: the fit in the answer says so. Somebody's list says more
        val listed = pick.why.any { it.kind == HouseholdWhyKind.LIST && it.forUsers.any { id -> id in knownIds } }
        if (parts.size < known.size && !listed && known.all { (pick.fit[it.id] ?: 0f) >= STRONG_FIT }) {
            val whom =
                when {
                    known.size != q.chosen.size -> join(known.map { it.name })
                    known.size == 2 -> "you both"
                    known.size == 3 -> "all three"
                    else -> "everyone"
                }
            return "Strong match for $whom"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** The genres under a film, left out when its reason ([why]) already names one: "Crime, Thriller" twice says nothing new. */
    fun genreLine(
        genres: List<String>,
        why: String?,
    ): String? {
        val shown = genres.take(3)
        val named = why?.substringAfter(": ", "").orEmpty().split(", ", " · ").map { it.substringAfter(": ").trim() }
        return shown.takeIf { it.isNotEmpty() && it.none { g -> named.any { n -> n.equals(g, ignoreCase = true) } } }?.joinToString(", ")
    }

    private fun possessive(name: String): String = "$name's"

    /** Films for "Vote on phones": the shown cards first, then the next fitting films in the current order. */
    fun shortlist(
        q: QuickState,
        max: Int = MovieNight.TV_SHORTLIST,
    ): List<QuickFilm> {
        val shown = q.shown
        val shownIds = shown.map { it.id }.toSet()
        val more = q.pool.filter { it.id !in shownIds && it.id !in q.passed && offered(it, q) }
        return (shown + more).take(max)
    }
}
