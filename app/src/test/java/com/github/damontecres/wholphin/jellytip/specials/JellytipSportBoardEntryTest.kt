package com.github.damontecres.wholphin.jellytip.specials

import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.ui.util.StringStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import org.junit.Assert.assertEquals
import org.junit.Test

/** The one Sport row stands where reminders, live sport and coming up did; without a board those are untouched. */
class JellytipSportBoardEntryTest {
    private fun row(
        title: String,
        type: HomeRowConfig?,
    ): HomeRowLoadingState = HomeRowLoadingState.Success(StringStringProvider(title), listOf(null), rowType = type)

    private val rows = listOf(row("Continue watching", HomeRowConfig.ContinueWatching()), row("Next up", HomeRowConfig.NextUp()), row("Films", null))
    private val game =
        com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming(
            "k", "A v B", "NRL", false, 10, 20, null,
            com.github.damontecres.wholphin.jellytip.iptv.IptvChannel("p:1", "p", 1, "Ch", null, "g", null, 0, false),
            emptyList(), true, null, reminderId = "r",
        )

    private fun keys(sport: Boolean?) = jellytipHomeEntries(rows, emptyList(), leadingRows = 2, upcoming = listOf(game), reminders = listOf(game), sport = sport).map { it.key }

    @Test
    fun oneRowInTheirPlace() {
        val old = keys(null)
        assertEquals(5, old.size)
        assertEquals(listOf("row-0", "row-1", "sport-board", "row-2"), keys(true))
        assertEquals(listOf("row-0", "row-1", "row-2"), keys(false))
        assertEquals(old, jellytipHomeEntries(rows, emptyList(), leadingRows = 2, upcoming = listOf(game), reminders = listOf(game)).map { it.key })
    }

    @Test
    fun recapStaysBelowTheSportRow() {
        val e = jellytipHomeEntries(rows + rows.last() + rows.last(), emptyList(), leadingRows = 2, recap = true, sport = true).map { it.key }
        assertEquals(listOf("row-0", "row-1", "sport-board", "row-2", "recap-card"), e.take(5))
    }
}
