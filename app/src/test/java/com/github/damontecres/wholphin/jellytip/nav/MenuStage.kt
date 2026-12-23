package com.github.damontecres.wholphin.jellytip.nav

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.tv.material3.DrawerState
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.rememberDrawerState
import coil3.annotation.ExperimentalCoilApi
import coil3.asImage
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.inbox.Inbox
import com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxNavItem
import com.github.damontecres.wholphin.jellytip.inbox.JellytipInboxService
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.NavDrawerItemState
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.components.TimeDisplay
import com.github.damontecres.wholphin.ui.nav.CollapsedDrawerItemWidth
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.nav.DrawerMenu
import com.github.damontecres.wholphin.ui.nav.IconNavItem
import com.github.damontecres.wholphin.ui.nav.ModalNavigationDrawer
import com.github.damontecres.wholphin.ui.nav.NavDrawerItem
import com.github.damontecres.wholphin.ui.nav.ServerNavDrawerItem
import com.github.damontecres.wholphin.ui.util.Clock
import com.github.damontecres.wholphin.ui.util.LocalClock
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.operations.ImageApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.CollectionType
import java.util.UUID

/** The TV with its real side menu: the drawer, its rows and the lighting rule, over a page of the test's own. */
internal class MenuStage(
    entries: NavDrawerItemState,
    stack: List<Destination> = listOf(Destination.Home()),
) {
    var entries by mutableStateOf(entries)
    var stack by mutableStateOf(stack)
    var moreExpanded by mutableStateOf(false)
    lateinit var drawer: DrawerState

    /** Everything OK opened, in order. */
    val opened = mutableListOf<String>()

    /** OK is noted but the page stays, so a walk meets the same rows all the way. */
    var stay = true

    private fun open(
        name: String,
        to: Destination?,
    ) {
        opened += name
        if (!stay && to != null) stack = listOf(Destination.Home(), to)
    }

    @Composable
    fun Content(
        startOpen: Boolean = false,
        /** What the clock says; null = no clock. */
        clock: String? = null,
        page: @Composable () -> Unit,
    ) = RemoteTv {
        val state = rememberDrawerState(if (startOpen) DrawerValue.Open else DrawerValue.Closed)
        drawer = state
        val here = remember { FocusRequester() }
        val list = rememberLazyListState()
        val selected = JellytipRooms.lit(stack, entries.items, entries.moreItems) ?: 0
        ModalNavigationDrawer(
            modifier = Modifier.fillMaxSize(),
            drawerState = state,
            backCloses = !moreExpanded,
            drawerContent = { v ->
                val isOpen = v == DrawerValue.Open
                DrawerMenu(
                    entries = entries,
                    selectedIndex = selected,
                    moreExpanded = moreExpanded,
                    isOpen = isOpen,
                    listState = list,
                    focusRequester = here,
                    onClick = { _, item ->
                        if (item == NavDrawerItem.More) moreExpanded = !moreExpanded
                        open((item as? ServerNavDrawerItem)?.name ?: item.id, (item as? ServerNavDrawerItem)?.destination ?: Destination.JellytipLiveTv.takeIf { item == NavDrawerItem.LiveTv })
                    },
                    onHome = { open("home", Destination.Home()) },
                    onSearch = { open("search", Destination.Search()) },
                    onSearchHold = { open("search, listening", Destination.Search()) },
                    onNowPlaying = { open("now playing", null) },
                    onSettings = { open("settings", null) },
                    settingsLine = { "325 GB free" },
                    profile = { IconNavItem(text = "Robin", icon = JtIcons.Person, selected = false, drawerOpen = isOpen, onClick = { open("profile", null) }) },
                    inbox = { lit, m -> JellytipInboxNavItem(service = inboxService, userId = "u1", selected = lit, drawerOpen = isOpen, onClick = { open("inbox", null) }, modifier = m) },
                )
            },
        ) {
            Box(Modifier.fillMaxSize().padding(start = CollapsedDrawerItemWidth + 8.dp, end = 16.dp)) { page() }
            if (clock != null) {
                CompositionLocalProvider(LocalClock provides Clock(timeString = mutableStateOf(clock))) {
                    Box(Modifier.fillMaxSize()) { TimeDisplay() }
                }
            }
        }
    }

    companion object {
        fun lib(
            name: String,
            type: CollectionType,
        ): ServerNavDrawerItem {
            val id = UUID.nameUUIDFromBytes(name.toByteArray())
            return ServerNavDrawerItem(id, name, Destination.MediaItem(id, BaseItemKind.COLLECTION_FOLDER, type), type)
        }

        val movies = lib("Films", CollectionType.MOVIES)
        val shows = lib("Series", CollectionType.TVSHOWS)

        /** Everything a person can have. */
        val full =
            NavDrawerItemState(
                items =
                    listOf(
                        movies,
                        shows,
                        NavDrawerItem.LiveTv,
                        NavDrawerItem.Recordings,
                        NavDrawerItem.UpcomingSport,
                        lib("Home Movies", CollectionType.HOMEVIDEOS),
                        NavDrawerItem.Favorites,
                        NavDrawerItem.Collections,
                        NavDrawerItem.Journeys,
                        NavDrawerItem.MyChannels,
                        NavDrawerItem.MovieNight,
                        NavDrawerItem.Discover,
                        lib("Films 4K", CollectionType.MOVIES),
                        lib("Music", CollectionType.MUSIC),
                    ),
                moreItems = listOf(lib("Concerts", CollectionType.MUSICVIDEOS), lib("Playlists", CollectionType.PLAYLISTS)),
                nowPlayingEnabled = true,
                nowPlayingTitle = "Low Tide",
            )

        private val inboxService by lazy {
            mockk<JellytipInboxService>(relaxed = true) {
                val event = Inbox.Event(id = "e1", kind = "library", title = "Film", link = "home", at = System.currentTimeMillis())
                every { store } returns MutableStateFlow<Inbox.Store?>(Inbox.Store("u1", events = listOf(event, event.copy(id = "e2"))))
            }
        }
    }
}

/** 960 x 540 dp, driven by keys, with drawn pictures. */
@OptIn(ExperimentalCoilApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun RemoteTv(content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalInspectionMode provides true,
        LocalAsyncImagePreviewHandler provides AsyncImagePreviewHandler { r -> picture(r.data.toString()).asImage() },
        LocalImageUrlService provides images,
        LocalInputModeManager provides keys,
    ) {
        MaterialTheme(colorScheme = com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors.darkScheme) {
            Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) { content() } }
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
private val keys =
    object : InputModeManager {
        override val inputMode = InputMode.Keyboard

        override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
    }

private val images by lazy {
    val api = mockk<ApiClient>()
    every { api.baseUrl } returns "http://localhost"
    every { api.createUrl(any(), any(), any(), any()) } answers { callOriginal() }
    every { api.imageApi } returns ImageApi(api)
    ImageUrlService(api)
}

/** A made-up picture: a dark sky and a disc, picked by its link. */
private fun picture(seed: String): android.graphics.Bitmap {
    val h = (seed.hashCode() and 0xFFFF)
    val b = android.graphics.Bitmap.createBitmap(480, 270, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    p.shader = android.graphics.LinearGradient(0f, 0f, 200f, 270f, Color.hsv((h % 360).toFloat(), 0.55f, 0.42f).toArgb(), 0xFF101014.toInt(), android.graphics.Shader.TileMode.CLAMP)
    c.drawRect(0f, 0f, 480f, 270f, p)
    p.shader = null
    p.color = Color.hsv(((h * 7) % 360).toFloat(), 0.5f, 0.85f).toArgb()
    c.drawCircle(180f + h % 130, 90f + h % 60, 52f, p)
    return b
}

/** The words of what has the focus (a tag where it has one). Inbox's badge is a text of its own before its label. */
internal fun ComposeContentTestRule.onWhat(): String {
    val nodes = onAllNodes(isFocused()).fetchSemanticsNodes()
    val c = nodes.firstOrNull()?.config ?: return "nothing"
    return c.getOrNull(SemanticsProperties.TestTag)
        ?: c.getOrNull(SemanticsProperties.Text)?.map { it.text }?.firstOrNull { t -> t.any { it.isLetter() } }
        ?: "something"
}

internal fun ComposeContentTestRule.key(
    key: Key,
    settle: Long = 0,
): String {
    onNode(isFocused()).performKeyInput { pressKey(key) }
    waitForIdle()
    if (settle > 0) mainClock.advanceTimeBy(settle)
    waitForIdle()
    return onWhat()
}

/** What has the focus every 100 ms while [key] is held. */
internal fun ComposeContentTestRule.held(
    key: Key,
    ms: Int,
): List<String> {
    onNode(isFocused()).performKeyInput { keyDown(key) }
    waitForIdle()
    val seen =
        List(ms / 100) {
            onNode(isFocused()).performKeyInput { advanceEventTime(100) }
            mainClock.advanceTimeBy(100)
            waitForIdle()
            onWhat()
        }
    onNode(isFocused()).performKeyInput { keyUp(key) }
    waitForIdle()
    return seen
}
