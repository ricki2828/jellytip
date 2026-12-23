package com.github.damontecres.wholphin.jellytip.search

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import io.mockk.every
import io.mockk.mockk
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.operations.ImageApi

/** A TV for the Search page: 960 x 540 dp, the side menu's place on the left (one stop, "rail"), drawn posters instead of pictures. */
@OptIn(ExperimentalCoilApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun SearchStage(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalInspectionMode provides true,
        LocalAsyncImagePreviewHandler provides AsyncImagePreviewHandler { r -> poster(r.data.toString()).asImage() },
        LocalImageUrlService provides stageImages,
        LocalInputModeManager provides remoteMode,
    ) {
        MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
            Surface(Modifier.fillMaxSize()) {
                Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                    Box(Modifier.fillMaxHeight().width(60.dp).background(Color(0xFF0B0B0D)).testTag("rail").focusable())
                    Box(Modifier.fillMaxSize().padding(start = 72.dp, end = 16.dp)) { content() }
                }
            }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private val remoteMode =
    object : InputModeManager {
        override val inputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
    }

private val stageImages by lazy {
    val api = mockk<ApiClient>()
    every { api.baseUrl } returns "http://localhost"
    every { api.createUrl(any(), any(), any(), any()) } answers { callOriginal() }
    every { api.imageApi } returns ImageApi(api)
    ImageUrlService(api)
}

/** A made-up poster: two colours and a disc, picked by its link. */
private fun poster(seed: String): android.graphics.Bitmap {
    val h = (seed.hashCode() and 0xFFFF)
    val b = android.graphics.Bitmap.createBitmap(208, 312, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    val top = Color.hsv((h % 360).toFloat(), 0.55f, 0.42f).toArgb()
    p.shader = android.graphics.LinearGradient(0f, 0f, 120f, 312f, top, 0xFF101014.toInt(), android.graphics.Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, 208f, 312f, p)
    p.shader = null
    p.color = Color.hsv(((h * 7) % 360).toFloat(), 0.5f, 0.85f).toArgb()
    c.drawCircle(40f + h % 130, 90f + h % 60, 46f, p)
    return b
}

internal fun ComposeContentTestRule.focusedTag(): String {
    val nodes = onAllNodes(isFocused()).fetchSemanticsNodes()
    return nodes.firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) } ?: "nothing (${nodes.size} focused)"
}

internal fun ComposeContentTestRule.press(key: androidx.compose.ui.input.key.Key): String {
    onNode(isFocused()).performKeyInput { pressKey(key) }
    waitForIdle()
    return focusedTag()
}

/** What has the focus every 100 ms while [key] is held for [ms]. */
internal fun ComposeContentTestRule.hold(
    key: androidx.compose.ui.input.key.Key,
    ms: Int = 3_000,
): List<String> {
    onNode(isFocused()).performKeyInput { keyDown(key) }
    waitForIdle()
    val seen =
        List(ms / 100) {
            onNode(isFocused()).performKeyInput { advanceEventTime(100) }
            // The key repeats on the test clock, which stands still while nothing on screen moves
            mainClock.advanceTimeBy(100)
            waitForIdle()
            focusedTag()
        }
    onNode(isFocused()).performKeyInput { keyUp(key) }
    waitForIdle()
    return seen
}
