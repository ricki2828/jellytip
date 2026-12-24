package com.github.damontecres.wholphin.jellytip.playback

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** After Next: the title that is coming is named while its place is read, and a quick answer shows nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land")
class OpeningNoticeTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the title that is coming is named, not at once`() {
        rule.mainClock.autoAdvance = false
        rule.setContent { JellytipOpeningNotice("Slack Tide") }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Opening Slack Tide\u2026").assertDoesNotExist()
        rule.mainClock.advanceTimeBy(200)
        rule.onNodeWithText("Opening Slack Tide\u2026").assertIsDisplayed()
    }
}
