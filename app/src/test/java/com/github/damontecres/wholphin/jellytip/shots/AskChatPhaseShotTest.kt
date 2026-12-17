package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.ask.AskParse
import com.github.damontecres.wholphin.jellytip.ask.ChipData
import com.github.damontecres.wholphin.jellytip.askchat.AskChat
import com.github.damontecres.wholphin.jellytip.askchat.AskChatActions
import com.github.damontecres.wholphin.jellytip.askchat.AskChatContent
import com.github.damontecres.wholphin.jellytip.askchat.AskChatUi
import com.github.damontecres.wholphin.jellytip.askchat.ChatCardKeyProperty
import com.github.damontecres.wholphin.jellytip.askchat.ChatResponse
import com.github.damontecres.wholphin.jellytip.askchat.ChatState
import com.github.damontecres.wholphin.jellytip.askchat.ChatTitle
import com.github.damontecres.wholphin.jellytip.askchat.Fetched
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.takahirom.roborazzi.captureRoboImage
import io.mockk.every
import io.mockk.mockk
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.operations.ImageApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.serializer.toUUID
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
 * Phase 1b Screen B Roborazzi shots & focus tests (spec-1b.md §4.4 & §8.1):
 * - States 1-4 of the fixed-height status line
 * - Focus index 3, inject reordered Phase 2 -> assert focused cardKey unchanged & new cards appended
 * - Safety beats focus -> focused card excluded by Phase-2 kids chip disappears & focus moves to neighbour
 */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class AskChatPhaseShotTest {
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

    private val photo by lazy {
        val b = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 300f, 450f, 0xFF5A2A3B.toInt(), 0xFF1D2B45.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 300f, 450f, p)
        b.asImage()
    }

    private val imageUrlService by lazy {
        val api = mockk<ApiClient>()
        every { api.baseUrl } returns "http://localhost"
        every { api.createUrl(any(), any(), any(), any()) } answers { callOriginal() }
        every { api.imageApi } returns ImageApi(api)
        ImageUrlService(api)
    }

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        val handler = AsyncImagePreviewHandler { _ -> photo }
        CompositionLocalProvider(
            LocalInspectionMode provides true,
            LocalAsyncImagePreviewHandler provides handler,
            LocalImageUrlService provides imageUrlService,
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

    private fun fetchedFor(cards: List<ChatTitle>): Fetched {
        val items =
            cards.filterIsInstance<ChatTitle.Library>().map { c ->
                BaseItem(
                    BaseItemDto(
                        id = c.id.toUUID(),
                        type = if (c.kind == "film") BaseItemKind.MOVIE else BaseItemKind.SERIES,
                        name = c.title,
                        productionYear = c.year,
                        officialRating = c.certification,
                        genres = listOf("Drama"),
                        runTimeTicks = (c.runtime ?: 120) * 600_000_000L,
                    ),
                )
            }
        return Fetched(AskChat.libraryIds(cards).joinToString(","), items, emptyList())
    }

    private fun uiOf(chat: ChatState) = AskChatUi(chat = chat, notice = false, fetched = fetchedFor(chat.cards))

    private fun shotState(
        name: String,
        ui: AskChatUi,
        expectStatus: String,
        after: () -> Unit = {},
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                    Box(Modifier.fillMaxSize().padding(start = 72.dp, end = 16.dp)) {
                        AskChatContent(
                            ui = ui,
                            actions = AskChatActions({}, {}, {}, {}, {}, {}, {}, null, { null }, micAvailable = true, justSearch = {}),
                        )
                    }
                }
            }
        }
        advance(600)
        assertTrue("$name: expected status containing '$expectStatus'", compose.onAllNodes(hasText(expectStatus, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        after()
        compose.onRoot().captureRoboImage(out(name))
    }

    @Test
    fun screenBState1PlainMatches() {
        val r1 = AskChat.parseResponse(captured.getJSONObject("askchat_phase1_preliminary").toString())!!
        val finalPlain = r1.copy(phase = "final", subRev = 1, refineToken = null)
        val s = AskChat.applyResponse(AskChat.submitText(ChatState(), "2026 films")!!.state, finalPlain)
        shotState("askchat-1b-state1-matches", uiOf(s), "Showing matches for \"2026 films\"")
    }

    @Test
    fun screenBState2RefiningWithPreliminaryCards() {
        val r1 = AskChat.parseResponse(captured.getJSONObject("askchat_phase1_preliminary").toString())!!
        val s1 = AskChat.applyResponse(AskChat.submitText(ChatState(), "2026 oscar contenders")!!.state, r1, nowMs = 0L)
        shotState("askchat-1b-state2-refining", uiOf(s1), "Showing matches · asking Chat to refine…")
    }

    @Test
    fun screenBState3RefinedByChatWithDiscoverAndBadges() {
        val r1 = AskChat.parseResponse(captured.getJSONObject("askchat_phase1_preliminary").toString())!!
        val r2 = AskChat.parseResponse(captured.getJSONObject("askchat_poll_final").toString())!!
        val s1 = AskChat.applyResponse(AskChat.submitText(ChatState(), "2026 oscar contenders")!!.state, r1, nowMs = 0L)
        val s2 = AskChat.applyResponse(s1, r2, gridFocused = false, nowMs = 1_000L)
        shotState("askchat-1b-state3-refined", uiOf(s2), "Refined by Chat") {
            assertEquals(
                "reply counts must appear once (on the left only)",
                1,
                compose.onAllNodes(hasText("4 Chat picks · 1 in library · 1 on IPTV · 2 to request"), useUnmergedTree = true).fetchSemanticsNodes().size,
            )
            assertEquals(
                "right header must just say 'Refined by Chat'",
                1,
                compose.onAllNodes(hasTestTag("chat-status-line") and hasText("Refined by Chat"), useUnmergedTree = true).fetchSemanticsNodes().size,
            )
            for (title in listOf("Anora", "Hamnet", "Marty Supreme", "Bugonia")) {
                assertTrue(
                    "card without artwork must display title '$title'",
                    compose.onAllNodes(hasText(title), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty(),
                )
            }
        }
    }

    @Test
    fun screenBState4SlowDegradedKeepsPhase1Cards() {
        val r1 = AskChat.parseResponse(captured.getJSONObject("askchat_phase1_preliminary").toString())!!
        val s1 = AskChat.applyResponse(AskChat.submitText(ChatState(), "2026 oscar contenders")!!.state, r1, nowMs = 0L)
        val sSlow = AskChat.finishRefineSlow(AskChat.markRefineSlow(s1, 1), 1)
        shotState("askchat-1b-state4-slow", uiOf(sSlow), "Chat is slow. These matches are from search.")
    }

    @Test
    fun focusIndex3AndInjectReorderedPhase2KeepsFocusedCardKeyAndAppendsNewCards() {
        val r1 = AskChat.parseResponse(captured.getJSONObject("askchat_phase1_preliminary").toString())!!
        val r2 = AskChat.parseResponse(captured.getJSONObject("askchat_poll_final").toString())!!
        val s1 = AskChat.applyResponse(AskChat.submitText(ChatState(), "2026 oscar contenders")!!.state, r1, nowMs = 0L)
        val focusedKey = AskChat.cardKey(s1.cards[3]) // index 3 = The Brutalist

        var gridFocusedFlag = false
        lateinit var setUi: (AskChatUi) -> Unit
        compose.mainClock.autoAdvance = false
        compose.setContent {
            var ui by remember { mutableStateOf(uiOf(s1)) }
            setUi = { ui = it }
            Tv {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                    Box(Modifier.fillMaxSize().padding(start = 72.dp, end = 16.dp)) {
                        AskChatContent(
                            ui = ui,
                            actions =
                                AskChatActions(
                                    setText = {},
                                    submit = {},
                                    tap = {},
                                    retry = {},
                                    dismissNotice = {},
                                    openLibrary = {},
                                    openTv = {},
                                    voice = null,
                                    lastOpened = { null },
                                    micAvailable = true,
                                    onGridFocusChanged = { gridFocusedFlag = it },
                                ),
                        )
                    }
                }
            }
        }
        advance(600)
        // Focus card index 3
        val targetMatcher = SemanticsMatcher("card:$focusedKey") { it.config.getOrNull(ChatCardKeyProperty) == focusedKey }
        compose.onNode(targetMatcher, useUnmergedTree = true).requestFocus()
        advance(300)
        assertTrue("grid must be focused", gridFocusedFlag)

        // Inject reordered Phase 2 while focused -> append-only preserves focused key & appends Discover cards
        val s2 = AskChat.applyResponse(s1, r2, gridFocused = gridFocusedFlag, nowMs = 1_500L)
        assertEquals(focusedKey, AskChat.cardKey(s2.cards[3]))
        assertEquals(s1.cards.size + s2.appendedCount, s2.cards.size)
        assertTrue(s2.appendedCount == 2)
        assertTrue(s2.appendOnlyCommit)
        compose.runOnIdle { setUi(uiOf(s2)) }
        advance(400)

        val focusedKeys = compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(ChatCardKeyProperty) }
        assertTrue("focused cardKey $focusedKey must stay focused, got $focusedKeys", focusedKey in focusedKeys)
        assertEquals("recomputed 9 picks reply must appear once on the left", 1, compose.onAllNodes(hasText("9 picks", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("must not echo disagreeing server count", 0, compose.onAllNodes(hasText("4 Chat picks", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals("right header must show Refined by Chat · +2 added", 1, compose.onAllNodes(hasTestTag("chat-status-line") and hasText("Refined by Chat · +2 added"), useUnmergedTree = true).fetchSemanticsNodes().size)

        // LazyVerticalGrid in 960x540 viewport fits 4 columns x 2 visible rows (~244 dp height), composing 8 of 9 cards at scroll 0:
        // index 7 (first appended Discover card) is already composed in row 1; index 8 (9th card) composes when scrolled into view.
        val firstAppendedKey = AskChat.cardKey(s2.cards[7])
        val firstAppendedMatcher = SemanticsMatcher("card:$firstAppendedKey") { it.config.getOrNull(ChatCardKeyProperty) == firstAppendedKey }
        assertEquals("first appended Discover card must be composed in row 1", 1, compose.onAllNodes(firstAppendedMatcher, useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onRoot().captureRoboImage(out("askchat-1b-append-only-focused"))

        // Scroll grid to the tail so appended cards are on screen, verify the 9th card renders, and record the scrolled PNG
        val lastAppendedKey = AskChat.cardKey(s2.cards.last())
        val lastAppendedMatcher = SemanticsMatcher("card:$lastAppendedKey") { it.config.getOrNull(ChatCardKeyProperty) == lastAppendedKey }
        compose.onNode(hasTestTag("chat-grid")).performScrollToIndex(s2.cards.lastIndex)
        advance(300)
        assertEquals("last appended Discover card must render when scrolled into view", 1, compose.onAllNodes(lastAppendedMatcher, useUnmergedTree = true).fetchSemanticsNodes().size)
        assertTrue("appended card title 'Bugonia' must be displayed", compose.onAllNodes(hasText("Bugonia"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        compose.onRoot().captureRoboImage(out("askchat-1b-append-only"))
    }

    @Test
    fun focusedCardExcludedByPhase2KidsChipDisappearsAndFocusMovesToNeighbour() {
        val safe1 = ChatTitle.Library("film", "00000000000000000000000000000004", "Paddington", 2014, "PG", 95)
        val adult2 = ChatTitle.Library("film", "00000000000000000000000000000007", "Sinners", 2025, "R", 137)
        val safe3 = ChatTitle.Library("film", "0000000000000000000000000000000b", "Wild Horse", 2019, "PG", 90)
        val kidsData = ChipData.Kids(listOf("G", "PG"), listOf("Family"))
        val kidsAsk = AskParse.chipFor(kidsData)
        val kidsChip =
            AskChat.parseChip(
                JSONObject()
                    .put("id", kidsAsk.id)
                    .put("label", kidsAsk.label)
                    .put("data", AskChat.chipDataToJson(kidsData))
                    .put("removable", true)
                    .put("protected", true),
            )!!
        val r1 =
            ChatResponse(
                rev = 1, mode = "fallback", reply = "Movies", chips = emptyList(),
                cards = listOf(safe1, adult2, safe3), notes = emptyList(), sources = listOf("library"),
                matched = 3, partial = false, phase = "preliminary", subRev = 0, refineToken = "0123456789abcdef",
            )
        val r2 =
            ChatResponse(
                rev = 1, mode = "llm", reply = "Family picks · PG or under", chips = listOf(kidsChip),
                cards = listOf(safe1, safe3), notes = emptyList(), sources = listOf("library"),
                matched = 2, partial = false, phase = "final", subRev = 1,
            )
        val s1 = AskChat.applyResponse(AskChat.submitText(ChatState(), "for my kids")!!.state, r1, nowMs = 0L)
        val adultKey = AskChat.cardKey(adult2)
        val neighbourKey = AskChat.cardKey(safe3)

        var gridFocusedFlag = false
        lateinit var setUi: (AskChatUi) -> Unit
        compose.mainClock.autoAdvance = false
        compose.setContent {
            var ui by remember { mutableStateOf(uiOf(s1)) }
            setUi = { ui = it }
            Tv {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                    Box(Modifier.fillMaxSize().padding(start = 72.dp, end = 16.dp)) {
                        AskChatContent(
                            ui = ui,
                            actions = AskChatActions({}, {}, {}, {}, {}, {}, {}, null, { null }, micAvailable = true, onGridFocusChanged = { gridFocusedFlag = it }),
                        )
                    }
                }
            }
        }
        advance(600)
        val adultMatcher = SemanticsMatcher("card:$adultKey") { it.config.getOrNull(ChatCardKeyProperty) == adultKey }
        compose.onNode(adultMatcher, useUnmergedTree = true).requestFocus()
        advance(300)
        assertTrue(gridFocusedFlag)

        val s2 = AskChat.applyResponse(s1, r2, gridFocused = gridFocusedFlag, nowMs = 900L)
        assertFalse("excluded adult card must disappear", s2.cards.any { AskChat.cardKey(it) == adultKey })
        assertEquals(neighbourKey, AskChat.focusFallbackKey(s1.cards, s2.cards, adultKey))
        compose.runOnIdle { setUi(uiOf(s2)) }
        advance(100)
        advance(300)

        assertEquals(0, compose.onAllNodes(adultMatcher, useUnmergedTree = true).fetchSemanticsNodes().size)
        val focusedKeys = compose.onAllNodes(isFocused()).fetchSemanticsNodes().mapNotNull { it.config.getOrNull(ChatCardKeyProperty) }
        assertTrue("focus must move to surviving neighbour $neighbourKey, got $focusedKeys", neighbourKey in focusedKeys)
    }
}
