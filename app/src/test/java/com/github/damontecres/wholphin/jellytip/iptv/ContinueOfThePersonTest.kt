package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.JellytipApi
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/** The IPTV Continue Watching and Next Up on Home are those of the person signed in, never the last person's. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ContinueOfThePersonTest {
    private val store = JellytipIptvResumeStore

    /** The signed-in person; the store is one for the whole app, so each test has its own people. */
    @Volatile
    private var signedIn = ""
    private val run = System.nanoTime()
    private val anna = "anna-$run"
    private val ben = "ben-$run"

    /** New titles in each test too: a list left by the test before must not pass for this one's. */
    private val harbour = "Night Harbour $run"
    private val lighthouse = "Paper Lighthouse $run"

    /** What the server answers each person: a film's title, or null = refused. */
    private val films = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val asked = AtomicInteger()

    /** Holds a person's Continue Watching answer back until completed. */
    private val held = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val answered = AtomicInteger()

    private fun item(title: String) = """{"kind":"movie","id":"p1:m:${title.hashCode()}","title":"$title","pos":1200,"dur":6000,"at":1800000000}"""

    @Before
    fun setUp() {
        val api = mockk<JellytipApi>(relaxed = true)
        every { api.currentUserKey() } answers { signedIn }
        coEvery { api.companionBase() } returns "https://api.example"
        coEvery { api.userCall(any(), any(), any(), any(), any()) } coAnswers {
            val path = firstArg<String>()
            val who = signedIn
            asked.incrementAndGet()
            if (path.startsWith("v1/me/continue")) held[who]?.await()
            val film = films[who]
            answered.incrementAndGet()
            when {
                film == null -> 403 to """{"code":"disabled"}"""
                path.startsWith("v1/me/next") -> 200 to """{"items":[${item("$film 2")}],"seriesNext":{"$SERIES":{"source":"iptv","id":"$film","season":1,"episode":2,"inProgress":false}}}"""
                else -> 200 to """{"items":[${item(film)}]}"""
            }
        }
        mockkObject(JellytipApi.Companion)
        every { JellytipApi.shared } returns api
    }

    @After
    fun tearDown() {
        held.values.forEach { it.complete(Unit) }
        unmockkObject(JellytipApi.Companion)
    }

    private fun until(
        what: String,
        ok: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + 5_000
        while (!ok() && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue("$what: ${shown()}", ok())
    }

    private fun shown() = store.continueItems.value.map { it.title } + store.nextItems.value.map { it.title } + store.seriesNext.value.values.map { it.id }

    private fun of(film: String) = listOf(film, "$film 2", film)

    /** Anna's Home, with her lists. */
    private fun annaAtHome() {
        films[anna] = harbour
        signedIn = anna
        store.refresh(force = true)
        until("Anna's lists") { shown() == of(harbour) }
    }

    /** Home says "Nothing in progress" only once the list has answered for this person. */
    @Test
    fun `the list is known only once it has answered for this person`() {
        annaAtHome()
        assertTrue(store.known.value)
        val wait = CompletableDeferred<Unit>()
        held[ben] = wait
        signedIn = ben
        store.refresh()
        assertFalse(store.known.value)
        wait.complete(Unit)
        until("Ben has no internet TV") { store.known.value }
    }

    @Test
    fun `a person without IPTV sees nothing of the last person`() {
        annaAtHome()
        val before = answered.get()
        signedIn = ben
        store.refresh()
        until("asked for Ben") { answered.get() >= before + 2 }
        Thread.sleep(100)
        assertEquals(emptyList<String?>(), shown())
    }

    @Test
    fun `the next person's own lists come at once, also right after the last person's`() {
        annaAtHome()
        films[ben] = lighthouse
        signedIn = ben
        store.refresh()
        until("Ben's lists") { shown() == of(lighthouse) }
    }

    @Test
    fun `an answer for the last person that comes late is dropped`() {
        films[anna] = harbour
        films[ben] = lighthouse
        val late = CompletableDeferred<Unit>()
        held[anna] = late
        signedIn = anna
        store.refresh(force = true)
        until("asked for Anna") { asked.get() >= 1 }
        signedIn = ben
        store.refresh(force = true)
        until("Ben's lists") { shown() == of(lighthouse) }
        val before = answered.get()
        late.complete(Unit)
        until("Anna's answer is in") { answered.get() > before }
        Thread.sleep(200)
        assertEquals(of(lighthouse), shown())
    }

    @Test
    fun `a failed answer keeps the person's own lists`() {
        annaAtHome()
        films.remove(anna)
        val before = answered.get()
        store.refresh(force = true)
        until("asked again") { answered.get() >= before + 2 }
        Thread.sleep(100)
        assertEquals(of(harbour), shown())
    }

    /** Home draws as soon as the person is published: the last person's lists must be gone by then. */
    @Test
    fun `the lists change hands before the new person is published`() {
        val text = File("src/main/java/com/github/damontecres/wholphin/data/ServerRepository.kt").readText()
        val token = text.indexOf("apiClient.update(baseUrl = server.url, accessToken = user.accessToken)")
        val hand = text.indexOf("JellytipIptvResumeStore.personChanged()")
        val published = text.indexOf("_current.value = currentUser")
        assertTrue("token $token, lists $hand, published $published", token in 0 until hand && hand < published)
    }

    private companion object {
        const val SERIES = "0123456789abcdef0123456789abcdef"
    }
}
