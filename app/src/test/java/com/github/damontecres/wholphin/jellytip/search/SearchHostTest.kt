package com.github.damontecres.wholphin.jellytip.search

import android.os.Looper
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.askchat.JellytipAskChatViewModel
import com.github.damontecres.wholphin.jellytip.discover.JellytipDiscoverService
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvState
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvVodService
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsLibraryService
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.components.VoiceInputManager
import com.github.damontecres.wholphin.ui.nav.Destination
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.sdk.model.api.UserPolicy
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
    private var chatCode = 200

    /** What today's server answers: no sections. */
    private val body =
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
                    path.startsWith("v1/search?") -> if (down) null else 200 to body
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
    private val voice = mockk<VoiceInputManager>(relaxed = true) { every { isAvailable } returns false }
    private val discover = mockk<JellytipDiscoverService>(relaxed = true) { every { statuses } returns MutableStateFlow(emptyMap()) }
    private val rows =
        mockk<JellytipRowsService>(relaxed = true) {
            every { peek(any()) } returns null
            coEvery { load(any()) } returns null
        }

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
            mockk(relaxed = true) {
                every { peekOnNow() } returns emptyList()
            },
            mockk(relaxed = true),
            mockk<JellytipIptvVodService>(relaxed = true),
            library,
            rows,
            discover,
            mockk(relaxed = true),
        )
    }
    private var shown by mutableStateOf(true)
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
            SearchStage { if (shown) SearchHost(vm, chat, menus = {}) }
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
