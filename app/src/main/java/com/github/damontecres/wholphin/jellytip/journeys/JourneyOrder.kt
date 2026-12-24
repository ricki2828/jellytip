package com.github.damontecres.wholphin.jellytip.journeys

import org.json.JSONArray

/*
 * Journeys Monograph (System 2030, card D2 "ship with tweaks"): the filmstrip's steps and Ricki's own order. Port of the web's
 * journeyOrder.ts (1d90f720) with one deliberate difference: the TV strip keeps GETTABLE steps (marked "+ Get"); only MISSING ones
 * leave it for the quiet "n not available" line. Pure; tested in JourneyOrderTest.
 */

/** One step as the strip holds it: the step, its place in the server's list (asks / Get / signals use it) and a stable key. */
data class JvEntry(
    val step: JvStep,
    val orig: Int,
    val key: String,
)

/** The strip (ordered) and the steps that are not available here (server order). */
data class JvParts(
    val strip: List<JvEntry>,
    val notAvailable: List<JvEntry>,
)

/** A tile's single status mark (Ricki: ONE status per step: Seen / Skipped / Tonight / + Get / none, in that priority). */
enum class JvMark { TONIGHT, SEEN, SKIPPED, GET, NONE }

object JourneyOrder {
    /** The key a step keeps across refetches: TMDB id, else library id, else IPTV id, else its place and title. */
    fun baseKey(
        st: JvStep,
        i: Int,
    ): String =
        when {
            st.tmdbId != null -> "tmdb:${st.tmdbId}"
            st.itemId != null -> "jf:${st.itemId}"
            st.iptv != null -> "iptv:${st.iptv.id}"
            else -> "idx:$i:${st.title}"
        }

    /** Every step's key, unique: a repeat (the same film twice) gets "#2", "#3"... so neither a saved order nor the strip loses it. */
    fun keys(steps: List<JvStep>): List<String> {
        val seen = HashMap<String, Int>()
        return steps.mapIndexed { i, st ->
            val k = baseKey(st, i)
            val n = (seen[k] ?: 0) + 1
            seen[k] = n
            if (n == 1) k else "$k#$n"
        }
    }

    /** In the strip: what he has (library / IPTV) or can get. Missing steps never show as tiles (no phantom titles). */
    fun inStrip(st: JvStep): Boolean = st.source != JvSource.MISSING

    /** [items] in the saved order: unknown keys ignored, a key used once, steps not in the order appended in server order. */
    fun apply(
        items: List<JvEntry>,
        saved: List<String>?,
    ): List<JvEntry> {
        if (saved.isNullOrEmpty()) return items
        val byKey = items.associateBy { it.key }
        val used = HashSet<String>()
        val out = ArrayList<JvEntry>(items.size)
        for (k in saved) {
            val hit = byKey[k] ?: continue
            if (used.add(k)) out += hit
        }
        for (x in items) if (x.key !in used) out += x
        return out
    }

    /** [keys] with the one at [index] moved by [delta] (-1 earlier, +1 later); null at the ends (nothing moves). */
    fun move(
        keys: List<String>,
        index: Int,
        delta: Int,
    ): List<String>? {
        val next = index + delta
        if (index !in keys.indices || next !in keys.indices) return null
        val copy = keys.toMutableList()
        val item = copy.removeAt(index)
        copy.add(next, item)
        return copy
    }

    /**
     * Ricki 17-Dec: films already seen go to the back of the strip (still in the journey, just after the unseen), even after his own
     * reorder ("always push watched to the back"). Stable: each group keeps its order. In progress counts as unseen.
     */
    fun watchedLast(items: List<JvEntry>): List<JvEntry> = items.sortedBy { it.step.seen }

    /** True when [keys] still has every seen step after every unseen one: a move that crosses that line would only snap back, so it is refused. */
    fun seenStayLast(
        keys: List<String>,
        items: List<JvEntry>,
    ): Boolean {
        val seen = items.associate { it.key to it.step.seen }
        var sawSeen = false
        for (k in keys) {
            if (seen[k] == true) sawSeen = true else if (sawSeen) return false
        }
        return true
    }

    /** The same rule for a plain step list: the indices of [steps], unseen first then seen, each in its own order. */
    fun seenLast(steps: List<JvStep>): List<Int> = steps.indices.sortedBy { steps[it].seen }

    fun partition(
        steps: List<JvStep>,
        saved: List<String>?,
    ): JvParts {
        val keys = keys(steps)
        val strip = ArrayList<JvEntry>()
        val gone = ArrayList<JvEntry>()
        steps.forEachIndexed { i, st -> (if (inStrip(st)) strip else gone) += JvEntry(st, i, keys[i]) }
        return JvParts(watchedLast(apply(strip, saved)), gone)
    }

    /** Tonight's tile: where the film the journey offers ([JvJourney.pick]) sits in the strip. */
    fun tonight(
        strip: List<JvEntry>,
        pick: String?,
    ): Int? = strip.indexOfFirst { it.key == pick }.takeIf { it >= 0 }

    /** The server index of the film [j] offers (pages that draw the steps in server order); null = nothing left. */
    fun tonightOrig(j: JvJourney): Int? = keys(j.steps).indexOf(j.pick).takeIf { it >= 0 }

    fun mark(
        e: JvEntry,
        pos: Int,
        tonight: Int?,
    ): JvMark =
        when {
            e.step.seen -> JvMark.SEEN
            // Also when it is offered again because only skipped films are left: else the skip seems to have done nothing
            e.step.skipped -> JvMark.SKIPPED
            pos == tonight -> JvMark.TONIGHT
            e.step.source == JvSource.GETTABLE -> JvMark.GET
            else -> JvMark.NONE
        }

    /** A gettable tile's mark: "+ Get" (or the ask's state) for an admin, who can get it; "To get" (status only) for anyone else. */
    fun getMarkLabel(
        isAdmin: Boolean,
        ask: JvAsk?,
    ): String = if (!isAdmin) "To get" else ask?.let { JourneysV1.askLabel(it) } ?: "+ Get"

    /** The admin's Get button: "+ Get it" before asking, then the ask's own state ("Asking…", "On its way", "Blocked", "Try again"), no "+". */
    fun getPillLabel(ask: JvAsk?): String = ask?.let { JourneysV1.askLabel(it) } ?: "+ Get it"

    /** "03": a chapter number. */
    fun two(n: Int) = n.toString().padStart(2, '0')

    /** "CHAPTER 03 OF 06 · TONIGHT'S SELECTION" (the tail only on tonight's tile; "SEEN" / "SKIPPED" on a watched / skipped one). */
    fun eyebrow(
        pos: Int,
        total: Int,
        tonight: Int?,
        seen: Boolean,
        skipped: Boolean = false,
    ): String =
        "CHAPTER ${two(pos + 1)} OF ${two(total)}" +
            when {
                pos == tonight -> " · TONIGHT'S SELECTION"
                seen -> " · SEEN"
                else -> ""
            } + if (skipped && !seen) " · SKIPPED" else ""

    /**
     * "2 of 8 seen · 3 ready to play", counted over every step (also the ones not available), as Home and the Journeys page count:
     * ready = unseen steps that play now (library / IPTV). The ready part only when there is something.
     */
    fun counts(steps: List<JvStep>): String {
        val ready = steps.count { !it.seen && it.source.playable }
        return listOfNotNull(JourneysV1.seenLine(steps.count { it.seen }, steps.size), ready.takeIf { it > 0 }?.let { "$it ready to play" }).joinToString(" · ")
    }

    /** "1981 · 2h 02m" under a tile (either part may be missing). */
    fun tileMeta(st: JvStep): String =
        listOfNotNull(
            st.year?.toString(),
            st.runtimeMin?.takeIf { it > 0 }?.let { "${it / 60}h ${(it % 60).toString().padStart(2, '0')}m" },
        ).joinToString(" · ")

    /** "2 not available" (null when none). */
    fun notAvailableLine(n: Int): String? = if (n <= 0) null else "$n not available"

    /** The journey as the strip plays it: [JourneyV1Content] hands this and the tile's position to play. */
    fun asPlayed(
        j: JvJourney,
        strip: List<JvEntry>,
    ): JvJourney = j.copy(steps = strip.map { it.step })

    // ---------- the offered film wherever it shows (Home slide, ribbon, cards) ----------

    /** [s] with the film [j] offers: its place, title and pictures, and how many steps are seen. Nothing left = no film. */
    fun offered(
        s: JvSummary,
        j: JvJourney,
    ): JvSummary {
        val i = tonightOrig(j)
        val st = i?.let { j.steps[it] }
        return s.copy(
            nowIndex = i,
            nowTitle = st?.title,
            nowKey = st?.let { j.pick },
            poster = if (st != null) st.poster else s.poster,
            backdrop = JourneysV1.heroArt(st, s),
            done = j.steps.count { it.seen },
            total = j.steps.size,
        )
    }

    /** The step of the film a button named ([key]) in freshly fetched steps; null when it was seen or went away meanwhile. */
    fun shownStep(
        j: JvJourney,
        key: String?,
    ): Int? = keys(j.steps).indexOf(key).takeIf { it >= 0 && !j.steps[it].seen && j.steps[it].source.playable }

    // ---------- storage (SharedPreferences "jellytip_journeys"; per person, per journey) ----------

    fun storeKey(
        userId: String,
        journeyId: String,
    ) = "order.$userId.$journeyId"

    fun encode(keys: List<String>): String = JSONArray(keys).toString()

    /** A stored order, or null when absent / unreadable (never throws). */
    fun decode(raw: String?): List<String>? {
        if (raw.isNullOrBlank()) return null
        val a = runCatching { JSONArray(raw) }.getOrNull() ?: return null
        val out = (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.takeIf { s -> s.isNotBlank() } }
        return out.takeIf { it.isNotEmpty() }
    }
}
