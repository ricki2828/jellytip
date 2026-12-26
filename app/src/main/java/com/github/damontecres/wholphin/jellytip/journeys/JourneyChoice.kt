package com.github.damontecres.wholphin.jellytip.journeys

import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules
import java.time.ZoneId
import java.util.Locale

/*
 * One journey as a choice of films ("pick any unseen film"): the ones ready to watch, the watched ones and the ones not in the
 * library, with every line the page says about them and where the focus goes next. Pure; tested in JourneyChoiceTest.
 */

enum class JvGroup { READY, WATCHED, MISSING }

/** Every film of the journey, each in one group. */
data class JvGroups(
    /** Can be played now and not seen; the skipped ones last. */
    val ready: List<JvEntry>,
    /** Seen, also when it can't be played here any more. */
    val watched: List<JvEntry>,
    /** Not seen and not playable: it can be asked for, or not even that. */
    val missing: List<JvEntry>,
) {
    val total get() = ready.size + watched.size + missing.size

    fun of(g: JvGroup): List<JvEntry> =
        when (g) {
            JvGroup.READY -> ready
            JvGroup.WATCHED -> watched
            JvGroup.MISSING -> missing
        }

    fun where(key: String): JvGroup? = JvGroup.entries.firstOrNull { g -> of(g).any { it.key == key } }
}

/** Who is watching, and who on this TV has seen what ([seen] null = not known: nothing is said about the others). */
data class JvPeople(
    val id: String?,
    val name: String?,
    val seen: HouseholdSeen? = null,
)

object JourneyChoice {
    fun groups(
        steps: List<JvStep>,
        saved: List<String>?,
    ): JvGroups {
        val keys = JourneyOrder.keys(steps)
        val all = JourneyOrder.apply(steps.mapIndexed { i, st -> JvEntry(st, i, keys[i]) }, saved)
        val (watched, unseen) = all.partition { it.step.seen }
        val (ready, missing) = unseen.partition { it.step.source.playable }
        return JvGroups(ready.sortedBy { it.step.skipped }, watched, missing)
    }

    // ---------- the lines at the top ----------

    const val PICK_ANY = "Pick any unseen film"

    /** A real series of films is not a free choice, and one film is none. */
    fun subtitle(
        j: JvJourney,
        g: JvGroups,
    ): String? = PICK_ANY.takeIf { g.ready.size > 1 && !inOrder(j) }

    fun inOrder(j: JvJourney): Boolean = j.summary.kind == "franchise"

    /** The next film of a series of films, in the journey's own order; null when the order says nothing (any more). */
    private fun nextOfSeries(j: JvJourney): JvStep? = if (!inOrder(j) || j.steps.count { !it.seen } < 2) null else j.steps.firstOrNull { !it.seen }

    fun orderNote(j: JvJourney): String? {
        val next = nextOfSeries(j) ?: return null
        return if (next.source.playable) {
            "These films follow each other: start with ${next.title}"
        } else {
            "These films follow each other. ${next.title} comes first, and it is not in the library."
        }
    }

    /**
     * "6h 04m total"; "about 40h total" when a few films don't say how long they are (they count as the average of the others,
     * never as nothing); null when more than a quarter don't.
     */
    fun totalTime(films: List<JvEntry>): String? {
        val known = films.mapNotNull { e -> e.step.runtimeMin?.takeIf { it > 0 } }
        if (known.isEmpty()) return null
        if (known.size == films.size) return JellytipStageRules.runtime(known.sum()) + if (films.size > 1) " total" else ""
        if (known.size * 4 < films.size * 3) return null
        val hours = Math.round(known.average() * films.size / 60)
        return if (hours < 1) null else "about ${hours}h total"
    }

    const val READY_LEAD = "Ready to watch tonight"

    /** After [READY_LEAD]: "3 unseen (6h 04m total)"; null when nothing is ready. */
    fun readyLine(ready: List<JvEntry>): String? = if (ready.isEmpty()) null else "${ready.size} unseen" + (totalTime(ready)?.let { " ($it)" } ?: "")

    /** "6 films · 3 unseen ready · 2 watched · 1 not in library": the parts add up to the films. */
    fun counts(g: JvGroups): String =
        listOfNotNull(
            if (g.total == 1) "1 film" else "${g.total} films",
            g.ready.size.takeIf { it > 0 }?.let { "$it unseen ready" },
            g.watched.size.takeIf { it > 0 }?.let { "$it watched" },
            g.missing.size.takeIf { it > 0 }?.let { "$it not in library" },
        ).joinToString(" · ")

    /** Title and explanation in the place of the films when none is ready. */
    fun nothingReady(
        g: JvGroups,
        isAdmin: Boolean,
    ): Pair<String, String> =
        when {
            g.missing.isEmpty() && g.watched.isNotEmpty() -> "You have watched every film here" to "Open one below to watch it again."
            g.total == 0 -> "This journey has no films" to "There is nothing to show here yet."
            isAdmin && g.missing.any { JourneysV1.stepAction(it.step, true) == JvStepAction.GET } -> "No unseen film is ready" to "Request one below. It shows up here when it's downloaded."
            else -> "No unseen film is ready" to "A film shows up here when it is in the library."
        }

    // ---------- one film ----------

    fun source(st: JvStep): String =
        when (st.source) {
            JvSource.LIBRARY -> "Own library"
            JvSource.IPTV -> "IPTV"
            else -> "Not in library"
        }

    fun rating(st: JvStep): String? = st.rating?.takeIf { it > 0 }?.let { String.format(Locale.US, "%.1f", it) }

    /** "1994 · 2h 12m" (either part may be missing). */
    fun yearAndLength(st: JvStep): String = JellytipStageRules.meta(st.year, st.runtimeMin, null).joinToString(" · ")

    /**
     * "Ends at 10:12 pm" when started now. Nothing for a film he is part-way through (Play goes on from there, and the page does
     * not know how much is left), nor for a series, which only opens its page.
     */
    fun endsAt(
        st: JvStep,
        nowMs: Long,
        zone: ZoneId,
    ): String? = if (st.resume || JourneysV1.opensSeriesPage(st)) null else JellytipStageRules.endsAt(nowMs, st.runtimeMin?.takeIf { it > 0 }?.let { it * 60_000L }, zone)

    fun playLabel(st: JvStep): String = (if (JourneysV1.opensSeriesPage(st)) "Open " else "Play ") + st.title

    /**
     * A film of the library, or one IPTV film. Not a series: its route marks every episode at once, or refuses while the episodes
     * are not known.
     */
    fun canMarkWatched(st: JvStep): Boolean =
        !st.seen &&
            when (st.source) {
                JvSource.LIBRARY -> st.itemId != null
                JvSource.IPTV -> st.iptv?.kind == "movie"
                else -> false
            }

    fun markedToast(title: String) = "Marked $title as watched"

    // ---------- who has seen it ----------

    /** "Eli watched", "Eli and Cy watched", "Eli and 2 others watched"; null when nobody did. */
    fun watchedBy(names: List<String>): String? =
        when (names.size) {
            0 -> null
            1 -> "${names[0]} watched"
            2 -> "${names[0]} and ${names[1]} watched"
            else -> "${names[0]} and ${names.size - 1} others watched"
        }

    fun unseenFor(people: JvPeople?): String = people?.name?.let { Household.shownName(it) }?.takeIf { it.isNotEmpty() }?.let { "Unseen for $it" } ?: "Unseen"

    /** The others on this TV who have seen it; null = nobody, or not known. */
    fun others(
        st: JvStep,
        people: JvPeople?,
    ): String? = people?.seen?.let { watchedBy(it.others(people.id, st.itemId, st.tmdbId)) }

    /** For a small poster: the others who saw it, or "Unseen by all" when that is known of everybody. */
    fun othersShort(
        st: JvStep,
        people: JvPeople?,
    ): String? {
        others(st, people)?.let { return it }
        val seen = people?.seen ?: return null
        return "Unseen by all".takeIf { seen.people.size > 1 && seen.unseenByAll(seen.people.map { it.id }, st.itemId, st.tmdbId) }
    }

    // ---------- a film that is not here ----------

    const val REQUEST = "Request for library"

    /** The button of a film this person can ask for ([JourneysV1.stepAction]: an administrator, a film that can be fetched). */
    fun requestLabel(ask: JvAsk?): String = if (ask == null) REQUEST else JourneysV1.askLabel(ask)

    /** The quiet word where the button would be. */
    fun noRequest(
        st: JvStep,
        isAdmin: Boolean,
    ): String = if (isAdmin && st.source == JvSource.MISSING) "Can't be fetched" else "Not in library"

    // ---------- which film is large, and where the focus goes ----------

    /**
     * The large film when the page opens: the one he came back from, else the one the journey offers this visit, also in a series of
     * films: Home and this page always show the same one, and Play starts it ([orderNote] says where a series starts). Else the
     * first. null = none is ready.
     */
    fun startKey(
        j: JvJourney,
        g: JvGroups,
        restore: String?,
    ): String? {
        val here = g.ready.map { it.key }
        return listOf(restore, j.pick).firstOrNull { it != null && it in here } ?: here.firstOrNull()
    }

    /** The one after [key] in [list] that is [ok], else the nearest before it. */
    private fun nearest(
        list: List<String>,
        key: String,
        ok: (String) -> Boolean,
    ): String? {
        val i = list.indexOf(key)
        if (i < 0) return null
        return list.drop(i + 1).firstOrNull(ok) ?: list.take(i).lastOrNull(ok)
    }

    /** Skip or Mark watched takes [key] from its place: the film to go on with, one not skipped if there is any. null = it was the only one. */
    fun after(
        ready: List<JvEntry>,
        key: String,
    ): String? {
        val keys = ready.map { it.key }
        val skipped = ready.filter { it.step.skipped }.map { it.key }.toSet()
        return nearest(keys, key) { it !in skipped } ?: nearest(keys, key) { true }
    }

    /**
     * The films changed under the focus on [key] (an answer from the server, a save that failed): the film to focus now. A film that
     * became ready is followed; one that left the ready films hands over to its neighbour. null = no film at all.
     */
    fun landing(
        old: JvGroups,
        new: JvGroups,
        key: String,
    ): String? {
        val was = old.where(key)
        val now = new.where(key)
        if (now != null && (was == null || now == was || was != JvGroup.READY)) return key
        val left = was?.let { g -> new.of(g).map { it.key }.toSet() }.orEmpty()
        return was?.let { g -> nearest(old.of(g).map { it.key }, key) { it in left } }
            ?: key.takeIf { now != null }
            ?: JvGroup.entries.firstNotNullOfOrNull { new.of(it).firstOrNull()?.key }
    }

    /** Three ready films are on screen, the large one in the middle of them: the first of the three. */
    fun firstShown(
        at: Int,
        count: Int,
    ): Int = (at - 1).coerceIn(0, (count - 3).coerceAtLeast(0))

    /** Watched beside not-in-library while the watched ones fit there; else each has its own line. */
    fun sideBySide(g: JvGroups): Boolean = g.watched.size in 1..2 && g.missing.isNotEmpty()

    /** The page's scroll with [top]..[top]+[height] in view, moving as little as possible (all in the same unit). */
    fun scrollFor(
        top: Int,
        height: Int,
        scroll: Int,
        viewport: Int,
    ): Int =
        when {
            top < scroll || height > viewport -> top
            top + height > scroll + viewport -> top + height - viewport
            else -> scroll
        }.coerceAtLeast(0)

    // ---------- his own order ----------

    /** Skipped films come after the others: a move across that line would only snap back, so it is refused. */
    fun skippedStayLast(
        keys: List<String>,
        ready: List<JvEntry>,
    ): Boolean {
        val skipped = ready.filter { it.step.skipped }.map { it.key }.toSet()
        return keys.dropWhile { it !in skipped }.all { it in skipped }
    }

    /**
     * The order to save after the ready films were moved into [moved]: they take each other's places, every other film keeps its
     * own. null = the journey's own order again.
     */
    fun orderAfterMove(
        steps: List<JvStep>,
        saved: List<String>?,
        moved: List<String>,
    ): List<String>? {
        val inMove = moved.toSet()
        val next = moved.iterator()
        val all = JourneyOrder.partition(steps, saved).strip.map { if (it.key in inMove) next.next() else it.key }
        // Films that are not ready can have a place he gave them too
        return all.takeIf { it != JourneyOrder.partition(steps, null).strip.map { e -> e.key } }
    }
}
