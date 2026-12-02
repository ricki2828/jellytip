package com.github.damontecres.wholphin.jellytip.recommend

import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.recommend.JellytipRecommendRules as R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class JellytipRecommendRulesTest {
    private val friendsBody = """{"friends":[{"id":"aa11","name":"Sam"},{"id":"","name":"bad"},{"id":"bb22","name":"Alex"}]}"""

    @Test
    fun onlyAnAdultSeesTheFeature() {
        assertTrue(R.mayUse(KidsRules.Adult))
        assertFalse(R.mayUse(KidsRules.Kids))
        assertFalse("unknown rules: no button, no request", R.mayUse(KidsRules.Unknown))
        val ok = R.friends(200, friendsBody)
        assertTrue(R.buttonVisible(KidsRules.Adult, ok))
        assertFalse(R.buttonVisible(KidsRules.Kids, ok))
        assertFalse("nobody to send to", R.buttonVisible(KidsRules.Adult, R.Friends.Ok(emptyList())))
        assertFalse("not loaded yet", R.buttonVisible(KidsRules.Adult, null))
        assertFalse(R.buttonVisible(KidsRules.Adult, R.Friends.Error))
    }

    @Test
    fun friendsAnswers() {
        assertEquals(listOf(R.Friend("aa11", "Sam"), R.Friend("bb22", "Alex")), (R.friends(200, friendsBody) as R.Friends.Ok).friends)
        assertEquals("kid", R.Friends.Hidden, R.friends(403, "{}"))
        assertEquals("route missing", R.Friends.Hidden, R.friends(404, null))
        assertEquals(R.Friends.Error, R.friends(503, null))
        assertEquals(R.Friends.Error, R.friends(null, null))
        assertEquals("a bad body is an error, not an empty list", R.Friends.Error, R.friends(200, "nope"))
    }

    @Test
    fun sendResults() {
        assertEquals(R.SendResult.Sent(false), R.sendResult(200, """{"ok":true,"existing":false}"""))
        assertEquals(R.SendResult.Sent(true), R.sendResult(200, """{"ok":true,"existing":true}"""))
        assertEquals(R.SendResult.Hidden, R.sendResult(403, """{"code":"kids"}"""))
        assertEquals(R.SendResult.Hidden, R.sendResult(404, null))
        assertEquals(R.SendResult.Refused(R.PICK_AGAIN), R.sendResult(400, null))
        assertEquals(R.SendResult.Refused(R.RATE_LIMITED), R.sendResult(429, null))
        assertEquals("timeout / 5xx: may not have sent", R.SendResult.MayNotHaveSent, R.sendResult(null, null))
        assertEquals(R.SendResult.MayNotHaveSent, R.sendResult(503, null))
        assertEquals("This may not have sent. Try again.", R.FAILED)
    }

    @Test
    fun doublePressIsOneRequest() {
        val g = R.SendGate()
        assertTrue(g.begin("aa11", "movie", 603))
        assertFalse("same send again while in flight", g.begin("aa11", "movie", 603))
        assertFalse("any other send too (one at a time)", g.begin("bb22", "movie", 603))
        g.end()
        assertTrue("after it ends, a retry goes", g.begin("aa11", "movie", 603))
    }

    @Test
    fun sendBodyAndNote() {
        val o = JSONObject(R.sendBody("aa11", "movie", 603, "The Matrix", 1999, "  loved it\nso much  "))
        assertEquals("aa11", o.getString("to"))
        assertEquals(603, o.getInt("tmdbId"))
        assertEquals(1999, o.getInt("year"))
        assertEquals("loved it so much", o.getString("note"))
        assertFalse("blank note is left out", JSONObject(R.sendBody("a", "series", 1, "T", null, "   ")).has("note"))
        assertFalse(JSONObject(R.sendBody("a", "series", 1, "T", null, null)).has("year"))
        assertEquals(R.NOTE_MAX, R.note("x".repeat(500))!!.length)
        assertEquals(R.TITLE_MAX, JSONObject(R.sendBody("a", "movie", 1, "t".repeat(400), null, null)).getString("title").length)
        assertNull(R.note(null))
    }

    @Test
    fun inboxParsesAndKeepsAvailabilityNull() {
        val body =
            """{"unread":2,"recommendations":[
              {"id":"r1","from":{"id":"aa11","name":"Sam"},"media":"movie","tmdbId":603,"title":"The Matrix","year":1999,"note":"watch it","createdAt":1,"read":false,"available":{"library":"abc","iptv":false}},
              {"id":"r2","from":{"id":"aa11","name":"Sam"},"media":"series","tmdbId":1396,"title":"Show","year":null,"note":null,"createdAt":2,"read":true,"available":{"library":null,"iptv":true}},
              {"id":"r3","from":{"id":"bb22","name":"Alex"},"media":"movie","tmdbId":5,"title":"Third","createdAt":3,"read":false,"available":null},
              {"id":"r4","from":{"id":"bb22","name":"Alex"},"media":"movie","tmdbId":6,"title":"Fourth","createdAt":4,"read":false,"available":{"library":null,"iptv":false}},
              {"from":{"id":"x","name":"x"},"title":"no id"}]}"""
        val ok = R.inbox(200, body) as R.InboxLoad.Ok
        assertEquals(listOf("r1", "r2", "r3", "r4"), ok.inbox.recs.map { it.id })
        assertEquals(3, ok.inbox.unread)
        val (r1, r2, r3, r4) = ok.inbox.recs
        assertEquals("From Sam", R.fromLine(r1.from.name))
        assertEquals("The Matrix (1999)", R.titleLine(r1.title, r1.year))
        assertEquals("watch it", r1.note)
        assertNull(r2.note)
        assertEquals(R.AVAILABLE, R.availabilityText(r1.available))
        assertEquals(R.AVAILABLE, R.availabilityText(r2.available))
        assertNull("null availability: nothing shown", R.availabilityText(r3.available))
        assertEquals(R.NOT_AVAILABLE, R.availabilityText(r4.available))
        assertEquals(R.OpenTarget.Library("abc"), R.openTarget(r1))
        assertEquals(R.OpenTarget.Iptv, R.openTarget(r2))
        assertEquals(R.OpenTarget.None, R.openTarget(r3))
        assertEquals(R.OpenTarget.None, R.openTarget(r4))
    }

    @Test
    fun inboxFailureIsNeverAnEmptyInbox() {
        assertEquals(R.InboxLoad.Error, R.inbox(500, null))
        assertEquals(R.InboxLoad.Error, R.inbox(null, null))
        assertEquals(R.InboxLoad.Error, R.inbox(200, "garbage"))
        assertEquals(R.InboxLoad.Hidden, R.inbox(403, """{"code":"kids"}"""))
        assertEquals(R.InboxLoad.Ok(R.Inbox(emptyList(), 0)), R.inbox(200, """{"recommendations":[],"unread":0}"""))
    }

    @Test
    fun answersForAPreviousPersonAreDropped() {
        assertTrue(R.stillSamePerson("123", "123"))
        assertFalse(R.stillSamePerson("123", "456"))
        assertFalse("signed out", R.stillSamePerson("", ""))
    }

    @Test
    fun wording() {
        assertEquals("Sent to Sam", R.sentText("Sam"))
        assertEquals("You already sent this to Sam.", R.alreadySentText("Sam"))
        assertEquals("Recommend to…", R.BUTTON)
        assertEquals("Recommend to a friend", R.PICKER_TITLE)
        assertEquals("Add a note (optional)", R.NOTE_HINT)
    }

    @Test
    fun tmdbIdFromProviderIds() {
        assertEquals(603, R.tmdbOf(mapOf("Imdb" to "tt1", "Tmdb" to "603")))
        assertEquals(603, R.tmdbOf(mapOf("tmdb" to "603")))
        assertNull(R.tmdbOf(mapOf("Imdb" to "tt1")))
        assertNull(R.tmdbOf(mapOf("Tmdb" to "x")))
        assertNull(R.tmdbOf(null))
    }

    @Test
    fun outboxParsesAndFailureIsNotEmpty() {
        val body = """{"recommendations":[{"id":"r1","to":{"id":"u2","name":"Sam"},"media":"series","tmdbId":5,"title":"Show","year":2020,"note":"watch it","createdAt":1},
            {"id":"","to":{"id":"u3","name":"X"},"title":"No id"},{"id":"r2","to":{"id":"u3"},"media":"movie","title":"Film"}]}"""
        val ok = R.outbox(200, body) as R.OutboxLoad.Ok
        assertEquals(listOf("r1", "r2"), ok.sent.map { it.id })
        assertEquals("Sam", ok.sent[0].to.name)
        assertEquals("a blank name falls back", "a friend", ok.sent[1].to.name)
        assertEquals("series", ok.sent[0].media)
        assertEquals("watch it", ok.sent[0].note)
        assertEquals(R.OutboxLoad.Hidden, R.outbox(404, null))
        assertEquals(R.OutboxLoad.Hidden, R.outbox(403, null))
        assertEquals("503 is an error, not an empty Sent", R.OutboxLoad.Error, R.outbox(503, null))
        assertEquals(R.OutboxLoad.Error, R.outbox(200, "garbage"))
        assertEquals(R.OutboxLoad.Error, R.outbox(null, null))
    }

    @Test
    fun takeBackAnswersAndWording() {
        assertTrue(R.takeBackGone(200))
        assertTrue("404 = already gone, the same end state", R.takeBackGone(404))
        assertFalse(R.takeBackGone(503))
        assertFalse(R.takeBackGone(null))
        assertEquals("That may not have gone through. Check Sent.", R.TAKE_BACK_FAILED)
        assertEquals("Take back", R.TAKE_BACK)
        assertEquals("To Sam", R.toLine("Sam"))
        assertEquals("Couldn't refresh. Try again.", R.REFRESH_FAILED)
    }
}
