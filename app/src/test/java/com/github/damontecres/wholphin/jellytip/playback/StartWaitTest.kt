package com.github.damontecres.wholphin.jellytip.playback

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
import com.github.damontecres.wholphin.ui.nav.Destination
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** While a title's saved place is asked for: a sign after half a second, and nothing starts once the person did something else. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land")
class StartWaitTest {
    @get:Rule
    val rule = createComposeRule()

    private val realRead = IptvFilmStart.read
    private val answer = CompletableDeferred<IptvFilmStart.Place?>()
    private val went = mutableListOf<Destination>()
    private val sign = "Opening Night Harbour\u2026"

    private class Window : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
    }

    private val window = Window()
    private var page by mutableStateOf("Home")

    @Before
    fun setUp() {
        IptvFilmStart.read = { _, _ -> answer.await() }
        rule.mainClock.autoAdvance = false
        rule.setContent { CompositionLocalProvider(LocalWindowInfo provides window) { JellytipStartWait(top = { page }) } }
        rule.mainClock.advanceTimeBy(100)
        press()
    }

    @After
    fun tearDown() {
        IptvFilmStart.moved()
        IptvFilmStart.read = realRead
    }

    private fun press() = rule.runOnUiThread { IptvFilmStart.play("Night Harbour", "p1:m:949", go = { went += it }) }

    private fun later(ms: Long) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
        rule.mainClock.advanceTimeBy(ms)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun answered() {
        answer.complete(IptvFilmStart.Place(600_000L))
        later(100)
    }

    @Test
    fun `the sign shows after half a second and goes with the answer`() {
        later(400)
        rule.onNodeWithText(sign).assertDoesNotExist()
        later(300)
        rule.onNodeWithText(sign).assertIsDisplayed()
        answered()
        rule.onNodeWithText(sign).assertDoesNotExist()
        assertEquals(1, went.size)
    }

    @Test
    fun `nothing starts over a menu or trailer opened meanwhile`() {
        later(700)
        rule.runOnUiThread { window.isWindowFocused = false }
        later(100)
        rule.onNodeWithText(sign).assertDoesNotExist()
        rule.runOnUiThread { window.isWindowFocused = true }
        answered()
        assertEquals(emptyList<Destination>(), went)
    }

    @Test
    fun `nothing starts on a page left and opened again`() {
        rule.runOnUiThread { page = "Search" }
        later(100)
        rule.runOnUiThread { page = "Home" }
        later(100)
        answered()
        assertEquals(emptyList<Destination>(), went)
        // A new press there does
        press()
        later(100)
        assertEquals(1, went.size)
    }

    @Test
    fun `the menu's own closing does not end the wait it began`() {
        rule.runOnUiThread { window.isWindowFocused = false }
        later(100)
        press()
        rule.runOnUiThread { window.isWindowFocused = true }
        later(100)
        answered()
        assertEquals(1, went.size)
    }

    @Test
    fun `the app draws it over every page`() {
        val app = File("src/main/java/com/github/damontecres/wholphin/ui/nav/ApplicationContent.kt").readText()
        assertTrue(app, ".JellytipStartWait(top = { navigationManager.backStack.lastOrNull() }" in app)
    }
}
