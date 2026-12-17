package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.search.RecoveryRow
import com.github.damontecres.wholphin.jellytip.search.SearchHeaderRow
import com.github.damontecres.wholphin.jellytip.search.SearchParse
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Phase 1b Screen C Roborazzi shots (spec-1b.md §4.4):
 * - "funny games" recovery with DE language badge and NO subtitle claims; first focus on non-EN IPTV (not Get it)
 * - discover-only recovery: first focus on Ask Chat, NEVER on Get it
 * - "xyzzy nonexistent movie 1999" exit: focusable Ask Chat + Clear (0 dead ends)
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SearchRecoveryShotTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private val captured: JSONObject by lazy {
        JSONObject(javaClass.classLoader!!.getResourceAsStream("jellytip/phase1b-server-captured.json")!!.bufferedReader().readText())
    }

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalInspectionMode provides true,
            LocalInputModeManager provides keyboardMode,
        ) {
            MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
                Surface(Modifier.fillMaxSize()) { content() }
            }
        }
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun renderRecovery(
        name: String,
        query: String,
        fixtureKey: String,
        asserts: () -> Unit,
    ) {
        val answer = SearchParse.answer(captured.getJSONObject(fixtureKey).toString())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxSize().padding(start = 96.dp, top = JellytipLayout.PageTop, end = 48.dp),
                    ) {
                        SearchHeaderRow(
                            query = query,
                            searching = false,
                            voice = null,
                            onSpeech = {},
                            onQueryChange = {},
                            onSubmit = {},
                            readOnly = true,
                            boxModifier = Modifier,
                            onChat = {},
                        )
                        RecoveryRow(
                            query = query,
                            answer = answer,
                            onOpenIptv = {},
                            onAskChat = {},
                            onPickNearMiss = {},
                            onOpenDiscover = {},
                            onClear = {},
                        )
                    }
                }
            }
        }
        advance(600)
        compose.onAllNodes(hasTestTag("recovery-card")).onFirst().requestFocus()
        advance(300)
        asserts()
        compose.onRoot().captureRoboImage(out(name))
    }

    @Test
    fun screenCFunnyGamesDeBadgeAndNoSubtitleClaims() {
        renderRecovery("search-1b-recovery-funny-games", "funny games", "search_funny_games_admin") {
            assertTrue(compose.onAllNodes(hasText("DE"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodes(hasText("German original", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertEquals(0, compose.onAllNodes(hasText("subtitle", substring = true, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().size)
            val focusedKeys = compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
            assertTrue("first focus must be non-EN IPTV, got $focusedKeys", focusedKeys.any { it.startsWith("recovery:iptv:") })
            assertFalse("first focus must never be Get it", focusedKeys.any { it.startsWith("recovery:getit:") })
        }
    }

    @Test
    fun discoverOnlyFirstFocusIsNeverGetIt() {
        renderRecovery("search-1b-recovery-discover-only", "Marty Supreme", "search_discover_only_admin") {
            val focusedKeys = compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
            assertTrue("first focus must be Ask Chat, got $focusedKeys", "recovery:ask" in focusedKeys)
            assertFalse("first focus must never be Get it", focusedKeys.any { it.startsWith("recovery:getit:") })
        }
    }

    @Test
    fun xyzzyZeroResultsHasFocusableAskChatAndClearExit() {
        renderRecovery("search-1b-recovery-xyzzy", "xyzzy nonexistent movie 1999", "search_xyzzy") {
            assertEquals(2, compose.onAllNodes(hasTestTag("recovery-card")).fetchSemanticsNodes().size)
            assertTrue(compose.onAllNodes(hasText("Clear"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            val focusedKeys = compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.StateDescription) }
            assertTrue("first focus must be Ask Chat, got $focusedKeys", "recovery:ask" in focusedKeys)
        }
    }
}
