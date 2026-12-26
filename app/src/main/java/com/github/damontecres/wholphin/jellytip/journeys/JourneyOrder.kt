package com.github.damontecres.wholphin.jellytip.journeys

import org.json.JSONArray

/*
 * The films of a journey in the person's own order. Port of the web's journeyOrder.ts (1d90f720) with one deliberate difference:
 * the TV keeps GETTABLE steps in the order; only MISSING ones are left out of it. Pure; tested in JourneyOrderTest. What the
 * journey page shows of them: JourneyChoice.kt.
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

    /** The server index of the film [j] offers (pages that draw the steps in server order); null = nothing left. */
    fun tonightOrig(j: JvJourney): Int? = keys(j.steps).indexOf(j.pick).takeIf { it >= 0 }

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
