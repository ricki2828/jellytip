package com.github.damontecres.wholphin.jellytip.iptv

import androidx.datastore.core.DataStore
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.services.hilt.AppModule
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.jellyfin.sdk.api.client.ApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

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

    /** An answer of the server with `info`, taken from its own offline tests (provider unreachable). */
    private fun served(name: String) = javaClass.classLoader!!.getResource("jellytip/iteminfo-$name.json")!!.readText()

    /** What the page gets, through the service. */
    private fun page(
        res: Pair<Int, String>?,
        id: String = film,
    ): IptvDetailAnswer =
        runBlocking {
            val api =
                mockk<JellytipApi>(relaxed = true) {
                    coEvery { companionBase() } returns "https://x.example/api"
                    coEvery { userCall(any(), any(), any(), any(), any()) } returns res
                }
            JellytipIptvVodService(api).answer(id)
        }

    private fun trouble(
        res: Pair<Int, String>?,
        id: String = film,
    ) = page(res, id).also { assertNull(it.detail) }.trouble

    @Test
    fun `a provider that answered without the title is never called silent`() {
        val empty = 502 to """{"error":"the provider sent no episodes","code":"provider_empty"}"""
        assertEquals("Your IPTV provider has no episodes for this show right now.", trouble(empty, show)!!.text)
        assertEquals("Your IPTV provider didn't send this title.", trouble(empty, film)!!.text)
    }

    @Test
    fun `a code this app does not know says only that the title couldn't be loaded`() {
        assertEquals(IptvDetailTrouble.NOT_LOADED, trouble(502 to """{"error":"x","code":"provider_new"}""", show))
        assertTrue(IptvDetailTrouble.entries.none { "answering" in it.text })
    }

    /** The app's real client against a server that says nothing for 12 s, as for a show it has never read, and then why. */
    @Test
    fun `the page outlasts the 12 s the server may wait for a show it has never read`() =
        runBlocking {
            val server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
            val body = served("show-502")
            thread(isDaemon = true) {
                server.accept().use { s ->
                    val lines = s.getInputStream().bufferedReader()
                    while (!lines.readLine().isNullOrEmpty()) Unit
                    Thread.sleep(12_000)
                    s.getOutputStream().write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: ${body.toByteArray().size}\r\nConnection: close\r\n\r\n$body".toByteArray())
                    s.getOutputStream().flush()
                }
            }
            // The companion's address must be https: sent to the local server instead
            val client =
                AppModule.okHttpClient().newBuilder().addInterceptor { chain ->
                    val r = chain.request()
                    chain.proceed(r.newBuilder().url(r.url.newBuilder().scheme("http").host("127.0.0.1").port(server.localPort).build()).build())
                }.build()
            val prefs = mockk<DataStore<AppPreferences>> { every { data } returns flowOf(AppPreferences.getDefaultInstance()) }
            val jellyfin = mockk<ApiClient>(relaxed = true) { every { accessToken } returns "t" }
            val api = JellytipApi(client, prefs, jellyfin, mockk(relaxed = true))
            try {
                assertEquals(IptvDetailTrouble.PROVIDER_DOWN, JellytipIptvVodService(api).answer(show).trouble)
            } finally {
                server.close()
            }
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
    fun `the server's own answers without its provider carry the place, for the page and for Play`() =
        runBlocking {
            for (name in listOf("film-missing", "film-stale")) {
                val a = page(200 to served(name))
                assertEquals(name, 1234.0, a.detail!!.item.progress!!.positionSecs, 0.0)
                assertEquals(name, IptvFilmStart.Place(1_234_000L), IptvFilmStart.ask("aaaaaaa1:m:11", null) { 200 to served(name) })
            }
            assertEquals(3, page(200 to served("show-stale")).detail!!.seasons.single().episodes.size)
            assertEquals(IptvFilmStart.Place(777_000L), IptvFilmStart.ask("aaaaaaa1:s:21", "aaaaaaa1:e:102") { 200 to served("show-stale") })
        }

    @Test
    fun `a show with an older episode list is a page with its episodes`() {
        val a = page(200 to showBody(info("stale")))
        assertEquals(listOf("p1:e:7"), a.detail!!.seasons.flatMap { s -> s.episodes.map { it.id } })
        assertNull(a.trouble)
    }

    @Test
    fun `the words about the place are true for a title never started`() {
        assertEquals("Your IPTV provider didn't send this title. Any place you had is kept. Try again in a minute.", IptvDetailTrouble.PROVIDER_DOWN.text)
        assertTrue(IptvDetailTrouble.entries.none { "is saved" in it.text })
    }

    @Test
    fun `each failure has its own sentence`() {
        assertEquals(IptvDetailTrouble.PROVIDER_DOWN, trouble(502 to """{"error":"timed out","code":"provider_error"}"""))
        assertEquals(IptvDetailTrouble.PROVIDER_AUTH, trouble(502 to """{"error":"refused","code":"provider_auth"}"""))
        assertEquals(IptvDetailTrouble.GONE, trouble(404 to """{"error":"no such item"}"""))
        assertEquals("the server's own answer", IptvDetailTrouble.GONE, trouble(404 to served("gone")))
        assertEquals("the server's own answer", IptvDetailTrouble.PROVIDER_DOWN, trouble(502 to served("show-502")))
        assertEquals("a tunnel's 404 is not about the title", IptvDetailTrouble.NOT_LOADED, trouble(404 to "<html>Not found</html>"))
        assertEquals("nor is a missing login", IptvDetailTrouble.NOT_LOADED, trouble(404 to """{"error":"no IPTV login","code":"no_provider"}"""))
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
