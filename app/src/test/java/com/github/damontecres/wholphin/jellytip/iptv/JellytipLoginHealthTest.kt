package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.iptv.JellytipLoginHealth.Health
import com.github.damontecres.wholphin.jellytip.iptv.JellytipLoginHealth.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class JellytipLoginHealthTest {
    private fun h(
        s: State,
        days: Int? = null,
        msg: String? = null,
    ) = Health(s, days, 1L, msg)

    @Test
    fun absentOrUnreadableKeyShowsNothing() {
        assertNull(JellytipLoginHealth.parse("""{"providers":[]}"""))
        assertNull(JellytipLoginHealth.parse("not json"))
        assertNull(JellytipLoginHealth.parse("""{"login":{"state":"weird"}}"""))
        assertNull(JellytipLoginHealth.homeLine(null))
        assertNull(JellytipLoginHealth.settingsLine(null))
        assertNull(JellytipLoginHealth.cardText(null))
    }

    @Test
    fun parsesTheServerShape() {
        val x = JellytipLoginHealth.parse("""{"providers":[],"login":{"state":"expiring","expiresAt":1801234567,"daysLeft":5,"checkedAt":1796199000,"message":"Your IPTV login expires in 5 days."}}""")!!
        assertEquals(State.Expiring, x.state)
        assertEquals(5, x.daysLeft)
        assertEquals(1796199000L, x.checkedAt)
        val none = JellytipLoginHealth.parse("""{"login":{"state":"ok","expiresAt":null,"daysLeft":null,"checkedAt":null,"message":"x"}}""")!!
        assertNull(none.daysLeft)
        assertNull(none.checkedAt)
    }

    @Test
    fun homeLinePerState() {
        assertNull(JellytipLoginHealth.homeLine(h(State.Ok)))
        assertNull(JellytipLoginHealth.homeLine(h(State.Unknown)))
        assertEquals("Your IPTV login expires in 5 days.", JellytipLoginHealth.homeLine(h(State.Expiring, 5)))
        assertEquals("Your IPTV login expires in 1 day.", JellytipLoginHealth.homeLine(h(State.Expiring, 1)))
        assertEquals("Your IPTV login expires in less than a day.", JellytipLoginHealth.homeLine(h(State.Expiring, 0)))
        assertEquals("Your IPTV login has expired.", JellytipLoginHealth.homeLine(h(State.Expired)))
        assertEquals("The IPTV provider isn't answering right now.", JellytipLoginHealth.homeLine(h(State.Down)))
    }

    @Test
    fun serverMessageIsOnlyAPlainFallback() {
        assertEquals("Your IPTV login expires soon.", JellytipLoginHealth.homeLine(h(State.Expiring, null, "see http://host.example/x")))
        assertEquals("Soon, it ends.", JellytipLoginHealth.homeLine(h(State.Expiring, null, "Soon, it ends.")))
        assertNull(JellytipLoginHealth.plain("provider.example.com refused"))
        assertNull(JellytipLoginHealth.plain("x".repeat(200)))
    }

    @Test
    fun settingsLineAlwaysSaysSomethingOnceTheKeyIsSent() {
        assertEquals("Working", JellytipLoginHealth.settingsLine(h(State.Ok)))
        assertEquals("Expires in 5 days.", JellytipLoginHealth.settingsLine(h(State.Expiring, 5)))
        assertEquals("Not checked yet", JellytipLoginHealth.settingsLine(h(State.Unknown)))
        assertEquals("Expired", JellytipLoginHealth.settingsLine(h(State.Expired)))
    }

    @Test
    fun cardOnlyForExpiredAndRefused() {
        assertTrue(JellytipLoginHealth.blocked(h(State.Expired)))
        assertTrue(JellytipLoginHealth.blocked(h(State.Refused)))
        assertFalse(JellytipLoginHealth.blocked(h(State.Down)))
        assertFalse(JellytipLoginHealth.blocked(h(State.Expiring, 3)))
        assertEquals("Your IPTV login has expired. Live TV and IPTV films are off until it is renewed.", JellytipLoginHealth.cardText(h(State.Expired)))
        assertNull(JellytipLoginHealth.cardText(h(State.Ok)))
        assertEquals("The IPTV provider isn't answering right now.", JellytipLoginHealth.downText(h(State.Down)))
    }

    @Test
    fun playerFailureUsesTheStateOnlyWhenItExplainsTheCode() {
        assertEquals(JellytipLoginHealth.cardText(h(State.Expired)), JellytipLoginHealth.playerFailure("provider_auth", h(State.Expired)))
        assertEquals("The IPTV provider isn't answering right now.", JellytipLoginHealth.playerFailure("provider_unreachable", h(State.Down)))
        assertNull(JellytipLoginHealth.playerFailure("provider_auth", h(State.Ok)))
        assertNull(JellytipLoginHealth.playerFailure("no_catchup", h(State.Expired)))
        assertNull(JellytipLoginHealth.playerFailure("provider_auth", null))
    }

    @Test
    fun homeNoticeOncePerDayPerStatePerPersonAndNeverWithoutAKnownAdult() {
        val l = JellytipLoginHealth.Ledger()
        assertTrue(l.shouldShow("u1", State.Expiring, 100))
        l.mark("u1", State.Expiring, 100)
        assertFalse(l.shouldShow("u1", State.Expiring, 100))
        assertTrue(l.shouldShow("u1", State.Expiring, 101))
        assertTrue(l.shouldShow("u1", State.Expired, 100))
        assertTrue(l.shouldShow("u2", State.Expiring, 100))
        assertFalse(JellytipLoginHealth.mayShowOnHome(false, h(State.Expired)))
        assertFalse(JellytipLoginHealth.mayShowOnHome(true, h(State.Ok)))
        assertTrue(JellytipLoginHealth.mayShowOnHome(true, h(State.Expired)))
    }

    @Test
    fun storeKeepsOnePersonsAnswerAndClearsOnNoIptv() {
        val body = """{"login":{"state":"expired"}}"""
        JellytipLoginHealthStore.feed("a", body)
        assertEquals(State.Expired, JellytipLoginHealthStore.forUser("a")!!.state)
        assertNull(JellytipLoginHealthStore.forUser("b"))
        JellytipLoginHealthStore.feed("a", """{"providers":[]}""")
        assertNull(JellytipLoginHealthStore.forUser("a"))
        JellytipLoginHealthStore.feed("a", body)
        JellytipLoginHealthStore.clear("a")
        assertNull(JellytipLoginHealthStore.forUser("a"))
    }

    @Test
    fun ledgerDropsOldEntriesAndDayIsLocal() {
        val l = JellytipLoginHealth.Ledger(mutableMapOf("u|Expired" to 99L, "u|Expiring" to 100L))
        assertEquals(listOf("u|Expired"), l.staleKeys(100))
        // 23:30 UTC on day 10 is already day 11 in UTC+2, still day 10 in UTC
        val t = 10 * 86_400_000L + 23 * 3_600_000L + 30 * 60_000L
        assertEquals(10L, JellytipLoginHealth.localDay(t, 0))
        assertEquals(11L, JellytipLoginHealth.localDay(t, 2 * 3_600_000))
        assertEquals(9L, JellytipLoginHealth.localDay(10 * 86_400_000L + 60_000L, -3_600_000))
    }
}
