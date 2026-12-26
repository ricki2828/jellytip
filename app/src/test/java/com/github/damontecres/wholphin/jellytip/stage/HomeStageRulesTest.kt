package com.github.damontecres.wholphin.jellytip.stage

import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.iptv.IptvResume
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.ResumeTile
import com.github.damontecres.wholphin.jellytip.iptv.resumeShownIptv
import com.github.damontecres.wholphin.jellytip.iptv.resumeTiles
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecial
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HomeStageRulesTest {
    private val utc = ZoneId.of("UTC")
    private val eight = 20 * 3_600_000L
    private val minTicks = 600_000_000L

    private fun lib(
        n: Long,
        type: BaseItemKind,
        name: String,
        posMin: Long,
        lenMin: Long?,
        played: LocalDateTime? = null,
        tmdb: String? = null,
        watched: Boolean = false,
    ) = BaseItem(
        BaseItemDto(
            id = UUID(0, n),
            type = type,
            name = name,
            seriesName = if (type == BaseItemKind.EPISODE) "Low Tide" else null,
            parentIndexNumber = if (type == BaseItemKind.EPISODE) 1 else null,
            indexNumber = if (type == BaseItemKind.EPISODE) 3 else null,
            productionYear = 1998,
            runTimeTicks = lenMin?.let { it * minTicks },
            providerIds = tmdb?.let { mapOf("Tmdb" to it) },
            userData = UserItemDataDto(playbackPositionTicks = posMin * minTicks, playCount = 0, isFavorite = false, played = watched, key = "k$n", itemId = UUID(0, n), lastPlayedDate = played),
        ),
    )

    private fun tv(
        id: String,
        kind: String = "movie",
        pos: Double = 600.0,
        dur: Double = 6000.0,
        at: Long = 0,
        tmdb: Int? = null,
    ) = IptvResume(
        kind = kind,
        id = id,
        seriesId = if (kind == "episode") "s1" else null,
        title = "Night Shift",
        seriesTitle = if (kind == "episode") "Bramwell Station" else null,
        season = if (kind == "episode") 2 else null,
        episode = if (kind == "episode") 4 else null,
        pos = pos,
        dur = dur,
        at = at,
        poster = null,
        backdrop = null,
        tech = emptyList(),
        tmdbId = tmdb,
    )

    private fun words(t: ResumeTile) = HomeStageRules.entry(t, eight, utc).let { listOf(it.title, it.line, it.left, it.endsAt) }

    @Test
    fun aLibraryEpisodeSaysWhatIsLeftAndWhenItEnds() {
        val e = lib(1, BaseItemKind.EPISODE, "The Salt Shed", 24, 42)
        assertEquals(listOf("Low Tide", "S1 E3 · The Salt Shed", "18m left", "Ends at 8:18 pm"), words(ResumeTile.Lib(e, 0, 0)))
        assertEquals(24f / 42f, HomeStageRules.entry(ResumeTile.Lib(e, 0, 0), eight, utc).progress!!, 0.001f)
    }

    /** The library counts in ticks, internet TV in seconds: the same 26 minutes. */
    @Test
    fun internetTvCountsInSeconds() {
        assertEquals(listOf("Bramwell Station", "S2 E4 · Night Shift", "26m left", "Ends at 8:26 pm"), words(ResumeTile.Iptv(tv("a", "episode", pos = 1000.0, dur = 2560.0))))
        assertEquals(listOf("Night Shift", "Internet TV", "1h 30m left", "Ends at 9:30 pm"), words(ResumeTile.Iptv(tv("a"))))
    }

    @Test
    fun anUnknownLengthSaysNoTime() {
        val t = ResumeTile.Lib(lib(1, BaseItemKind.MOVIE, "Winterless North", 5, null), 0, 0)
        assertEquals(listOf("Winterless North", "1998", null, null), words(t))
        assertNull(HomeStageRules.entry(t, eight, utc).progress)
    }

    /** Both sources, last played first; a next episode, a finished, a hidden and a double title are not "in progress". */
    @Test
    fun thePanelHasEverythingStartedAndNothingElse() {
        val day = LocalDateTime.of(2026, 12, 20, 20, 0)
        val library =
            listOf(
                lib(1, BaseItemKind.MOVIE, "Older", 10, 100, day),
                null,
                lib(2, BaseItemKind.EPISODE, "Next one", 0, 40, day.plusDays(2)),
                lib(3, BaseItemKind.MOVIE, "Both", 10, 100, day.plusDays(1), tmdb = "77"),
            )
        val at = day.plusDays(3).toEpochSecond(java.time.ZoneOffset.UTC)
        val iptv = listOf(tv("new", at = at), tv("same", tmdb = 77, at = at), tv("done", pos = 5990.0, at = at), tv("hidden", at = at))
        val tiles = HomeStageRules.inProgress(resumeTiles(library, resumeShownIptv(library, iptv) { if (it.endsWith("hidden")) at + 1 else null }))
        assertEquals(listOf("movie:new", "lib:" + UUID(0, 3), "lib:" + UUID(0, 1)), tiles.map { HomeStageRules.entry(it, eight, utc).key })
        // The place in the row is kept for its menu, also behind an empty place
        assertEquals(listOf(3, 0), tiles.filterIsInstance<ResumeTile.Lib>().map { it.index })
    }

    @Test
    fun anInternetTvTitleThatWasNotStartedIsNotInProgress() {
        val tiles = listOf(ResumeTile.Iptv(tv("next", kind = "episode", pos = 0.0)), ResumeTile.Iptv(tv("begun")))
        assertEquals(listOf("movie:begun"), HomeStageRules.inProgress(tiles).map { HomeStageRules.entry(it, eight, utc).key })
    }

    @Test
    fun theCountIsAllOfThem() {
        assertEquals("Continue watching · 7 in progress", HomeStageRules.panelLine(7))
        assertEquals("Nothing in progress", HomeStageRules.panelLine(0))
        assertEquals("Continue watching", HomeStageRules.panelLine(null))
    }

    private val bo = HouseholdPerson("0000000000000000000000000000000b", "Bo")
    private val ana = HouseholdPerson("0000000000000000000000000000000a", "Ana")
    private val boId = "00000000-0000-0000-0000-00000000000b"

    private fun special() = JellytipSpecial.TonightsPick("pick", 0, "Tonight's pick", UUID(0, 9), "reason", "Tonight's pick", null)

    private fun film(watched: Boolean = false) = JellytipStagePick(special(), lib(9, BaseItemKind.MOVIE, "Harbour Fog", 0, 118, tmdb = "55", watched = watched), null)

    private fun seen(vararg who: Pair<HouseholdPerson, Set<Int>>) =
        HouseholdSeen(listOf(bo, ana), who.associate { it.first.id to emptySet<String>() }, who.associate { it.first.id to it.second })

    private fun line(
        s: HouseholdSeen?,
        pick: JellytipStagePick = film(),
    ) = HomeStageRules.seenLine(s, boId, "Bo", pick)

    @Test
    fun whoHasSeenIt() {
        assertEquals("Ana saw it", line(seen(bo to emptySet(), ana to setOf(55))))
        assertEquals("Ana saw it · Seen by Bo", line(seen(bo to setOf(55), ana to setOf(55))))
        // He may have watched it on internet TV, which is not in the data: "Unseen" is never said
        assertNull(line(seen(bo to emptySet(), ana to emptySet())))
        // Watched elsewhere (Plex) counts as seen, and so does the library's own mark
        assertEquals("Seen by Bo", line(seen(bo to setOf(55), ana to emptySet())))
        assertEquals("Seen by Bo", line(seen(bo to emptySet(), ana to emptySet()), film(watched = true)))
    }

    /** No route on the server, or not an administrator: no line at all, never "Unseen". */
    @Test
    fun withoutAnAnswerThereIsNoLine() = assertNull(line(null))

    @Test
    fun whatCouldNotBeReadIsNotSaid() {
        assertNull(line(seen()))
        assertEquals("Ana saw it", line(seen(ana to setOf(55))))
    }

    /** What somebody watched on internet TV is not in the data: "Unseen" would be a guess. */
    @Test
    fun internetTvFilmsAreNeverCalledUnseen() {
        val v = IptvVodItem(id = "v", kind = "movie", tmdbId = 55, title = "Harbour Fog", year = 2023, quality = emptyList(), poster = null, backdrop = null, overview = "", rating = null, providerName = null, progress = null)
        assertEquals("Ana saw it", line(seen(bo to emptySet(), ana to setOf(55)), JellytipStagePick(special(), null, v)))
        assertNull(line(seen(bo to emptySet(), ana to emptySet()), JellytipStagePick(special(), null, v)))
    }

    @Test
    fun aSeriesHasNoLine() {
        val series = JellytipStagePick(special(), lib(9, BaseItemKind.SERIES, "Low Tide", 0, null), null)
        assertNull(line(seen(bo to emptySet(), ana to emptySet()), series))
    }

    @Test
    fun backLandsOnTheButtonUsedOrOnPlay() {
        val shown = listOf("play", "details", "entry:a")
        assertEquals("entry:a", HomeStageRules.backTo("entry:a", shown))
        assertEquals("play", HomeStageRules.backTo("entry:gone", shown))
    }

    @Test
    fun anEntryDoesNotVanishUnderTheRemote() {
        assertEquals(listOf("a", "b"), HomeStageRules.keep(listOf("a", "b"), listOf("b"), held = "a") { it })
        assertEquals(listOf("b"), HomeStageRules.keep(listOf("a", "b"), listOf("b"), held = "b") { it })
        assertEquals(listOf("b"), HomeStageRules.keep(listOf("a", "b"), listOf("b"), held = null) { it })
    }
}
