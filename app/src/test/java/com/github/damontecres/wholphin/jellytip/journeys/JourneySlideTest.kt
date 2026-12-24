package com.github.damontecres.wholphin.jellytip.journeys

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.jellytip.JellytipApi
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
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
        val service = JellytipJourneysV1Service(api, app, JellytipJourneyOrderStore(app, people), mockk(relaxed = true))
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
}
