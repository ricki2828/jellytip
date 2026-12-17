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

/** A tile's single status mark (Ricki: ONE status per step: Seen / Tonight / Skipped / + Get / none, in that priority). */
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

    /** Tonight's tile: [JourneysV1.nowIndex] applied to the strip in HIS order (first unseen, unskipped, playable). */
    fun tonight(strip: List<JvEntry>): Int? = JourneysV1.nowIndex(strip.map { it.step })

    fun mark(
        e: JvEntry,
        pos: Int,
        tonight: Int?,
    ): JvMark =
        when {
            e.step.seen -> JvMark.SEEN
            pos == tonight -> JvMark.TONIGHT
            e.step.skipped -> JvMark.SKIPPED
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

    /** "CHAPTER 03 OF 06 · TONIGHT'S SELECTION" (the tail only on tonight's tile; "SEEN" on a watched one). */
    fun eyebrow(
        pos: Int,
        total: Int,
        tonight: Int?,
        seen: Boolean,
    ): String =
        "CHAPTER ${two(pos + 1)} OF ${two(total)}" +
            when {
                pos == tonight -> " · TONIGHT'S SELECTION"
                seen -> " · SEEN"
                else -> ""
            }

    /**
     * "2 of 6 watched · 3 ready to play", counted on the strip, so it agrees with "CHAPTER 03 OF 06": watched = seen tiles, ready =
     * unseen tiles that play now (library / IPTV). The ready part only when there is something.
     */
    fun counts(strip: List<JvEntry>): String {
        val seen = strip.count { it.step.seen }
        val ready = strip.count { !it.step.seen && it.step.source.playable }
        return listOfNotNull("$seen of ${strip.size} watched", ready.takeIf { it > 0 }?.let { "$it ready to play" }).joinToString(" · ")
    }

    /** "1981 · 2h 02m" under a tile (either part may be missing). */
    fun tileMeta(st: JvStep): String =
        listOfNotNull(
            st.year?.toString(),
            st.runtimeMin?.takeIf { it > 0 }?.let { "${it / 60}h ${(it % 60).toString().padStart(2, '0')}m" },
        ).joinToString(" · ")

    /** "2 not available" (null when none). */
    fun notAvailableLine(n: Int): String? = if (n <= 0) null else "$n not available"

    /**
     * The signals for playing strip tile [pos]: start (if it starts the journey), a skip of tonight's tile when a later one was
     * picked (in HIS order, so a film he moved earlier never marks the server's tonight as skipped), then the play.
     */
    fun playSignals(
        status: String,
        strip: List<JvEntry>,
        pos: Int,
    ): List<JourneysV1.Signal> = JourneysV1.playSignals(status, strip.map { it.step }, pos)

    /** The journey as the strip plays it: [JourneyV1Content] hands this and the tile's position to play (see [playSignals]). */
    fun asPlayed(
        j: JvJourney,
        strip: List<JvEntry>,
    ): JvJourney = j.copy(steps = strip.map { it.step })

    // ---------- his order wherever tonight's step shows (journeys list hero, Home slide) ----------

    /** Tonight in his order as something to play: the journey as the strip orders it and the tile's position; null = nothing to play. */
    fun tonightPlay(
        j: JvJourney,
        saved: List<String>?,
    ): Pair<JvJourney, Int>? {
        val strip = partition(j.steps, saved).strip
        val t = tonight(strip) ?: return null
        return asPlayed(j, strip) to t
    }

    /** The server index of tonight's step in his order (pages that draw the steps in server order). */
    fun tonightOrig(
        steps: List<JvStep>,
        saved: List<String>?,
    ): Int? {
        val strip = partition(steps, saved).strip
        return tonight(strip)?.let { strip[it].orig }
    }

    /** Play server step [orig] in his order (skips counted against HIS tonight); a step not in the strip plays as before. */
    fun playOrig(
        j: JvJourney,
        orig: Int,
        saved: List<String>?,
    ): Pair<JvJourney, Int> {
        val strip = partition(j.steps, saved).strip
        val pos = strip.indexOfFirst { it.orig == orig }
        return if (pos >= 0) asPlayed(j, strip) to pos else j to orig
    }

    /**
     * Home's journey slide in his order: tonight's title and its chapter in the strip (counts as the journey page shows them).
     * No saved order = the server's summary unchanged; nothing left to play = nowIndex / nowTitle null (no slide).
     */
    fun slideSummary(
        s: JvSummary,
        j: JvJourney,
        saved: List<String>?,
    ): JvSummary {
        if (saved.isNullOrEmpty()) return s
        val strip = partition(j.steps, saved).strip
        val t = tonight(strip)
        return s.copy(nowIndex = t, nowTitle = t?.let { strip[it].step.title }, total = strip.size, done = strip.count { it.step.seen })
    }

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
