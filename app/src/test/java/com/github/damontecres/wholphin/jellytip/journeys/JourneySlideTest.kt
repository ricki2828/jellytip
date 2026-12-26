package com.github.damontecres.wholphin.jellytip.journeys

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.services.NavigationManager
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.UUID

/** Home's journey slide, drawn: never the server's film, and another one after a long time away while Home stayed on screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JourneySlideTest {
    @get:Rule
    val compose = createComposeRule()

    @After
    fun tearDown() = unmockkObject(JellytipApi.Companion)

    @Test
    fun `the slide shows the film offered and another one after a long time away`() {
        val api = mockk<JellytipApi>(relaxed = true)
        every { api.currentUserKey() } returns "token"
        coEvery { api.companionBase() } returns "https://api.example"
        // The server's first unseen film is skipped here, so it is never the one offered
        val steps = (1..9).joinToString(",") { """{"n":$it,"tmdbId":$it,"title":"Film $it","source":"library","itemId":"ab$it","skipped":${it == 1}}""" }
        val sum = """"id":"cur:harbour","title":"Harbours","status":"active","done":0,"total":9,"nowIndex":0,"nowTitle":"Film 1""""
        coEvery { api.userCall("v1/journeys", any(), any(), any(), any()) } returns (200 to """{"active":"cur:harbour","journeys":[{$sum}],"rows":{"yours":["cur:harbour"]}}""")
        coEvery { api.userCall(match { it.startsWith("v1/journeys/") }, any(), any(), any(), any()) } returns (200 to """{$sum,"steps":[$steps]}""")
        val people = mockk<ServerRepository>(relaxed = true)
        every { people.currentUser } returns JellyfinUser(id = UUID(0, 5), name = null, serverId = UUID(0, 1), accessToken = null)
        mockkObject(JellytipApi.Companion)
        every { JellytipApi.shared } returns api
        val app = ApplicationProvider.getApplicationContext<Context>()
        val service = JellytipJourneysV1Service(api, app, JellytipJourneyOrderStore(app, people), mockk(relaxed = true), mockk(relaxed = true))
        val drawn = mutableListOf<String?>()
        service.picks.homeShown()
        compose.setContent { drawn += rememberJellytipJourneySlide(service)?.nowTitle }
        compose.waitUntil(5_000) { drawn.last() != null }
        val first = drawn.last()
        assertEquals(service.picks.of("cur:harbour")?.shown?.nowTitle, first)
        assertTrue("the server's own film was never shown", "Film 1" !in drawn)

        // The TV slept with Home on screen
        service.picks.homeLeft()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(31))
        service.picks.homeShown()
        compose.waitUntil(5_000) { drawn.last() != first }
        assertNotEquals(null, drawn.last())
        assertEquals(service.picks.of("cur:harbour")?.shown?.nowTitle, drawn.last())
    }

    /** The network is not up yet at app start: the slide comes once it is, asked for only while Home is showing. */
    @Test
    fun `the slide comes after failed requests, asked for only while Home is showing`() {
        val api = mockk<JellytipApi>(relaxed = true)
        every { api.currentUserKey() } returns "token"
        coEvery { api.companionBase() } returns "https://api.example"
        val sum = """"id":"cur:harbour","title":"Harbours","status":"active","done":0,"total":1,"nowIndex":0,"nowTitle":"Film 1""""
        val step = """{"n":1,"tmdbId":1,"title":"Film 1","source":"library","itemId":"ab1"}"""
        var lists = 0
        var details = 0
        var up = false
        coEvery { api.userCall("v1/journeys", any(), any(), any(), any()) } answers {
            lists++
            if (up && lists > 3) 200 to """{"active":"cur:harbour","journeys":[{$sum}],"rows":{"yours":["cur:harbour"]}}""" else null
        }
        coEvery { api.userCall(match { it.startsWith("v1/journeys/") }, any(), any(), any(), any()) } answers {
            details++
            if (details > 2) 200 to """{$sum,"steps":[$step]}""" else null
        }
        val people = mockk<ServerRepository>(relaxed = true)
        every { people.currentUser } returns JellyfinUser(id = UUID(0, 5), name = null, serverId = UUID(0, 1), accessToken = null)
        mockkObject(JellytipApi.Companion)
        every { JellytipApi.shared } returns api
        val app = ApplicationProvider.getApplicationContext<Context>()
        val service = JellytipJourneysV1Service(api, app, JellytipJourneyOrderStore(app, people), mockk(relaxed = true), mockk(relaxed = true))
        val home =
            object : LifecycleOwner {
                override val lifecycle = LifecycleRegistry.createUnsafe(this)
            }
        home.lifecycle.currentState = Lifecycle.State.RESUMED
        var drawn: String? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides home) { drawn = rememberJellytipJourneySlide(service)?.nowTitle }
        }

        fun pass(ms: Long) {
            compose.mainClock.advanceTimeBy(ms)
            compose.waitForIdle()
        }
        pass(1_000)
        assertEquals(1, lists)
        pass(2_000)
        assertEquals("again after 2 s", 2, lists)
        pass(2_000)
        assertEquals("the pauses grow", 2, lists)
        // Home is hidden: nothing is asked
        compose.runOnUiThread { home.lifecycle.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        pass(120_000)
        assertEquals(2, lists)
        up = true
        compose.runOnUiThread { home.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.waitForIdle()
        pass(1_000)
        assertEquals(3, lists)
        pass(3_000)
        assertEquals("the list is here, its steps are not yet", null, drawn)
        pass(10_000)
        assertEquals("Film 1", drawn)
        val asked = lists to details
        pass(120_000)
        assertEquals("not asked on and on", asked, lists to details)
    }

    /** The film on Home while its buttons have focus: it waits, unless it was seen; and then OK does nothing for a second. */
    @Test
    fun `the film does not change under focus, and one that was seen makes room without starting the next`() {
        val api = mockk<JellytipApi>(relaxed = true)
        every { api.currentUserKey() } returns "token"
        coEvery { api.companionBase() } returns "https://api.example"
        var seen = emptySet<Int>()
        var started: Int? = null
        val sum = """"id":"cur:harbour","title":"Harbours","status":"active","done":0,"total":9,"nowIndex":0,"nowTitle":"Film 1""""
        coEvery { api.userCall("v1/journeys", any(), any(), any(), any()) } returns (200 to """{"active":"cur:harbour","journeys":[{$sum}],"rows":{"yours":["cur:harbour"]}}""")
        coEvery { api.userCall(match { it.startsWith("v1/journeys/") }, any(), any(), any(), any()) } answers {
            val steps = (1..9).joinToString(",") { """{"n":$it,"tmdbId":$it,"title":"Film $it","source":"library","itemId":"${"%032x".format(it)}","seen":${it in seen},"resume":${it == started}}""" }
            200 to """{$sum,"steps":[$steps]}"""
        }
        val people = mockk<ServerRepository>(relaxed = true)
        every { people.currentUser } returns JellyfinUser(id = UUID(0, 5), name = null, serverId = UUID(0, 1), accessToken = null)
        mockkObject(JellytipApi.Companion)
        every { JellytipApi.shared } returns api
        val app = ApplicationProvider.getApplicationContext<Context>()
        val service = JellytipJourneysV1Service(api, app, JellytipJourneyOrderStore(app, people), mockk(relaxed = true), mockk(relaxed = true))
        val focused = mutableStateOf(true)
        var slide: JvSummary? = null
        compose.setContent { slide = rememberJellytipJourneySlide(service, held = focused.value) }
        compose.waitUntil(5_000) { slide != null }
        val first = slide!!.nowKey!!.removePrefix("tmdb:").toInt()

        // He started another film on the phone: that one is offered now
        started = if (first == 4) 5 else 4
        runBlocking { service.journey("cur:harbour") }
        compose.waitForIdle()
        assertEquals("tmdb:$started", service.picks.of("cur:harbour")?.key)
        assertEquals("not under his finger", "Film $first", slide?.nowTitle)
        compose.runOnIdle { focused.value = false }
        compose.waitForIdle()
        assertEquals("focus has left", "Film $started", slide?.nowTitle)

        // Focus is back, and the film shown is seen meanwhile
        compose.runOnIdle { focused.value = true }
        compose.waitForIdle()
        seen = setOf(started!!)
        started = null
        runBlocking { service.journey("cur:harbour") }
        compose.waitForIdle()
        assertTrue("at once", slide!!.nowKey!!.removePrefix("tmdb:").toInt() !in seen)
        val nav = mockk<NavigationManager>(relaxed = true)
        val scope = CoroutineScope(Dispatchers.Unconfined)
        playTonight(slide!!, scope, nav)
        verify(exactly = 0) { nav.navigateToChecked(any(), any()) }
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_100))
        playTonight(slide!!, scope, nav)
        verify(exactly = 1) { nav.navigateToChecked(any(), any()) }
    }
}
