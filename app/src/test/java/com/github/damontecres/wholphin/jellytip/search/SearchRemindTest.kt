package com.github.damontecres.wholphin.jellytip.search

import com.github.damontecres.wholphin.jellytip.iptv.IptvOnNow
import com.github.damontecres.wholphin.jellytip.iptv.IptvParse
import com.github.damontecres.wholphin.jellytip.iptv.IptvUpcoming
import com.github.damontecres.wholphin.jellytip.search.SearchJson.o
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId

/** Remind me on Search's live cards against the app's own reminder list (the web's cases, liveReminder.test.ts). Invented games. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SearchRemindTest {
    private val t = 1_800_000_000L
    private val one = o("id" to "p1:11", "name" to "Sport One")
    private val two = o("id" to "p1:12", "name" to "Sport Two")

    private fun JSONObject.with(vararg p: Pair<String, Any?>) = apply { p.forEach { (k, v) -> put(k, v) } }

    private fun hit(vararg x: Pair<String, Any?>): IptvOnNow =
        SearchParse
            .live(JSONArray().put(o("title" to "Storm v Harbour", "start" to t, "stop" to t + 7200, "channel" to one, "alternateChannels" to JSONArray().put(two)).with(*x))) { it }
            .single()

    private fun match(
        id: String,
        home: String = "Harbour",
        away: String = "Storm",
    ) = "matchInfo" to o("id" to id, "home" to o("name" to home), "away" to o("name" to away))

    private fun rem(
        id: String,
        vararg x: Pair<String, Any?>,
    ) = o("id" to id, "key" to "k$id", "title" to "Storm at Harbour", "start" to t, "stop" to t + 7200, "channel" to o("id" to "p9:1", "name" to "Elsewhere")).with(*x)

    private fun list(vararg r: JSONObject): List<IptvUpcoming> = IptvParse.upcoming(o("items" to JSONArray(r.toList())).toString(), reminders = true) { it }

    private fun found(
        h: IptvOnNow,
        vararg r: JSONObject,
    ) = reminderOf(list(*r), h)?.reminderId

    @Test
    fun whatOkDoes() {
        assertEquals(LiveAct.REMIND, liveAct(hit(), t - 1, true))
        assertEquals(LiveAct.NONE, liveAct(hit(), t - 1, false))
        assertEquals(LiveAct.WATCH, liveAct(hit(), t, true))
        assertEquals(LiveAct.WATCH, liveAct(hit(), t, false))
        assertEquals(LiveAct.NONE, liveAct(hit(), t + 7200, true))
    }

    @Test
    fun whatIsAskedFor() {
        val game = upcomingOf(hit(match("m1")))
        assertEquals("m1", game.matchId)
        assertEquals("m1", game.key)
        val airing = upcomingOf(hit("title" to "Storm Chasers"))
        assertEquals("p1:11:$t", airing.key)
        assertNull(airing.matchId)
        assertNull(airing.fid)
        assertEquals(t, airing.start)
        val replay = upcomingOf(hit(match("m1"), "replay" to true))
        assertNull("a replay's game is over", replay.matchId)
        assertNull(replay.matchInfo)
        assertEquals("f1", upcomingOf(hit("fid" to "f1")).fid)
        assertEquals("ev@1", upcomingOf(hit("eventKey" to "ev@1")).key)
    }

    @Test
    fun setElsewhereIsFound() {
        assertEquals("a", found(hit(match("m1")), rem("a", "fid" to "f1", "matchId" to "m1")))
        assertEquals("b", found(hit("fid" to "f1"), rem("b", "fid" to "f1")))
        assertEquals("c", found(hit("eventKey" to "ev@1"), rem("c", "key" to "ev@1")))
        assertEquals("d", found(hit(), rem("d", "key" to "p1:11:$t")))
        assertEquals("the Sport page's own key", "d", found(hit(), rem("d", "key" to "p1:11@$t")))
        assertEquals("kick-off half an hour into the coverage", "e", found(hit(match("m1")), rem("e", "fid" to "f1", "start" to t + 1800, "channel" to one)))
        assertEquals("its best channel is another of the card's", "f", found(hit(), rem("f", "fid" to "f1", "channel" to two)))
    }

    @Test
    fun anotherProgrammesReminderIsNotThisOnes() {
        assertNull("the next programme", found(hit(), rem("a", "channel" to one, "start" to t + 7200, "stop" to t + 9000)))
        assertNull("the one before", found(hit(), rem("b", "channel" to one, "start" to t - 1800)))
        assertNull("another game", found(hit(match("m1")), rem("c", "channel" to one, "matchId" to "m2", "fid" to "f2")))
        assertNull(found(hit(), rem("d", "title" to "Evening News", "channel" to two)))
        assertNull(reminderOf(null, hit()))
    }

    /** The guide changed after the reminder was set: another programme is at that time on that channel now. */
    @Test
    fun theSamePlaceInTheGuideIsNotEnough() {
        val at = "p1:11:$t"
        assertNull(found(hit(), rem("a", "key" to at, "channel" to one, "title" to "Rivers at Peaks")))
        assertNull(found(hit(), rem("a", "key" to "p1:11@$t", "channel" to one, "title" to "Evening News")))
        assertEquals("a", found(hit(), rem("a", "key" to at, "channel" to one, "title" to "Harbour at Storm")))
        assertEquals("the match's own id is enough", "a", found(hit(match("m1")), rem("a", "key" to "m1", "title" to "Coastal League")))
    }

    /** Five hours of "Storm v Harbour", and a reminder for another game three hours in: never this card's, whatever id is missing. */
    @Test
    fun aLongAiringThatCoversTwoGames() {
        val long = "stop" to t + 5 * 3600

        fun other(vararg x: Pair<String, Any?>) = rem("other", "title" to "Rivers at Peaks", "start" to t + 3 * 3600, "stop" to t + 5 * 3600, "channel" to one, *x)
        assertNull(found(hit(long), other()))
        assertNull(found(hit(long, match("m1")), other()))
        assertNull(found(hit(long), other("fid" to "f2", "matchId" to "m2")))
        assertNull(found(hit(long, "fid" to "f1"), other("fid" to "f2")))
        assertNull(found(hit(long), other("fid" to "f2", "channel" to two)))
        assertEquals("both set: its own", "mine", found(hit(long), other(), rem("mine", "channel" to one)))
    }

    @Test
    fun theSameTwoNamesInEitherOrderOnly() {
        fun named(
            title: String,
            h: IptvOnNow = hit(),
            vararg x: Pair<String, Any?>,
        ) = found(h, rem("a", "channel" to one, "start" to t + 1800, "title" to title, *x))
        assertEquals("a", named("Harbour at Storm"))
        assertEquals("a", named("Storm vs. Harbour"))
        assertEquals("a", named("STORM V HARBOUR"))
        assertEquals("the names come from the match", "a", named("Harbour at Storm", hit("title" to "Coastal League Live", match("m1", "Storm", "Harbour"))))
        assertNull(named("Harbour Women at Storm Women"))
        assertNull(named("Harbour at Rovers"))
        assertNull(named("Harbour at Storm", hit("fid" to "f1"), "fid" to "f2"))
        assertNull(named("Harbour at Storm", hit(match("m1")), "matchId" to "m2"))
        assertNull("a double-header: which one is not certain", found(hit(), rem("a", "channel" to one, "start" to t + 1800), rem("b", "channel" to one, "start" to t + 5400)))
    }

    @Test
    fun theSheetNeverOffersASecondOne() {
        val h = hit()
        val l = list(rem("a", "fid" to "f1", "channel" to one, "start" to t + 1800))
        assertEquals("a", l.first { it.sameGame(sheetOf(h, l)) }.reminderId)
        assertEquals(upcomingOf(h), sheetOf(h, emptyList()))
    }

    @Test
    fun timesReadTheSameEverywhere() {
        val z = ZoneId.of("UTC")
        val now = 1_798_047_000L // Wed 23 Dec 2026, 17:30
        assertEquals("Today 7:40 pm", dayAndTime(now + 7800, now, z))
        assertEquals("Tomorrow 12:00 am", dayAndTime(now + 23_400, now, z))
        assertEquals("Yesterday 12:05 pm", dayAndTime(now - 105_900, now, z))
        assertEquals("Sat 9:05 am", dayAndTime(now + 2 * 86_400 + 56_100, now, z))
        assertEquals("30 Dec 5:30 pm", dayAndTime(now + 7 * 86_400, now, z))
    }
}
