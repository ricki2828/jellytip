package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.home.HeroAction
import com.github.damontecres.wholphin.jellytip.home.JellytipHeroActionButtons
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.jellytip.home.JellytipHeroCarousel
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.FxChannel
import com.github.damontecres.wholphin.jellytip.iptv.FxItem
import com.github.damontecres.wholphin.jellytip.iptv.HeroMatchBackdrop
import com.github.damontecres.wholphin.jellytip.iptv.HeroMatchHeader
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * Home hero carousel (Ricki 22-Nov): his live game as a slide of the normal hero (full-bleed art + team colours, text
 * bottom left, the hero's own button row with the "1 / 3" pager), and the arrows stepping through the slides with the
 * real button row: Right on the last button = next (wraps at the end), Left on the first button of the first slide is
 * not taken. Synthetic art. One game slide at most, then the mix; the film slides are stand-ins (the real one is the
 * Hilt film hero) with the same button row.
 */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class HeroCarouselShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private val now = 1_800_000_000L

    private val photo by lazy {
        val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, 300f, 0xFFE8F4FF.toInt(), 0xFF8CC4F0.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, 960f, 300f, p)
        p.shader = LinearGradient(0f, 300f, 0f, 540f, 0xFF5DBB4A.toInt(), 0xFF2E7D32.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 300f, 960f, 540f, p)
        p.shader = null
        p.color = 0xFFFAFAFA.toInt()
        c.drawRect(60f, 330f, 600f, 470f, p) // a white stand right behind the text block
        b.asImage()
    }

    private val badge by lazy {
        val b = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFC72C.toInt()
        c.drawCircle(48f, 48f, 44f, p)
        b.asImage()
    }

    private fun fx(
        fid: String,
        home: String,
        away: String,
        hc: String?,
        ac: String?,
        art: String?,
        badge: String? = null,
        league: String = "Rugby Test",
    ) = FxItem(
        fid, league, "rugby", "rugby", home, away, null, null, home.take(3).uppercase(), away.take(3).uppercase(), null, null,
        now - 1200, "in", null, null, 1.0, 1.0, true, false,
        listOf(FxChannel("c1", "Sky Sport 1", null, null, null, 1.0, false, false, now - 1800, now + 5400, true, null)),
        "c1", null, null, "m$fid",
        homeColor = hc,
        awayColor = ac,
        art = art,
        badge = badge,
    )

    private val game = fx("2", "Crusaders", "Blues", "#c8102e", "#0b2265", "https://h/v1/iptv/img/art/2.sig", "https://h/badge/9", league = "Super Rugby")
    private val noArtGame = fx("3", "Gold Coast", "Storm", "#ffd100", "#632390", null, league = "NRL")

    /** A film slide (stand-in: the real one is the Hilt film hero): its still, kicker and title, Play / More info. */
    private data class Film(
        val title: String,
        val kicker: String,
        val top: Int,
        val bottom: Int,
    )

    /** As Home builds them: at most one live game first, then the mix of films / shows from Home's rows. */
    private val slides: List<Any> = listOf(game, Film("Akira", "New release", 0xFF7A2E8C.toInt(), 0xFFE0703A.toInt()), Film("Dune: Part Two", "Just added", 0xFFC9A36B.toInt(), 0xFF3B2A1A.toInt()))

    @Composable
    private fun FilmStandIn(film: Film) {
        val still =
            remember(film) {
                val b = Bitmap.createBitmap(960, 540, Bitmap.Config.ARGB_8888)
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.shader = LinearGradient(0f, 0f, 960f, 540f, film.top, film.bottom, Shader.TileMode.CLAMP)
                Canvas(b).drawRect(0f, 0f, 960f, 540f, p)
                b.asImageBitmap()
            }
        Box(Modifier.fillMaxWidth().fillMaxHeight(JellytipHomeTokens.HERO_HEIGHT_FRACTION)) {
            Image(still, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Column(Modifier.padding(start = 56.dp, top = 190.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(film.kicker.uppercase(), color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
            Text(film.title, color = Color.White, fontSize = 30.sp)
        }
    }

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        val handler = AsyncImagePreviewHandler { request -> if ("badge" in request.data.toString()) badge else photo }
        CompositionLocalProvider(LocalInspectionMode provides true, LocalAsyncImagePreviewHandler provides handler) {
            MaterialTheme(colorScheme = darkColorScheme()) { content() }
        }
    }

    /** The hero layer as Home draws a game slide: backdrop, text block, the shared button row with the carousel arrows. */
    @Composable
    private fun Carousel(
        start: Int,
        first: FocusRequester,
        gameSlide: FxItem = game,
        onIndex: (Int) -> Unit,
    ) {
        var index by remember { mutableIntStateOf(start) }
        onIndex(index)
        val slide = slides[index]
        Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
            if (slide is Film) {
                FilmStandIn(slide)
            } else {
                HeroMatchBackdrop(gameSlide, motion = false, modifier = Modifier.fillMaxWidth().fillMaxHeight(JellytipHomeTokens.HERO_HEIGHT_FRACTION))
            }
            Box(Modifier.padding(start = 48.dp)) {
                if (slide !is Film) HeroMatchHeader(gameSlide, now)
                JellytipHeroActionButtons(
                    buttons = if (slide is Film) listOf(HeroAction("Play", JtIcons.Play) {}, HeroAction("More info", JtIcons.Info) {}) else listOf(HeroAction("Watch", JtIcons.Play) {}, HeroAction("From kick-off", JtIcons.Restart) {}, HeroAction("More", JtIcons.More) {}),
                    soundOn = false,
                    firstRequester = first,
                    onEdge = { right ->
                        val to = JellytipHeroCarousel.arrow(index, slides.size, right)
                        if (to != null) index = to
                        to != null
                    },
                    pager = "‹  ${index + 1} / ${slides.size}  ›",
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = 6.dp),
                )
            }
        }
    }

    private fun settle() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        settle()
    }

    @Test
    fun sportSlideInTheHero() {
        val first = FocusRequester()
        compose.setContent { Tv { Carousel(0, first) {} } }
        compose.runOnIdle { first.requestFocus() }
        settle()
        compose.onRoot().captureRoboImage(out("hero-sport-slide"))
    }

    @Test
    fun sportSlideWithoutArt() {
        val first = FocusRequester()
        compose.setContent { Tv { Carousel(0, first, gameSlide = noArtGame) {} } }
        settle()
        compose.onRoot().captureRoboImage(out("hero-sport-slide-noart"))
    }

    @Test
    fun focusOnAMiddleButtonSurvivesAShorterSlide() {
        // A game slide (Watch / From kick-off / More) turns into a film slide (Play / More info) under focus on "More":
        // focus moves to the last button left, not into nowhere
        val first = FocusRequester()
        var game by mutableStateOf(true)
        compose.setContent {
            Tv {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                    JellytipHeroActionButtons(
                        buttons =
                            if (game) {
                                listOf(HeroAction("Watch", JtIcons.Play) {}, HeroAction("From kick-off", JtIcons.Restart) {}, HeroAction("More", JtIcons.More) {})
                            } else {
                                listOf(HeroAction("Play", JtIcons.Play) {}, HeroAction("More info", JtIcons.Info) {})
                            },
                        soundOn = false,
                        firstRequester = first,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }
            }
        }
        compose.runOnIdle { first.requestFocus() }
        settle()
        repeat(2) { press(Key.DirectionRight) }
        compose.onNodeWithText("More").assertIsFocused()
        game = false
        settle()
        compose.onNodeWithText("More info").assertIsFocused()
        // Same place, other label: focus stays put
        game = true
        settle()
        compose.onNodeWithText("From kick-off").assertIsFocused()
    }

    @Test
    fun arrowsRotateTheCarousel() {
        val first = FocusRequester()
        var index = -1
        compose.setContent { Tv { Carousel(0, first) { index = it } } }
        compose.runOnIdle { first.requestFocus() }
        settle()
        // Left on the first button of the first slide: not taken by the carousel (Home's old Left stands)
        press(Key.DirectionLeft)
        assertEquals(0, index)
        compose.runOnIdle { first.requestFocus() }
        settle()
        // Watch -> From kick-off -> More -> Sound: the buttons' own Right; Right on Sound = the next slide
        repeat(3) { press(Key.DirectionRight) }
        assertEquals(0, index)
        compose.onRoot().captureRoboImage(out("hero-carousel-arrow-1-on-sound"))
        press(Key.DirectionRight)
        assertEquals(1, index)
        compose.onRoot().captureRoboImage(out("hero-carousel-arrow-2"))
        // Focus stays on Sound (keyed): Right again, then wrap from the last slide to the first
        press(Key.DirectionRight)
        assertEquals(2, index)
        compose.onRoot().captureRoboImage(out("hero-carousel-arrow-3"))
        press(Key.DirectionRight)
        assertEquals(0, index)
        compose.onRoot().captureRoboImage(out("hero-carousel-arrow-wrap"))
        // On slide 2 (a film: Play / More info / Sound), back along the row to Play (the buttons' own Left), then Left on
        // Play = the previous slide
        press(Key.DirectionRight)
        assertEquals(1, index)
        repeat(2) { press(Key.DirectionLeft) }
        assertEquals(1, index)
        press(Key.DirectionLeft)
        assertEquals(0, index)
        compose.onRoot().captureRoboImage(out("hero-carousel-arrow-left-back"))
    }
}
