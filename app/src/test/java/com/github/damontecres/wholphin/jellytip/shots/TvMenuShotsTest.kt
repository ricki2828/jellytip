package com.github.damontecres.wholphin.jellytip.shots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.HomeRowViewOptions
import com.github.damontecres.wholphin.jellytip.fillFullBleed
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTheme
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.journeys.JourneysV1Content
import com.github.damontecres.wholphin.jellytip.journeys.JvActions
import com.github.damontecres.wholphin.jellytip.journeys.JvHome
import com.github.damontecres.wholphin.jellytip.journeys.JvJourney
import com.github.damontecres.wholphin.jellytip.journeys.JvLoad
import com.github.damontecres.wholphin.jellytip.journeys.JvPageState
import com.github.damontecres.wholphin.jellytip.journeys.JvSource
import com.github.damontecres.wholphin.jellytip.journeys.JvStep
import com.github.damontecres.wholphin.jellytip.journeys.JvSummary
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms
import com.github.damontecres.wholphin.jellytip.nav.JellytipRooms.Tab
import com.github.damontecres.wholphin.jellytip.nav.MenuStage
import com.github.damontecres.wholphin.jellytip.nav.RoomTabs
import com.github.damontecres.wholphin.jellytip.nav.key
import com.github.damontecres.wholphin.jellytip.nav.onWhat
import com.github.damontecres.wholphin.jellytip.rows.HubCollection
import com.github.damontecres.wholphin.jellytip.rows.HubSection
import com.github.damontecres.wholphin.jellytip.rows.JellytipCollectionsHubContent
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipDayPart
import com.github.damontecres.wholphin.services.NavDrawerItemState
import com.github.damontecres.wholphin.ui.components.TabDetails
import com.github.damontecres.wholphin.ui.data.RowColumn
import com.github.damontecres.wholphin.ui.detail.CardGrid
import com.github.damontecres.wholphin.ui.detail.CardGridItem
import com.github.damontecres.wholphin.ui.main.HomePageContent
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.theme.AppTypography
import com.github.damontecres.wholphin.ui.util.StringStringProvider
import com.github.damontecres.wholphin.util.HomeRowLoadingState
import com.github.takahirom.roborazzi.captureRoboImage
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Menu A on the TV: the open menu over Movies, Live and Home (evening, morning, a limited profile), and the Movies and Shows pages on
 * each tab. The menu, the tabs, Collections, Journeys, the rows and the grids are the app's; the art and the cards of the grids stand
 * in. Invented titles.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class TvMenuShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun at(hour: Int) {
        JellytipDayPart.clock = { java.time.LocalDate.of(2026, 12, 23).atTime(hour, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli() }
    }

    @Before
    fun record() {
        System.setProperty("roborazzi.test.record", "true")
        at(20)
    }

    @After
    fun realClock() {
        JellytipDayPart.clock = { System.currentTimeMillis() }
    }

    private val films = listOf("The Long Harbour", "Low Tide", "Paper Lanterns", "North of Nine", "The Glass Orchard", "Slow Thunder", "A Quiet Engine")
    private val series = listOf("Harbour Lights", "The Ninth Floor", "Saltmarsh", "Night Ferry", "Copper Hill", "The Understudies", "Fenwick Row")

    private fun item(title: String): BaseItem =
        BaseItem(
            BaseItemDto(
                id = UUID.nameUUIDFromBytes(title.toByteArray()),
                type = BaseItemKind.MOVIE,
                name = title,
                productionYear = 2021,
                imageTags = mapOf(ImageType.PRIMARY to "p"),
                backdropImageTags = listOf("b"),
            ),
        )

    private fun row(
        title: String,
        names: List<String>,
    ): HomeRowLoadingState = HomeRowLoadingState.Success(StringStringProvider(title), names.map { item(it) }, HomeRowViewOptions())

    /** A page of rows as Recommended, Favorites and Home draw them. */
    @Composable
    private fun Rows(
        hero: String,
        rows: List<HomeRowLoadingState>,
    ) {
        var position by remember { mutableStateOf(RowColumn(0, 0)) }
        JellytipHomeTheme {
            HomePageContent(
                homeRows = rows,
                position = position,
                onFocusPosition = { position = it },
                onClickItem = { _, _ -> },
                onLongClickItem = { _, _ -> },
                onClickPlay = { _, _ -> },
                showClock = false,
                onUpdateBackdrop = {},
                showLogo = false,
                showViewMore = false,
                modifier = Modifier.fillMaxSize(),
                takeFocus = false,
                heroComposable = { _, _ ->
                    Box(Modifier.fillMaxSize().fillFullBleed().background(JellytipPalette.Night)) {
                        AsyncImage("x://hero/$hero", null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().fillMaxHeight(0.7f))
                        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.2f to Color.Transparent, 0.68f to JellytipPalette.Night)))
                    }
                },
                headerComposable = {
                    Box(Modifier.fillMaxWidth().height(230.dp), contentAlignment = Alignment.BottomStart) {
                        Column(Modifier.padding(start = 24.dp, bottom = 16.dp)) {
                            Text(hero, color = JellytipPalette.Vanilla, fontSize = 34.sp)
                            Text("2021 · 2 h 4 min", color = JellytipPalette.Vanilla.copy(alpha = 0.7f), fontSize = 15.sp)
                        }
                    }
                },
            )
        }
    }

    private class Card(
        val name: String,
    ) : CardGridItem {
        override val gridId = name
        override val playable = false
        override val sortName = name
    }

    /** Library, Box sets, Genres and Studios: the app's grid with plain cards. Live's page: the same, as a stand-in. */
    @Composable
    private fun Grid(
        names: List<String>,
        wide: Boolean,
    ) {
        CardGrid(
            pager = (names + names.map { "$it II" }).map { Card(it) },
            onClickItem = { _, _ -> },
            onLongClickItem = { _, _ -> },
            onClickPlay = { _, _ -> },
            letterPosition = { 0 },
            gridFocusRequester = remember { FocusRequester() },
            showJumpButtons = false,
            showLetterButtons = false,
            columns = if (wide) 4 else 6,
            modifier = Modifier.fillMaxSize().padding(start = 24.dp),
            cardContent = { (item, index, onClick, _, _, mod) ->
                val n = item?.name.orEmpty()
                Column {
                    Surface(onClick = onClick, modifier = mod.testTag("grid$index")) {
                        AsyncImage("x://$n", n, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(if (wide) 16f / 9 else 2f / 3))
                    }
                    Text(n, color = JellytipPalette.Vanilla, fontSize = 13.sp, maxLines = 1)
                }
            },
        )
    }

    private fun hub(
        name: String,
        kind: String,
    ) = HubCollection(id = name, title = name, poster = null, backdrop = "x://$name", total = 24, libCount = 24, iptvCount = 0, ranked = false, mediaType = kind)

    private val sections =
        listOf(
            HubSection("c", "Collections", listOf("Films by the sea", "Night trains", "Small towns", "First features", "Quiet heists").map { hub(it, "movie") }),
            HubSection("s", "Series", listOf("One season only", "Slow mysteries", "Coastal dramas", "Workplace comedies").map { hub(it, "tv") }),
        )

    private fun journey(
        id: String,
        title: String,
        done: Int,
    ) = JvSummary(id, "curated", title, true, if (done > 0) "active" else "none", done, 5, 5, "x://$id", "x://$id", done, films[done], 1L)

    private val sea = journey("sea", "Five films by the sea", 1)
    private val journeys = listOf(sea, journey("rail", "Night trains", 0), journey("first", "First features", 0), journey("heist", "Quiet heists", 0))
    private val journeysPage =
        JvPageState(
            home = JvLoad.Ok(JvHome("sea", journeys.associateBy { it.id }, listOf("sea"), listOf("rail", "first", "heist"), emptyList(), 1L)),
            hero =
                JvJourney(
                    sea,
                    "One coast, five ways to look at it.",
                    null,
                    films.take(5).mapIndexed { i, t -> JvStep(i + 1, null, t, 2015 + i, 110, null, "The harbour again, this time from the water.", JvSource.LIBRARY, "i$i", null, i == 0, false, false, "x://$t", "x://$t") },
                    pick = "jf:i1",
                ),
        )

    private val noJourneyActions =
        object : JvActions {
            override fun play(
                j: JvJourney,
                index: Int,
            ) {}

            override fun open(id: String) {}

            override fun getIt(
                j: JvJourney,
                index: Int?,
            ) {}

            override fun retry() {}

            override fun focused(id: String?) {}
        }

    @Composable
    private fun RoomPage(
        shows: Boolean,
        entries: NavDrawerItemState = MenuStage.full,
        has: Set<Tab> = Tab.entries.toSet(),
    ) {
        val names = if (shows) series else films
        val own =
            remember {
                (if (shows) listOf(R.string.recommended, R.string.library, R.string.genres, R.string.studios) else listOf(R.string.recommended, R.string.library, R.string.jellytip_box_sets, R.string.genres))
                    .map { TabDetails(it) }
            }
        var saved by remember { mutableStateOf(0) }
        RoomTabs(
            own = own,
            saved = saved,
            extras = JellytipRooms.tabs(entries.items, (if (shows) MenuStage.shows else MenuStage.movies).itemId).filter { it in has },
            isShowClock = true,
            showTabs = true,
            onOwn = { saved = it },
            onExtra = {},
            extraContent = { tab ->
                when (tab) {
                    Tab.COLLECTIONS -> JellytipCollectionsHubContent(sections = sections, failed = false, onJourneys = {}, onOpen = {}, onShows = shows, underTabs = true)
                    Tab.FAVORITES -> Rows("Paper Lanterns", listOf(row("My list · Films", films.drop(2)), row("My list · Shows", series)))
                    Tab.JOURNEYS -> JourneysV1Content(journeysPage, noJourneyActions, isAdmin = false, restoreId = null, underTabs = true)
                }
            },
        ) { i, _ ->
            when (i) {
                0 -> Rows(names[0], listOf(row("Continue watching", names), row("Recently added", names.reversed()), row("Top unwatched", names)))
                1 -> Grid(names, wide = false)
                2 -> Grid(if (shows) listOf("Drama", "Comedy", "Mystery", "Family") else listOf("The Harbour set", "Night Ferry set", "Copper set", "Saltmarsh set"), wide = true)
                else -> Grid(listOf("Drama", "Comedy", "Mystery", "Family"), wide = true)
            }
        }
    }

    private lateinit var stage: MenuStage

    private fun show(
        with: MenuStage,
        page: @Composable () -> Unit,
    ) {
        stage = with
        // The app's own letters: how wide the tabs are depends on them
        compose.setContent {
            stage.Content(clock = CLOCK) {
                MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = AppTypography) { page() }
            }
        }
        advance(1500)
    }

    private fun advance(ms: Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun shoot(name: String) {
        advance(800)
        println("shot tvmenu-$name: focus on ${compose.onWhat()}")
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tvmenu-$name.png")
    }

    private fun tab(name: String) {
        // Twice: coming from the page the strip first sends the focus to the open tab
        repeat(2) {
            compose.onNode(hasText(name) and hasClickAction() and !hasAnyAncestor(hasTestTag("drawer-list"))).requestFocus()
            compose.waitForIdle()
        }
        compose.key(Key.DirectionCenter, 500)
        advance(600)
    }

    private fun firstCard() {
        compose.onAllNodes(hasAnyAncestor(hasTestTag("row-0-tile0")) and hasClickAction()).onFirst().requestFocus()
        compose.waitForIdle()
    }

    /** Left until the menu opens; then Down to the row (a card near the top opens it on the row beside it: profile or Now playing). */
    private fun openMenu(want: String) {
        repeat(6) { if (stage.drawer.currentValue == DrawerValue.Closed) compose.key(Key.DirectionLeft, 600) }
        assertEquals(DrawerValue.Open, stage.drawer.currentValue)
        repeat(6) { if (compose.onWhat() != want) compose.key(Key.DirectionDown, 300) }
        assertEquals(want, compose.onWhat())
    }

    @Test
    fun moviesPageEachTab() {
        show(MenuStage(MenuStage.full, listOf(Destination.Home(), MenuStage.movies.destination))) { RoomPage(shows = false) }
        firstCard()
        shoot("movies-1-recommended")
        for ((i, name) in listOf("Library", "Collections", "Favorites", "Journeys", "Box sets", "Genres").withIndex()) {
            tab(name)
            shoot("movies-${i + 2}-${name.lowercase().replace(' ', '-')}")
        }
    }

    /** The first tab and [last] are on screen whole, and the clock is not over them. */
    private fun tabsBesideClock(
        shows: Boolean,
        last: String,
    ) {
        val library = if (shows) MenuStage.shows else MenuStage.movies
        val name = if (shows) "shows" else "movies"
        show(MenuStage(MenuStage.full, listOf(Destination.Home(), library.destination))) { RoomPage(shows = shows) }
        val clock = compose.onNode(hasText(CLOCK)).getUnclippedBoundsInRoot()

        fun whole(tab: String) {
            val node = compose.onNode(hasText(tab) and hasClickAction() and !hasAnyAncestor(hasTestTag("drawer-list")))
            val all = node.getUnclippedBoundsInRoot()
            val seen = node.getBoundsInRoot()
            assertTrue("$tab is cut: $seen of $all", all.right - seen.right < 1.dp && seen.left - all.left < 1.dp)
            assertTrue("$tab $all meets the clock $clock", all.right <= clock.left)
        }
        firstCard()
        shoot("$name-tabs-start")
        whole("Recommended")
        whole(last)
        tab(last)
        // Up to the strip: the last tab has the focus
        repeat(2) {
            compose.onNode(hasText(last) and hasClickAction() and !hasAnyAncestor(hasTestTag("drawer-list"))).requestFocus()
            compose.waitForIdle()
        }
        shoot("$name-tabs-end")
        whole("Recommended")
        whole(last)
    }

    @Test
    fun moviesTabsAllShowBesideTheClock() = tabsBesideClock(shows = false, last = "Genres")

    @Test
    fun showsTabsAllShowBesideTheClock() = tabsBesideClock(shows = true, last = "Studios")

    /** On the app's own pages: Left to the menu and Right again is the same card, on every kind of tab. */
    @Test
    fun rightReturnsToTheCardOnEachPage() {
        show(MenuStage(MenuStage.full, listOf(Destination.Home(), MenuStage.movies.destination))) { RoomPage(shows = false) }

        fun where() = compose.onWhat() + " " + compose.onNode(isFocused()).fetchSemanticsNode().positionInRoot

        fun thereAndBack(page: String) {
            advance(800)
            val card = where()
            compose.key(Key.DirectionLeft, 600)
            assertEquals("$page: one Left opens the menu; on ${where()}", DrawerValue.Open, stage.drawer.currentValue)
            openMenu("Movies")
            compose.key(Key.DirectionDown)
            compose.key(Key.DirectionRight, 1_000)
            assertEquals(page, card, where())
        }
        firstCard()
        compose.key(Key.DirectionDown, 800)
        thereAndBack("Recommended, second row")
        tab("Collections")
        compose.onNodeWithTag("hub-tile3").requestFocus()
        thereAndBack("Collections")
        tab("Library")
        compose.onNodeWithTag("grid6").requestFocus()
        thereAndBack("Library")
        tab("Journeys")
        compose.onNode(hasTestTag("jv-play")).requestFocus()
        thereAndBack("Journeys, Play")
        compose.key(Key.DirectionDown, 600)
        compose.key(Key.DirectionDown, 600)
        thereAndBack("Journeys, further down")
    }

    @Test
    fun menuOpenOnMovies() {
        show(MenuStage(MenuStage.full, listOf(Destination.Home(), MenuStage.movies.destination))) { RoomPage(shows = false) }
        firstCard()
        openMenu("Movies")
        shoot("open-on-movies")
    }

    @Test
    fun showsPageAndItsCollections() {
        show(MenuStage(MenuStage.full, listOf(Destination.Home(), MenuStage.shows.destination))) { RoomPage(shows = true) }
        firstCard()
        shoot("shows-1-recommended")
        tab("Collections")
        shoot("shows-2-collections")
        tab("Favorites")
        shoot("shows-3-favorites")
    }

    @Test
    fun menuOpenOnLive() {
        show(MenuStage(MenuStage.full, listOf(Destination.Home(), Destination.JellytipLiveTv))) { Grid(listOf("Harbour News", "Channel Nine and a Half", "The Weather Room", "Old Films"), wide = true) }
        compose.onNodeWithTag("grid4").requestFocus()
        openMenu("Live")
        shoot("open-on-live")
    }

    private fun home(
        name: String,
        first: String,
        entries: NavDrawerItemState = MenuStage.full,
    ) {
        show(MenuStage(entries)) { Rows("Low Tide", listOf(row("Continue watching", films.drop(1)), row("Recently added", series))) }
        firstCard()
        openMenu(first)
        shoot(name)
    }

    @Test
    fun evening() = home("open-evening", "Tonight")

    @Test
    fun morning() {
        at(9)
        home("open-morning", "Today")
    }

    /** A limited profile with the menu: only what the server gives it, and no tab with nothing in it. */
    private val limited = NavDrawerItemState(items = listOf(MenuStage.movies, MenuStage.shows, NavDrawerItem.Favorites, NavDrawerItem.Collections, NavDrawerItem.Journeys, NavDrawerItem.MovieNight))

    @Test
    fun limitedProfileMenu() = home("open-kids", "Tonight", limited)

    @Test
    fun limitedProfileMovies() {
        show(MenuStage(limited, listOf(Destination.Home(), MenuStage.movies.destination))) { RoomPage(shows = false, entries = limited, has = setOf(Tab.FAVORITES)) }
        firstCard()
        shoot("kids-movies")
    }

    private companion object {
        /** The widest it gets. */
        const val CLOCK = "10:40 PM"
    }
}
