package com.github.damontecres.wholphin.jellytip.nav

import com.github.damontecres.wholphin.jellytip.mylist.JellytipMyListRows
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.Tab
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/** The menu (Tonight · Movies · Shows · Live · Search · the rest), the tabs in Movies and Shows, and what each page lights up. */
class JellytipRoomsTest {
    private fun lib(
        name: String,
        type: CollectionType,
    ): ServerNavDrawerItem {
        val id = UUID.nameUUIDFromBytes(name.toByteArray())
        return ServerNavDrawerItem(id, name, Destination.MediaItem(id, BaseItemKind.COLLECTION_FOLDER, type), type)
    }

    private val movies = lib("Movies", CollectionType.MOVIES)
    private val shows = lib("Shows", CollectionType.TVSHOWS)
    private val films4k = lib("Films 4K", CollectionType.MOVIES)
    private val homeVideos = lib("Home Movies", CollectionType.HOMEVIDEOS)
    private val music = lib("Music", CollectionType.MUSIC)

    // NavDrawerService's default order (Live TV, then Recordings / Game Centre after it)
    private val items =
        listOf(
            movies,
            shows,
            NavDrawerItem.LiveTv,
            NavDrawerItem.Recordings,
            NavDrawerItem.UpcomingSport,
            homeVideos,
            NavDrawerItem.Favorites,
            NavDrawerItem.Collections,
            NavDrawerItem.Journeys,
            NavDrawerItem.MyChannels,
            NavDrawerItem.MovieNight,
            NavDrawerItem.Discover,
            music,
        )

    private fun JellytipRooms.Layout.otherItems() = others.map { it.value }

    // ---- the menu ----

    @Test
    fun entriesWithTheirDrawerIndexes() {
        val l = JellytipRooms.layout(items)
        assertEquals(movies to 0, l.movies?.let { it.value to it.index })
        assertEquals(shows to 1, l.shows?.let { it.value to it.index })
        assertEquals(listOf(NavDrawerItem.LiveTv, NavDrawerItem.UpcomingSport, NavDrawerItem.MyChannels, NavDrawerItem.Recordings), l.live.map { it.value })
        assertEquals(listOf(2, 4, 9, 3), l.live.map { it.index })
        assertEquals(listOf(homeVideos, NavDrawerItem.MovieNight, NavDrawerItem.Discover, music), l.otherItems())
    }

    @Test
    fun everyEntryIsInTheMenuOnceOrATab() {
        for (list in listOf(items, items - movies, items - shows, items - movies - shows, items + films4k, listOf(films4k) + items, emptyList())) {
            val l = JellytipRooms.layout(list)
            val menu = (listOfNotNull(l.movies, l.shows) + l.live + l.others).map { it.value }
            val tabs = list.filterIsInstance<ServerNavDrawerItem>().flatMap { JellytipRooms.tabs(list, it.itemId) }.toSet()
            for (item in list) {
                val asTab = JellytipRooms.tabOf(item)?.let { it in tabs } == true
                assertEquals("$item in the menu", if (asTab) 0 else 1, menu.count { it == item })
            }
            assertEquals(list.size, menu.size + tabs.size)
        }
    }

    @Test
    fun hisOwnOrderIsKeptForTheRest() {
        val l = JellytipRooms.layout(listOf(NavDrawerItem.Discover, music, shows, NavDrawerItem.MovieNight, movies, homeVideos))
        assertEquals(movies, l.movies?.value)
        assertEquals(shows, l.shows?.value)
        assertEquals(listOf(NavDrawerItem.Discover, music, NavDrawerItem.MovieNight, homeVideos), l.otherItems())
    }

    @Test
    fun aSecondFilmLibraryStaysAnEntryOfItsOwn() {
        val list = items + films4k
        val l = JellytipRooms.layout(list)
        assertEquals(movies, l.movies?.value)
        assertTrue(films4k in l.otherItems())
        assertEquals(emptyList<Tab>(), JellytipRooms.tabs(list, films4k.itemId))
        assertEquals(list.indexOf(films4k), JellytipRooms.lit(listOf(Destination.Home(), films4k.destination), list))
        // His order decides which of the two is Movies
        assertEquals(films4k, JellytipRooms.layout(listOf(films4k) + items).movies?.value)
    }

    @Test
    fun noIptvLiveIsMyChannelsOnly() {
        val l = JellytipRooms.layout(listOf(movies, NavDrawerItem.MyChannels, NavDrawerItem.Journeys))
        assertEquals(listOf(NavDrawerItem.MyChannels), l.live.map { it.value })
    }

    // ---- tabs ----

    @Test
    fun tabsOfMoviesAndShows() {
        assertEquals(listOf(Tab.COLLECTIONS, Tab.FAVORITES, Tab.JOURNEYS), JellytipRooms.tabs(items, movies.itemId))
        assertEquals(listOf(Tab.COLLECTIONS, Tab.FAVORITES), JellytipRooms.tabs(items, shows.itemId))
        assertEquals(emptyList<Tab>(), JellytipRooms.tabs(items, music.itemId))
    }

    @Test
    fun withoutMoviesTheTabsAreInShows() {
        val list = items - movies
        assertNull(JellytipRooms.layout(list).movies)
        assertEquals(listOf(Tab.COLLECTIONS, Tab.FAVORITES, Tab.JOURNEYS), JellytipRooms.tabs(list, shows.itemId))
        for (d in listOf(Destination.JellytipCollections, Destination.Favorites, Destination.JellytipJourneys, Destination.JellytipJourney("j", v1 = true))) {
            assertEquals("$d", list.indexOf(shows), JellytipRooms.lit(listOf(Destination.Home(), d), list))
        }
    }

    @Test
    fun withoutMoviesAndShowsTheyAreEntriesAgain() {
        val list = items - movies - shows
        val l = JellytipRooms.layout(list)
        for (item in listOf(NavDrawerItem.Favorites, NavDrawerItem.Collections, NavDrawerItem.Journeys)) assertTrue("$item", item in l.otherItems())
        assertEquals(list.indexOf(NavDrawerItem.Collections), JellytipRooms.lit(listOf(Destination.Home(), Destination.JellytipCollections), list))
        assertEquals(list.indexOf(NavDrawerItem.Journeys), JellytipRooms.lit(listOf(Destination.Home(), Destination.JellytipJourney("j")), list))
    }

    @Test
    fun anEntryHeHidIsNoTabAndLightsItsPlaceUnderMore() {
        val list = items - NavDrawerItem.Journeys
        val more = listOf(NavDrawerItem.Journeys)
        assertFalse(Tab.JOURNEYS in JellytipRooms.tabs(list, movies.itemId))
        assertEquals(list.size, JellytipRooms.lit(listOf(Destination.Home(), Destination.JellytipJourneys), list, more))
    }

    @Test
    fun hiddenMoviesLightsUnderMore() {
        val list = items - movies
        assertEquals(list.size, JellytipRooms.lit(listOf(Destination.Home(), movies.destination), list, listOf(movies)))
    }

    // ---- what lights up ----

    private fun label(index: Int?): String =
        when (index) {
            null -> "nothing"
            JellytipRooms.HOME_INDEX -> "Tonight"
            JellytipRooms.SEARCH_INDEX -> "Search"
            JellytipRooms.NOW_PLAYING_INDEX -> "Now playing"
            JellytipRooms.INBOX_INDEX -> "Inbox"
            else -> (items[index] as? ServerNavDrawerItem)?.name ?: items[index].id
        }

    private fun lit(vararg stack: Destination) = label(JellytipRooms.lit(stack.toList(), items))

    private val film = Destination.MediaItem(UUID.nameUUIDFromBytes("film".toByteArray()), BaseItemKind.MOVIE)

    private val placed: List<Pair<Destination, String>> =
        listOf(
            Destination.Home() to "Tonight",
            Destination.Search() to "Search",
            Destination.JellytipAsk to "Search",
            Destination.JellytipAskChat to "Search",
            Destination.NowPlaying to "Now playing",
            Destination.JellytipInbox to "Inbox",
            movies.destination to "Movies",
            shows.destination to "Shows",
            homeVideos.destination to "Home Movies",
            music.destination to "Music",
            Destination.Discover to NavDrawerItem.Discover.id,
            Destination.JellytipLiveTv to NavDrawerItem.LiveTv.id,
            Destination.JellytipRecordings to NavDrawerItem.Recordings.id,
            Destination.JellytipUpcomingSport to NavDrawerItem.UpcomingSport.id,
            Destination.JellytipMyChannels() to NavDrawerItem.MyChannels.id,
            Destination.JellytipMovieNight to NavDrawerItem.MovieNight.id,
            Destination.JellytipCollections to "Movies",
            Destination.JellytipHubCollection("award:best", "Prize winners") to "Movies",
            Destination.JellytipHubCollection(JellytipMyListRows.pageId("movie"), "My list") to "Movies",
            Destination.JellytipHubCollection(JellytipMyListRows.pageId("tv"), "My list") to "Shows",
            Destination.Favorites to "Movies",
            Destination.JellytipJourneys to "Movies",
            Destination.JellytipJourney("cur:sea", v1 = true) to "Movies",
            Destination.JellytipJourney("d:1") to "Movies",
        )

    /** A page without its arguments: the rule looks only at its kind. */
    private val unsafe =
        Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").let {
            it.isAccessible = true
            it.get(null) as sun.misc.Unsafe
        }

    /** Pages with no entry of their own: they keep the entry they were opened from. */
    private val passing =
        setOf(
            "HomeSettings", "Settings", "SubtitleSettings", "UserAppPreferences", "SeriesOverview", "Recordings", "Playback", "PlaybackList",
            "FilteredCollection", "ItemGrid", "MoreHomeRow", "Slideshow", "DiscoveredItem", "DiscoverMoreResult", "JellytipDiscover",
            "JellytipList", "JellytipTonight", "JellytipRecap", "JellytipMe", "JellytipTaste", "JellytipHomeEdit", "JellytipSportSettings",
            "JellytipFantasy", "JellytipRemindersPage", "JellytipLiveTvPlayer", "JellytipIptvDetails", "JellytipIptvPlay", "JellytipCollection",
            "UpdateApp", "License", "Debug",
        )

    @Test
    fun everyPageLightsItsEntry() {
        for ((d, want) in placed) assertEquals("$d", want, lit(Destination.Home(), d))
    }

    @Test
    fun everyOtherPageKeepsTheEntryItWasOpenedFrom() {
        val pages = Destination::class.java.declaredClasses.filter { Destination::class.java.isAssignableFrom(it) }
        assertEquals("a new page needs a line in this test", pages.map { it.simpleName }.toSet(), placed.map { it.first.javaClass.simpleName }.toSet() + passing)
        for (page in pages.filter { it.simpleName in passing }) {
            val d = (page.fields.firstOrNull { it.name == "INSTANCE" }?.get(null) ?: unsafe.allocateInstance(page)) as Destination
            assertEquals("${page.simpleName} from Home", "Tonight", lit(Destination.Home(), d))
            assertEquals("${page.simpleName} from Shows", "Shows", lit(Destination.Home(), shows.destination, d))
            assertEquals("${page.simpleName} from Live", NavDrawerItem.LiveTv.id, lit(Destination.Home(), Destination.JellytipLiveTv, d))
            assertEquals("${page.simpleName} from a journey", "Movies", lit(Destination.Home(), Destination.JellytipJourney("j"), d))
        }
    }

    @Test
    fun collectionsAndFavoritesFromShowsLightShows() {
        val one = Destination.JellytipHubCollection("award:best", "Prize winners")
        assertEquals("Shows", lit(Destination.Home(), shows.destination, one))
        assertEquals("Shows", lit(Destination.Home(), shows.destination, one, film))
        assertEquals("Shows", lit(Destination.Home(), shows.destination, Destination.JellytipCollections, one))
        assertEquals("Shows", lit(Destination.Home(), shows.destination, Destination.Favorites))
        assertEquals("Movies", lit(Destination.Home(), movies.destination, one))
        assertEquals("the last one counts", "Movies", lit(Destination.Home(), shows.destination, film, movies.destination, one))
        // Journeys never lights Shows while there is a Movies entry
        assertEquals("Movies", lit(Destination.Home(), shows.destination, Destination.JellytipJourneys))
        assertEquals("Movies", lit(Destination.Home(), shows.destination, Destination.JellytipJourney("j")))
    }

    /** NavigationManager stamps each page of the stack with a number of its own; the library is still found. */
    @Test
    fun aStampedLibraryPageLightsItsEntry() {
        assertEquals("Movies", lit(Destination.Home(), (movies.destination as Destination.MediaItem).copy(entry = 7)))
    }

    // ---- which tabs the server has something for ----

    @Test
    fun tabsWithNothingInThemStayAway() {
        JellytipRoomStock.reset()

        fun shown(user: String) = Tab.entries.filter { JellytipRoomStock.shown(JellytipRoomStock.known.value, user, it) }
        assertEquals("no answer yet", listOf(Tab.FAVORITES), shown("kid"))
        JellytipRoomStock.note("kid", Tab.COLLECTIONS, JellytipRoomStock.Has.NO)
        JellytipRoomStock.note("kid", Tab.JOURNEYS, JellytipRoomStock.Has.NO)
        assertEquals("a limited profile with none", listOf(Tab.FAVORITES), shown("kid"))
        JellytipRoomStock.note("adult", Tab.COLLECTIONS, JellytipRoomStock.Has.YES)
        JellytipRoomStock.note("adult", Tab.JOURNEYS, JellytipRoomStock.Has.FAILED)
        assertEquals("a failure can be tried again on its page", Tab.entries.toList(), shown("adult"))
        assertEquals("never another person's answer", listOf(Tab.FAVORITES), shown("kid"))
        JellytipRoomStock.note("kid", Tab.JOURNEYS, JellytipRoomStock.Has.FAILED)
        assertEquals("a failure does not undo a no", listOf(Tab.FAVORITES), shown("kid"))
        JellytipRoomStock.reset()
    }

    @Test
    fun theServerIsAskedNowAndThenUntilThereIsSomething() {
        JellytipRoomStock.reset()
        assertTrue(JellytipRoomStock.due("a", Tab.JOURNEYS, 1_000))
        assertFalse(JellytipRoomStock.due("a", Tab.JOURNEYS, 2_000))
        assertTrue(JellytipRoomStock.due("b", Tab.JOURNEYS, 2_000))
        assertTrue(JellytipRoomStock.due("a", Tab.JOURNEYS, 1_000 + JellytipRoomStock.EVERY_MS))
        JellytipRoomStock.note("a", Tab.JOURNEYS, JellytipRoomStock.Has.YES)
        assertFalse(JellytipRoomStock.due("a", Tab.JOURNEYS, 10 * JellytipRoomStock.EVERY_MS))
        assertFalse(JellytipRoomStock.due("a", Tab.FAVORITES, 1_000))
        JellytipRoomStock.reset()
    }
}
