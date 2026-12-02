package com.github.damontecres.wholphin.jellytip.askchat

import org.junit.Assert.assertEquals
import org.junit.Test

class AskChatTitleTest {
    @Test
    fun emptyStateIsTheOneSearchBoxAndAConversationIsChat() {
        assertEquals("Search or describe what you want", chatTitle(true))
        assertEquals("Chat", chatTitle(false))
    }
}
