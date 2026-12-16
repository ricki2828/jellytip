package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * P2.3 (review 1): the ribbon arriving as a new entry 0 while focus is on the stage's actions. A keyed LazyColumn keeps its
 * anchor on the old first row, so without [revealInsertedTop] the ribbon lands above the viewport; with it, it is shown.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RibbonLateInsertTest {
    @get:Rule
    val compose = createComposeRule()

    private var keys by mutableStateOf(listOf("row-0", "row-1", "row-2"))
    private lateinit var state: LazyListState
    private lateinit var scope: CoroutineScope

    private fun setUp() {
        compose.setContent {
            state = rememberLazyListState()
            scope = rememberCoroutineScope()
            LazyColumn(state = state, modifier = Modifier.height(300.dp)) {
                items(keys, key = { it }) { Box(Modifier.fillMaxWidth().height(100.dp).testTag(it)) }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun withoutRevealTheRibbonIsAboveTheViewport() {
        setUp()
        keys = listOf("night-ribbon") + keys
        compose.waitForIdle()
        // The premise of the fix: the old first row keeps the top, the ribbon is entry 0 above it
        assertEquals(1, state.firstVisibleItemIndex)
    }

    @Test
    fun revealShowsTheInsertedRibbon() {
        setUp()
        keys = listOf("night-ribbon") + keys
        scope.launch { state.revealInsertedTop() }
        compose.waitForIdle()
        assertEquals(0, state.firstVisibleItemIndex)
        compose.onNodeWithTag("night-ribbon").assertIsDisplayed()
    }
}
