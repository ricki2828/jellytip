package com.github.damontecres.wholphin.jellytip.person

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.person.PersonJson.credits
import com.github.damontecres.wholphin.jellytip.person.PersonJson.iptv
import com.github.damontecres.wholphin.jellytip.person.PersonJson.missing
import com.github.damontecres.wholphin.jellytip.person.PersonJson.new
import com.github.damontecres.wholphin.jellytip.person.PersonJson.old
import com.github.damontecres.wholphin.jellytip.search.focusedTag
import com.github.damontecres.wholphin.jellytip.search.press
import com.github.damontecres.wholphin.util.RowLoadingState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The remote on a person's page, with real keys. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class PersonRemoteTest {
    @get:Rule
    val compose = createComposeRule()

    private var credits by mutableStateOf(PersonCredits())
    private var requests by mutableStateOf(emptyMap<String, RequestState>())
    private var library by mutableStateOf(films("Glass Harbour", "Nine Lanterns", "The Orchard"))
    private val opened = mutableListOf<String>()

    private val onTv = listOf(iptv(1, "Salt"), iptv(2, "Low Tide"))
    private val gone = List(12) { missing(20 + it, "Storm Road $it") }
    private val full = new(onTv, missing = gone, total = 57).credits()

    private fun tv(n: Int) = "person-iptv-p1:m:$n"

    private fun card(n: Int) = "person-missing-film:discover:$n"

    @Before
    fun setUp() = beATv()

    private fun open(
        c: PersonCredits,
        movies: RowLoadingState = library,
        discover: List<DiscoverItem> = emptyList(),
    ): StateRestorationTester {
        credits = c
        library = movies
        val page = StateRestorationTester(compose)
        page.setContent { PersonStage(credits, library, requests, onOpenIptv = { opened += it.title }, onOpenMissing = { opened += it.title }, discovered = discover) }
        compose.waitForIdle()
        return page
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    @Test
    fun `Down from the last available row is the new row, Up comes back`() {
        open(full)
        compose.downTo(tv(1))
        assertEquals(card(20), compose.press(Key.DirectionDown))
        compose.onNodeWithText("Not available (the 12 best known of 57)").assertIsDisplayed()
        assertEquals("the end of the page", card(20), compose.press(Key.DirectionDown))
        assertEquals(tv(1), compose.press(Key.DirectionUp))
    }

    @Test
    fun `straight from the header when nothing is available`() {
        open(new(missing = gone).credits(), RowLoadingState.Success(emptyList()))
        compose.onAllNodesWithText(PersonWords.AVAILABLE).assertCountEquals(0)
        compose.downTo(card(20))
    }

    @Test
    fun `Back from a title lands on its card, in both rows`() {
        val page = open(full)
        compose.downTo(card(20))
        repeat(9) { compose.press(Key.DirectionRight) }
        assertEquals(card(29), compose.focusedTag())
        compose.press(Key.Enter)
        assertEquals(listOf("Storm Road 9"), opened)
        page.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(card(29), compose.focusedTag())
        compose.onNodeWithTag(card(29)).assertIsDisplayed()

        compose.press(Key.DirectionUp)
        assertTrue(compose.focusedTag(), compose.focusedTag().startsWith("person-iptv-"))
        val on = compose.focusedTag()
        compose.press(Key.Enter)
        page.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(on, compose.focusedTag())
    }

    @Test
    fun `a request changes the words on the card and nothing else`() {
        open(full)
        compose.downTo(card(20))
        compose.press(Key.DirectionRight)
        compose.onNodeWithTag(card(21)).assertContentDescriptionContains("Get it", substring = true)
        val at = bounds(card(21))
        for ((state, words) in listOf(RequestState("requested") to "Requested", RequestState("downloading", 40) to "Downloading 40%", RequestState("in_library") to "In library")) {
            compose.runOnIdle { requests = mapOf("movie:21" to state) }
            compose.waitForIdle()
            compose.onNodeWithTag(card(21)).assertContentDescriptionContains(words, substring = true)
            assertEquals(card(21), compose.focusedTag())
            assertEquals(at, bounds(card(21)))
        }
    }

    @Test
    fun `without the right to get titles OK does nothing and no button is there`() {
        open(new(onTv, missing = gone, canGet = false).credits())
        compose.downTo(card(20))
        assertEquals(card(20), compose.press(Key.Enter))
        assertEquals(emptyList<String>(), opened)
        compose.onAllNodesWithText("Get it", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun `the answer moves neither the focus nor what is on screen`() {
        val looking = new(onTv, missing = null, pending = true).credits()
        open(looking)
        compose.downTo(tv(1))
        val on = compose.press(Key.DirectionRight)
        assertEquals(tv(2), on)
        compose.onNodeWithTag("person-checking").assertExists()
        val before = listOf(tv(1), tv(2)).associateWith(::bounds)
        compose.runOnIdle { credits = new(listOf(iptv(3, "Kestrel")) + onTv, missing = gone).credits().after(looking) }
        compose.waitForIdle()
        assertEquals(on, compose.focusedTag())
        assertEquals(before, before.keys.associateWith(::bounds))
        compose.onNodeWithTag("person-checking").assertDoesNotExist()
        compose.downTo(card(20))
    }

    @Test
    fun `the answer leaves a focused Discover card where it is`() {
        val looking = new(onTv, missing = null, pending = true).credits()
        open(looking, discover = discovered("Winter Pier", "The Lamp Room", "Rock Island"))
        compose.downTo(tv(1))
        compose.press(Key.DirectionDown)

        fun focused() = compose.onNode(isFocused()).fetchSemanticsNode()
        val on = focused().id
        val at = focused().boundsInRoot
        val heading = compose.onNodeWithText("Discover").fetchSemanticsNode().boundsInRoot
        assertTrue("under Discover's heading: $at, $heading", at.top >= heading.top && at.top - heading.bottom < at.height)
        compose.runOnIdle { credits = new(onTv, missing = gone).credits().after(looking) }
        compose.waitForIdle()
        assertEquals(on, focused().id)
        assertEquals(at, focused().boundsInRoot)
        assertEquals("the new row is under it", card(20), compose.press(Key.DirectionDown))
    }

    @Test
    fun `the first answer moves nothing either`() {
        open(PersonCredits())
        val name = compose.onNodeWithText("Ana Storm").fetchSemanticsNode().boundsInRoot
        val movies = compose.onNodeWithText("Movies (3)").fetchSemanticsNode().boundsInRoot
        compose.onAllNodesWithText(PersonWords.AVAILABLE).assertCountEquals(0)
        compose.runOnIdle { credits = full }
        compose.waitForIdle()
        compose.onNodeWithText(PersonWords.AVAILABLE).assertExists()
        assertEquals(name, compose.onNodeWithText("Ana Storm").fetchSemanticsNode().boundsInRoot)
        assertEquals(movies, compose.onNodeWithText("Movies (3)").fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun `nothing is called not available until the library rows are there`() {
        for (c in listOf(new(onTv, missing = gone, total = 57), new(onTv, missing = null, pending = true)).map { it.credits() }) {
            assertEquals("loaded", true, PersonWords.show(c, listOf(films("Salt"), films())))
            for (row in listOf(RowLoadingState.Pending, RowLoadingState.Loading, RowLoadingState.Error("made up"))) {
                assertEquals("$row", false, PersonWords.show(c, listOf(films("Salt"), row)))
            }
        }
        open(full, RowLoadingState.Loading)
        // (under the header's button is the second card)
        compose.downTo(tv(2))
        assertEquals("the last row", tv(2), compose.press(Key.DirectionDown))
        compose.runOnIdle { library = films("Glass Harbour") }
        compose.waitForIdle()
        assertEquals(tv(2), compose.focusedTag())
        compose.downTo(card(20))
        compose.runOnIdle { library = RowLoadingState.Error("made up") }
        compose.waitForIdle()
        compose.onNodeWithTag(card(20)).assertDoesNotExist()
    }

    @Test
    fun `an older server's page has none of it`() {
        open(old(iptv(1, "Salt"), pending = true).credits())
        compose.downTo(tv(1))
        compose.onAllNodesWithText(PersonWords.AVAILABLE).assertCountEquals(0)
        compose.onNodeWithTag("person-checking").assertDoesNotExist()
        assertEquals("the last row", tv(1), compose.press(Key.DirectionDown))
    }
}
