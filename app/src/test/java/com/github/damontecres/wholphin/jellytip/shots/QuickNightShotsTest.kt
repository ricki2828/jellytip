package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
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
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.movienight.QuickFilm
import com.github.damontecres.wholphin.jellytip.movienight.QuickNight
import com.github.damontecres.wholphin.jellytip.movienight.QuickNightScreen
import com.github.damontecres.wholphin.jellytip.movienight.QuickState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/*
 * The quick version of Movie night: the real screen on the real rules, invented films and people. 960x540 dp inside the
 * page's place beside the menu (72 dp left, 16 dp right), keyboard mode. The focus is asserted, not only pictured.
 */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class QuickNightShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private val art by lazy {
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 640f, 360f, 0xFF2B3A55.toInt(), 0xFFB5652B.toInt(), Shader.TileMode.CLAMP)
        Canvas(b).drawRect(0f, 0f, 640f, 360f, p)
        b.asImage()
    }

    private val zone = ZoneId.of("Pacific/Auckland")
    private val now = ZonedDateTime.of(2026, 12, 25, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val people = listOf("Ana", "Bo", "Cy", "Dee", "Eli").mapIndexed { i, n -> HouseholdPerson(('a' + i).toString().repeat(32), n) }

    private fun film(
        n: Int,
        name: String,
        year: Int,
        minutes: Int,
        rating: Float?,
        vararg genres: String,
    ) = QuickFilm(n.toString().padStart(32, '0'), UUID(0, n.toLong()), name, year, minutes * 60_000L, rating, genres.toList(), 1000 + n, false)

    private val three =
        listOf(
            film(1, "Signal Road", 2019, 124, 9.9f, "Crime", "Thriller"),
            film(2, "Salt and Tin", 2021, 102, 9.8f, "Comedy", "Drama"),
            film(3, "Copper Dusk", 1994, 132, 9.7f, "Mystery", "Noir"),
        )
    private val library = three + (4..18).map { film(it, "Invented Film $it", 1990 + it, if (it <= 12) 110 else 190, 6f, "Drama") }

    private fun page(
        films: List<QuickFilm>,
        checked: Boolean = true,
        who: List<HouseholdPerson> = people,
    ): QuickState {
        val open = QuickNight.withPeople(QuickNight.open(who[0].id, now, zone), who)
        val seen = if (checked) HouseholdSeen(who, who.associate { it.id to emptySet() }, emptyMap()) else null
        return QuickNight.withFilms(QuickNight.withSeen(open, seen, if (checked) who.associate { it.id to true } else emptyMap()), films)
    }

    private var q by mutableStateOf(page(library))

    private fun show(start: QuickState) {
        q = start
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides AsyncImagePreviewHandler { art },
                LocalInputModeManager provides keyboardMode,
            ) {
                MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
                    Surface(Modifier.fillMaxSize()) {
                        QuickNightScreen(
                            q = q,
                            art = { "https://x/${it.id}.jpg" },
                            onToggle = { q = QuickNight.toggle(q, it) },
                            onFinish = { q = QuickNight.finish(q, it) },
                            onPlay = {},
                            onPass = { q = QuickNight.pass(q, it) },
                            onAct = { q = QuickNight.act(q, it) },
                            onVote = {},
                            modifier = Modifier.background(JellytipPalette.Night).padding(start = 72.dp, end = 16.dp),
                        )
                    }
                }
            }
        }
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    /** OK on the remote, on the control that has the focus. */
    private fun press(
        tag: String,
        k: Key = Key.DirectionCenter,
    ) {
        compose.onNodeWithTag(tag).performKeyInput { pressKey(k) }
        settle()
    }

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/quicknight-$name.png")

    @Test
    fun normalForTwo() {
        show(QuickNight.toggle(page(library), people[1].id))
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
        compose.onNodeWithTag("quick-counts").assertTextContains("18 films neither has seen · 12 finish by 10:30 pm · Showing 3 of 12")
        shot("two")
    }

    @Test
    fun passKeepsTheFocusOnThatCard() {
        show(page(library))
        val before = q.slots
        compose.onNodeWithTag("quick-1-side").requestFocus()
        press("quick-1-side")
        settle()
        assertNotEquals(before[1], q.slots[1])
        assertEquals(before[0], q.slots[0])
        assertEquals(before[2], q.slots[2])
        compose.onNodeWithTag("quick-1-side").assertIsFocused()
        shot("passed")
    }

    @Test
    fun theArrowsReachEveryPart() {
        show(page(library))
        press("quick-0-play", Key.DirectionRight)
        compose.onNodeWithTag("quick-0-side").assertIsFocused()
        press("quick-0-side", Key.DirectionRight)
        compose.onNodeWithTag("quick-1-play").assertIsFocused()
        press("quick-1-play", Key.DirectionDown)
        compose.onNodeWithTag("quick-vote").assertIsFocused()
        press("quick-vote", Key.DirectionUp)
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
        press("quick-0-play", Key.DirectionUp)
        compose.onNode(hasClickAction() and isFocused()).assertTextContains("Ana")
        compose.onNodeWithTag("quick-2-side").requestFocus()
        settle()
        press("quick-2-side", Key.DirectionUp)
        compose.onNode(hasClickAction() and isFocused()).assertTextContains("Any time")
    }

    @Test
    fun notAnAdministrator() {
        show(page(library, checked = false))
        compose.onNodeWithTag("quick-note").assertTextContains("Only checked for Ana")
        shot("only-me")
    }

    @Test
    fun twoFilmsLeft() {
        show(page(three.take(2)))
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
        shot("two-left")
    }

    @Test
    fun passingTheLastFilmsLeadsToStartAgain() {
        show(page(three))
        for (i in listOf(0, 2, 1)) {
            compose.onNodeWithTag("quick-$i-side").requestFocus()
            press("quick-$i-side")
            settle()
            compose.onNodeWithTag("quick-$i-side").assertIsFocused()
            if (i == 0) shot("one-passed")
        }
        assertEquals(0, q.shown.size)
        shot("none-left")
        press("quick-1-side")
        settle()
        assertEquals(3, q.shown.size)
        compose.onNodeWithTag("quick-1-side").assertIsFocused()
    }

    @Test
    fun theFocusGoesToPlayWhenTheFilmsArriveAndTheClockLeavesItAlone() {
        show(QuickNight.withPeople(QuickNight.open(people[0].id, now, zone), people))
        compose.onNodeWithTag("quick-0-side").assertIsFocused()
        shot("loading")
        compose.runOnIdle { q = QuickNight.withFilms(q, library) }
        settle()
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
        compose.runOnIdle { q = QuickNight.tick(q, now + 40 * 60_000L) }
        settle()
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
        shot("later")
    }

    @Test
    fun aFilmTakenAwayUnderPlayLeavesTheFocusInItsPlace() {
        val start = page(three)
        show(QuickNight.finish(start, start.choices.last()))
        compose.onNodeWithTag("quick-2-play").requestFocus()
        settle()
        val gone = q.slots[2]
        compose.runOnIdle { q = QuickNight.withFilms(q, three.filter { it.id != gone } + film(9, "Long Invented Film", 2001, 200, 6f, "Drama")) }
        settle()
        assertEquals(null, q.slots[2])
        compose.onNodeWithTag("quick-2-side").assertIsFocused()
    }

    @Test
    fun manyPeopleScroll() {
        val many = people + listOf("Fay", "Gil", "Hana", "Ivo", "June").mapIndexed { i, n -> HouseholdPerson((5 + i).toString().repeat(32), n) }
        show(page(library, who = many))
        compose.onNode(hasClickAction() and hasText("June")).requestFocus()
        compose.onNode(hasClickAction() and hasText("June")).performKeyInput { pressKey(Key.DirectionCenter) }
        settle()
        compose.onNode(hasClickAction() and hasText("June")).assertIsFocused()
        assertEquals(setOf(many[0].id, many[9].id), q.chosen)
        shot("many-people")
    }
}
