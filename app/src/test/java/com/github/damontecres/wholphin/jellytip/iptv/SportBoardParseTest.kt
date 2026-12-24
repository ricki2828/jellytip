package com.github.damontecres.wholphin.jellytip.iptv

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SportBoardParseTest {
    @Test
    fun aFullAnswer() {
        val b = SportBoardFixtures.board("thu-1042")
        assertEquals(1798080120L, b.now)
        assertEquals(1798080116L, b.updatedAt)
        assertFalse(b.partial)
        assertEquals(12, b.row.size)
        assertEquals(17, b.liveTotal)
        assertEquals(17, b.section(BoardSectionId.Live).total)
        assertEquals(listOf(BoardGroup("nba", "NBA", 12)), b.section(BoardSectionId.Live).groups)
        val g = b.row.first()
        assertEquals("Denver Nuggets at Los Angeles Lakers", g.title)
        assertTrue(g.star && g.yours && !g.sure)
        assertEquals("soon", g.state)
        assertEquals("nba", g.sportName)
        assertEquals("v:lakers|nuggets@1798081200", g.eventKey)
        assertEquals(1080, g.channels.first().quality?.height)
        assertTrue(b.section(BoardSectionId.Replays).items.all { it.replay })
    }

    @Test
    fun aHomeAnswerHasTheRowAndTheCountOnly() {
        val b = SportBoardFixtures.board("thu-1042-home")
        assertEquals(12, b.row.size)
        assertEquals(17, b.liveTotal)
        assertNull(b.sections)
        // and without the count
        val o = JSONObject(SportBoardFixtures.text("thu-1042-home")).apply { remove("live") }
        assertNull(SportBoardParse.board(o.toString())!!.liveTotal)
    }

    @Test
    fun anEmptyBoardIsABoardAndAnythingElseIsNot() {
        val b = SportBoardFixtures.board("empty")
        assertTrue(b.row.isEmpty())
        assertNotNull(b.sections)
        assertNull(SportBoardParse.board("""{"ok":true}"""))
        assertNull(runCatching { SportBoardParse.board("<html>") }.getOrNull())
    }

    @Test
    fun thePhotoIsReadAndAnOlderServerHasNone() {
        fun g(more: String) = SportBoardParse.games(org.json.JSONArray("""[{"key":"a","title":"A v B","start":10,"stop":20,"state":"later"$more}]""")) { "https://x.example/$it" }.single()
        assertEquals("https://x.example/v1/img/1f.0", g(""","art":"v1/img/1f.0"""").art)
        assertNull(g("").art)
        assertNull(g(""","art":null""").art)
        assertNull(g(""","art":"""""").art)
    }

    @Test
    fun badItemsAreDroppedNotGuessed() {
        val ok = """{"key":"a","title":"A v B","start":10,"stop":20,"state":"later"}"""
        val g = SportBoardParse.list("""{"items":[$ok,$ok,{"key":"b"},{"key":"c","title":"C","start":1,"stop":2,"state":"finished"},7]}""")!!
        assertEquals(listOf("a"), g.map { it.key })
        assertTrue(g[0].channels.isEmpty() && !g[0].sure && g[0].fid == null)
        assertNull(SportBoardParse.list("""{"error":"x"}"""))
    }

    @Test
    fun lastFailAndLogosGoThroughTheResolver() {
        val body =
            """{"items":[{"key":"a","title":"A v B","start":10,"stop":20,"state":"live","home":{"name":"A","logo":"/logo/a"},
            "channels":[{"id":"p1:1","name":"One","lastFail":{"at":55}},{"id":"p1:2","name":"Two","lastFail":null}]}]}"""
        val g = SportBoardParse.list(body) { "R$it" }!!.single()
        assertEquals("R/logo/a", g.home?.logo)
        assertEquals(mapOf("p1:1" to 55L), g.fails)
        val fx = SportBoardRules.toFixture(g, 12)
        assertEquals(listOf(55L, null), fx.channels.map { it.lastFailAt })
    }
}
