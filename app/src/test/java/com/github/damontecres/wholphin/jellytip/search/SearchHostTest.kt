package com.github.damontecres.wholphin.jellytip.search

import android.os.Looper
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.askchat.JellytipAskChatViewModel
import com.github.damontecres.wholphin.jellytip.discover.JellytipDiscoverService
import com.github.damontecres.wholphin.jellytip.iptv.IptvChannel
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import com.github.damontecres.wholphin.jellytip.iptv.IptvPlayState
import com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodDetail
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodParse
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvService
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvState
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvVodService
import com.github.damontecres.wholphin.jellytip.iptv.JellytipReminders
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsLibraryService
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.components.VoiceInputManager
import com.github.damontecres.wholphin.ui.components.VoiceInputState
import com.github.damontecres.wholphin.ui.nav.Destination
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.sdk.model.api.UserPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The whole page on its real view models; only the network is made up. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SearchHostTest {
    @get:Rule
    val compose = createComposeRule()

    private val asked = mutableListOf<String>()
    private val chats = mutableListOf<String>()
    private var down = false
    private var body = ""
    private var chatCode = 200

    /** What today's server answers: no sections. */
    private val today =
        """{"q":"salt","parsed":{"text":"salt","filters":{}},"groups":[],"pending":[],
          "results":[{"kind":"film","source":"library","id":"${SearchJson.uuid(1)}","title":"Salt","year":1931,"tmdbId":1},
            {"kind":"film","source":"library","id":"${SearchJson.uuid(2)}","title":"Salt Nights","year":2012,"tmdbId":2},
            {"kind":"film","source":"discover","tmdbId":40,"title":"Salt Road","year":2020,"posterUrl":null,"requested":null}]}"""

    private val api =
        mockk<JellytipApi>(relaxed = true) {
            coEvery { userCall(any(), any(), any(), any(), any()) } answers {
                val path = firstArg<String>()
                asked += path
                when {
                    path.startsWith("v1/search/suggest") -> 200 to """{"recent":["harbour"],"suggested":["never shown"]}"""
                    path.startsWith("v1/search?") -> if (down) null else 200 to body.ifEmpty { today }
                    else -> 200 to "{}"
                }
            }
            coEvery { companionBase() } returns "http://localhost"
            coEvery { resolveUrl(any()) } answers { firstArg() }
            coEvery { postJson(any(), any(), any()) } answers {
                chats += firstArg<String>()
                val rev = JSONObject(secondArg<String>()).optInt("rev", 1)
                chatCode to
                    """{"v":1,"rev":$rev,"mode":"llm","reply":"Films by the sea","chips":[],"notes":[],"sources":["iptv"],
                      "cards":[{"source":"iptv","kind":"film","iptvId":"p1:m:77","title":"Harbour Lights","year":2018,"tmdbId":77}]}"""
            }
        }
    private val stack = mutableListOf<Destination>(Destination.Search())
    private val nav = mockk<NavigationManager>(relaxed = true) { every { backStack } returns stack }
    private val library = mockk<KidsLibraryService>(relaxed = true)
    private val voice = mockk<VoiceInputManager>(relaxed = true) {
        every { isAvailable } returns false
        every { state } returns MutableStateFlow(VoiceInputState.Idle)
    }
    private val discover = mockk<JellytipDiscoverService>(relaxed = true) { every { statuses } returns MutableStateFlow(emptyMap()) }
    private val rows =
        mockk<JellytipRowsService>(relaxed = true) {
            every { peek(any()) } returns null
            coEvery { load(any()) } returns null
        }

    private val vod = mockk<JellytipIptvVodService>(relaxed = true)

    // The app's own reminder store; only its server is made up
    private var onServer: List<IptvUpcoming> = emptyList()
    private val posted = mutableListOf<IptvUpcoming>()
    private val deleted = mutableListOf<String>()
    private var refuse = false
    private var listFails = false
    private val iptv =
        mockk<JellytipIptvService>(relaxed = true) {
            every { peekOnNow() } returns emptyList()
            every { user } returns MutableStateFlow<String?>("A")
            coEvery { reminders() } answers { if (listFails) null else 200 to onServer }
            coEvery { addFixtureReminder(any(), any()) } returns null
            coEvery { addReminder(any()) } answers {
                val u = firstArg<IptvUpcoming>()
                posted += u
                if (refuse) {
                    null
                } else {
                    onServer = onServer + u.copy(reminderId = "r${posted.size}")
                    "r${posted.size}"
                }
            }
            coEvery { deleteReminder(any()) } answers {
                deleted += firstArg<String>()
                onServer = onServer.filter { it.reminderId != firstArg<String>() }
                true
            }
        }
    private val reminders by lazy { JellytipReminders(iptv, mockk(relaxed = true) { every { state } returns MutableStateFlow<IptvPlayState>(IptvPlayState.Idle) }, nav) }

    private val chat by lazy {
        JellytipAskChatViewModel(
            mockk(relaxed = true),
            mockk(relaxed = true) {
                every { current } returns MutableStateFlow(null)
                every { currentUser } returns null
            },
            api,
            RuntimeEnvironment.getApplication(),
            voice,
            nav,
        )
    }
    private val vm by lazy {
        JellytipSearchViewModel(
            JellytipSearchService(api),
            voice,
            nav,
            iptv,
            mockk(relaxed = true),
            vod,
            library,
            rows,
            discover,
            mockk(relaxed = true),
            reminders,
        )
    }
    private var shown by mutableStateOf(true)
    private lateinit var menus: SearchMenus
    private val gameAt = System.currentTimeMillis() / 1000 + 3 * 3600
    private lateinit var back: OnBackPressedDispatcher

    private fun profile(kid: Boolean) =
        JellytipKids.set(
            mockk<UserPolicy>(relaxed = true) {
                every { maxParentalRating } returns if (kid) 7 else null
                every { blockedTags } returns emptyList()
                every { blockUnratedItems } returns emptyList()
            },
        )

    @Before
    fun person() {
        profile(kid = false)
        JellytipAdmin.set(true)
        JellytipIptvState.hasIptv.value = true
    }

    @After
    fun nobody() {
        JellytipKids.clear()
        JellytipAdmin.set(false)
        JellytipIptvState.hasIptv.value = null
    }

    private fun later(ms: Long) {
        repeat((ms / 50).toInt().coerceAtLeast(1)) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            compose.waitForIdle()
        }
    }

    private fun open() {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            SearchStage { if (shown) SearchHost(vm, chat, menus = { menus = it }) }
        }
        compose.runOnIdle { vm.shown("") }
        later(300)
    }

    private fun type(words: String) {
        compose.runOnIdle { vm.setText(words) }
        later(3_000)
    }

    @Test
    fun `nothing reaches the chat before OK on the helper`() {
        open()
        type("salt")
        compose.runOnIdle { vm.submit() }
        later(500)
        // words said while Search is held arrive through the chat's recognizer
        compose.runOnIdle { assertEquals(true, chat.voiceRoute?.invoke("salt road")) }
        later(3_000)
        assertEquals("salt road", vm.text.value)
        assertTrue("$asked", asked.any { it.contains("q=salt+road") && it.endsWith("submit=1") })
        assertEquals(emptyList<String>(), chats)
        assertTrue("$asked", asked.none { "find" in it || "ask" in it })

        assertEquals(SearchRows.HELPER, compose.hold(Key.DirectionDown).last())
        assertEquals(emptyList<String>(), chats)
        compose.press(Key.Enter)
        later(500)
        assertEquals(listOf("/v1/ask/chat"), chats)
        assertEquals("help-cards/film:iptv:p1:m:77", compose.press(Key.DirectionDown))
        compose.runOnIdle { back.onBackPressed() }
        later(300)
        assertEquals("Back closes the suggestions and returns to their row", SearchRows.HELPER, compose.focusedTag())
        compose.onNode(hasText("Harbour Lights")).assertDoesNotExist()
        assertEquals(1, chats.size)
    }

    @Test
    fun `a server without the chat says so and keeps the row`() {
        chatCode = 404
        open()
        type("salt")
        compose.hold(Key.DirectionDown)
        compose.press(Key.Enter)
        later(500)
        compose.onNode(hasText(SearchRows.HELP_OFF)).assertExists()
        assertEquals(SearchRows.HELPER, compose.focusedTag())
    }

    @Test
    fun `Back from a title is the same card, the same results, and no new search`() {
        open()
        type("salt")
        compose.press(Key.DirectionDown)
        val card = compose.press(Key.DirectionDown)
        assertEquals("salt|ready/film:library:${java.util.UUID.fromString("00000000-0000-0000-0000-000000000002")}", card)
        compose.press(Key.Enter)
        verify(exactly = 1) { nav.navigateTo(match { it is Destination.MediaItem }, any()) }
        val searches = asked.count { it.startsWith("v1/search?") }
        compose.runOnIdle { shown = false }
        later(300)
        compose.runOnIdle { shown = true }
        later(1_000)
        assertEquals(card, compose.focusedTag())
        assertEquals("salt", vm.text.value)
        assertEquals(searches, asked.count { it.startsWith("v1/search?") })
    }

    @Test
    fun `Play that was still being looked up does not start after the page was left or the words changed`() {
        coEvery { library.resumeMsOrNull(any()) } coAnswers {
            delay(1_000)
            0L
        }
        open()
        type("salt")
        compose.press(Key.DirectionDown)
        compose.press(Key.Enter)
        compose.onNode(hasText("Starting…")).assertExists()
        type("harbour")
        type("salt")
        compose.runOnIdle { vm.playBest(vm.run.state.value.page!!.best!!, "salt|best/play") }
        compose.runOnIdle { shown = false }
        later(3_000)
        verify(exactly = 0) { nav.navigateTo(any(), any()) }

        compose.runOnIdle { shown = true }
        later(500)
        compose.runOnIdle { vm.playBest(vm.run.state.value.page!!.best!!, "salt|best/play") }
        later(1_500)
        verify(exactly = 1) { nav.navigateTo(match { it is Destination.Playback }, any()) }
    }

    @Test
    fun `a server that does not answer says so, and Try again brings the results`() {
        open()
        down = true
        type("salt")
        compose.onNode(hasText(SearchWords.FAILED)).assertExists()
        down = false
        compose.press(Key.DirectionDown)
        compose.press(Key.Enter)
        later(3_000)
        compose.onNode(hasText(SearchWords.FAILED)).assertDoesNotExist()
        assertEquals("salt|best/play", compose.focusedTag())
    }

    // ---- On now after Back ----

    private fun on(
        n: Int,
        title: String,
    ): IptvOnNow {
        val at = System.currentTimeMillis() / 1000 - 600
        return SearchParse.live(JSONArray().put(SearchJson.programme(n, title, -10))) { it }.single().copy(start = at, stop = at + 7200)
    }

    private fun onNowCards() = vm.idle.value.onNow.map { (it as PageItem.Programme).o.title }

    /** Away and back, with [now] on by then. */
    private fun awayAndBack(now: List<IptvOnNow>) {
        coEvery { iptv.onNow(any()) } coAnswers {
            delay(700)
            now
        }
        compose.runOnIdle { shown = false }
        later(300)
        compose.runOnIdle { shown = true }
        later(2_000)
    }

    @Test
    fun `Back brings what is on now, and the focus stays on its card`() {
        every { iptv.peekOnNow() } returns null
        val old = List(8) { on(20 + it, "Old $it") }
        coEvery { iptv.onNow(any()) } returns old
        open()
        later(500)
        compose.press(Key.DirectionDown)
        repeat(3) { compose.press(Key.DirectionRight) }
        val card = compose.focusedTag()
        compose.press(Key.Enter)
        // still on, with two new ones before it
        awayAndBack(listOf(on(40, "New A"), on(41, "New B"), old[3], old[5]))
        assertEquals(listOf("New A", "New B", "Old 3", "Old 5"), onNowCards())
        assertEquals(card, compose.focusedTag())
        compose.onNodeWithTag(card).assertIsDisplayed()
        assertEquals("the new ones are beside it", "New B", compose.press(Key.DirectionLeft).let { k -> (vm.idle.value.onNow.first { k == "idle|now/${it.key}" } as PageItem.Programme).o.title })
        compose.press(Key.DirectionRight)
        // over by now: it keeps its place while he is on it
        awayAndBack(listOf(on(42, "New C"), on(43, "New D"), on(44, "New E")))
        assertEquals(listOf("New C", "New D", "Old 3", "New E"), onNowCards())
        assertEquals(card, compose.focusedTag())
        // no answer: what is there stays
        awayAndBack(emptyList())
        assertEquals(4, onNowCards().size)
        assertEquals(card, compose.focusedTag())
    }

    // ---- where Play starts ----

    private fun film(detail: suspend () -> IptvVodDetail?) {
        body = """{"q":"salt","canGet":false,"groups":[],"pending":[],"results":[],"sections":[],
          "best":{"kind":"film","source":"iptv","iptvId":"p1:m:9","title":"Salt","year":1931,"tmdbId":9}}"""
        coEvery { vod.detail("p1:m:9") } coAnswers { detail() }
        open()
        type("salt")
        compose.press(Key.DirectionDown)
        assertEquals("salt|best/play", compose.focusedTag())
        compose.press(Key.Enter)
    }

    private fun answer(progress: String) = IptvVodParse.detail("""{"id":"p1:m:9","kind":"movie","title":"Salt","progress":$progress}""", "http://localhost")

    @Test
    fun `an IPTV film starts where it was left`() {
        film { answer("""{"position":600,"duration":6000,"played":false}""") }
        later(500)
        verify(exactly = 1) { nav.navigateTo(match { it is Destination.JellytipIptvPlay && it.resumeMs == 600_000L }, any()) }
    }

    @Test
    fun `an IPTV film the server knows no position for starts at the beginning`() {
        film { answer("null") }
        later(500)
        verify(exactly = 1) { nav.navigateTo(match { it is Destination.JellytipIptvPlay && it.resumeMs == 0L }, any()) }
    }

    @Test
    fun `an IPTV film whose position is not known opens its page - failed`() {
        film { null }
        later(500)
        verify(exactly = 1) { nav.navigateTo(match { it is Destination.JellytipIptvDetails }, any()) }
        verify(exactly = 0) { nav.navigateTo(match { it is Destination.JellytipIptvPlay }, any()) }
    }

    @Test
    fun `an IPTV film whose position is not known opens its page - slow`() {
        film {
            delay(5_000)
            answer("""{"position":600,"duration":6000,"played":false}""")
        }
        later(8_000)
        verify(exactly = 1) { nav.navigateTo(match { it is Destination.JellytipIptvDetails }, any()) }
        verify(exactly = 0) { nav.navigateTo(match { it is Destination.JellytipIptvPlay }, any()) }
    }

    @Test
    fun `a sheet that opens stops a Play still being looked up`() {
        film {
            delay(1_000)
            answer("null")
        }
        compose.onNode(hasText("Starting…")).assertExists()
        compose.runOnIdle { menus.title = vm.run.state.value.page!!.best!!.r }
        later(3_000)
        verify(exactly = 0) { nav.navigateTo(any(), any()) }
    }

    // ---- hold OK on an IPTV film, then Play: the app's own tile menu ----

    private val realRead = IptvFilmStart.read

    @After
    fun realPlace() {
        IptvFilmStart.read = realRead
    }

    /** Search, hold OK on the film's card, OK on Play; [read] is the server's saved place. Returns where the app went. */
    private fun holdThenPlay(read: suspend () -> IptvFilmStart.Place?): List<Destination> {
        val asked = mutableListOf<String>()
        IptvFilmStart.read = { id, _ ->
            asked += id
            read()
        }
        val app = NavigationManager()
        app.backStack = mutableListOf(Destination.Search())
        val film = SearchJson.iptv(9, "Salt Nights")
        body = """{"q":"salt","canGet":false,"groups":[],"pending":[],"results":[],"best":null,"sections":[{"type":"ready","items":[$film]}]}"""
        // The page's real menus, not a stand-in
        compose.setContent { SearchStage { SearchHost(vm, chat) } }
        compose.runOnIdle { vm.shown("") }
        later(300)
        type("salt")
        val card = compose.press(Key.DirectionDown)
        assertTrue(card, card.startsWith("salt|ready/"))
        compose.onNodeWithTag(card).performKeyInput { pressKey(Key.Enter, pressDurationMillis = 1_200) }
        later(300)
        assertEquals("holding only opens the menu", listOf<Destination>(Destination.Search()), app.backStack.toList())
        // The menu's lines are off for the first second
        compose.mainClock.advanceTimeBy(1_500)
        later(100)
        val play = hasClickAction() and (hasText("Play") or hasAnyDescendant(hasText("Play")))
        compose.onAllNodes(play).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        // Longer than the wait for an answer
        later(IptvFilmStart.WAIT_MS + 1_500)
        assertEquals("the saved place is asked for once", listOf("p1:m:9"), asked)
        return app.backStack.drop(1)
    }

    @Test
    fun `hold OK, Play - the server's saved place reaches the player`() {
        val to = holdThenPlay { IptvFilmStart.Place(3_120_000L) }.single() as Destination.JellytipIptvPlay
        assertEquals("p1:m:9", to.vodId)
        assertEquals(3_120_000L, to.resumeMs)
    }

    @Test
    fun `hold OK, Play - no answer never starts the film, its page opens`() {
        val to = holdThenPlay { awaitCancellation() }.single() as Destination.JellytipIptvDetails
        assertEquals("p1:m:9", to.id)
    }

    @Test
    fun `hold OK, Play - an answer without the place never starts the film either`() {
        val to = holdThenPlay { null }.single() as Destination.JellytipIptvDetails
        assertEquals("p1:m:9", to.id)
    }

    // ---- Remind me ----

    private val game get() = "salt|live/programme:p1:4|$gameAt"

    private fun upcoming() {
        body = """{"q":"salt","groups":[],"pending":[],"results":[],"live":[{"title":"Salt v Harbour","start":$gameAt,"stop":${gameAt + 7200},
          "channel":{"id":"p1:4","name":"Harbour Sport 4"},"alternateChannels":[]}]}"""
        open()
        type("salt")
        compose.press(Key.DirectionDown)
        assertEquals(game, compose.focusedTag())
    }

    private fun says(t: String) = compose.onNodeWithTag(game).assertTextContains(t)

    private fun ok() {
        compose.press(Key.Enter)
        later(4_000)
        assertEquals(game, compose.focusedTag())
    }

    @Test
    fun `Remind me sets one reminder, OK again removes it`() {
        upcoming()
        says("Remind me")
        ok()
        says("Reminder on")
        assertEquals(listOf("p1:4:$gameAt"), posted.map { it.key })
        ok()
        says("Remind me")
        assertEquals(listOf("r1"), deleted)
        assertEquals(1, posted.size)
        verify(exactly = 0) { nav.navigateTo(any(), any()) }
    }

    @Test
    fun `a reminder set on another page is on here without a press, and OK removes that one`() {
        onServer = listOf(reminder("other", "Harbour at Salt", gameAt + 600))
        upcoming()
        says("Reminder on")
        ok()
        assertEquals(listOf("other"), deleted)
        assertEquals(0, posted.size)
        says("Remind me")
    }

    @Test
    fun `another game's reminder in the same airing is left alone`() {
        onServer = listOf(reminder("other", "Rivers at Peaks", gameAt + 3600))
        upcoming()
        says("Remind me")
        ok()
        assertEquals(emptyList<String>(), deleted)
        says("Reminder on")
        assertEquals(2, onServer.size)
    }

    @Test
    fun `refused - it says so and stays off`() {
        refuse = true
        upcoming()
        ok()
        says("Remind me")
        compose.onNode(hasText(RemindWords.REFUSED)).assertExists()
        later(8_000)
        compose.onNode(hasText(RemindWords.REFUSED)).assertDoesNotExist()
    }

    @Test
    fun `taken, but the list can't be read again - it isn't said to be on`() {
        upcoming()
        listFails = true
        ok()
        says("Remind me")
        compose.onNode(hasText(RemindWords.NOT_SURE)).assertExists()
    }

    @Test
    fun `a server without reminders shows no button`() {
        coEvery { iptv.reminders() } returns (404 to emptyList())
        upcoming()
        compose.onNode(hasText("Remind me")).assertDoesNotExist()
        compose.press(Key.Enter)
        assertEquals(0, posted.size)
        assertTrue("OK opens its sheet, as before", menus.upcoming != null)
    }

    private fun reminder(
        id: String,
        title: String,
        start: Long,
    ) = IptvUpcoming(
        key = "k$id",
        title = title,
        league = null,
        favourite = false,
        start = start,
        stop = start + 7200,
        kind = null,
        channel = IptvChannel("p1:4", "p1", 4, "Harbour Sport 4", null, "", null, 0, false),
        alternateChannels = emptyList(),
        recordable = false,
        recordingId = null,
        reminderId = id,
        fid = "f$id",
    )

    @Test
    fun `a kid gets no Get it, no helper and no wider search`() {
        profile(kid = true)
        assertEquals(KidsRules.Kids, JellytipKids.rulesFlow.value)
        open()
        type("salt")
        assertTrue("$asked", asked.none { "submit=1" in it || "types=live" in it })
        val rows = SearchRows.of(SearchView(run = vm.run.state.value, limited = true))
        assertEquals(listOf("salt|best", "salt|ready"), rows.map { it.key })
        compose.onNode(hasText(SearchWords.HELPER)).assertDoesNotExist()
        compose.onNode(hasText("Salt Road")).assertDoesNotExist()
        assertEquals(rows.last().keys.first(), compose.hold(Key.DirectionDown).last())
        assertEquals(emptyList<String>(), chats)
    }
}
