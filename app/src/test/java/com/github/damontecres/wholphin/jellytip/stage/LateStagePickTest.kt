package com.github.damontecres.wholphin.jellytip.stage

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowConfig
import com.github.damontecres.wholphin.jellytip.home.HomeRefreshPolicy
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecial
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecialsPage
import com.github.damontecres.wholphin.jellytip.specials.jellytipHomeEntries
import com.github.damontecres.wholphin.ui.util.StringStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Specials arriving after first focus landed on the first row (cold launch, slow network). The stage is Home's header, not a
 * list entry, so nothing is inserted above the viewport: stageActive needs focusedEntry <= 0, which holds while the focused
 * row stays entry 0, and Up from entry 0 goes to the stage's Play. With a Continue Watching leading block, specials go after
 * it and never move it. With no leading block (leadingRows = 0, below) a special at position 0 lands above the focused row,
 * so the row deferral holds the page back: the stage must not wait with it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class LateStagePickTest {
    private fun row(
        title: String,
        type: HomeRowConfig?,
    ): HomeRowLoadingState = HomeRowLoadingState.Success(StringStringProvider(title), listOf(null), rowType = type)

    private val cw = row("Continue watching", HomeRowConfig.ContinueWatching())
    private val films = row("Films", null)
    private val itemId = UUID(0, 1)
    private val item = BaseItem(BaseItemDto(id = itemId, type = BaseItemKind.MOVIE, name = "A film"))
    private val pick = JellytipSpecial.TonightsPick("pick", 0, "Tonight's pick", itemId, "reason", "Tonight's pick", null)
    // A special that lands above Continue Watching: the row deferral holds the page back while focus is on it
    private val top = JellytipSpecial.Top10("top", 0, "Top 10", "household", listOf(UUID(0, 2), UUID(0, 3), UUID(0, 4)))
    private val live = JellytipSpecialsPage(listOf(pick, top), mapOf(itemId to item))

    private fun keys(page: JellytipSpecialsPage?, stagePickId: String?) =
        jellytipHomeEntries(listOf(cw, films), page?.specials.orEmpty(), leadingRows = 0, stagePickId = stagePickId).map { it.key }

    @Test
    fun lateStageIsNotHeldBackByTheRowDeferral() {
        // Before: no specials yet, first focus on Continue Watching (entry 0)
        val shown: JellytipSpecialsPage? = null
        val before = keys(shown, null)
        val focused = before.first()
        // The page arrives; its rows would move the focused row, so Home keeps showing the old rows...
        val stage = jellytipStagePick(live, shown)
        val candidate = keys(live, stage?.key)
        assertTrue("the row deferral holds the page back", HomeRefreshPolicy.focusWouldMove(true, focused, before, candidate))
        // ...but the stage is read from the new answer at once
        assertEquals("pick", stage?.key)
        // and with the old rows the focused row is still entry 0 (stage active, Up from it reaches Play)
        assertEquals(0, keys(shown, stage?.key).indexOf(focused))
    }

    @Test
    fun pickAloneMovesNothing() {
        // Only the pick: it goes to the stage, so the late page applies at once (no row inserted above the focused one)
        val onlyPick = JellytipSpecialsPage(listOf(pick), mapOf(itemId to item))
        val before = keys(null, null)
        val stage = jellytipStagePick(onlyPick, null)
        assertFalse(HomeRefreshPolicy.focusWouldMove(true, before.first(), before, keys(onlyPick, stage?.key)))
        // Without the stage it would be a row on top, held back (the base behaviour for a late pick row)
        assertTrue(HomeRefreshPolicy.focusWouldMove(true, before.first(), before, keys(onlyPick, null)))
    }

    @Test
    fun staleCacheAfterRolloverTodaysPickAtOnce() {
        // Yesterday's cached answer is on screen; today's arrives late with new rows that would move the focused row
        val yItem = UUID(0, 9)
        val yesterday =
            JellytipSpecialsPage(
                listOf(JellytipSpecial.TonightsPick("pick-y", 0, "Tonight's pick", yItem, "reason", "Tonight's pick", null)),
                mapOf(yItem to BaseItem(BaseItemDto(id = yItem, type = BaseItemKind.MOVIE, name = "Yesterday"))),
            )
        val shownStage = jellytipStagePick(yesterday, yesterday)
        val before = keys(yesterday, shownStage?.key)
        val stage = jellytipStagePick(live, yesterday)
        assertTrue("today's rows wait", HomeRefreshPolicy.focusWouldMove(true, before.first(), before, keys(live, stage?.key)))
        assertEquals("today's pick is on the stage at once", "pick", stage?.key)
        assertEquals("the focused row is still on top", 0, keys(yesterday, stage?.key).indexOf(before.first()))
    }

    @Test
    fun liveWithoutADrawablePickKeepsTheShownStage() {
        val shown = JellytipSpecialsPage(listOf(pick), mapOf(itemId to item))
        // Today's answer: no pick at all, or one whose item is not loaded (not drawable)
        val noPick = JellytipSpecialsPage(listOf(top), emptyMap())
        val undrawable = JellytipSpecialsPage(listOf(pick.copy(id = "pick-t", itemId = UUID(0, 7)), top), emptyMap())
        assertEquals("pick", jellytipStagePick(noPick, shown)?.key)
        assertEquals("pick", jellytipStagePick(undrawable, shown)?.key)
        // A drawable live pick wins
        assertEquals("pick", jellytipStagePick(live, null)?.key)
        assertEquals(null, jellytipStagePick(noPick, null))
    }
}
