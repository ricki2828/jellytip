package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.JellytipApi
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `GET /v1/iptv/vod/<id>` while the IPTV provider is slow, down, refusing or without the title: from today's server (502, no
 * place) and from the one that answers with what it knows (`info`).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IptvDetailAnswerTest {
    private val film = "p1:m:949"
    private val show = "p1:s:42"
    private val place = """{"position":3120,"duration":7800,"played":false}"""

    private fun filmBody(info: String = "") = """{"id":"$film","kind":"movie","title":"Night Harbour","year":1981,"progress":$place$info}"""

    private fun showBody(info: String = "") =
        """{"id":"$show","kind":"series","title":"Tidewater","progress":null,"seasons":[{"season":1,"episodes":[{"id":"p1:e:7","episode":1,"title":"One","progress":$place}]}]$info}"""

    private fun info(state: String) = ""","info":{"state":"$state","reason":"provider_down"}"""

    /** What the page gets, through the service. */
    private fun page(res: Pair<Int, String>?): IptvDetailAnswer =
        runBlocking {
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    coEvery { companionBase() } returns "https://x.example/api"
                    coEvery { userCall(any(), any(), any(), any(), any()) } returns res
                }
            JellytipIptvVodService(api).answer(film)
        }

    private fun trouble(res: Pair<Int, String>?) = page(res).also { assertNull(it.detail) }.trouble

    @Test
    fun `the page outlasts the 12 s the server may wait for a show it has never read`() =
        runBlocking {
            val asked = mutableListOf<Long>()
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    coEvery { companionBase() } returns "https://x.example/api"
                    coEvery { userCall(any(), any(), capture(asked), any(), any()) } returns null
                }
            JellytipIptvVodService(api).answer(show)
            assertTrue("waited ${asked.single()} ms", asked.single() >= 14_000L)
        }

    @Test
    fun `an answer is a page, as before`() {
        val a = page(200 to filmBody())
        assertEquals("Night Harbour", a.detail?.item?.title)
        assertNull(a.trouble)
    }

    @Test
    fun `a film the server knows without its provider is a page with its saved place`() {
        for (state in listOf("stale", "missing")) {
            val a = page(200 to filmBody(info(state)))
            assertEquals(3120.0, a.detail!!.item.progress!!.positionSecs, 0.0)
            assertNull(a.trouble)
        }
    }

    @Test
    fun `a show with an older episode list is a page with its episodes`() {
        val a = page(200 to showBody(info("stale")))
        assertEquals(listOf("p1:e:7"), a.detail!!.seasons.flatMap { s -> s.episodes.map { it.id } })
        assertNull(a.trouble)
    }

    @Test
    fun `each failure has its own sentence`() {
        assertEquals(IptvDetailTrouble.PROVIDER_DOWN, trouble(502 to """{"error":"timed out","code":"provider_error"}"""))
        assertEquals(IptvDetailTrouble.PROVIDER_AUTH, trouble(502 to """{"error":"refused","code":"provider_auth"}"""))
        assertEquals(IptvDetailTrouble.GONE, trouble(404 to """{"error":"no such item"}"""))
        assertEquals("nothing came in time", IptvDetailTrouble.NOT_LOADED, trouble(null))
        assertEquals("a tunnel's own error page", IptvDetailTrouble.NOT_LOADED, trouble(502 to "<html>"))
        assertEquals("cut off half way", IptvDetailTrouble.NOT_LOADED, trouble(200 to filmBody().take(60)))
        assertEquals("nothing in it", IptvDetailTrouble.NOT_LOADED, trouble(200 to "{}"))
    }

    @Test
    fun `Play reads the place from an answer without the provider, and from no other`() =
        runBlocking {
            suspend fun ask(
                id: String,
                episode: String?,
                res: Pair<Int, String>?,
            ) = IptvFilmStart.ask(id, episode) { res }
            for (state in listOf("stale", "missing")) assertEquals(IptvFilmStart.Place(3_120_000L), ask(film, null, 200 to filmBody(info(state))))
            assertEquals(IptvFilmStart.Place(3_120_000L), ask(show, "p1:e:7", 200 to showBody(info("stale"))))
            // Today's server: the place is not in the answer, so nothing starts at 0:00
            assertNull(ask(film, null, 502 to """{"error":"timed out","code":"provider_error"}"""))
            assertNull(ask(film, null, 200 to filmBody().take(60)))
        }
}
