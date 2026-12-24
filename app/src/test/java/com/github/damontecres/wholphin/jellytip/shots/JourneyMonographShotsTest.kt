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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.journeys.JourneyOrder
import com.github.damontecres.wholphin.jellytip.journeys.JourneyPick
import com.github.damontecres.wholphin.jellytip.journeys.JourneyV1Content
import com.github.damontecres.wholphin.jellytip.journeys.JourneysV1
import com.github.damontecres.wholphin.jellytip.journeys.JvAsk
import com.github.damontecres.wholphin.jellytip.journeys.JvAskState
import com.github.damontecres.wholphin.jellytip.journeys.JvJourney
import com.github.damontecres.wholphin.jellytip.journeys.JvJourneyState
import com.github.damontecres.wholphin.jellytip.journeys.JvLoad
import com.github.damontecres.wholphin.jellytip.journeys.JvMonoActions
import com.github.damontecres.wholphin.jellytip.journeys.JvSource
import com.github.damontecres.wholphin.jellytip.journeys.JvStep
import com.github.damontecres.wholphin.ui.theme.colors.Jellytip2030ThemeColors
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * System 2030 "Journeys Monograph" (slice 2, card D2): the frame on tonight's step, scrubbing to another tile, a held tile in
 * move mode, a gettable step's in-page detail. 8 steps: library / IPTV seen, library tonight, gettable, library, missing, IPTV,
 * missing. Synthetic art (a gradient per URL), TMDB-shaped URLs only. 960x540 dp, keyboard input mode, Obsidian 2030 scheme.
 */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JourneyMonographShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private val base = "https://api.example"

    private val heat by lazy {
        val fixture = JSONObject(javaClass.classLoader!!.getResourceAsStream("jellytip/journeys-v1-fixture.json")!!.bufferedReader().readText())
        JourneysV1.journey(fixture.getJSONObject("journey").toString(), base)!!.copy(pick = "tmdb:11524")
    }

    private fun tmdb(
        size: String,
        name: String,
    ) = "https://image.tmdb.org/t/p/$size/$name.jpg"

    /** The fixture journey, every step with art, plus an IPTV film and a second missing one: 8 steps. */
    private val road by lazy {
        val art = heat.steps.map { it.copy(backdrop = tmdb("w1280", "s${it.n}"), poster = tmdb("w342", "p${it.n}")) }
        val vice =
            JvStep(
                n = 7,
                tmdbId = 1489,
                title = "Miami Vice",
                year = 2006,
                runtimeMin = 132,
                rating = 6.1,
                why = "The city at night again, shot on video, all surface and nerve.",
                source = JvSource.IPTV,
                itemId = null,
                iptv = IptvVodItem(id = "v:p1:m:9007", kind = "movie", tmdbId = 1489, title = "Miami Vice", year = 2006, quality = listOf("hd"), poster = null, backdrop = null, overview = "", rating = 6.1, providerName = null, progress = null),
                seen = false,
                rewatch = false,
                // Passed over once (on the web): the Skipped mark
                skipped = true,
                poster = tmdb("w342", "p7"),
                backdrop = tmdb("w1280", "s7"),
            )
        val insider = vice.copy(n = 8, tmdbId = 9008, title = "The Insider", year = 1999, runtimeMin = 157, why = null, source = JvSource.MISSING, iptv = null, skipped = false)
        heat.copy(summary = heat.summary.copy(total = 8, playable = 5), steps = art + vice + insider)
    }

    private val noop = JvMonoActions(play = { _, _ -> }, get = { _, _ -> }, skip = { _, _ -> null }, action = { _, _ -> }, details = {}, saveOrder = {}, focused = {})

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private fun art(seed: Int) =
        run {
            val w = 480
            val h = 270
            val hue = (seed * 47) % 360
            val top = android.graphics.Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.55f, 0.32f))
            val bottom = android.graphics.Color.HSVToColor(floatArrayOf(((hue + 40) % 360).toFloat(), 0.65f, 0.7f))
            val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), top, bottom, Shader.TileMode.CLAMP)
            Canvas(b).drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            p.shader = null
            p.color = 0xFFF5E6C8.toInt()
            Canvas(b).drawCircle(w * 0.72f, h * 0.42f, h * 0.2f, p)
            b.asImage()
        }

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        val handler = AsyncImagePreviewHandler { request -> art(request.data.toString().hashCode() and 0xFFFF) }
        CompositionLocalProvider(
            LocalInspectionMode provides true,
            LocalAsyncImagePreviewHandler provides handler,
            LocalInputModeManager provides keyboardMode,
        ) {
            MaterialTheme(colorScheme = Jellytip2030ThemeColors.darkScheme) {
                Surface(Modifier.fillMaxSize()) {
                    // The nav rail's room, as the app draws the page
                    Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF08080A)).padding(start = 72.dp, end = 16.dp)) { content() }
                }
            }
        }
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun bounds(matcher: SemanticsMatcher) = compose.onAllNodes(matcher, useUnmergedTree = true).onFirst().getUnclippedBoundsInRoot()

    private fun count(matcher: SemanticsMatcher) = compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().size

    /** Inside the 960x540 safe area (48 / 912 / 27 / 513). */
    private fun inSafe(
        name: String,
        what: String,
        matcher: SemanticsMatcher,
    ) {
        val b = bounds(matcher)
        println("shot $name: $what left=${b.left.value} right=${b.right.value} top=${b.top.value} bottom=${b.bottom.value}")
        assertTrue("$name: $what left ${b.left.value} < 48", b.left.value >= 48f)
        assertTrue("$name: $what right ${b.right.value} > 912", b.right.value <= 912f)
        assertTrue("$name: $what top ${b.top.value} < 27", b.top.value >= 27f)
        assertTrue("$name: $what bottom ${b.bottom.value} > 513", b.bottom.value <= 513f)
    }

    private fun shot(
        name: String,
        steps: () -> Unit = {},
        measure: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        compose.mainClock.autoAdvance = false
        compose.setContent { Tv { content() } }
        advance(700)
        steps()
        advance(700)
        measure()
        compose.onRoot().captureRoboImage(out(name))
    }

    @Composable
    private fun Page(
        j: JvJourney = road,
        isAdmin: Boolean = true,
        moving: String? = null,
        panel: String? = null,
    ) = JourneyV1Content(
        state = JvJourneyState(load = JvLoad.Ok(j)),
        isAdmin = isAdmin,
        restoreKey = null,
        actions = noop,
        onRetry = {},
        movingAtStart = moving,
        panelAtStart = panel,
    )

    @Test
    fun frameOnTonight() {
        shot("tv2030-journey-frame", measure = {
            compose.onNode(hasTestTag("jv-btn-play")).assertIsFocused()
            // 8 steps, 2 missing: 6 tiles + "2 not available"; the 2 seen films sit at the back, so Thief is chapter 1 of 6 and tonight's
            assertEquals(1, count(hasText("CHAPTER 01 OF 06 · TONIGHT'S SELECTION")))
            assertEquals(1, count(hasText("Thief (1981)")))
            assertEquals(1, count(hasText("Play Step 1")))
            assertEquals(1, count(hasText("Journeys · The road to Heat")))
            assertEquals(1, count(hasText("2 of 8 seen · 3 ready to play")))
            assertEquals(1, count(hasTestTag("jv-mark-tonight")))
            assertEquals(2, count(hasTestTag("jv-mark-seen")))
            assertEquals(1, count(hasTestTag("jv-mark-get")))
            assertEquals(1, count(hasTestTag("jv-mark-skipped")))
            assertEquals(1, count(hasText("2 not available")))
            assertEquals("no phantom titles", 0, count(hasText("Collateral", substring = true)))
            assertEquals(0, count(hasText("The Insider", substring = true)))
            inSafe("frame", "frame", hasTestTag("jv-frame"))
            inSafe("frame", "strip", hasTestTag("jv-steps"))
            inSafe("frame", "header", hasTestTag("jv-header"))
            inSafe("frame", "Play", hasTestTag("jv-btn-play"))
            val f = bounds(hasTestTag("jv-frame"))
            println("shot frame: aspect ${(f.right - f.left).value / (f.bottom - f.top).value}")
        }) { Page() }
    }

    /** A 100-step journey with a long title, curated and active: the widest header the TV showed (41 of 100 seen). */
    private val longOne by lazy {
        val lib = road.steps.first { it.source == JvSource.LIBRARY }
        val steps = (1..100).map { i -> lib.copy(n = i, tmdbId = 20000 + i, title = "Film $i", seen = i <= 41, skipped = false) }
        road.copy(
            summary = road.summary.copy(title = "The 21st Century's 100 Greatest Films by BBC.", curated = true, status = "active", total = 100, playable = 100),
            steps = steps,
            pick = "tmdb:20042",
        )
    }

    /** The offered film can sit anywhere on a long path now: the page opens on it, its tile in view, and Play plays it. */
    @Test
    fun aFilmFarAlongThePathIsInView() {
        val played = mutableListOf<String>()
        val actions = JvMonoActions(play = { j, i -> played += j.steps[i].title }, get = { _, _ -> }, skip = { _, _ -> null }, action = { _, _ -> }, details = {}, saveOrder = {}, focused = {})
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv { JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(longOne.copy(pick = "tmdb:20080"))), isAdmin = false, restoreKey = null, actions = actions, onRetry = {}) }
        }
        advance(700)
        compose.onNode(hasTestTag("jv-btn-play")).assertIsFocused()
        assertEquals(1, count(hasText("Film 80 (1967)")))
        assertEquals(1, count(hasTestTag("jv-mark-tonight")))
        // The 39th unseen tile: number 39 of 100
        assertEquals(1, count(hasText("CHAPTER 39 OF 100 · TONIGHT'S SELECTION")))
        press(Key.DirectionDown)
        advance(300)
        compose.onNode(hasTestTag("jv-tile-79")).assertIsFocused()
        press(Key.DirectionUp)
        advance(300)
        press(Key.DirectionCenter)
        advance(300)
        assertEquals(listOf("Film 80"), played)
    }

    @Test
    fun longTileTitlesTakeTwoLines() {
        val long = listOf("The Philadelphia Story", "This Is Spinal Tap", "Harold and Maude")
        val j = road.copy(steps = road.steps.mapIndexed { i, s -> s.copy(title = long[i % long.size]) })
        shot("tv2030-journey-long-titles", measure = {
            inSafe("long titles", "strip", hasTestTag("jv-steps"))
            inSafe("long titles", "Play", hasTestTag("jv-btn-play"))
        }) { Page(j = j) }
    }

    @Test
    fun headerCountsKeepClearOfTheClock() {
        shot("tv2030-journey-header-long", measure = {
            assertEquals(1, count(hasText("41 of 100 seen", substring = true)))
            assertEquals(1, count(hasTestTag("jv-yours")))
            val c = bounds(hasTestTag("jv-counts"))
            val t = bounds(hasText("Journeys · The 21st", substring = true))
            println("shot header-long: counts ${c.left.value}..${c.right.value} title ${t.left.value}..${t.right.value}")
            // The clock (18 sp, right edge at 912) measured 840..912 dp on the TV (s2/tv/mono1.jpg): the counts end left of it
            assertTrue("counts right ${c.right.value} runs under the clock (840)", c.right.value <= 836f)
            assertTrue("title ${t.right.value} overlaps the counts ${c.left.value}", t.right.value <= c.left.value)
        }) { Page(j = longOne) }
    }

    @Test
    fun scrubToAnotherTile() {
        shot("tv2030-journey-scrub", steps = {
            // Focus alone moves the frame (no OK): Heat is chapter 3 (seen films are at the back)
            compose.onNode(hasTestTag("jv-tile-4")).requestFocus()
        }, measure = {
            compose.onNode(hasTestTag("jv-tile-4")).assertIsFocused()
            assertEquals(1, count(hasText("CHAPTER 03 OF 06")))
            assertEquals(1, count(hasText("Heat (1995)")))
            assertEquals(1, count(hasText("Play Step 3")))
            assertEquals(1, count(hasText("The destination.")))
        }) { Page() }
    }

    @Test
    fun moveMode() {
        val heatKey = JourneyOrder.keys(road.steps)[4]
        shot("tv2030-journey-move", steps = {
            compose.onNode(hasTestTag("jv-tile-4")).assertIsFocused()
            // Left moves the held tile one place earlier: Heat before Manhunter, chapter numbers follow
            press(Key.DirectionLeft)
        }, measure = {
            println("shot move: tiles left-to-right ${tileOrder()}")
            compose.onNode(hasTestTag("jv-tile-4")).assertIsFocused()
            assertEquals(1, count(hasTestTag("jv-held")))
            assertTrue("Heat moved before Manhunter", bounds(hasTestTag("jv-tile-4")).left < bounds(hasTestTag("jv-tile-3")).left)
            assertEquals(1, count(hasText("CHAPTER 02 OF 06")))
            assertEquals("the not-available line steps aside while moving", 0, count(hasTestTag("jv-not-available")))
        }) { Page(moving = heatKey) }
    }

    /** Tile tags sorted by their left edge (what the strip shows, in order). */
    private fun tileOrder() =
        (0 until road.steps.size)
            .filter { count(hasTestTag("jv-tile-$it")) > 0 }
            .sortedBy { bounds(hasTestTag("jv-tile-$it")).left.value }
            .map { road.steps[it].title }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput {
            keyDown(key)
            keyUp(key)
        }
        advance(300)
    }

    @Test
    fun moveThenOkSavesHisOrder() {
        val saved = mutableListOf<List<String>?>()
        val actions = JvMonoActions(play = { _, _ -> }, get = { _, _ -> }, skip = { _, _ -> null }, action = { _, _ -> }, details = {}, saveOrder = { saved += it }, focused = {})
        val keys = JourneyOrder.keys(road.steps)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(road)), isAdmin = true, restoreKey = null, actions = actions, onRetry = {}, movingAtStart = keys[4])
            }
        }
        advance(700)
        compose.onNode(hasTestTag("jv-tile-4")).assertIsFocused()
        press(Key.DirectionLeft)
        press(Key.DirectionLeft)
        println("move-ok: after two Lefts ${tileOrder()}")
        // OK drops the held tile: his order is saved once, Heat two places earlier (before Thief and Manhunter)
        press(Key.DirectionCenter)
        advance(400)
        assertEquals(1, saved.size)
        assertEquals(listOf(keys[4], keys[2], keys[3], keys[6], keys[0], keys[1]), saved.single())
        assertEquals("move mode ends", 0, count(hasTestTag("jv-held")))
        compose.onNode(hasTestTag("jv-tile-4")).assertIsFocused()
    }

    private val played = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val skipped = mutableListOf<Int>()

    /** [first] with a Skip that works: the film is skipped and the unseen one ten before it offered; none left = the same again. */
    private fun skipPage(first: JvJourney) {
        val state = androidx.compose.runtime.mutableStateOf(first)
        val actions =
            JvMonoActions(play = { j, i -> played += j.steps[i].title }, get = { _, _ -> }, action = { _, _ -> }, details = { opened += it.title }, saveOrder = {}, focused = {}, skip = { j, i ->
                val id = j.steps[i].tmdbId!!
                skipped += id
                val steps = j.steps.mapIndexed { n, st -> if (n == i) st.copy(skipped = true) else st }
                val pick = steps.find { it.tmdbId == id - 10 && !it.seen && !it.skipped }?.let { "tmdb:${id - 10}" } ?: j.pick
                state.value = j.copy(pick = if (j.pick == "tmdb:$id") pick else j.pick, steps = steps)
                state.value.pick
            })
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv { JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(state.value)), isAdmin = false, restoreKey = null, actions = actions, onRetry = {}) }
        }
        advance(700)
    }

    private fun ok() {
        press(Key.DirectionCenter)
        compose.waitForIdle()
        advance(700)
    }

    /** Skip on the offered film: the next one is on screen and Skip keeps focus, so OK twice skips two films and starts none. */
    @Test
    fun skipMovesOnToTheFilmOfferedInstead() {
        skipPage(longOne.copy(pick = "tmdb:20080"))
        val skip = bounds(hasTestTag("jv-btn-skip"))
        assertEquals("on one line with Details", bounds(hasTestTag("jv-btn-details")).top.value, skip.top.value, 1f)
        assertTrue("Skip squeezed", (skip.right - skip.left).value >= 48f)
        assertTrue("not past the frame", bounds(hasTestTag("jv-btn-more")).right <= bounds(hasTestTag("jv-frame")).right)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        compose.onNode(hasTestTag("jv-btn-skip")).assertIsFocused()
        ok()
        assertEquals("the next one is on screen", 1, count(hasText("Film 70 (1967)")))
        compose.onNode(hasTestTag("jv-btn-skip")).assertIsFocused()
        ok()
        assertEquals(listOf(20080, 20070), skipped)
        assertEquals("nothing started", emptyList<String>(), played)
        assertEquals(1, count(hasText("Film 60 (1967)")))
        compose.onNode(hasTestTag("jv-btn-skip")).assertIsFocused()
        press(Key.DirectionDown)
        compose.onNode(hasTestTag("jv-tile-59")).assertIsFocused()
    }

    /** Skip on another tile: he stays on it, its Skip button is gone, and the second OK opens its details. */
    @Test
    fun skipOnAnotherTileNeverStartsIt() {
        skipPage(longOne.copy(pick = "tmdb:20080"))
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNode(hasTestTag("jv-tile-80")).assertIsFocused()
        compose.onNode(hasTestTag("jv-btn-skip")).requestFocus()
        advance(200)
        ok()
        assertEquals("he stays on it", 1, count(hasText("Film 81 (1967)")))
        assertEquals("skipped once is enough", 0, count(hasTestTag("jv-btn-skip")))
        compose.onNode(hasTestTag("jv-btn-details")).assertIsFocused()
        ok()
        assertEquals(listOf(20081), skipped)
        assertEquals("nothing started", emptyList<String>(), played)
        assertEquals(listOf("Film 81"), opened)
    }

    /** The last film skipped is offered again: the page says it was skipped, and the second OK still starts nothing. */
    @Test
    fun skippingTheLastFilmShowsIt() {
        skipPage(longOne.copy(pick = "tmdb:20080", steps = longOne.steps.map { it.copy(seen = it.tmdbId != 20080, skipped = false) }))
        assertEquals(1, count(hasTestTag("jv-mark-tonight")))
        compose.onNode(hasTestTag("jv-btn-skip")).requestFocus()
        advance(200)
        ok()
        assertEquals(1, count(hasText("CHAPTER 01 OF 100 · TONIGHT'S SELECTION · SKIPPED")))
        assertEquals(1, count(hasText("Skipped")))
        compose.onNode(hasTestTag("jv-btn-details")).assertIsFocused()
        ok()
        assertEquals("nothing started", emptyList<String>(), played)
    }

    /** Behind the ⋯ menu the chosen film's picture stays: the journey's own is another film's. */
    @Test
    fun theMenuKeepsTheFilmsPicture() {
        val drawn = mutableSetOf<String>()
        val handler =
            AsyncImagePreviewHandler { request ->
                drawn += request.data.toString()
                art(1)
            }
        val j = road.copy(summary = road.summary.copy(backdrop = "first unseen film's"))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                CompositionLocalProvider(LocalAsyncImagePreviewHandler provides handler) {
                    JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(j)), isAdmin = true, restoreKey = null, actions = noop, onRetry = {})
                }
            }
        }
        advance(700)
        val own = road.steps[2].let { it.backdrop ?: it.iptv?.backdrop }
        assertTrue("Thief's picture $own in $drawn", own != null && own in drawn)
        compose.onNode(hasTestTag("jv-btn-more")).requestFocus()
        advance(200)
        press(Key.DirectionCenter)
        advance(700)
        assertEquals("the menu is open", 1, count(hasTestTag("jv-btn-close")))
        assertTrue("$drawn", "first unseen film's" !in drawn)
    }

    /** A library film without a backdrop anywhere: its tile shows the poster, not an empty frame. */
    @Test
    fun aTileWhoseBackdropIsMissingShowsThePoster() {
        val bare = road.copy(steps = road.steps.map { if (it.n == 1) it.copy(backdrop = "lib://none", poster = "own poster") else it })
        val drawn = mutableSetOf<String>()
        val handler =
            object : AsyncImagePreviewHandler {
                override suspend fun handle(
                    imageLoader: coil3.ImageLoader,
                    request: coil3.request.ImageRequest,
                ): coil3.compose.AsyncImagePainter.State {
                    drawn += request.data.toString()
                    return coil3.compose.AsyncImagePainter.State.Error(null, coil3.request.ErrorResult(null, request, IllegalStateException("no picture")))
                }
            }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                CompositionLocalProvider(LocalAsyncImagePreviewHandler provides handler) {
                    JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(bare)), isAdmin = true, restoreKey = null, actions = noop, onRetry = {})
                }
            }
        }
        advance(700)
        advance(300)
        assertTrue("$drawn", "lib://none" in drawn)
        assertTrue("$drawn", "own poster" in drawn)
    }

    /** Moving the offered film makes his own order, whose first film is offered next: the page and Play stay on the one he moved. */
    @Test
    fun thePageStaysOnTheFilmHeMoved() {
        val played = mutableListOf<String>()
        val state = androidx.compose.runtime.mutableStateOf(JvJourneyState(load = JvLoad.Ok(road)))
        val actions =
            JvMonoActions(play = { j, i -> played += j.steps[i].title }, get = { _, _ -> }, skip = { _, _ -> null }, action = { _, _ -> }, details = {}, focused = {}, saveOrder = { keys ->
                // As the view model: his order now offers its first film
                state.value = state.value.copy(order = keys, load = JvLoad.Ok(road.copy(pick = JourneyPick.choose(road.steps, keys, null, emptyList(), kotlin.random.Random(1)))))
            })
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv { JourneyV1Content(state = state.value, isAdmin = true, restoreKey = null, actions = actions, onRetry = {}, movingAtStart = "tmdb:11524") }
        }
        advance(700)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        compose.waitForIdle()
        advance(400)
        assertEquals("another film is offered now", "tmdb:949", (state.value.load as JvLoad.Ok).value.pick)
        compose.onNode(hasTestTag("jv-tile-2")).assertIsFocused()
        assertEquals(1, count(hasText("Thief (1981)")))
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        advance(300)
        assertEquals(listOf("Thief"), played)
    }

    /** OK on a gettable tile opens its detail with "+ Get it" focused; Back closes it onto the same tile (P1-1). */
    @Test
    fun okOnGettableTileFocusesThePanelAndBackReturnsToTheTile() {
        var back: androidx.activity.OnBackPressedDispatcher? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                back = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                Page()
            }
        }
        advance(700)
        compose.onNode(hasTestTag("jv-tile-3")).requestFocus()
        advance(300)
        press(Key.DirectionCenter)
        advance(400)
        assertEquals(1, count(hasTestTag("jv-step-panel")))
        compose.onNode(hasTestTag("jv-panel-get")).assertIsFocused()
        compose.onRoot().captureRoboImage(out("tv2030-journey-gettable-ok"))
        // The panel's Back is armed (else Back would leave the page), then Back as the remote sends it
        assertEquals("an enabled Back callback while the panel is open", true, back!!.hasEnabledCallbacks())
        compose.runOnUiThread { back!!.onBackPressed() }
        // The state write happens outside composition: let the snapshot apply and schedule the recompose before the clock moves
        // (advance() alone runs the clock first and, with autoAdvance off, the pending recompose never ran: the panel stayed)
        compose.waitForIdle()
        advance(500)
        assertEquals(0, count(hasTestTag("jv-step-panel")))
        compose.onNode(hasTestTag("jv-tile-3")).assertIsFocused()
        assertEquals(1, count(hasText("Manhunter (1986)")))
    }

    /** Play Step N records the played step, so Back from the player restores it (P2-2). */
    @Test
    fun playRecordsTheStepForBack() {
        val focused = mutableListOf<String>()
        val played = mutableListOf<String>()
        val actions = JvMonoActions(play = { j, i -> played += j.steps[i].title }, get = { _, _ -> }, skip = { _, _ -> null }, action = { _, _ -> }, details = {}, saveOrder = {}, focused = { focused += it })
        val keys = JourneyOrder.keys(road.steps)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv { JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(road)), isAdmin = true, restoreKey = null, actions = actions, onRetry = {}) }
        }
        advance(700)
        compose.onNode(hasTestTag("jv-btn-play")).assertIsFocused()
        press(Key.DirectionCenter)
        advance(300)
        assertEquals(listOf("Thief"), played)
        assertEquals(keys[2], focused.last())
    }

    /** Back from the player: the page comes back with the played step selected and its tile focused. */
    @Test
    fun restoreKeyLandsOnThePlayedTile() {
        val keys = JourneyOrder.keys(road.steps)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv { JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(road)), isAdmin = true, restoreKey = keys[4], actions = noop, onRetry = {}) }
        }
        advance(700)
        compose.onNode(hasTestTag("jv-tile-4")).assertIsFocused()
        assertEquals(1, count(hasText("Heat (1995)")))
    }

    /** ⋯ with a saved order (Reset order shown) and an active journey: every action fully visible inside the frame (P2-5). */
    @Test
    fun menuWithASavedOrderShowsEveryButton() {
        val keys = JourneyOrder.keys(road.steps)
        val mine = listOf(keys[4], keys[0], keys[1], keys[2], keys[3], keys[6])
        shot("tv2030-journey-menu", steps = {
            compose.onNode(hasTestTag("jv-btn-more")).requestFocus()
            advance(200)
            press(Key.DirectionCenter)
        }, measure = {
            // The journey's maxRating ("R"): the films go up to R. Spelled out ("UP TO R" read as cut off on the TV)
            assertEquals(1, count(hasText("CURATED JOURNEY · RATED UP TO R")))
            val frame = bounds(hasTestTag("jv-frame"))
            for (tag in listOf("jv-btn-reorder", "jv-btn-reset", "jv-btn-remove", "jv-btn-drop", "jv-btn-close")) {
                assertEquals(tag, 1, count(hasTestTag(tag)))
                val b = bounds(hasTestTag(tag))
                println("shot menu: $tag left=${b.left.value} right=${b.right.value} w=${(b.right - b.left).value}")
                assertTrue("$tag squeezed (${(b.right - b.left).value} dp)", (b.right - b.left).value >= 64f)
                assertTrue("$tag past the frame", b.right <= frame.right && b.bottom <= frame.bottom)
                inSafe("menu", tag, hasTestTag(tag))
            }
            compose.onNode(hasTestTag("jv-btn-reorder")).assertIsFocused()
        }) {
            JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(road), order = mine), isAdmin = true, restoreKey = null, actions = noop, onRetry = {})
        }
    }

    /** A non-admin: the gettable tile says "To get" (a status), and its frame has no Get action. */
    @Test
    fun nonAdminSeesToGetAndNoGetAction() {
        shot("tv2030-journey-nonadmin", steps = {
            compose.onNode(hasTestTag("jv-tile-3")).requestFocus()
        }, measure = {
            assertEquals(1, count(hasText("To get")))
            assertEquals(0, count(hasText("+ Get")))
            assertEquals(0, count(hasTestTag("jv-btn-get")))
            assertEquals(1, count(hasText("Not here yet: an admin can get it")))
        }) { Page(isAdmin = false) }
    }

    /** Drop confirm showing, focus down on the strip: Up lands on "Keep it", not on "Yes, drop it". */
    @Test
    fun upFromTheStripDuringDropConfirmIsTheSafeChoice() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv { JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(road)), isAdmin = true, restoreKey = null, actions = noop, onRetry = {}, confirmingDrop = true) }
        }
        advance(700)
        compose.onNode(hasTestTag("jv-btn-keep")).assertIsFocused()
        compose.onNode(hasTestTag("jv-tile-2")).requestFocus()
        advance(300)
        press(Key.DirectionUp)
        compose.onNode(hasTestTag("jv-btn-keep")).assertIsFocused()
        assertEquals(1, count(hasText("Yes, drop it")))
    }

    /** P2-6: an ask on Manhunter (tile 3) shows on Manhunter only; scrubbing to Thief (tile 2) shows none of it. */
    @Test
    fun oneStepsAskNeverShowsOnAnother() {
        val onItsWay = JourneysV1.askText(JvAsk(JvAskState.QUEUED))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            Tv {
                // `note` is the page-wide last-ask text the view model sets with it
                JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(road), note = onItsWay, asks = mapOf(3 to JvAsk(JvAskState.QUEUED))), isAdmin = true, restoreKey = null, actions = noop, onRetry = {})
            }
        }
        advance(700)
        compose.onNode(hasTestTag("jv-tile-2")).requestFocus()
        advance(400)
        assertEquals(1, count(hasText("Thief (1981)")))
        assertEquals("Manhunter's ask on Thief's frame", 0, count(hasText(onItsWay)))
        assertEquals(0, count(hasTestTag("jv-step-get")))
        compose.onNode(hasTestTag("jv-tile-3")).requestFocus()
        advance(400)
        assertEquals(1, count(hasText(onItsWay)))
    }

    @Test
    fun gettableDetailPanel() {
        val manhunter = JourneyOrder.keys(road.steps)[3]
        shot("tv2030-journey-gettable", measure = {
            compose.onNode(hasTestTag("jv-panel-get")).assertIsFocused()
            assertEquals(1, count(hasText("Manhunter (1986)")))
            assertEquals(1, count(hasText("The same eye on a darker job.")))
            assertEquals(1, count(hasText("Not here yet. OK to get it.")))
            assertEquals(1, count(hasText("+ Get it")))
            assertEquals(1, count(hasText("Back to the journey")))
            inSafe("gettable", "panel", hasTestTag("jv-step-panel"))
        }) { Page(panel = manhunter) }
    }
}
