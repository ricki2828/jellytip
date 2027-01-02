package com.github.damontecres.wholphin.jellytip.iptv

import org.junit.Assert.assertEquals
import org.junit.Test

/** The shapes of a real provider's list, with invented names. */
class ChannelNameTest {
    private val shapes =
        mapOf(
            "|NZ| ORB SPORTS 1" to "ORB SPORTS 1",
            "||AU|  Orb Nine" to "Orb Nine",
            "|GENERAL| ORB TV" to "ORB TV",
            "US| ORB WEATHER" to "ORB WEATHER",
            "US-P| ORB GOLAZO FHD" to "ORB GOLAZO FHD",
            "US: ORB CITY HD" to "ORB CITY HD",
            "CA EN: ORBNET ONE 4K" to "ORBNET ONE 4K",
            "(AU) ORB PLAY 100" to "ORB PLAY 100",
            "VIP: ORB SPORT 2 ᴿᴬᵂ" to "ORB SPORT 2 RAW",
            "|UK| ORB SPORTS ᵁᴴᴰ" to "ORB SPORTS UHD",
            "ORB | HARBOUR ROCKETS" to "ORB · HARBOUR ROCKETS",
            "NY | Elmview |  ORB 18" to "Elmview · ORB 18",
            "ORB: ORB TV HD" to "ORB TV HD",
            "ORB US 17|  Herons vs. Rockets (2027-01-02 01:28:00)" to "ORB US 17 · Herons vs. Rockets",
            "Harbour Herons vs Salt Rockets @ Jan 1 8:00 PM :ORB  04" to "Harbour Herons vs Salt Rockets · ORB 04",
            ":Orb Sports  02" to "Orb Sports 02",
            "✦ ✦ ✦  ORB TV PPV ✦ ✦ ✦" to "ORB TV PPV",
            "####### ORB PPV ⱽᴵᴾ #######" to "ORB PPV VIP",
        )

    @Test
    fun `the name without the provider's marks, and cleaning twice changes nothing`() {
        for ((sent, shown) in shapes) {
            assertEquals(sent, shown, ChannelName.clean(sent))
            assertEquals(shown, ChannelName.clean(shown))
        }
    }

    @Test
    fun `a plain name stays as it is`() {
        for (n in listOf("Orb One", "ORB SPORTS 24/7", "F1: Orb Grand Prix", "Orb 7:30 News", "Ōrb Māori", "Orb+1", "ORB (XYZQ) Harbour")) assertEquals(n, ChannelName.clean(n))
    }

    @Test
    fun `nothing left keeps the name as sent`() {
        assertEquals("US|", ChannelName.clean("US|"))
        assertEquals("", ChannelName.clean(""))
    }

    @Test
    fun `a game's sheet names the feed, not the game again`() {
        assertEquals("ORB US 17", ChannelName.feedOf("ORB US 17|  Herons vs. Rockets (2027-01-02 01:28:00)"))
        assertEquals("ORB 04", ChannelName.feedOf("Harbour Herons vs Salt Rockets @ Jan 1 8:00 PM :ORB  04"))
        assertEquals("ORB SPORTS 1", ChannelName.feedOf("|NZ| ORB SPORTS 1"))
        assertEquals("ORB · News at Six", ChannelName.feedOf("ORB | News at Six"))
        // Only the game is known: better than nothing
        assertEquals("Herons v Rockets", ChannelName.feedOf("Herons v Rockets"))
    }

    @Test
    fun `two choices that read the same get their country, when it differs`() {
        assertEquals(listOf("ORB HD (US-P)", "ORB HD (CA)", "QIX"), ChannelName.feeds(listOf("US-P| ORB HD", "CA| ORB HD", "US| QIX")))
        assertEquals(listOf("ORB · HERONS", "ORB · HERONS"), ChannelName.feeds(listOf("ORB | HERONS", "ORB| HERONS")))
        assertEquals(listOf("ORB HD (VIP US-P)", "ORB HD (VIP CA)"), ChannelName.feeds(listOf("VIP: US-P| ORB HD", "VIP: CA| ORB HD")))
    }
}
