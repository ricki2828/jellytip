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
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.journeys.JourneyOrder
import com.github.damontecres.wholphin.jellytip.journeys.JourneyPick
import com.github.damontecres.wholphin.jellytip.journeys.JourneyV1Content
import com.github.damontecres.wholphin.jellytip.journeys.JvAsk
import com.github.damontecres.wholphin.jellytip.journeys.JvAskState
import com.github.damontecres.wholphin.jellytip.journeys.JvFilmActions
import com.github.damontecres.wholphin.jellytip.journeys.JvJourney
import com.github.damontecres.wholphin.jellytip.journeys.JvJourneyState
import com.github.damontecres.wholphin.jellytip.journeys.JvLoad
import com.github.damontecres.wholphin.jellytip.journeys.JvPeople
import com.github.damontecres.wholphin.jellytip.journeys.JvSource
import com.github.damontecres.wholphin.jellytip.journeys.JvStep
import com.github.damontecres.wholphin.jellytip.journeys.JvSummary
import com.github.damontecres.wholphin.ui.theme.colors.Jellytip2030ThemeColors
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneOffset

/*
 * One journey, "pick any unseen film" (design version B): the ready films with the focused one large, the watched and the missing
 * ones below, Journey options at the end; and what each key does there. Invented films and people, a drawn picture per URL.
 * 960x540 dp, keyboard input mode, Friday 8:00 pm.
 */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class JourneyChoiceShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private fun film(
        n: Int,
        title: String,
        year: Int?,
        minutes: Int?,
        rating: Double?,
        source: JvSource = JvSource.LIBRARY,
        seen: Boolean = false,
        why: String? = null,
    ) = JvStep(
        n = n,
        tmdbId = 100 + n,
        title = title,
        year = year,
        runtimeMin = minutes,
        rating = rating,
        why = why,
        source = source,
        itemId = if (source == JvSource.LIBRARY) "%032x".format(n) else null,
        iptv = if (source == JvSource.IPTV) IptvVodItem(id = "p1:m:$n", kind = "movie", tmdbId = 100 + n, title = title, year = year, quality = emptyList(), poster = null, backdrop = null, overview = "", rating = rating, providerName = null, progress = null) else null,
        seen = seen,
        rewatch = false,
        skipped = false,
        poster = "x://poster$n",
        backdrop = "x://wide$n",
    )

    private val why = "Slow, rain-soaked shipyard noir with a brass score. Watch how the light off the dry dock frames every conversation."

    /** The six films of the design: 0 and 4 watched, 1, 3 and 5 ready, 2 not in the library. */
    private val noir =
        listOf(
            film(1, "Night Quay", 1987, 110, 7.8, seen = true),
            film(2, "Copper Dusk", 1994, 132, 8.3, why = why),
            film(3, "Iron Lighthouse", 1984, 116, 7.5, JvSource.GETTABLE),
            film(4, "Signal Road", 2019, 124, 7.9, JvSource.IPTV, why = "The same harbour thirty years on, by night."),
            film(5, "Amber Fog", 1991, 104, 8.0, seen = true),
            film(6, "Glass Ferry", 1996, 108, 8.1),
        )

    private fun journey(
        steps: List<JvStep> = noir,
        title: String = "Harbour Noir",
        kind: String = "curated",
        status: String = "active",
        pick: String? = null,
    ) = JvJourney(
        JvSummary("cur:noir", kind, title, kind == "curated", status, steps.count { it.seen }, steps.size, steps.count { it.source.playable }, null, "x://journey", null, null, null),
        "Six films from one waterfront, a decade apart.",
        "M",
        steps,
        pick ?: steps.firstOrNull { it.source.playable && !it.seen }?.let { "tmdb:${it.tmdbId}" },
    )

    private fun sixty() = (1..60).map { film(it, "Film $it", 1950 + it, 100, 7.0, if (it % 10 == 0) JvSource.GETTABLE else JvSource.LIBRARY, seen = it <= 24) }

    private val people =
        JvPeople(
            "b0",
            "Bo",
            HouseholdSeen(
                listOf(HouseholdPerson("b0", "Bo"), HouseholdPerson("e1", "Eli"), HouseholdPerson("c2", "Cy")),
                mapOf("b0" to emptySet(), "e1" to setOf("%032x".format(2)), "c2" to emptySet()),
                mapOf("c2" to setOf(104)),
            ),
        )

    private val eight = LocalDateTime.of(2026, 12, 25, 20, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var now = eight

    private val played = mutableListOf<String>()
    private val asked = mutableListOf<String>()
    private val skipped = mutableListOf<String>()
    private val marked = mutableListOf<String>()
    private val acted = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val saved = mutableListOf<List<String>?>()
    private val focused = mutableListOf<String>()

    private val state = mutableStateOf(JvJourneyState())

    /** What the journey offers after a skip or a mark; null = the first one left. The app picks at random. */
    private var offers: String? = null

    private fun steps(change: (JvStep) -> JvStep): String? {
        val j = (state.value.load as JvLoad.Ok).value
        val next = j.steps.map(change)
        val pick = offers ?: JourneyPick.choose(next, state.value.order ?: JourneyOrder.keys(next), null, emptyList(), kotlin.random.Random(1))
        state.value = state.value.copy(load = JvLoad.Ok(j.copy(steps = next, pick = pick)))
        return pick
    }

    /** As the view model: a skip, a mark and his order are on screen at once. */
    private val actions =
        JvFilmActions(
            play = { j, i -> played += j.steps[i].title },
            get = { j, i -> asked += j.steps[i].title },
            skip = { j, i ->
                skipped += j.steps[i].title
                steps { if (it.n == j.steps[i].n) it.copy(skipped = true) else it }
            },
            markWatched = { j, i ->
                marked += j.steps[i].title
                steps { if (it.n == j.steps[i].n) it.copy(seen = true) else it }
            },
            action = { _, what -> acted += what },
            details = { opened += it.title },
            saveOrder = {
                saved += it
                state.value = state.value.copy(order = it)
            },
            focused = { focused += it },
        )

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

    private fun press(
        key: Key,
        times: Int = 1,
    ) = repeat(times) {
        compose.onRoot().performKeyInput {
            keyDown(key)
            keyUp(key)
        }
        // A handler's state write happens outside composition: let it apply before the clock moves
        compose.waitForIdle()
        advance(500)
    }

    private fun ok() = press(Key.DirectionCenter)

    private fun isFocused(tag: String) = compose.onNode(hasTestTag(tag)).assertIsFocused()

    private fun title(text: String) = assertEquals("large: $text", 1, count(hasTestTag("jv-title") and hasText(text)))

    /** Shows [j], runs [check], and keeps a picture under [name]. */
    private fun page(
        name: String,
        j: JvJourney = journey(),
        isAdmin: Boolean = true,
        asks: Map<Int, JvAsk> = emptyMap(),
        order: List<String>? = null,
        restore: String? = null,
        confirming: Boolean = false,
        moving: String? = null,
        who: JvPeople? = people,
        check: () -> Unit,
    ) {
        state.value = JvJourneyState(load = JvLoad.Ok(j), asks = asks, order = order, people = who)
        shot(name, measure = check) {
            JourneyV1Content(state = state.value, isAdmin = isAdmin, restoreKey = restore, actions = actions, onRetry = {}, now = { now }, zone = ZoneOffset.UTC, confirmingDrop = confirming, movingAtStart = moving)
        }
    }

    // ---- what the page shows ----

    @Test
    fun normal() =
        page("journey-b-normal") {
            isFocused("jv-btn-play")
            title("Copper Dusk")
            for (line in listOf(
                "Harbour Noir",
                "Watching as Bo",
                "Ready to watch tonight · 3 unseen (6h 04m total)",
                "6 films · 3 unseen ready · 2 watched · 1 not in library",
                "Unseen for Bo",
                " · Eli watched",
                "1994 · 2h 12m · Ends at 10:12 pm · ★ 8.3 · Own library",
                why,
                "Play Copper Dusk",
                "Film details",
                "Mark watched",
                "Skip",
                "Signal Road",
                "Glass Ferry",
                "Night Quay",
                "Amber Fog",
                "Iron Lighthouse",
                "Request for library",
                "Journey options",
            )) {
                assertEquals(line, 1, count(hasText(line)))
            }
            assertEquals(1, count(hasText("Pick any unseen film", substring = true)))
            // None of the old page's numbers and marks
            for (gone in listOf("CHAPTER", "Chapter", "Step", "TONIGHT'S", "Skipped")) assertEquals(gone, 0, count(hasText(gone, substring = true)))
            for (tag in listOf("jv-header", "jv-counts", "jv-film-1", "jv-film-5", "jv-btn-play", "jv-btn-skip", "jv-watched-0", "jv-missing-2", "jv-btn-options")) inSafe("normal", tag, hasTestTag(tag))
            // The app's clock measured 840..912 dp on the TV
            assertTrue("the chip runs under the clock", bounds(hasTestTag("watching-as")).right.value <= 836f)
            assertEquals("one line of buttons", bounds(hasTestTag("jv-btn-play")).top.value, bounds(hasTestTag("jv-btn-skip")).top.value, 1f)
        }

    @Test
    fun oneReady() =
        page("journey-b-one-ready", journey(noir.map { it.copy(seen = it.n != 2 && it.source.playable) })) {
            isFocused("jv-btn-play")
            title("Copper Dusk")
            assertEquals(1, count(hasText("Ready to watch tonight · 1 unseen (2h 12m)")))
            assertEquals("one film is no choice", 0, count(hasText("Pick any unseen film", substring = true)))
            // His last film marked: he goes with it to the watched ones
            press(Key.DirectionRight, 2)
            isFocused("jv-btn-watched")
            compose.onRoot().captureRoboImage(out("journey-b-one-ready-mark"))
            ok()
            assertEquals(listOf("Copper Dusk"), marked)
            assertEquals(1, count(hasTestTag("jv-nothing-ready")))
            isFocused("jv-watched-1")
        }

    @Test
    fun allWatched() =
        page("journey-b-all-watched", journey(noir.filter { it.source.playable }.map { it.copy(seen = true) })) {
            assertEquals(1, count(hasText("You have watched every film here")))
            assertEquals(1, count(hasText("5 films · 5 watched")))
            assertEquals(0, count(hasTestTag("jv-btn-play")))
            assertEquals("no missing ones: no such heading", 0, count(hasText("Not in library")))
            isFocused("jv-watched-0")
            ok()
            assertEquals("he can see it again", listOf("Night Quay"), opened)
        }

    @Test
    fun noneReadyButSomeCanBeAskedFor() =
        page("journey-b-none-ready", journey(noir.filter { !it.source.playable || it.seen })) {
            assertEquals(1, count(hasText("No unseen film is ready")))
            isFocused("jv-missing-1")
        }

    @Test
    fun sixtyFilms() =
        page("journey-b-sixty", journey(sixty(), pick = "tmdb:140")) {
            // 1..24 watched (10 and 20 among them), 30 / 40 / 50 / 60 not here: 32 ready; the offered one (40) is not here, so the first
            assertEquals(1, count(hasText("60 films · 32 unseen ready · 24 watched · 4 not in library")))
            title("Film 25")
            isFocused("jv-btn-play")
            // Only what is near the screen is drawn
            assertTrue("drawn: ${count(hasText("Film ", substring = true))}", count(hasText("Film ", substring = true)) < 40)
            press(Key.DirectionUp)
            isFocused("jv-film-24")
            press(Key.DirectionRight, 5)
            title("Film 31")
            isFocused("jv-film-30")
            inSafe("sixty", "the large film", hasTestTag("jv-film-30"))
            compose.onRoot().captureRoboImage(out("journey-b-sixty-along"))
            press(Key.DirectionDown, 2)
            // Through the watched ones, then to the missing ones, which scroll into view
            press(Key.DirectionRight, 6)
            press(Key.DirectionDown)
            assertEquals(1, compose.onAllNodes(hasTestTag("jv-missing-29") or hasTestTag("jv-missing-39") or hasTestTag("jv-missing-49")).fetchSemanticsNodes().count { it.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Focused) { false } })
        }

    @Test
    fun aFilmFarAlongIsInView() =
        page("journey-b-far", journey(sixty(), pick = "tmdb:155")) {
            title("Film 55")
            isFocused("jv-btn-play")
            inSafe("far", "the large film", hasTestTag("jv-film-54"))
            ok()
            assertEquals(listOf("Film 55"), played)
        }

    @Test
    fun aMissingFilmAsAdmin() =
        page("journey-b-missing-admin") {
            press(Key.DirectionDown)
            press(Key.DirectionRight, 2)
            isFocused("jv-missing-2")
            assertEquals(1, count(hasText("Request for library")))
            inSafe("missing", "card", hasTestTag("jv-missing-2"))
            ok()
            assertEquals(listOf("Iron Lighthouse"), asked)
        }

    @Test
    fun aMissingFilmAsAnotherPerson() =
        page("journey-b-missing-other", isAdmin = false, who = people.copy(seen = null)) {
            press(Key.DirectionDown)
            press(Key.DirectionRight, 2)
            isFocused("jv-missing-2")
            assertEquals(0, count(hasText("Request for library")))
            assertEquals("the heading and the card", 2, count(hasText("Not in library")))
            assertEquals("not known who saw it: not said", 0, count(hasTestTag("jv-others")))
            assertEquals(0, count(hasText("Unseen by all")))
            ok()
            assertEquals(emptyList<String>(), asked)
        }

    @Test
    fun okOnAMissingFilmAsksOnlyForAnAdmin() =
        page("journey-b-missing-other-ok", isAdmin = false, restore = "tmdb:103") {
            isFocused("jv-missing-2")
            ok()
            assertEquals(emptyList<String>(), asked)
        }

    @Test
    fun askedFilms() {
        val more = noir + film(7, "Salt Meridian", 2001, 99, 7.1, JvSource.GETTABLE) + film(8, "The Lantern Coast", null, null, null, JvSource.MISSING)
        page("journey-b-asked", journey(more), asks = mapOf(2 to JvAsk(JvAskState.BLOCKED, "Not enough free disk space (30 GB floor)"), 6 to JvAsk(JvAskState.QUEUED))) {
            press(Key.DirectionDown)
            press(Key.DirectionRight, 2)
            isFocused("jv-missing-2")
            assertEquals(1, count(hasText("Blocked")))
            assertEquals(1, count(hasText("Not enough free disk space (30 GB floor)")))
            compose.onRoot().captureRoboImage(out("journey-b-asked-blocked"))
            press(Key.DirectionRight)
            assertEquals(1, count(hasText("On its way")))
            press(Key.DirectionRight)
            isFocused("jv-missing-7")
            assertEquals("a film nobody can fetch", 1, count(hasText("Can't be fetched")))
        }
    }

    @Test
    fun longTitles() {
        val long = listOf("The Unreliable Keeper of the Northern Harbour Light and Other Stories", "A Very Long Night at the Far End of Signal Road", "Harbourmasters")
        page("journey-b-long-titles", journey(noir.mapIndexed { i, s -> s.copy(title = long[i % 3]) }, title = "The 21st Century's 100 Greatest Films From Small Harbour Towns, Chosen by Nobody")) {
            for (tag in listOf("jv-header", "jv-btn-play", "jv-btn-skip", "jv-watched-0", "jv-missing-2")) inSafe("long", tag, hasTestTag(tag))
            assertTrue("the name under the chip", bounds(hasTestTag("jv-journey-title")).right <= bounds(hasTestTag("watching-as")).left)
            assertTrue("Skip squeezed", bounds(hasTestTag("jv-btn-skip")).let { it.right - it.left }.value >= 40f)
        }
    }

    @Test
    fun noPictures() {
        val bare = noir.map { it.copy(poster = null, backdrop = null, runtimeMin = null, rating = null, why = null) }
        page("journey-b-no-art", journey(bare), who = null) {
            title("Copper Dusk")
            assertEquals("no length known: no total", 1, count(hasText("Ready to watch tonight · 3 unseen")))
            assertEquals("nor an end", 0, count(hasText("Ends at", substring = true)))
            assertEquals(1, count(hasText("Unseen")))
            assertEquals(0, count(hasTestTag("watching-as")))
        }
    }

    /** A wide picture that can't be loaded: the large film shows its poster, not an empty tile. */
    @Test
    fun aFilmWithoutAWidePictureShowsItsPoster() {
        val drawn = mutableListOf<String>()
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
                    JourneyV1Content(state = JvJourneyState(load = JvLoad.Ok(journey())), isAdmin = true, restoreKey = null, actions = actions, onRetry = {})
                }
            }
        }
        advance(700)
        advance(300)
        assertTrue("$drawn", "x://wide2" in drawn && "x://poster2" in drawn)
        // And a small tile whose poster fails tries the wide one
        assertTrue("$drawn", "x://poster4" in drawn && "x://wide4" in drawn)
    }

    /** The large film is the offered one, as on Home; the line above says the series starts with another. */
    @Test
    fun aSeriesOfFilmsSaysWhereToStart() =
        page("journey-b-series", journey(kind = "franchise", pick = "tmdb:106")) {
            assertEquals(1, count(hasText("These films follow each other: start with Copper Dusk")))
            assertEquals(0, count(hasText("Pick any unseen film", substring = true)))
            title("Glass Ferry")
            isFocused("jv-btn-play")
            inSafe("series", "note", hasTestTag("jv-order-note"))
            inSafe("series", "options", hasTestTag("jv-btn-options"))
            ok()
            assertEquals(listOf("Glass Ferry"), played)
        }

    // ---- what the keys do ----

    @Test
    fun focusMakesAnotherFilmLarge() =
        page("journey-b-second") {
            press(Key.DirectionUp)
            isFocused("jv-film-1")
            press(Key.DirectionRight)
            isFocused("jv-film-3")
            title("Signal Road")
            assertEquals(1, count(hasText(" · Cy watched")))
            assertEquals(1, count(hasText("2019 · 2h 04m · Ends at 10:04 pm · ★ 7.9 · IPTV")))
            press(Key.DirectionDown)
            isFocused("jv-btn-play")
            ok()
            assertEquals(listOf("Signal Road"), played)
            assertEquals("Back from the player lands on it", "tmdb:104", focused.last())
            press(Key.DirectionUp)
            ok()
            assertEquals(listOf("Signal Road"), opened)
        }

    /** How many pixels of the text colour a picture has in the place of [tag] (2 px per dp). */
    private fun brightPixels(
        name: String,
        tag: String,
    ): Int {
        val picture = android.graphics.BitmapFactory.decodeFile(out(name))
        val b = bounds(hasTestTag(tag))
        val ys = (b.top.value * 2).toInt() until (b.bottom.value * 2).toInt()
        return ((b.left.value * 2).toInt() until (b.right.value * 2).toInt()).sumOf { x -> ys.count { y -> android.graphics.Color.luminance(picture.getPixel(x, y)) > 0.6f } }
    }

    @Test
    fun backLandsOnTheSameFilm() =
        page("journey-b-back", restore = "tmdb:106") {
            isFocused("jv-film-5")
            title("Glass Ferry")
            // Its buttons are to be seen while the film itself has the focus (they were behind it)
            compose.onRoot().captureRoboImage(out("journey-b-back-buttons"))
            assertTrue("no button text", brightPixels("journey-b-back-buttons", "jv-btn-details") > 100)
        }

    @Test
    fun backLandsOnAWatchedFilm() =
        page("journey-b-back-watched", journey(sixty()), restore = "tmdb:120") {
            isFocused("jv-watched-19")
        }

    /** OK twice on Skip skips two films and starts none. */
    @Test
    fun skipGoesOnToTheNextFilm() =
        page("journey-b-skip") {
            press(Key.DirectionRight, 3)
            isFocused("jv-btn-skip")
            ok()
            title("Signal Road")
            isFocused("jv-btn-skip")
            ok()
            title("Glass Ferry")
            isFocused("jv-btn-skip")
            ok()
            assertEquals(listOf("Copper Dusk", "Signal Road", "Glass Ferry"), skipped)
            // All skipped: still ready, still unseen, no mark
            isFocused("jv-btn-details")
            assertEquals(1, count(hasText("6 films · 3 unseen ready · 2 watched · 1 not in library")))
            assertEquals(0, count(hasText("Skipped", substring = true)))
            ok()
            assertEquals("nothing started", emptyList<String>(), played)
        }

    /** The film Home shows from now on, not the neighbour: the same one everywhere, also far along the row. */
    @Test
    fun skippingTheOfferedFilmGoesToTheOneOfferedNow() {
        offers = "tmdb:155"
        page("journey-b-skip-offered", journey(sixty(), pick = "tmdb:125")) {
            title("Film 25")
            press(Key.DirectionRight, 3)
            isFocused("jv-btn-skip")
            ok()
            advance(1_000)
            title("Film 55")
            isFocused("jv-btn-skip")
            inSafe("skip-offered", "the large film", hasTestTag("jv-film-54"))
            // Another film than the offered one: its neighbour
            offers = "tmdb:155"
            press(Key.DirectionUp)
            press(Key.DirectionLeft)
            title("Film 54")
            press(Key.DirectionDown)
            press(Key.DirectionRight, 3)
            ok()
            title("Film 55")
            assertEquals(listOf("Film 25", "Film 54"), skipped)
        }
    }

    @Test
    fun markingTheOfferedFilmGoesToTheOneOfferedNow() {
        offers = "tmdb:106"
        page("journey-b-marked-offered") {
            press(Key.DirectionRight, 2)
            isFocused("jv-btn-watched")
            ok()
            title("Glass Ferry")
            isFocused("jv-film-5")
        }
    }

    /** To the left the next large film draws its buttons before the last one's are gone. */
    @Test
    fun afterLeftTheButtonsAreStillReached() =
        page("journey-b-left") {
            press(Key.DirectionUp)
            press(Key.DirectionRight)
            title("Signal Road")
            press(Key.DirectionLeft)
            title("Copper Dusk")
            press(Key.DirectionDown)
            isFocused("jv-btn-play")
        }

    @Test
    fun skippingTheLastFilmGoesToTheOneBefore() =
        page("journey-b-skip-last", restore = "tmdb:106") {
            isFocused("jv-film-5")
            press(Key.DirectionDown)
            press(Key.DirectionRight, 3)
            isFocused("jv-btn-skip")
            ok()
            title("Signal Road")
            isFocused("jv-btn-skip")
        }

    @Test
    fun markWatchedGoesOnToTheNextFilm() =
        page("journey-b-marked") {
            press(Key.DirectionRight, 2)
            isFocused("jv-btn-watched")
            ok()
            assertEquals(listOf("Copper Dusk"), marked)
            isFocused("jv-film-3")
            title("Signal Road")
            assertEquals(1, count(hasText("6 films · 2 unseen ready · 3 watched · 1 not in library")))
            assertEquals(1, count(hasTestTag("jv-watched-1")))
            assertEquals(emptyList<String>(), played)
            // It was not saved: back with the ready ones, and he stays where he is
            compose.runOnUiThread { steps { if (it.n == 2) it.copy(seen = false) else it } }
            compose.waitForIdle()
            advance(700)
            assertEquals(1, count(hasTestTag("jv-film-1")))
            isFocused("jv-film-3")
        }

    /** The server's answer takes the focused film away (watched to the end in the player): the neighbour, not the top of the app. */
    @Test
    fun theFocusedFilmIsWatchedMeanwhile() =
        page("journey-b-watched-meanwhile", restore = "tmdb:104") {
            isFocused("jv-film-3")
            compose.runOnUiThread { steps { if (it.n == 4) it.copy(seen = true) else it } }
            compose.waitForIdle()
            advance(700)
            isFocused("jv-film-5")
            title("Glass Ferry")
        }

    @Test
    fun theEndMovesOnWithTheClock() =
        page("journey-b-later") {
            assertEquals(1, count(hasText("Ends at 10:12 pm", substring = true)))
            now = eight + 5 * 60_000L
            advance(31_000)
            assertEquals(1, count(hasText("Ends at 10:17 pm", substring = true)))
            isFocused("jv-btn-play")
        }

    // ---- his order, and the journey itself ----

    @Test
    fun aHeldFilmMoves() =
        page("journey-b-move", moving = "tmdb:104") {
            isFocused("jv-film-3")
            assertEquals(1, count(hasTestTag("jv-held")))
            assertEquals("no buttons while it is held", 0, count(hasTestTag("jv-btn-play")))
            press(Key.DirectionLeft)
            isFocused("jv-film-3")
            assertTrue("before Copper Dusk", bounds(hasTestTag("jv-film-3")).left < bounds(hasTestTag("jv-film-1")).left)
            compose.onRoot().captureRoboImage(out("journey-b-move-left"))
            ok()
            assertEquals(1, saved.size)
            assertEquals(listOf("tmdb:104", "tmdb:103", "tmdb:102", "tmdb:106", "tmdb:101", "tmdb:105"), saved.single())
            assertEquals(0, count(hasTestTag("jv-held")))
            isFocused("jv-film-3")
            title("Signal Road")
            press(Key.DirectionRight)
            title("Copper Dusk")
        }

    @Test
    fun leavingAHeldFilmChangesNothing() =
        page("journey-b-move-left-alone", moving = "tmdb:104") {
            press(Key.DirectionLeft)
            press(Key.DirectionDown)
            assertEquals(0, count(hasTestTag("jv-held")))
            assertEquals(emptyList<List<String>?>(), saved)
        }

    private fun openOptions() {
        press(Key.DirectionDown, 2)
        isFocused("jv-btn-options")
        ok()
    }

    @Test
    fun theOptions() =
        page("journey-b-options", order = listOf("tmdb:106", "tmdb:102", "tmdb:104")) {
            assertEquals(1, count(hasText("In your journeys · Curated · Rated up to M")))
            openOptions()
            isFocused("jv-btn-reorder")
            for (tag in listOf("jv-btn-reorder", "jv-btn-reset", "jv-btn-remove", "jv-btn-drop", "jv-btn-close")) inSafe("options", tag, hasTestTag(tag))
            assertEquals(1, count(hasText("Six films from one waterfront, a decade apart.")))
            compose.onRoot().captureRoboImage(out("journey-b-options-open"))
            press(Key.DirectionRight, 2)
            ok()
            assertEquals(listOf("pause"), acted)
            press(Key.DirectionLeft)
            ok()
            assertEquals("the journey's own order", listOf<List<String>?>(null), saved)
            isFocused("jv-btn-options")
            // Reorder takes the large film along
            ok()
            ok()
            assertEquals(1, count(hasTestTag("jv-held")))
        }

    @Test
    fun aRemovedJourneyCanBeAddedBack() =
        page("journey-b-removed", journey(status = "paused")) {
            openOptions()
            press(Key.DirectionRight)
            isFocused("jv-btn-add_back")
            ok()
            assertEquals(listOf("start"), acted)
        }

    @Test
    fun dropAsksFirst() =
        page("journey-b-drop") {
            openOptions()
            press(Key.DirectionRight, 2)
            isFocused("jv-btn-drop")
            ok()
            isFocused("jv-btn-keep")
            compose.onRoot().captureRoboImage(out("journey-b-drop-confirm"))
            ok()
            assertEquals("the safe one had the focus", emptyList<String>(), acted)
            isFocused("jv-btn-drop")
            ok()
            press(Key.DirectionRight)
            ok()
            assertEquals(listOf("drop"), acted)
            isFocused("jv-btn-options")
        }

    /** "Drop it" is the first option here, so it has two names: Keep it goes back to it and not to Play. */
    @Test
    fun keepItStaysInTheOptions() =
        page("journey-b-keep", journey(status = "none").let { j -> j.copy(steps = j.steps.filter { it.n == 2 }, pick = "tmdb:102") }) {
            openOptions()
            val drop = compose.onAllNodes(hasTestTag("jv-btn-drop")).fetchSemanticsNodes().isNotEmpty()
            assertTrue("this journey can be dropped", drop)
            isFocused("jv-btn-drop")
            ok()
            isFocused("jv-btn-keep")
            ok()
            isFocused("jv-btn-drop")
        }

    /** The ready films change while he holds one: putting it down where it was saves no order. */
    @Test
    fun holdingAFilmWhileTheOthersChangeSavesNothing() =
        page("journey-b-held-changed", moving = "tmdb:104") {
            compose.runOnUiThread { steps { if (it.n == 2) it.copy(seen = true) else it } }
            compose.waitForIdle()
            advance(500)
            ok()
            assertEquals(emptyList<List<String>?>(), saved)
        }

    /** He leaves the question: it is not waiting for him when he comes back. */
    @Test
    fun leavingTheDropQuestionClosesIt() =
        page("journey-b-drop-left", confirming = true) {
            isFocused("jv-btn-keep")
            press(Key.DirectionUp)
            assertEquals(0, count(hasText("Yes, drop it")))
            assertEquals(1, count(hasTestTag("jv-btn-options")))
        }
}
