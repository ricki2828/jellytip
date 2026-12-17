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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.search.RecoveryRow
import com.github.damontecres.wholphin.jellytip.search.SearchAnswer
import com.github.damontecres.wholphin.jellytip.search.SearchHeaderRow
import com.github.damontecres.wholphin.jellytip.search.SearchNearMiss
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

    private fun pressKey(key: Key) {
        compose.onRoot().performKeyInput {
            keyDown(key)
            keyUp(key)
        }
        advance(300)
    }

    private fun focusedTags(): List<String> =
        compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }

    private val anyRecoveryCard =
        SemanticsMatcher("recovery-card") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("recovery:") == true }

    private fun renderRecovery(
        name: String?,
        query: String,
        answer: SearchAnswer,
        asserts: () -> Unit,
    ) {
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
        // Enter RecoveryRow via real D-pad Down from the Chat chip (right of the 480 dp search box)
        compose.onNode(hasTestTag("search-chat")).requestFocus()
        advance(200)
        pressKey(Key.DirectionDown)
        asserts()
        if (name != null) {
            compose.onRoot().captureRoboImage(out(name))
        }
    }

    private fun renderRecovery(
        name: String,
        query: String,
        fixtureKey: String,
        asserts: () -> Unit,
    ) = renderRecovery(name, query, SearchParse.answer(captured.getJSONObject(fixtureKey).toString()), asserts)

    @Test
    fun screenCFunnyGamesDeBadgeAndNoSubtitleClaims() {
        renderRecovery("search-1b-recovery-funny-games", "funny games", "search_funny_games_admin") {
            assertTrue(compose.onAllNodes(hasText("DE"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodes(hasText("German original", substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertEquals(0, compose.onAllNodes(hasText("subtitle", substring = true, ignoreCase = true), useUnmergedTree = true).fetchSemanticsNodes().size)
            val focusedKeys = focusedTags()
            assertTrue("D-pad Down from Chat chip must land on non-EN IPTV, got $focusedKeys", focusedKeys.any { it.startsWith("recovery:iptv:") })
            assertFalse("first focus must never be Get it", focusedKeys.any { it.startsWith("recovery:getit:") })
        }
    }

    @Test
    fun discoverOnlyFirstFocusIsNeverGetIt() {
        renderRecovery("search-1b-recovery-discover-only", "Marty Supreme", "search_discover_only_admin") {
            val focusedKeys = focusedTags()
            assertTrue("D-pad Down from Chat chip must land on Ask Chat, got $focusedKeys", "recovery:ask" in focusedKeys)
            assertFalse("first focus must never be Get it", focusedKeys.any { it.startsWith("recovery:getit:") })
        }
    }

    @Test
    fun dpadDownFromChatChipLandsOnAskChatAndSearchInputNeverOnGetIt() {
        // Admin answer with nearMiss + discover: AskChat (250 dp), NearMiss (230 dp), then Get it (250 dp) —
        // Get it sits geometrically under the Chat chip, so only enforced entry focus keeps D-pad Down off Get it.
        val base = SearchParse.answer(captured.getJSONObject("search_discover_only_admin").toString())
        val withNearMiss = base.copy(nearMiss = listOf(SearchNearMiss(title = "Marty", year = 1955, kind = "film")))
        renderRecovery(null, "Marty Supreme", withNearMiss) {
            val fromChat = focusedTags()
            assertTrue("D-pad Down from Chat chip must land on Ask Chat, got $fromChat", "recovery:ask" in fromChat)
            assertFalse("D-pad Down from Chat chip must never land on Get it, got $fromChat", fromChat.any { it.startsWith("recovery:getit:") })

            // Navigating Right inside RecoveryRow still reaches NearMiss and Get it normally
            pressKey(Key.DirectionRight)
            val onNear = focusedTags()
            assertTrue("Right from Ask Chat should reach NearMiss, got $onNear", onNear.any { it.startsWith("recovery:near:") })
            pressKey(Key.DirectionRight)
            val onGetIt = focusedTags()
            assertTrue("Right from NearMiss should reach Get it, got $onGetIt", onGetIt.any { it.startsWith("recovery:getit:") })

            // From the search input, D-pad Down must never land on Get it. Where it does land (chip row vs Ask Chat) is
            // checked on the TV: in this harness the read-only text field keeps DPAD_DOWN (lead, 17-Dec, review round 2).
            compose.onNode(hasTestTag("search-input")).requestFocus()
            advance(200)
            pressKey(Key.DirectionDown)
            val fromInput = focusedTags()
            assertFalse("D-pad Down from search-input must never land on Get it, got $fromInput", fromInput.any { it.startsWith("recovery:getit:") })
        }
    }

    @Test
    fun discoverRequestedObjectShowsRequestedNotGetIt() {
        renderRecovery(null, "Marty Supreme", SearchParse.answer(captured.getJSONObject("search_discover_requested_admin").toString())) {
            val focusedKeys = focusedTags()
            assertTrue("D-pad Down from Chat chip must land on Ask Chat, got $focusedKeys", "recovery:ask" in focusedKeys)
            assertTrue(compose.onAllNodes(hasText("Requested"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodes(hasText("Already requested"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertTrue(compose.onAllNodes(hasText("Downloading"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            assertEquals("requested titles must never show Get it", 0, compose.onAllNodes(hasText("Get it"), useUnmergedTree = true).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun xyzzyZeroResultsHasFocusableAskChatAndClearExit() {
        renderRecovery("search-1b-recovery-xyzzy", "xyzzy nonexistent movie 1999", "search_xyzzy") {
            assertEquals(2, compose.onAllNodes(anyRecoveryCard).fetchSemanticsNodes().size)
            assertTrue(compose.onAllNodes(hasText("Clear"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
            val focusedKeys = focusedTags()
            assertTrue("D-pad Down from Chat chip must land on Ask Chat, got $focusedKeys", "recovery:ask" in focusedKeys)
        }
    }
}
