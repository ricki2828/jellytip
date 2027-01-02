package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.platform.testTag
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
import com.github.damontecres.wholphin.jellytip.household.HouseholdPick
import com.github.damontecres.wholphin.jellytip.household.HouseholdPicks
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.HouseholdWhy
import com.github.damontecres.wholphin.jellytip.household.HouseholdWhyKind
import com.github.damontecres.wholphin.jellytip.movienight.QuickFilm
import com.github.damontecres.wholphin.jellytip.movienight.QuickNight
import com.github.damontecres.wholphin.jellytip.movienight.QuickNightScreen
import com.github.damontecres.wholphin.jellytip.movienight.QuickProfile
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
        return QuickNight.withFilms(QuickNight.withSeen(open, seen, if (checked) who.associate { it.id to QuickProfile.FULL } else emptyMap()), films)
    }

    private var q by mutableStateOf(page(library))

    private fun show(
        start: QuickState,
        menu: Boolean = false,
    ) {
        q = start
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides AsyncImagePreviewHandler { art },
                LocalInputModeManager provides keyboardMode,
            ) {
                MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
                    Surface(Modifier.fillMaxSize()) {
                        if (menu) Box(Modifier.size(20.dp).testTag("menu").focusable())
                        QuickNightScreen(
                            q = q,
                            art = { "https://x/${it.id}.jpg" },
                            onToggle = { q = QuickNight.toggle(q, it) },
                            onFinish = { q = QuickNight.finish(q, it) },
                            onShort = { q = QuickNight.short(q, it) },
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
        compose.mainClock.advanceTimeBy(700)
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
    fun underAHundredMinutes() {
        show(page(library + (20..22).map { film(it, "Short Film $it", 1990 + it, 92, 6f, "Comedy") }))
        press("quick-0-play", Key.DirectionUp)
        compose.onNodeWithTag("quick-short").requestFocus()
        press("quick-short")
        compose.onNodeWithTag("quick-short").assertIsFocused()
        compose.onNodeWithTag("quick-counts").assertTextContains("21 films Ana has not seen · 3 under 100m finish by 10:30 pm · Showing 3 of 3")
        shot("short")
        press("quick-short")
        assertEquals(false, q.short)
        // No short film at all: one button leads back, and the focus stays on it
        compose.runOnIdle { q = QuickNight.short(page(library), true) }
        settle()
        compose.onNodeWithTag("quick-${q.anchor}-side").requestFocus()
        settle()
        shot("short-none")
        press("quick-${q.anchor}-side")
        settle()
        assertEquals(3, q.shown.size)
    }

    @Test
    fun notAnAdministrator() {
        show(page(library, checked = false))
        compose.onNodeWithTag("quick-note").assertTextContains("Could not check Bo and 3 others")
        compose.onNodeWithTag("quick-counts").assertTextContains("18 films not marked as seen by Ana · 12 finish by 10:30 pm · Showing 3 of 12")
        shot("only-me")
    }

    @Test
    fun aLimitedProfile() {
        show(QuickNight.withSeen(q, q.seen, q.profiles + (people[2].id to QuickProfile.LIMITED)))
        compose.onNodeWithTag("quick-note").assertTextContains("Cy can't open every film")
        shot("limited")
    }

    /** Pass on place 2, then a late answer leaves one film: nothing to do in place 2 any more. */
    @Test
    fun aPassButtonTakenAwayHandsTheFocusToAFilm() {
        show(page(three))
        compose.onNodeWithTag("quick-1-side").requestFocus()
        settle()
        val keep = q.film(0)!!
        compose.runOnIdle { q = QuickNight.withFilms(q, three.map { if (it.id == keep.id) it else it.copy(mine = true) }) }
        settle()
        assertEquals(listOf(keep), q.shown)
        compose.onNodeWithTag("quick-1-side").assertDoesNotExist()
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
    }

    @Test
    fun aPassButtonTakenAwayWithTheLastFilmHandsTheFocusToTheOneButtonLeft() {
        show(page(three))
        compose.onNodeWithTag("quick-2-side").requestFocus()
        settle()
        compose.runOnIdle { q = QuickNight.withFilms(q, three.map { it.copy(mine = true) }) }
        settle()
        assertEquals(0, q.shown.size)
        compose.onNodeWithTag("quick-0-side").assertIsFocused()
    }

    /** The cards stay the same, only the button of the empty place goes. */
    @Test
    fun anEmptyPlacesButtonTakenAwayHandsTheFocusToAFilm() {
        show(QuickNight.pass(page(three), 2))
        compose.onNodeWithTag("quick-2-side").requestFocus()
        settle()
        val passed = q.passed.single()
        val before = q.slots
        compose.runOnIdle { q = QuickNight.withFilms(q, three.map { if (it.id == passed) it.copy(mine = true) else it }) }
        settle()
        assertEquals(before, q.slots)
        compose.onNodeWithTag("quick-2-side").assertDoesNotExist()
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
    }

    @Test
    fun aLateAnswerDoesNotTakeTheFocusBackFromTheMenu() {
        show(page(three), menu = true)
        compose.onNodeWithTag("quick-1-play").requestFocus()
        settle()
        compose.onNodeWithTag("menu").requestFocus()
        settle()
        compose.runOnIdle { q = QuickNight.withFilms(q, three.map { it.copy(mine = true) }) }
        settle()
        assertEquals(0, q.shown.size)
        compose.onNodeWithTag("menu").assertIsFocused()
    }

    /** Bo's profile turns out to be a kid's while the focus is on its chip. */
    private fun boIsAKid(start: QuickState) {
        show(start)
        compose.onNodeWithTag("quick-person-Bo").requestFocus()
        settle()
        compose.onNodeWithTag("quick-person-Bo").assertIsFocused()
        val seen = HouseholdSeen(people, people.associate { it.id to emptySet() }, emptyMap())
        compose.runOnIdle { q = QuickNight.withSeen(q, seen, people.associate { it.id to QuickProfile.FULL } + (people[1].id to QuickProfile.KID)) }
        settle()
        compose.onNodeWithTag("quick-person-Bo").assertDoesNotExist()
        compose.onNodeWithTag("quick-person-Ana").assertIsFocused()
    }

    @Test
    fun aKidsGreyChipTakenAwayHandsTheFocusToTheSignedInPerson() = boIsAKid(page(library, checked = false))

    @Test
    fun aKidsChipThatCouldBeChosenDoesTheSame() = boIsAKid(page(library))

    /** OK on the button that has just become Pass, 100 ms after the film came. */
    private fun quickSecondOk() {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithTag("quick-0-side").assertTextContains("Pass")
        compose.onNodeWithTag("quick-0-side").performKeyInput { pressKey(Key.DirectionCenter) }
        compose.mainClock.advanceTimeBy(100)
        compose.mainClock.autoAdvance = true
        settle()
    }

    @Test
    fun aSecondOkOnLoadingPassesNothing() {
        show(QuickNight.withPeople(QuickNight.open(people[0].id, now, zone), people))
        press("quick-0-side")
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { q = QuickNight.withFilms(q, three) }
        quickSecondOk()
        assertEquals(emptySet<String>(), q.passed)
        press("quick-0-side")
        assertEquals(1, q.passed.size)
    }

    @Test
    fun aSecondOkOnStartAgainPassesNothing() {
        show(page(three))
        compose.onNodeWithTag("quick-0-side").requestFocus()
        press("quick-0-side")
        assertEquals(1, q.passed.size)
        compose.onNodeWithTag("quick-0-side").assertTextContains("Start again")
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag("quick-0-side").performKeyInput { pressKey(Key.DirectionCenter) }
        quickSecondOk()
        assertEquals(emptySet<String>(), q.passed)
        assertEquals(3, q.shown.size)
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

    private fun pick(
        n: Int,
        score: Float,
        vararg why: HouseholdWhy,
    ) = HouseholdPick(n.toString().padStart(32, '0'), 1000 + n, score, emptyMap(), why.toList())

    private fun why(
        kind: HouseholdWhyKind,
        name: String,
        vararg who: HouseholdPerson,
    ) = HouseholdWhy(kind, name, who.map { it.id }.toSet())

    @Test
    fun picksBothFitsYouBoth() {
        val ana = people[0]
        val bo = people[1]
        val picks =
            HouseholdPicks(
                setOf(ana.id, bo.id),
                emptySet(),
                listOf(
                    pick(1, 0.99f, why(HouseholdWhyKind.GENRE, "Crime", ana, bo), why(HouseholdWhyKind.GENRE, "Thriller", ana, bo)),
                    pick(2, 0.90f, why(HouseholdWhyKind.GENRE, "Comedy", ana, bo), why(HouseholdWhyKind.GENRE, "Drama", ana, bo)),
                    pick(3, 0.80f, why(HouseholdWhyKind.GENRE, "Mystery", ana, bo), why(HouseholdWhyKind.GENRE, "Noir", ana, bo)),
                ),
            )
        show(QuickNight.withPicks(QuickNight.toggle(page(library), bo.id), picks))
        compose.onNodeWithTag("quick-0-play").assertIsFocused()
        compose.onNodeWithTag("quick-0-why").assertTextContains("Fits you both: Crime, Thriller")
        shot("picks-both")
    }

    @Test
    fun picksNothingInCommon() {
        val ana = people[0]
        val bo = people[1]
        val picks =
            HouseholdPicks(
                setOf(ana.id, bo.id),
                emptySet(),
                listOf(
                    pick(1, 0.99f, why(HouseholdWhyKind.GENRE, "Crime", ana), why(HouseholdWhyKind.GENRE, "Thriller", bo)),
                    pick(2, 0.90f, why(HouseholdWhyKind.GENRE, "Comedy", ana), why(HouseholdWhyKind.GENRE, "Drama", bo)),
                    pick(3, 0.80f, why(HouseholdWhyKind.GENRE, "Mystery", ana), why(HouseholdWhyKind.GENRE, "Noir", bo)),
                ),
            )
        show(QuickNight.withPicks(QuickNight.toggle(page(library), bo.id), picks))
        compose.onNodeWithTag("quick-0-why").assertTextContains("Ana: Crime · Bo: Thriller")
        shot("picks-split")
    }

    @Test
    fun picksOnePerson() {
        val ana = people[0]
        val picks =
            HouseholdPicks(
                setOf(ana.id),
                emptySet(),
                listOf(
                    pick(1, 0.99f, why(HouseholdWhyKind.GENRE, "Crime", ana), why(HouseholdWhyKind.GENRE, "Thriller", ana)),
                    pick(2, 0.90f, why(HouseholdWhyKind.GENRE, "Comedy", ana)),
                    pick(3, 0.80f),
                ),
            )
        show(QuickNight.withPicks(page(library), picks))
        compose.onNodeWithTag("quick-0-why").assertTextContains("For Ana: Crime, Thriller")
        compose.onNodeWithTag("quick-2-why").assertDoesNotExist()
        shot("picks-one")
    }

    @Test
    fun picksOnAList() {
        val ana = people[0]
        val bo = people[1]
        val picks =
            HouseholdPicks(
                setOf(ana.id, bo.id),
                emptySet(),
                listOf(
                    pick(1, 0.99f, why(HouseholdWhyKind.LIST, "", ana)),
                    pick(2, 0.90f, why(HouseholdWhyKind.LIST, "", ana), why(HouseholdWhyKind.GENRE, "Comedy", bo)),
                    pick(3, 0.80f, why(HouseholdWhyKind.LIST, "", ana, bo)),
                ),
            )
        show(QuickNight.withPicks(QuickNight.toggle(page(library), bo.id), picks))
        compose.onNodeWithTag("quick-0-why").assertTextContains("On Ana's list")
        compose.onNodeWithTag("quick-1-why").assertTextContains("On Ana's list · Bo: Comedy")
        compose.onNodeWithTag("quick-2-why").assertTextContains("On both lists")
        shot("picks-list")
    }

    @Test
    fun picksLoadingKeepsFocusOnChip() {
        val ana = people[0]
        val bo = people[1]
        show(page(library))
        compose.onNodeWithTag("quick-person-Bo").requestFocus()
        settle()
        compose.onNodeWithTag("quick-person-Bo").assertIsFocused()
        compose.runOnIdle { q = QuickNight.startPicking(QuickNight.toggle(q, bo.id)) }
        settle()
        compose.onNodeWithTag("quick-picking").assertTextContains("Finding films for Ana and Bo")
        compose.onNodeWithTag("quick-picking-0").assertExists()
        compose.onNodeWithTag("quick-picking-1").assertExists()
        compose.onNodeWithTag("quick-picking-2").assertExists()
        compose.onNodeWithTag("quick-person-Bo").assertIsFocused()
        shot("picks-loading")
        val picks = HouseholdPicks(setOf(ana.id, bo.id), emptySet(), listOf(pick(1, 0.99f, why(HouseholdWhyKind.GENRE, "Crime", ana, bo))))
        compose.runOnIdle { q = QuickNight.withPicks(q, picks) }
        settle()
        compose.onNodeWithTag("quick-person-Bo").assertIsFocused()
        compose.onNodeWithTag("quick-0-why").assertTextContains("Fits you both: Crime")
    }

    @Test
    fun picksNotEnoughHistory() {
        val ana = people[0]
        val cy = people[2]
        val picks =
            HouseholdPicks(
                setOf(ana.id, cy.id),
                setOf(cy.id),
                listOf(
                    pick(1, 0.99f, why(HouseholdWhyKind.GENRE, "Crime", ana)),
                    pick(2, 0.90f, why(HouseholdWhyKind.GENRE, "Comedy", ana)),
                    pick(3, 0.80f, why(HouseholdWhyKind.GENRE, "Mystery", ana)),
                ),
            )
        show(QuickNight.withPicks(QuickNight.toggle(page(library), cy.id), picks))
        compose.onNodeWithTag("quick-note").assertTextContains("Not enough history for Cy yet")
        compose.onNodeWithTag("quick-0-why").assertTextContains("For Ana: Crime")
        shot("picks-unknown")
    }

    @Test
    fun picksLongNames() {
        val longPeople =
            listOf(
                HouseholdPerson("a".repeat(32), "Alexandria"),
                HouseholdPerson("b".repeat(32), "Bartholomew"),
            )
        val alex = longPeople[0]
        val bart = longPeople[1]
        val picks =
            HouseholdPicks(
                setOf(alex.id, bart.id),
                emptySet(),
                listOf(
                    pick(1, 0.99f, why(HouseholdWhyKind.PERSON, "Christopher-Sebastian Montclair", alex, bart), why(HouseholdWhyKind.GENRE, "Science Fiction", alex, bart)),
                    pick(2, 0.90f, why(HouseholdWhyKind.PERSON, "Christopher-Sebastian Montclair", alex), why(HouseholdWhyKind.GENRE, "Science Fiction", bart)),
                    pick(3, 0.80f, why(HouseholdWhyKind.LIST, "", alex), why(HouseholdWhyKind.GENRE, "Science Fiction", bart)),
                ),
            )
        show(QuickNight.withPicks(QuickNight.toggle(page(library, who = longPeople), bart.id), picks))
        compose.onNodeWithTag("quick-0-why").assertTextContains("Fits you both: Christopher-Sebastian Montclair, Science Fiction")
        compose.onNodeWithTag("quick-1-why").assertTextContains("Alexandria: Christopher-Sebastian Montclair · Bartholomew: Science Fiction")
        compose.onNodeWithTag("quick-2-why").assertTextContains("On Alexandria's list · Bartholomew: Science Fiction")
        shot("picks-long")
    }
}
