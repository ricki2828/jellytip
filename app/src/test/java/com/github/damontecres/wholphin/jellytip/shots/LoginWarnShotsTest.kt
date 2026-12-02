package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.JellytipLoginCard
import com.github.damontecres.wholphin.jellytip.iptv.JellytipLoginHealth
import com.github.damontecres.wholphin.jellytip.iptv.JellytipLoginNoticePill
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/*
 * IPTV login warning shots (Roborazzi inside the CI Robolectric step): the Home notice pill over a dark stand-in for the hero
 * (the real Home needs the whole page graph), the expired card where the guide would be, and the Settings line text.
 * w960dp-h540dp-land-xhdpi like the other shots.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class LoginWarnShotsTest {
    @get:Rule
    val compose = createComposeRule()

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
    }

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    @Composable
    private fun Tv(content: @Composable () -> Unit) {
        MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
            Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) { content() } }
        }
    }

    private fun health(
        s: JellytipLoginHealth.State,
        days: Int? = null,
    ) = JellytipLoginHealth.Health(s, days, 1L, null)

    @Test
    fun homeNoticeExpiring() {
        val line = JellytipLoginHealth.homeLine(health(JellytipLoginHealth.State.Expiring, 5))!!
        compose.setContent { Tv { Box(Modifier.fillMaxSize()) { JellytipLoginNoticePill(line, Modifier.align(Alignment.BottomStart).padding(start = 96.dp, bottom = 12.dp)) } } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("loginwarn-home-notice"))
    }

    @Test
    fun expiredCard() {
        compose.setContent { Tv { Box(Modifier.padding(start = 96.dp, top = 80.dp, end = 32.dp)) { JellytipLoginCard(health(JellytipLoginHealth.State.Expired)) } } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("loginwarn-expired-card"))
    }

    @Test
    fun settingsLine() {
        val line = JellytipLoginHealth.settingsLine(health(JellytipLoginHealth.State.Expiring, 5))!!
        compose.setContent {
            Tv {
                Column(Modifier.padding(start = 96.dp, top = 60.dp)) {
                    Text("IPTV login", color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontSize = 18.sp)
                    Text(line, color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontFamily = JellytipFontFamily, fontSize = 16.sp)
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(out("loginwarn-settings-line"))
    }
}
