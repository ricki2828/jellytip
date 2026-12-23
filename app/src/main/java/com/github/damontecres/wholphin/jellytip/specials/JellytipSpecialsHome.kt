package com.github.damontecres.wholphin.jellytip.specials

import kotlinx.coroutines.async
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeViewModel
import com.github.damontecres.wholphin.jellytip.rows.JellytipRowsAnswer
import com.github.damontecres.wholphin.jellytip.rows.JellytipServerRow
import com.github.damontecres.wholphin.ui.main.isContinueWatchingNextUp
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.util.HomeRowLoadingState

/** One entry of the home list: a normal row (index into the page's rows) or a special inserted between them. */
sealed interface JellytipHomeEntry {
    val key: String

    data class Row(
        val index: Int,
    ) : JellytipHomeEntry {
        override val key get() = "row-$index"
    }

    data class Special(
        val special: JellytipSpecial,
    ) : JellytipHomeEntry {
        override val key get() = "special-${special.id}"
    }

    /** IPTV "Live sport on now" (Home, right after Continue Watching / Next Up). */
    data class LiveSport(
        val items: List<com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow>,
    ) : JellytipHomeEntry {
        override val key get() = "live-sport"
    }

    /**
     * IPTV-only Continue Watching ([continueRow]) or Next Up: Jellyfin has no such row on this page but the IPTV
     * continue / next lists have items (plan "8h Block 1"). Placed where that row would be: first / after it.
     */
    data class IptvResumeOnly(
        val continueRow: Boolean,
    ) : JellytipHomeEntry {
        override val key get() = if (continueRow) "iptv-continue" else "iptv-next"
    }

    /** "Your reminders" (Home, right after Continue Watching / Next Up, before recordings). */
    data class Reminders(
        val items: List<com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming>,
    ) : JellytipHomeEntry {
        override val key get() = "reminders"
    }

    /** IPTV recordings (Home, right after Continue Watching / Next Up, before live sport). */
    data class Recordings(
        val items: List<com.github.damontecres.wholphin.jellytip.iptv.IptvRecording>,
    ) : JellytipHomeEntry {
        override val key get() = "recordings"
    }

    /** "Coming up in sport" (Home, after live sport). */
    data class UpcomingSport(
        val items: List<com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming>,
    ) : JellytipHomeEntry {
        override val key get() = "upcoming-sport"
    }

    /** The one Sport row (Home; replaces reminders, live sport and coming up when the server has a sport board). It reads its games itself. */
    data object SportBoard : JellytipHomeEntry {
        override val key get() = "sport-board"
    }

    /** "My Channels" (Home, directly under Continue Watching; Ricki 23-Nov). The row reads its channels itself. */
    data object MyChannels : JellytipHomeEntry {
        override val key get() = "my-channels"
    }

    /** "Your November on Jellytip" (Home, first days of a month; below the leading block and the first ordinary row). */
    data object Recap : JellytipHomeEntry {
        override val key get() = "recap-card"
    }

    /**
     * System 2030 Living Night Ribbon (Home only): the first entry, directly under the stage's actions (live game, a film that
     * fits bedtime, an alternate). Present only while the timeline has something to show; never a gap.
     */
    data object NightRibbon : JellytipHomeEntry {
        override val key get() = "night-ribbon"
    }

    /** A server-built row (rows=1 manifest). */
    data class Server(
        val row: JellytipServerRow,
    ) : JellytipHomeEntry {
        override val key get() = "srv-${row.id}"
    }
}

/** What a focused special (or server-row) tile tells the page: the film for the hero (null = keep the last one) and whether its text shows. */
data class JellytipSpecialFocus(
    val id: String,
    val item: BaseItem?,
    val showHeader: Boolean,
)

/**
 * Interleave [specials] with the page's [rows]. A special's `position` N = before the Nth normal row, where normal rows
 * are the visible rows after the leading Continue Watching / Next Up block ([leadingRows] when the page knows it, else
 * detected from the row types). Past the last row = at the end. No specials = exactly the rows, in order.
 */
fun jellytipHomeEntries(
    rows: List<HomeRowLoadingState>,
    specials: List<JellytipSpecial>,
    leadingRows: Int?,
    serverRows: List<JellytipServerRow> = emptyList(),
    hiddenRows: Set<Int> = emptySet(),
    liveSport: List<com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow>? = null,
    recordings: List<com.github.damontecres.wholphin.jellytip.iptv.IptvRecording>? = null,
    upcoming: List<com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming>? = null,
    reminders: List<com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming>? = null,
    /** Add the IPTV-only Continue Watching / Next Up rows (see [JellytipHomeEntry.IptvResumeOnly]). */
    iptvContinue: Boolean = false,
    iptvNext: Boolean = false,
    /** Add the "My Channels" row directly under Continue Watching (first when there is none). */
    myChannels: Boolean = false,
    /** Add the "Your month" recap card below the first rows (see [JellytipHomeEntry.Recap]). */
    recap: Boolean = false,
    /** The special Home's stage draws (System 2030): that one pick is not also a row. Null = no stage, every pick stays a row. */
    stagePickId: String? = null,
    /** Put the Living Night Ribbon first (see [JellytipHomeEntry.NightRibbon]); only with a stage ([stagePickId] set). */
    ribbon: Boolean = false,
    /** The sport board: null = none (today's three sport rows); true = the one Sport row in their place; false = neither. */
    sport: Boolean? = null,
): List<JellytipHomeEntry> {
    val shownSpecials = if (stagePickId != null) withoutStagePick(specials, stagePickId) else specials
    // His live games are hero carousel slides now (Ricki 22-Nov), not a row
    val old = sport == null
    val out =
        homeEntriesNoHero(
            rows,
            shownSpecials,
            leadingRows,
            serverRows,
            hiddenRows,
            liveSport.takeIf { old },
            recordings,
            upcoming.takeIf { old },
            reminders.takeIf { old },
            iptvContinue,
            iptvNext,
            sportBoard = sport == true,
        )
    val withChannels = if (myChannels) withMyChannels(out, rows) else out
    val withRecap = if (recap) withRecapCard(withChannels, rows, leadingRows) else withChannels
    // Last, so no other insert (Continue at 0, My Channels at cw+1, the recap's "first ordinary row") counts it
    // The ribbon belongs to the stage: never without one. Alone at entry 0 it pushed the first row to entry 1, which hid the
    // hero buttons, made Up from the row dead and faded the ribbon away (cold launch where the timeline beat the specials)
    return if (ribbon && stagePickId != null) listOf(JellytipHomeEntry.NightRibbon) + withRecap else withRecap
}

/**
 * The specials without Tonight's pick: with a stage, the day's pick is on it, and any other Tonight's pick is a stale copy
 * (yesterday's, from the answer Home holds back while today's rows wait) that must not come back as a row above the focused
 * one. Pure. Without a stage the caller passes no id and every pick stays a row.
 */
internal fun withoutStagePick(
    specials: List<JellytipSpecial>,
    stagePickId: String,
): List<JellytipSpecial> = specials.filterNot { it.id == stagePickId || it is JellytipSpecial.TonightsPick }

/** The recap card sits after the leading block (Continue / Next Up and the IPTV rows that follow it) and the first ordinary row. */
internal fun withRecapCard(
    base: List<JellytipHomeEntry>,
    rows: List<HomeRowLoadingState>,
    leadingRows: Int?,
): List<JellytipHomeEntry> {
    val lead = leadingRows ?: rows.indexOfFirst { !it.isContinueWatchingNextUp }.let { if (it < 0) rows.size else it }
    val firstOrdinary =
        base.indexOfFirst { e ->
            !(
                (e is JellytipHomeEntry.Row && e.index < lead) ||
                    e is JellytipHomeEntry.IptvResumeOnly || e is JellytipHomeEntry.MyChannels || e is JellytipHomeEntry.Reminders ||
                    e is JellytipHomeEntry.Recordings || e is JellytipHomeEntry.LiveSport || e is JellytipHomeEntry.UpcomingSport ||
                    e is JellytipHomeEntry.SportBoard
            )
        }
    val at = if (firstOrdinary < 0) base.size else firstOrdinary + 1
    return base.subList(0, at) + JellytipHomeEntry.Recap + base.subList(at, base.size)
}

/** "My Channels" right after the Continue Watching row (real, combined with Next Up, or IPTV-only); first when there is none. */
private fun withMyChannels(
    base: List<JellytipHomeEntry>,
    rows: List<HomeRowLoadingState>,
): List<JellytipHomeEntry> {
    val cw =
        base.indexOfFirst { e ->
            (e is JellytipHomeEntry.IptvResumeOnly && e.continueRow) ||
                (e is JellytipHomeEntry.Row && (rows.getOrNull(e.index) as? HomeRowLoadingState.Success)?.rowType.let { it is HomeRowConfig.ContinueWatching || it is HomeRowConfig.ContinueWatchingCombined })
        }
    val out = base.toMutableList()
    out.add(cw + 1, JellytipHomeEntry.MyChannels)
    return out
}

private fun homeEntriesNoHero(
    rows: List<HomeRowLoadingState>,
    specials: List<JellytipSpecial>,
    leadingRows: Int?,
    serverRows: List<JellytipServerRow>,
    hiddenRows: Set<Int>,
    liveSport: List<com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow>?,
    recordings: List<com.github.damontecres.wholphin.jellytip.iptv.IptvRecording>?,
    upcoming: List<com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming>?,
    reminders: List<com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming>?,
    iptvContinue: Boolean,
    iptvNext: Boolean,
    sportBoard: Boolean = false,
): List<JellytipHomeEntry> {
    val base = withIptvResumeRows(baseEntries(rows, specials, leadingRows, serverRows, hiddenRows), rows, iptvContinue, iptvNext)
    val extra =
        listOfNotNull(
            JellytipHomeEntry.SportBoard.takeIf { sportBoard },
            reminders?.takeIf { it.isNotEmpty() }?.let { JellytipHomeEntry.Reminders(it) },
            recordings?.takeIf { it.isNotEmpty() }?.let { JellytipHomeEntry.Recordings(it) },
            liveSport?.takeIf { it.isNotEmpty() }?.let { JellytipHomeEntry.LiveSport(it) },
            upcoming?.takeIf { it.isNotEmpty() }?.let { JellytipHomeEntry.UpcomingSport(it) },
        )
    if (extra.isEmpty()) return base
    // Right after the leading Continue Watching / Next Up block
    val lead = leadingRows ?: rows.indexOfFirst { !it.isContinueWatchingNextUp }.let { if (it < 0) rows.size else it }
    val at = base.indexOfFirst { !(it is JellytipHomeEntry.Row && it.index < lead) }.let { if (it < 0) base.size else it }
    return base.subList(0, at) + extra + base.subList(at, base.size)
}

/** Continue first; Next Up right after the (real or IPTV-only) Continue Watching row, else first. */
private fun withIptvResumeRows(
    base: List<JellytipHomeEntry>,
    rows: List<HomeRowLoadingState>,
    iptvContinue: Boolean,
    iptvNext: Boolean,
): List<JellytipHomeEntry> {
    if (!iptvContinue && !iptvNext) return base
    val out = base.toMutableList()
    if (iptvContinue) out.add(0, JellytipHomeEntry.IptvResumeOnly(true))
    if (iptvNext) {
        val cw =
            out.indexOfLast { e ->
                e is JellytipHomeEntry.IptvResumeOnly ||
                    (e is JellytipHomeEntry.Row && (rows.getOrNull(e.index) as? HomeRowLoadingState.Success)?.rowType.let { it is HomeRowConfig.ContinueWatching })
            }
        out.add(cw + 1, JellytipHomeEntry.IptvResumeOnly(false))
    }
    return out
}

private fun baseEntries(
    rows: List<HomeRowLoadingState>,
    specials: List<JellytipSpecial>,
    leadingRows: Int?,
    serverRows: List<JellytipServerRow>,
    hiddenRows: Set<Int>,
): List<JellytipHomeEntry> {
    if (serverRows.isNotEmpty()) return withServerRows(rows, specials, leadingRows, serverRows, hiddenRows)
    if (specials.isEmpty()) return rows.indices.map { JellytipHomeEntry.Row(it) }
    val lead = leadingRows ?: rows.indexOfFirst { !it.isContinueWatchingNextUp }.let { if (it < 0) rows.size else it }
    val normal = rows.indices.filter { it >= lead && !(rows[it] is HomeRowLoadingState.Success && (rows[it] as HomeRowLoadingState.Success).items.isEmpty()) }
    val before = mutableMapOf<Int, MutableList<JellytipSpecial>>()
    val tail = mutableListOf<JellytipSpecial>()
    specials.distinctBy { it.id }.sortedBy { it.position }.forEach { special ->
        val target = normal.getOrNull(special.position)
        if (target == null) tail += special else before.getOrPut(target) { mutableListOf() } += special
    }
    return buildList {
        rows.indices.forEach { index ->
            before[index]?.forEach { add(JellytipHomeEntry.Special(it)) }
            add(JellytipHomeEntry.Row(index))
        }
        tail.forEach { add(JellytipHomeEntry.Special(it)) }
    }
}

/** Today's specials for [page] (`home`, `movies`, `shows`): the cached answer at once, then the fresh one. */
@Composable
fun rememberJellytipSpecials(
    page: String,
    viewModel: JellytipHomeViewModel = hiltViewModel(),
): JellytipSpecialsPage? {
    // remember: the initial value is otherwise re-evaluated on every recomposition of the caller (every focus move on
    // Home), and peek() goes to disk (exists/lastModified, even a parse) whenever the memory copy is missing
    val initial = remember(page) { viewModel.specials.peek(page) }
    val loaded by produceState(initial, page) {
        viewModel.specials.load(page)?.let { value = it }
    }
    return loaded
}

/**
 * The index of Home's top focusable entry: 1 when entry 0 is a ribbon with no slots ([ribbonEmpty]: a removal deferred while
 * focus was lower down leaves it in place, empty), else 0. Up from it goes to the stage; the stage's buttons take focus.
 */
fun homeTopEntry(
    entries: List<JellytipHomeEntry>,
    ribbonEmpty: Boolean,
): Int = if (ribbonEmpty && entries.firstOrNull() is JellytipHomeEntry.NightRibbon) 1 else 0

/**
 * Server rows present: Continue Watching / Next Up first, then the server rows in order (the server's list replaces the
 * old carousel rows, [hiddenRows]), then the page's other rows. A special's `position` N = before the Nth server row.
 */
private fun withServerRows(
    rows: List<HomeRowLoadingState>,
    specials: List<JellytipSpecial>,
    leadingRows: Int?,
    serverRows: List<JellytipServerRow>,
    hiddenRows: Set<Int>,
): List<JellytipHomeEntry> {
    val lead = leadingRows ?: rows.indexOfFirst { !it.isContinueWatchingNextUp }.let { if (it < 0) rows.size else it }
    val byPosition = specials.distinctBy { it.id }.sortedBy { it.position }.groupBy { it.position.coerceAtMost(serverRows.size) }
    return buildList {
        (0 until lead.coerceAtMost(rows.size)).filter { it !in hiddenRows }.forEach { add(JellytipHomeEntry.Row(it)) }
        serverRows.distinctBy { it.id }.forEachIndexed { n, row ->
            byPosition[n]?.forEach { add(JellytipHomeEntry.Special(it)) }
            add(JellytipHomeEntry.Server(row))
        }
        byPosition[serverRows.size]?.forEach { add(JellytipHomeEntry.Special(it)) }
        (lead until rows.size).filter { it !in hiddenRows }.forEach { add(JellytipHomeEntry.Row(it)) }
    }
}

/** Today's server rows for [page]: the cached answer at once, then the fresh one; null = old manifest / unavailable. */
@Composable
fun rememberJellytipRows(
    page: String,
    viewModel: JellytipHomeViewModel = hiltViewModel(),
): JellytipRowsAnswer? {
    // Jellytip: Movies / Shows open with the person's My list (the Home answer's "mylist" row for that kind)
    val myListPage = com.github.damontecres.wholphin.jellytip.mylist.JellytipMyListRows.kindOf(page) != null
    // Home: thin rows dropped, repeats across rows thinned (web d3f68e43); pinned rows untouched
    val planned: (JellytipRowsAnswer?) -> JellytipRowsAnswer? = { a ->
        if (page == "home" && a != null) {
            val pinned = com.github.damontecres.wholphin.jellytip.me.JellytipMe.prefs.value?.pinned?.toSet()
            a.copy(rows = com.github.damontecres.wholphin.jellytip.rows.JellytipHomePlan.plan(a.rows, pinned))
        } else {
            a
        }
    }
    val initial =
        remember(page) {
            val own = planned(viewModel.rows.peek(page))
            if (myListPage) com.github.damontecres.wholphin.jellytip.mylist.JellytipMyListRows.withMyList(page, own, viewModel.rows.peek("home")) else own
        }
    val loaded by produceState(initial, page) {
        // Home's answer (My list) loads beside the page's own, not after it
        val homeJob = if (myListPage) async { viewModel.rows.load("home") } else null
        viewModel.rows.load(page)?.let(planned)?.let {
            // Shown at once (with the cached My list if any); a slow Home answer only adds My list later
            val first = com.github.damontecres.wholphin.jellytip.mylist.JellytipMyListRows.withMyList(page, it, viewModel.rows.peek("home")) ?: it
            value = first
            if (homeJob == null) {
                viewModel.rows.prefetch(page, first)
            } else {
                val home = homeJob.await()
                val shown = if (home != null) com.github.damontecres.wholphin.jellytip.mylist.JellytipMyListRows.withMyList(page, it, home) ?: it else first
                if (shown != first) value = shown
                viewModel.rows.prefetch(page, shown)
            }
        }
    }
    return loaded
}
