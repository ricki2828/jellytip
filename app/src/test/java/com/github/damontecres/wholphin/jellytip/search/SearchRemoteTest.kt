package com.github.damontecres.wholphin.jellytip.search

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.github.damontecres.wholphin.jellytip.search.SearchJson.channelItem
import com.github.damontecres.wholphin.jellytip.search.SearchJson.collection
import com.github.damontecres.wholphin.jellytip.search.SearchJson.discover
import com.github.damontecres.wholphin.jellytip.search.SearchJson.grouped
import com.github.damontecres.wholphin.jellytip.search.SearchJson.library
import com.github.damontecres.wholphin.jellytip.search.SearchJson.person
import com.github.damontecres.wholphin.jellytip.search.SearchJson.programme
import com.github.damontecres.wholphin.jellytip.search.SearchJson.section
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The remote on the real Search page, with real keys. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SearchRemoteTest {
    @get:Rule
    val compose = createComposeRule()

    private var view by mutableStateOf(SearchView())
    private var opened = mutableListOf<String>()
    private var retries = 0
    private var asks = 0

    private val rights = SearchRights(limited = false, admin = true)
    private val box = "search-input"
    private val ready = section("ready", *Array(14) { library(100 + it, "Salt $it") })
    private val get = section("get", *Array(3) { discover(200 + it, "Road $it") })
    private val people = section("people", person(300, "Ana Salt"), person(301, "Bo Salt"))
    private val live = section("live", programme(1, "Salt Cup", -30), channelItem(9, "Harbour Sport 9"))
    private val more = section("more", collection(400, "Salt Trilogy"))

    private fun page(a: SearchAnswer) = SearchPages.toPage(a, "salt", rights)

    private fun results(
        p: SearchPage,
        failed: Boolean = false,
    ) = SearchView(text = "salt", run = RunState(words = "salt", shown = "salt", page = p, failed = failed))

    private val full by lazy { results(page(grouped("salt", ready, live, get, people, more, best = library(1, "Salt")))) }

    private fun open(
        v: SearchView,
        returnTo: String? = null,
    ) {
        view = v
        compose.setContent {
            SearchStage {
                SearchContent(
                    view,
                    SearchActions(
                        onText = { view = view.copy(text = it) },
                        onRetry = { retries++ },
                        onOpen = { _, from -> opened += from },
                        onPlay = { _, from -> opened += from },
                        onHelp = { asks++ },
                    ),
                    returnTo = returnTo,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun first(row: String) = SearchRows.of(view).first { it.key == "salt|$row" }.keys.first()

    @Test
    fun `Down from the box is the first result, and every row down to the last and back is reached`() {
        open(full)
        assertEquals(box, compose.focusedTag())
        val down = List(7) { compose.press(Key.DirectionDown) }
        assertEquals(listOf("salt|best/play", first("ready"), first("live"), first("get"), first("people"), first("more"), SearchRows.HELPER), down)
        assertEquals("the last row is the end", SearchRows.HELPER, compose.press(Key.DirectionDown))
        val up = List(7) { compose.press(Key.DirectionUp) }
        assertEquals(down.dropLast(1).reversed() + box, up)
        assertEquals("nothing above the box", box, compose.press(Key.DirectionUp))
    }

    @Test
    fun `every card of every row is reached with Right and left again`() {
        open(full)
        for (row in SearchRows.of(view)) {
            compose.press(Key.DirectionDown)
            val seen = mutableListOf(compose.focusedTag())
            repeat(row.keys.size - 1) { seen += compose.press(Key.DirectionRight) }
            assertEquals(row.keys, seen)
            assertEquals("Right on the last card stays", row.keys.last(), compose.press(Key.DirectionRight))
            repeat(row.keys.size - 1) { compose.press(Key.DirectionLeft) }
            assertEquals(row.keys.first(), compose.focusedTag())
        }
    }

    @Test
    fun `a held key stops at the ends`() {
        open(full)
        repeat(2) { compose.press(Key.DirectionDown) }
        val row = SearchRows.of(view)[1].keys
        val right = compose.hold(Key.DirectionRight)
        assertEquals(row.last(), right.last())
        assertTrue("$right", row.containsAll(right))
        val left = compose.hold(Key.DirectionLeft)
        assertEquals("not into the side menu", row.first(), left.last())
        assertEquals("a fresh Left is the side menu, as on every page", "rail", compose.press(Key.DirectionLeft))
        compose.press(Key.DirectionRight)
        assertEquals(SearchRows.HELPER, compose.hold(Key.DirectionDown).last())
        assertEquals(box, compose.hold(Key.DirectionUp).last())
    }

    @Test
    fun `more results move neither the focus nor what is on screen`() {
        val quick = results(page(grouped("salt", section("ready", *Array(3) { library(100 + it, "Salt $it") }), people)))
        open(quick)
        compose.press(Key.DirectionDown)
        val on = compose.press(Key.DirectionRight)
        val before = SearchRows.of(view).flatMap { it.keys } - SearchRows.HELPER
        val where = before.associateWith { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot }
        compose.runOnIdle { view = view.copy(run = view.run.copy(page = SearchPages.merge(quick.run.page!!, full.run.page!!))) }
        compose.waitForIdle()
        assertEquals(on, compose.focusedTag())
        assertEquals(where, before.associateWith { compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot })
        val rows = SearchRows.of(view).map { it.key }
        assertEquals("late groups go below", listOf("salt|ready", "salt|people", "salt|live", "salt|get", "salt|more", SearchRows.HELPER), rows)
        assertEquals("the new cards are reached", SearchRows.HELPER, compose.hold(Key.DirectionDown).last())
    }

    @Test
    fun `the helper row stays in sight when groups arrive above it`() {
        val quick = results(page(grouped("salt", people)))
        open(quick)
        repeat(2) { compose.press(Key.DirectionDown) }
        assertEquals(SearchRows.HELPER, compose.focusedTag())
        compose.runOnIdle { view = view.copy(run = view.run.copy(page = SearchPages.merge(quick.run.page!!, full.run.page!!))) }
        compose.waitForIdle()
        assertEquals(SearchRows.HELPER, compose.focusedTag())
        compose.onNodeWithTag(SearchRows.HELPER).assertIsDisplayed()
    }

    @Test
    fun `when the focused card goes, the focus goes to the box`() {
        open(full)
        repeat(4) { compose.press(Key.DirectionDown) }
        assertEquals(first("get"), compose.focusedTag())
        compose.runOnIdle { view = results(page(grouped("salt", people))) }
        compose.waitForIdle()
        assertEquals(box, compose.focusedTag())
    }

    /** Along the first row to its last card, Up to the box, Down: the first card, on screen, every time. */
    private fun farAlongUpAndDown(row: String) {
        val keys = SearchRows.of(view).first().keys
        assertEquals(row, SearchRows.of(view).first().key)
        repeat(2) {
            assertEquals(keys.first(), compose.press(Key.DirectionDown))
            repeat(keys.size - 1) { compose.press(Key.DirectionRight) }
            assertEquals(keys.last(), compose.focusedTag())
            assertEquals(box, compose.press(Key.DirectionUp))
        }
        assertEquals(keys.first(), compose.press(Key.DirectionDown))
        compose.onNodeWithTag(keys.first()).assertIsDisplayed()
        assertEquals(keys[1], compose.press(Key.DirectionRight))
    }

    @Test
    fun `Down from the box after leaving a far card - On now`() {
        val on = page(grouped("x", section("live", *Array(8) { programme(20 + it, "Salt Cup $it", -30) }))).groups.single().items
        open(SearchView(idle = SearchIdle(on, emptyList(), listOf("harbour"))))
        farAlongUpAndDown("idle|now")
    }

    @Test
    fun `Down from the box after leaving a far card - results`() {
        open(results(page(grouped("salt", ready, people))))
        farAlongUpAndDown("salt|ready")
    }

    @Test
    fun `Back from a title lands on the same card, however far along`() {
        val far = SearchRows.of(full).first { it.key == "salt|ready" }.keys[11]
        open(full, returnTo = far)
        assertEquals(far, compose.focusedTag())
        compose.press(Key.Enter)
        assertEquals(listOf(far), opened)
    }

    @Test
    fun `Back lands on a card in a row below the screen`() {
        val far = SearchRows.of(full).first { it.key == "salt|people" }.keys[1]
        open(full, returnTo = far)
        assertEquals(far, compose.focusedTag())
    }

    @Test
    fun `a card that is no longer there means the box`() {
        open(full, returnTo = "salt|ready/gone")
        assertEquals(box, compose.focusedTag())
    }

    @Test
    fun `Try again is between the box and the last results, and gives way to the first result`() {
        open(results(full.run.page!!, failed = true))
        compose.onNode(hasText(SearchWords.FAILED)).assertExists()
        compose.onNode(hasText("These are for", substring = true)).assertDoesNotExist()
        compose.runOnIdle { view = view.copy(text = "harbour", run = view.run.copy(words = "harbour")) }
        compose.waitForIdle()
        compose.onNode(hasText("These are for \"salt\".")).assertExists()
        assertEquals("search-retry", compose.press(Key.DirectionDown))
        assertEquals("salt|best/play", compose.press(Key.DirectionDown))
        assertEquals("search-retry", compose.press(Key.DirectionUp))
        assertEquals("search-retry", compose.press(Key.Enter))
        assertEquals(1, retries)
        compose.runOnIdle { view = full }
        compose.waitForIdle()
        assertEquals("salt|best/play", compose.focusedTag())
        assertEquals(box, compose.press(Key.DirectionUp))
    }

    @Test
    fun `Try again without any results leads back to the box`() {
        open(SearchView(text = "salt", run = RunState(words = "salt", failed = true)))
        assertEquals("search-retry", compose.press(Key.DirectionDown))
        assertEquals(SearchRows.HELPER, compose.press(Key.DirectionDown))
        compose.press(Key.DirectionUp)
        assertEquals(box, compose.press(Key.DirectionUp))
    }

    @Test
    fun `the keyboard opens on OK and closing it keeps the focus in the box`() {
        open(full)
        assertEquals(box, compose.press(Key.Enter))
        assertEquals("Enter on the keyboard", box, compose.press(Key.Enter))
        assertEquals("salt|best/play", compose.press(Key.DirectionDown))
    }

    @Test
    fun `clearing the words goes back to the box`() {
        open(full)
        assertEquals("search-clear", compose.press(Key.DirectionRight))
        assertEquals("the first result from there too", "salt|best/play", compose.press(Key.DirectionDown))
        compose.press(Key.DirectionUp)
        compose.press(Key.DirectionRight)
        assertEquals(box, compose.press(Key.Enter))
        assertEquals("", view.text)
    }

    @Test
    fun `the helper is asked on OK and stays where it is`() {
        open(full)
        compose.hold(Key.DirectionDown)
        assertEquals(0, asks)
        compose.press(Key.Enter)
        assertEquals(1, asks)
        val cards = List(8) { PageItem.Title(SearchParse.result(library(500 + it, "Harbour $it"))!!) }
        compose.runOnIdle { view = view.copy(help = SearchHelp(open = true, busy = true)) }
        compose.waitForIdle()
        compose.runOnIdle { view = view.copy(help = SearchHelp(open = true, reply = "Films by the sea", cards = cards)) }
        compose.waitForIdle()
        assertEquals(SearchRows.HELPER, compose.focusedTag())
        assertEquals("help-cards/${cards[0].key}", compose.press(Key.DirectionDown))
        assertEquals("the end", "help-cards/${cards[0].key}", compose.press(Key.DirectionDown))
        assertEquals(SearchRows.HELPER, compose.press(Key.DirectionUp))
    }

    @Test
    fun `a game that starts while it has the focus - Remind me becomes Watch, the focus stays`() {
        view = results(page(grouped("salt", section("live", programme(1, "Salt v Harbour", 60), programme(2, "Salt Cup", 90))))).copy(reminders = emptyList())
        val start = (SearchRows.of(view).first() as SearchRow.Cards).items.filterIsInstance<PageItem.Programme>().first().o.start
        var now by mutableStateOf(start - 3600)
        compose.setContent { SearchStage { SearchContent(view, SearchActions(), now = now) } }
        compose.waitForIdle()
        val on = compose.press(Key.DirectionDown)
        compose.onNodeWithTag(on).assertTextContains("Remind me")
        val where = compose.onNodeWithTag(on).fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { now = start }
        compose.waitForIdle()
        compose.onNodeWithTag(on).assertTextContains("Watch")
        assertEquals(on, compose.focusedTag())
        assertEquals(where, compose.onNodeWithTag(on).fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun `the empty box - on now, new to watch, recent`() {
        val fresh = List(6) { PageItem.Title(SearchParse.result(library(600 + it, "New $it"))!!) }
        val on = page(grouped("x", live)).groups.single().items.take(1)
        open(SearchView(idle = SearchIdle(on, fresh, listOf("salt road", "harbour"))))
        val rows = SearchRows.of(view)
        assertEquals(listOf("idle|now", "idle|new", "idle|recent"), rows.map { it.key })
        assertEquals(rows.map { it.keys.first() }, List(3) { compose.press(Key.DirectionDown) })
        assertEquals(rows.last().keys.first(), compose.press(Key.DirectionDown))
        assertEquals(box, compose.hold(Key.DirectionUp).last())
    }
}
