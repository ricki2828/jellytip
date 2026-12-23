package com.github.damontecres.wholphin.jellytip.nav

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalComposeUiApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class ZzDiagTest {
    @get:Rule
    val compose = createComposeRule()

    @Composable
    private fun Tile(n: String) = Box(Modifier.size(40.dp).testTag(n).focusable())

    @Test
    fun variants() {
        var variant by mutableStateOf(0)
        var tick by mutableStateOf(0)
        val page = FocusRequester()
        val here = FocusRequester()
        var log = ""
        val mine =
            Modifier
                .focusProperties {
                    onExit = { log += " save=${here.saveFocusedChild()}" }
                    onEnter = { log += " restore=${here.restoreFocusedChild()}" }
                }.focusRequester(here)
                .focusGroup()
        val std = Modifier.focusRestorer().focusGroup()
        compose.setContent {
            RemoteTv {
                Column {
                    Tile("out")
                    Box(Modifier.focusRequester(page)) {
                        androidx.compose.runtime.key(variant) {
                            val outer = if (variant % 2 == 0) mine else std
                            Column(outer) {
                                Row(Modifier.focusGroup()) { Tile("tab$tick".take(3)) }
                                when (variant / 2) {
                                    0 -> Row(std) { repeat(2) { Tile("a$it") } }
                                    1 -> Row(Modifier.focusGroup()) { repeat(2) { Tile("a$it") } }
                                    2 -> repeat(2) { r -> Row(std) { repeat(2) { Tile(if (r == 1) "a$it" else "b$it") } } }
                                    3 -> Tile("a1")
                                    4 -> Column(std) { repeat(2) { r -> Row(std) { repeat(2) { Tile(if (r == 1) "a$it" else "b$it") } } } }
                                }
                            }
                        }
                    }
                }
            }
        }
        val out = StringBuilder("flag=${ComposeUiFlags.isFocusRestorationEnabled}")
        for (v in 0..9) {
            for (re in listOf(false, true)) {
                compose.runOnUiThread { variant = v }
                compose.waitForIdle()
                log = ""
                compose.onNodeWithTag("a1").requestFocus()
                compose.waitForIdle()
                log += " |"
                compose.onNodeWithTag("out").requestFocus()
                if (re) compose.runOnUiThread { tick++ }
                compose.waitForIdle()
                log += " |"
                val ok = compose.runOnUiThread { page.requestFocus() }
                compose.waitForIdle()
                out.append("\n v$v re=$re ok=$ok -> ${compose.onWhat()} $log")
            }
        }
        assertEquals("", out.toString())
    }
}
