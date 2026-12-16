package com.github.damontecres.wholphin.jellytip.specials

import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.ui.util.StringStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

/** System 2030 Home: Tonight's pick is on the stage (not a row) and the Living Night Ribbon is the first entry. */
class JellytipStageEntriesTest {
    private fun row(
        title: String,
        type: HomeRowConfig?,
    ): HomeRowLoadingState = HomeRowLoadingState.Success(StringStringProvider(title), listOf(null), rowType = type)

    private val cw = row("Continue watching", HomeRowConfig.ContinueWatching())
    private val films = row("Films", null)
    private val pick = JellytipSpecial.TonightsPick("pick", 0, "Tonight's pick", UUID(0, 1), "reason", "Tonight's pick", null)
    private val top10 = JellytipSpecial.Top10("top", 1, "Top 10", "household", listOf(UUID(0, 2)))

    private fun keys(e: List<JellytipHomeEntry>) = e.map { it.key }

    @Test
    fun pickIsARowWithoutTheStage() {
        assertEquals(listOf("row-0", "special-pick", "row-1"), keys(jellytipHomeEntries(listOf(cw, films), listOf(pick), leadingRows = 1)))
    }

    @Test
    fun stageTakesThePickOtherSpecialsStay() {
        assertEquals(listOf("row-0", "row-1", "special-top"), keys(jellytipHomeEntries(listOf(cw, films), listOf(pick, top10), leadingRows = 1, stagePickId = pick.id)))
        assertEquals(listOf(top10), withoutStagePick(listOf(pick, top10), pick.id))
        // With a stage, a stale pick (yesterday's, held-back copy) is not a row either
        assertEquals(listOf(top10), withoutStagePick(listOf(pick, top10), "today"))
    }

    @Test
    fun ribbonIsFirstBeforeEverythingElse() {
        val e = jellytipHomeEntries(listOf(cw, films, films, films), listOf(pick), leadingRows = 1, myChannels = true, recap = true, iptvContinue = true, stagePickId = pick.id, ribbon = true)
        assertEquals("night-ribbon", e.first().key)
        assertEquals(1, e.count { it is JellytipHomeEntry.NightRibbon })
        // The other inserts are where they are without the ribbon
        val without = jellytipHomeEntries(listOf(cw, films, films, films), listOf(pick), leadingRows = 1, myChannels = true, recap = true, iptvContinue = true, stagePickId = pick.id)
        assertEquals(keys(without), keys(e).drop(1))
    }

    @Test
    fun noStageThePickStaysARow() {
        // Home with no stage drawn (e.g. the pick's item did not load) passes no id: the pick row and its "More picks" stay
        assertEquals(listOf("row-0", "special-pick", "row-1"), keys(jellytipHomeEntries(listOf(cw, films), listOf(pick), leadingRows = 1, stagePickId = null)))
    }

    @Test
    fun noStageNoRibbon() {
        // Timeline answered before the specials (no stage yet): the first row stays entry 0, so Up reaches the hero buttons
        assertEquals(listOf("row-0", "row-1"), keys(jellytipHomeEntries(listOf(cw, films), emptyList(), leadingRows = 1, stagePickId = null, ribbon = true)))
        assertEquals("night-ribbon", jellytipHomeEntries(listOf(cw, films), listOf(pick), leadingRows = 1, stagePickId = pick.id, ribbon = true).first().key)
    }

    @Test
    fun noRibbonNoEntry() {
        assertEquals(listOf("row-0", "row-1"), keys(jellytipHomeEntries(listOf(cw, films), emptyList(), leadingRows = 1, ribbon = false)))
    }

    @Test
    fun emptyRibbonLeftByADeferredRemovalIsNotTheTop() {
        val withRibbon = jellytipHomeEntries(listOf(cw, films), listOf(pick), leadingRows = 1, stagePickId = pick.id, ribbon = true)
        // Slots gone while focus was on Continue Watching: the ribbon stays as entry 0 until focus allows, empty. Continue
        // Watching (entry 1) is then the top, so Up from it reaches the stage's Play and the stage's buttons can take focus
        assertEquals(1, homeTopEntry(withRibbon, ribbonEmpty = true))
        assertEquals(0, homeTopEntry(withRibbon, ribbonEmpty = false))
        val without = jellytipHomeEntries(listOf(cw, films), listOf(pick), leadingRows = 1, stagePickId = pick.id, ribbon = false)
        assertEquals(0, homeTopEntry(without, ribbonEmpty = true))
    }
}
