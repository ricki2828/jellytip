package com.github.damontecres.wholphin.jellytip.shots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.channels.ChanItem
import com.github.damontecres.wholphin.jellytip.channels.ChanType
import com.github.damontecres.wholphin.jellytip.channels.ChannelDef
import com.github.damontecres.wholphin.jellytip.channels.ChannelMark
import com.github.damontecres.wholphin.jellytip.channels.ChannelRow
import com.github.damontecres.wholphin.jellytip.channels.MyChannelsGuide
import com.github.damontecres.wholphin.jellytip.channels.SavedPlace
import com.github.damontecres.wholphin.jellytip.channels.Sched
import com.github.damontecres.wholphin.jellytip.channels.Slot
import com.github.damontecres.wholphin.jellytip.channels.TICKS_PER_SECOND
import com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

/** The My Channels guide with made-up channels and films, 960x540 dp, keyboard input mode. The 48 dp on the left are the menu's. */
@OptIn(ExperimentalCoilApi::class, ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class MyChannelsGuideShotsTest {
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

    private val min = 60_000L
    private val now = 20 * 60 * min

    private fun film(
        id: String,
        name: String,
        year: Int,
        minutes: Long,
    ) = ChanItem(id = id, name = name, type = "Movie", year = year, runTimeTicks = minutes * 60 * TICKS_PER_SECOND)

    private val ferry = film("ferry", "Glass Ferry", 1996, 108)

    private fun row(
        n: Int,
        name: String,
        blurb: String,
        inMin: Long,
        vararg items: ChanItem,
        type: ChanType = ChanType.MOVIE,
    ): ChannelRow {
        var t = now - inMin * min
        val slots =
            items.map { i ->
                val end = t + i.runTimeTicks!! / 10_000
                Slot(i, t, end).also { t = end }
            }
        return ChannelRow(ChannelDef("c$n", name, blurb, type), n, Sched(slots, inMin * 60, 0.3))
    }

    private val rows =
        listOf(
            row(101, "90s Thrillers", "Thrillers from 1990 to 1999", 40, ferry, film("north", "Winterless North", 1998, 114), film("buoy", "Red Buoy", 1992, 96), film("pier", "Cold Pier", 1999, 100)),
            row(
                102,
                "Dry Comedies",
                "Half-hour comedy episodes",
                12,
                ChanItem("e1", "Low Tide", type = "Episode", seriesName = "Corner Shop", season = 2, episode = 5, runTimeTicks = 25 * 60 * TICKS_PER_SECOND),
                ChanItem("e2", "High Water", type = "Episode", seriesName = "Corner Shop", season = 2, episode = 6, runTimeTicks = 24 * 60 * TICKS_PER_SECOND),
                type = ChanType.EPISODE,
            ),
            row(103, "Late Night Noir", "Dark stories after dark", 45, film("quay", "Night Quay", 1951, 105), film("x", "The Remarkable Second Voyage of the Northern Harbour Watch", 1953, 99)),
            row(104, "Harbour Weekend", "Films by the water", 30, film("cross", "The Long Crossing", 2004, 108), ferry),
            row(105, "Quiet Mornings", "Slow and short", 5, film("dawn", "Dawn Ferry", 2011, 88), ferry),
        )

    private val pressed = mutableListOf<String>()

    private fun show(
        saved: Map<String, SavedPlace> = mapOf("c101" to SavedPlace(ferry, 22 * min)),
        list: List<ChannelRow> = rows,
        note: String? = null,
        lastId: String? = null,
    ) {
        compose.setContent {
            CompositionLocalProvider(
                LocalInspectionMode provides true,
                LocalAsyncImagePreviewHandler provides AsyncImagePreviewHandler { art },
                LocalInputModeManager provides keyboardMode,
            ) {
                MaterialTheme(colorScheme = PurpleThemeColors.darkScheme) {
                    Surface(Modifier.fillMaxSize()) {
                        MyChannelsGuide(
                            rows = list,
                            nowMs = now,
                            saved = saved,
                            marks = mapOf("north" to ChannelMark(false, 42 * min), "buoy" to ChannelMark(false, 0), "pier" to ChannelMark(true, 0)),
                            me = "Bo",
                            lastId = lastId,
                            note = note,
                            art = { "https://x/${it?.id}.jpg" },
                            onNext = {},
                            onResume = { pressed += "resume ${it.number}" },
                            onTune = { r, start -> pressed += "${if (start) "start" else "live"} ${r.number}" },
                            modifier = Modifier.padding(start = 48.dp),
                            zone = ZoneId.of("UTC"),
                        )
                    }
                }
            }
        }
        settle()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    private fun press(keys: List<Key>) =
        keys.forEach {
            compose.onRoot().performKeyInput { pressKey(it) }
            settle()
        }

    private fun focused(label: String) = compose.onNode(hasText(label, substring = true) and hasClickAction()).assertIsFocused()

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/my-channels-$name.png")

    @Test
    fun okOnAChannelWithASavedPlaceAsksFirst() {
        show()
        focused("90s Thrillers")
        shot("list-focused")
        press(listOf(Key.DirectionCenter))
        assertEquals(emptyList<String>(), pressed)
        focused("Resume saved place")
        shot("saved-place")
        press(listOf(Key.DirectionCenter, Key.DirectionRight, Key.DirectionCenter, Key.DirectionRight, Key.DirectionCenter))
        assertEquals(listOf("resume 101", "live 101", "start 101"), pressed)
    }

    @Test
    fun withoutAPlaceOkJoinsAndRightGoesToTheButtons() {
        show()
        press(listOf(Key.DirectionDown, Key.DirectionDown))
        focused("Late Night Noir")
        press(listOf(Key.DirectionCenter))
        assertEquals(listOf("live 103"), pressed)
        press(listOf(Key.DirectionRight))
        focused("Tune in live")
        compose.onNode(hasText("Resume saved place")).assertDoesNotExist()
        shot("no-place")
        press(listOf(Key.DirectionDown, Key.DirectionUp))
        focused("Tune in live")
        press(listOf(Key.DirectionLeft))
        focused("Late Night Noir")
    }

    @Test
    fun aPlaceInAnotherFilmThanTheOneOnNow() {
        show(saved = mapOf("c102" to SavedPlace(rows[1].sched.slots[1].item, 9 * min)), lastId = "c102")
        focused("Dry Comedies")
        shot("place-in-another-episode")
    }

    @Test
    fun theLastChannelIsReachable() {
        show(lastId = "c105")
        focused("Quiet Mornings")
        shot("last-channel")
    }

    @Test
    fun nothingToShow() {
        show(list = emptyList(), saved = emptyMap(), note = "Not enough in your library for any channel yet.")
        shot("empty")
    }
}
