package com.github.damontecres.wholphin.jellytip.shots

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import coil3.ColorImage
import coil3.Image
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePainter
import coil3.compose.AsyncImagePreviewHandler
import coil3.compose.LocalAsyncImagePreviewHandler
import coil3.request.ErrorResult
import com.github.damontecres.wholphin.jellytip.JellytipLayout
import com.github.damontecres.wholphin.jellytip.JellytipRowBleed
import com.github.damontecres.wholphin.jellytip.LocalJellytipRowBleed
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.iptv.BoardGame
import com.github.damontecres.wholphin.jellytip.iptv.BoardLine
import com.github.damontecres.wholphin.jellytip.iptv.BoardPageSection
import com.github.damontecres.wholphin.jellytip.iptv.BoardSectionId
import com.github.damontecres.wholphin.jellytip.iptv.GameSheet
import com.github.damontecres.wholphin.jellytip.iptv.GameSheetActions
import com.github.damontecres.wholphin.jellytip.iptv.GameSheetContent
import com.github.damontecres.wholphin.jellytip.iptv.SportBoard
import com.github.damontecres.wholphin.jellytip.iptv.SportBoardFixtures
import com.github.damontecres.wholphin.jellytip.iptv.SportBoardRowContent
import com.github.damontecres.wholphin.jellytip.iptv.SportBoardRules
import com.github.damontecres.wholphin.jellytip.iptv.SportPageContent
import com.github.damontecres.wholphin.jellytip.iptv.gameSheetItems
import com.github.damontecres.wholphin.ui.components.DialogItem
import com.github.damontecres.wholphin.ui.components.DialogPopupContent
import com.github.damontecres.wholphin.ui.nav.CollapsedDrawerItemWidth
import com.github.damontecres.wholphin.ui.theme.colors.PurpleThemeColors
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
import java.time.ZoneId
import java.util.TimeZone

/** Home's Sport row and the Sport page over real (scrubbed) answers: shots to look at, and the remote-control focus walks. */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class, ExperimentalCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-xhdpi")
class SportBoardShotsTest {
    @get:Rule
    val compose = createComposeRule()

    private val sg = ZoneId.of("Asia/Singapore")
    private val zoneBefore = TimeZone.getDefault()

    @Before
    fun setUp() {
        System.setProperty("roborazzi.test.record", "true")
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Singapore"))
        compose.mainClock.autoAdvance = false
    }

    @After
    fun tearDown() = TimeZone.setDefault(zoneBefore)

    private var photo: Image? = null

    private fun out(name: String) = "build/outputs/roborazzi/$name.png"

    private val keyboardMode =
        object : InputModeManager {
            override val inputMode = InputMode.Keyboard

            override fun requestInputMode(inputMode: InputMode) = inputMode == InputMode.Keyboard
        }

    private fun advance(ms: Long = 800) {
        // The clock is stopped: a change made by the test has to be applied before the frames run, or it is not seen
        Snapshot.sendApplyNotifications()
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    private fun press(key: Key) {
        compose.onNode(isFocused()).performKeyInput { pressKey(key) }
        advance()
    }

    /** Focus is on [tag], and has never been in the menu since the last step. */
    private fun focused(tag: String) {
        compose.onNodeWithTag(tag).assertIsFocused()
        assertEquals("focus went to the menu before $tag", 0, menuVisits)
    }

    /** Counts focus arriving in the menu's place at the left edge (where the real rail is). */
    private var menuVisits = 0

    /** The change is really on screen (a walk over an answer that never arrived proves nothing). */
    private fun sees(text: String) = assertTrue(text, compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

    private lateinit var back: OnBackPressedDispatcher

    private fun tv(content: @Composable () -> Unit) {
        compose.setContent {
            back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
            // Only the test photos are drawn; every crest stays its team's letters
            val images =
                AsyncImagePreviewHandler { loader, request ->
                    val img = photo
                    if (img != null && "photo" in request.data.toString()) {
                        AsyncImagePreviewHandler { img }.handle(loader, request)
                    } else {
                        AsyncImagePainter.State.Error(null, ErrorResult(null, request, IllegalStateException("no picture in this test")))
                    }
                }
            CompositionLocalProvider(LocalInspectionMode provides true, LocalInputModeManager provides keyboardMode, LocalAsyncImagePreviewHandler provides images) {
                MaterialTheme(colorScheme = PurpleThemeColors.darkScheme) {
                    Surface(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().background(JellytipPalette.Night)) {
                            Box(Modifier.width(CollapsedDrawerItemWidth).fillMaxHeight().onFocusChanged { if (it.isFocused) menuVisits++ }.focusable().testTag("menu"))
                            Box(Modifier.fillMaxSize().padding(start = CollapsedDrawerItemWidth + 8.dp)) { content() }
                        }
                    }
                }
            }
        }
        advance(1500)
        menuVisits = 0
    }

    // ---------- what is on screen, changed by the tests as a poll would ----------

    private var board by mutableStateOf(SportBoardFixtures.board("thu-1042"))
    private var release by mutableIntStateOf(0)
    private var opened by mutableStateOf<BoardGame?>(null)
    private var menu by mutableStateOf<BoardGame?>(null)
    private var allSport by mutableStateOf(false)
    private var lastKey: String? = null
    private val reminded = mutableStateListOf<String>()

    /** Framed as Home frames its rows (HomePage: 16 dp in, bleeding to both edges). */
    @Composable
    private fun Row(modifier: Modifier = Modifier) =
        CompositionLocalProvider(LocalJellytipRowBleed provides JellytipRowBleed(CollapsedDrawerItemWidth + 8.dp + JellytipLayout.RowPageStart, 16.dp)) {
            Box(Modifier.padding(start = JellytipLayout.RowPageStart, end = 16.dp)) { RowContent(modifier) }
        }

    @Composable
    private fun RowContent(modifier: Modifier) {
        val b = board
        SportBoardRowContent(
            next = remember(b) { SportBoardRules.row(b, b.now, 0) },
            anywhere = b.byKey,
            left = { SportBoardRules.left(it, b, b.now) },
            now = b.now,
            zone = sg,
            freshness = SportBoardRules.freshness(SportBoardRules.liveCount(b, b.now), b.now - b.updatedAt),
            release = release,
            reminderOn = { it.key in reminded || it.reminderId != null },
            onOpen = { g, _ -> opened = g },
            onMenu = { menu = it },
            onAll = { allSport = true },
            onFocus = {},
            modifier = modifier,
        )
    }

    @Composable
    private fun Page(
        b: SportBoard?,
        failed: Boolean = false,
        league: List<BoardPageSection>? = null,
        /** A league is open; [league] null = still loading. */
        open: Boolean = league != null,
        onBack: () -> Unit = {},
        onShow: (BoardLine.Group) -> Unit = {},
    ) {
        SportPageContent(
            sections = if (open) league else remember(b) { b?.let { SportBoardRules.page(it, it.now, 0) } },
            anywhere = b?.byKey.orEmpty(),
            left = { SportBoardRules.left(it, b, b?.now ?: 0) },
            now = b?.now ?: 0,
            zone = sg,
            title = if (open) "NBA: live now" else "Sport",
            freshness = b?.let { SportBoardRules.freshness(SportBoardRules.liveCount(it, it.now), it.now - it.updatedAt) },
            partial = b?.partial == true,
            emptyLive = b?.takeIf { !open }?.let { SportBoardRules.emptyText(BoardSectionId.Live, it, it.now, sg) },
            failed = failed,
            chips = !open,
            release = release,
            startKey = lastKey.takeIf { !open },
            reminderOn = { it.key in reminded },
            onLine = { if (!open) lastKey = it },
            onGame = { opened = it },
            onSheet = { menu = it },
            onRemind = { reminded += it.key },
            onShow = onShow,
            onReminders = {},
            onRetry = {},
            onBack = onBack,
        )
    }

    // ---------- shots ----------

    private fun rowShot(sample: String) {
        board = SportBoardFixtures.board(sample)
        tv { Column(Modifier.padding(top = 150.dp)) { Row() } }
        compose.onNodeWithTag("sport-card-${board.row.first().key}").requestFocus()
        advance()
        compose.onRoot().captureRoboImage(out("sport-row-$sample"))
    }

    @Test
    fun rowThursday1042() = rowShot("thu-1042")

    @Test
    fun rowThursday1100() = rowShot("thu-1100")

    @Test
    fun rowThursday1930() = rowShot("thu-1930")

    /** Photos on all but every fourth game (that one has none), one plain colour: black and white are the extremes the labels stand on. */
    private fun pictured(
        sample: String,
        white: Boolean,
    ) {
        var n = 0
        val b = SportBoardFixtures.board(sample)

        fun List<BoardGame>.withArt() = map { g -> g.copy(art = "https://x.example/photo".takeIf { n++ % 4 != 3 }) }
        board = b.copy(row = b.row.withArt(), sections = b.sections?.mapValues { (_, s) -> s.copy(items = s.items.withArt()) })
        photo = ColorImage(if (white) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), width = 480, height = 270)
    }

    private fun rowPhotos(white: Boolean) {
        pictured("thu-1930", white)
        tv { Column(Modifier.padding(top = 150.dp)) { Row() } }
        compose.onNodeWithTag("sport-card-${board.row.first().key}").requestFocus()
        advance()
        compose.onRoot().captureRoboImage(out("sport-row-photos-${if (white) "white" else "black"}"))
        repeat(board.row.size) { press(Key.DirectionRight) }
        focused("all-sport")
    }

    @Test
    fun rowWithPhotosWhite() = rowPhotos(true)

    @Test
    fun rowWithPhotosBlack() = rowPhotos(false)

    private fun pagePhotos(white: Boolean) {
        pictured("thu-1042", white)
        tv { Page(board) }
        focused("sport-line-${firstLine().key}")
        compose.onRoot().captureRoboImage(out("sport-page-photos-${if (white) "white" else "black"}"))
        press(Key.DirectionDown)
        press(Key.DirectionUp)
        focused("sport-line-${firstLine().key}")
    }

    @Test
    fun pageWithPhotosWhite() = pagePhotos(true)

    @Test
    fun pageWithPhotosBlack() = pagePhotos(false)

    @Test
    fun rowToTheEnd() {
        tv { Column(Modifier.padding(top = 150.dp)) { Row() } }
        compose.onNodeWithTag("sport-card-${board.row.first().key}").requestFocus()
        advance()
        repeat(board.row.size) { press(Key.DirectionRight) }
        focused("all-sport")
        compose.onRoot().captureRoboImage(out("sport-row-end"))
        press(Key.DirectionCenter)
        assertEquals(true, allSport)
    }

    @Test
    fun pageTop() {
        tv { Page(board) }
        focused("sport-line-${firstLine().key}")
        compose.onRoot().captureRoboImage(out("sport-page-top"))
    }

    @Test
    fun pagePartialAndLongNames() {
        val long = "Combined Universities Women's Invitational Eleven of New South Wales v Royal Challengers Bengaluru Under 19 Development Squad"
        val live = board.section(BoardSectionId.Live)
        val items = listOf(live.items[0].copy(title = long, home = null, away = null, stage = "Third unofficial Test match, day four, afternoon session")) + live.items.drop(1)
        board = board.copy(partial = true, sections = board.sections!! + (BoardSectionId.Live to live.copy(items = items)))
        tv { Page(board) }
        compose.onRoot().captureRoboImage(out("sport-page-partial-long"))
    }

    @Test
    fun pageThisWeek() {
        tv { Page(board) }
        press(Key.DirectionUp)
        focused("sport-chip-live")
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        val week = SportBoardRules.page(board, board.now, 0)[2].lines.first()
        focused("sport-line-${week.key}")
        press(Key.DirectionRight)
        focused("sport-side-${week.key}")
        press(Key.DirectionCenter)
        assertEquals(setOf(week.key), reminded.toSet())
        sees("Reminder on")
        focused("sport-side-${week.key}")
        compose.onRoot().captureRoboImage(out("sport-page-week"))
        press(Key.DirectionLeft)
        focused("sport-line-${week.key}")
    }

    @Test
    fun pageEmpty() {
        board = SportBoardFixtures.board("empty")
        tv { Page(board) }
        focused("sport-chip-live")
        compose.onRoot().captureRoboImage(out("sport-page-empty"))
    }

    @Test
    fun pageFailed() {
        tv { Page(null, failed = true) }
        focused("sport-retry")
        compose.onRoot().captureRoboImage(out("sport-page-failed"))
    }

    @Test
    fun pageLoading() {
        tv { Page(null) }
        compose.onRoot().captureRoboImage(out("sport-page-loading"))
    }

    private fun sheetShot(
        name: String,
        g: BoardGame,
        now: Long,
        score: String? = null,
    ) {
        tv {
            Page(board)
            GameSheet(
                g = g,
                now = now,
                items =
                    gameSheetItems(
                        g = g,
                        now = now,
                        reminderOn = false,
                        recordPaused = null,
                        hasRecording = false,
                        matchInfo = true,
                        teams = emptyList(),
                        score = score,
                        muteItems = emptyList(),
                        actions = GameSheetActions(),
                    ),
                onDismissRequest = {},
            )
        }
        advance(1500)
        captureScreenRoboImage(out(name))
    }

    @Test
    fun sheetLive() = board.row.first { it.state == "live" }.let { sheetShot("sport-sheet-live", it.copy(home = it.home!!.copy(teamId = "nba:1"), recordable = true, startOver = true, slotStart = it.start, slotStop = it.stop), board.now) }

    @Test
    fun sheetLater() = sheetShot("sport-sheet-later", board.row.first().copy(recordable = true), board.now)

    @Test
    fun pageFullGames() {
        board = SportBoardFixtures.board("full-games")
        tv { Page(board) }
        press(Key.DirectionUp)
        repeat(3) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
        val game = board.section(BoardSectionId.Replays).items.first()
        focused("sport-line-${game.key}")
        compose.onRoot().captureRoboImage(out("sport-page-full-games"))
        press(Key.DirectionCenter)
        assertEquals(game.key, opened?.key)
    }

    @Test
    fun sheetFullGame() {
        board = SportBoardFixtures.board("full-games")
        sheetShot("sport-sheet-full-game", board.section(BoardSectionId.Replays).items.first().copy(matchId = "m1"), board.now, score = "Reveal score")
    }

    // ---------- a sheet whose lines come and go while it is open (the same content as every dialog of the app) ----------

    /** The sport sheet as the app shows it. */
    private fun openGameSheet(items: () -> List<DialogItem>) =
        tv { GameSheetContent(g = board.row.first { it.state == "live" }, now = board.now, items = items(), onDismissRequest = {}, waitToLoad = false) }

    private fun openSheet(items: () -> List<DialogItem>) = tv { DialogPopupContent(title = "Sheet", dialogItems = items(), waiting = false, onDismissRequest = {}) }

    private fun onText(text: String) {
        assertEquals("focus on $text", 1, compose.onAllNodes(hasText(text, substring = true).and(isFocused())).fetchSemanticsNodes().size)
        assertEquals("focus went to the menu before $text", 0, menuVisits)
    }

    private fun game(on: Boolean): List<DialogItem> {
        val g = board.row.first { it.state == "live" }
        val now = if (on) g.start + 60 else g.start - 600
        val home = g.home!!.copy(teamId = "nba:1")
        val shown = g.copy(home = home, away = g.away!!.copy(teamId = "nba:2"), state = if (on) "live" else "soon", fid = "f1", recordable = true, startOver = true, slotStart = g.start, slotStop = g.stop)
        return gameSheetItems(shown, now, reminderOn = true, recordPaused = null, hasRecording = false, matchInfo = true, teams = if (on) emptyList() else null, score = "Reveal score".takeIf { on }, muteItems = emptyList(), actions = GameSheetActions())
    }

    @Test
    fun anOpenSheetGrowsWithFocusOnItsFirstLine() = growsWithFocusOnItsFirstLine(::openSheet)

    @Test
    fun theGameSheetGrowsWithFocusOnItsFirstLine() = growsWithFocusOnItsFirstLine(::openGameSheet)

    private fun growsWithFocusOnItsFirstLine(open: (() -> List<DialogItem>) -> Unit) {
        var on by mutableStateOf(false)
        open { game(on) }
        compose.onNode(hasText("Turn it off", substring = true)).requestFocus()
        advance()
        onText("Turn it off")
        on = true
        advance()
        sees("Reveal score")
        onText("Turn it off") // the line, not its place: the channels now stand above it
        press(Key.DirectionUp)
        press(Key.DirectionDown)
        onText("Turn it off")
        on = false
        advance()
        onText("Turn it off")
    }

    @Test
    fun anOpenSheetGrowsAndShrinksWithFocusOnItsLastLine() = growsAndShrinksWithFocusOnItsLastLine(::openSheet)

    @Test
    fun theGameSheetGrowsAndShrinksWithFocusOnItsLastLine() = growsAndShrinksWithFocusOnItsLastLine(::openGameSheet)

    /** A country mark in front of a feed never reach the sheet, and the game's name stands apart from when and which league. */
    @Test
    fun theGameSheetNamesTheGameAndItsChannels() {
        val live = board.row.first { it.state == "live" }
        val g = live.copy(channels = live.channels.mapIndexed { i, c -> if (i == 0) c.copy(name = "|NZ| ORB SPORTS 1") else c })
        val items = gameSheetItems(g, board.now, reminderOn = null, recordPaused = null, hasRecording = false, matchInfo = true, teams = null, score = null, muteItems = emptyList(), actions = GameSheetActions())
        tv { GameSheetContent(g = g, now = board.now, items = items, onDismissRequest = {}, waitToLoad = false) }
        advance()
        sees(g.title)
        sees("ORB SPORTS 1")
        sees("This game")
        assertEquals(0, compose.onAllNodes(hasText("|" + "NZ", substring = true), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    /** A game of tomorrow opens with channels that cannot be pressed yet; the first line that can be takes the focus when it arrives. */
    @Test
    fun theGameSheetFocusesTheFirstLineThatArrives() {
        var more by mutableStateOf(false)
        openGameSheet {
            listOfNotNull(
                DialogItem(headlineContent = { androidx.tv.material3.Text("Later channel") }, onClick = {}, enabled = false, key = "channel:1"),
                if (more) DialogItem(headlineContent = { androidx.tv.material3.Text("Remind me") }, onClick = {}, key = "remind") else null,
            )
        }
        advance()
        more = true
        advance()
        onText("Remind me")
    }

    private fun growsAndShrinksWithFocusOnItsLastLine(open: (() -> List<DialogItem>) -> Unit) {
        var on by mutableStateOf(false)
        open { game(on) }
        compose.onNode(hasText("Match info", substring = true)).requestFocus()
        advance()
        onText("Match info")
        on = true
        advance()
        onText("Match info")
        // To the new last line, round to the first and back
        repeat(game(true).size - 1 - game(true).indexOfFirst { it.key == "info" }) { press(Key.DirectionDown) }
        onText("Reveal score")
        press(Key.DirectionDown)
        onText("Watch on")
        press(Key.DirectionUp)
        onText("Reveal score")
        // That line goes: the nearest one left has the focus
        on = false
        advance()
        assertEquals(0, compose.onAllNodes(hasText("Reveal score")).fetchSemanticsNodes().size)
        onText("Match info")
    }

    /** Every other dialog: lines without a key keep their place. */
    @Test
    fun aDialogWithoutKeysGrowsAndShrinks() {
        var n by mutableIntStateOf(3)
        openSheet { List(n) { DialogItem("Line $it") {} } }
        compose.onNode(hasText("Line 0")).requestFocus()
        advance()
        press(Key.DirectionUp)
        onText("Line 2")
        n = 5
        advance()
        onText("Line 2")
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        onText("Line 4")
        press(Key.DirectionDown)
        onText("Line 0")
        press(Key.DirectionUp)
        onText("Line 4")
        n = 2
        advance()
        onText("Line 1")
        press(Key.DirectionUp)
        onText("Line 0")
        n = 4
        advance()
        onText("Line 0")
    }

    @Test
    fun pageMoreReplays() {
        board = SportBoardFixtures.board("full-games")
        var asked: BoardLine.Group? = null
        tv { Page(board, onShow = { asked = it }) }
        val lines = SportBoardRules.page(board, board.now, 0)[3].lines
        press(Key.DirectionUp)
        repeat(3) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
        repeat(lines.size - 1) { press(Key.DirectionDown) }
        focused("sport-line-group:replays:*")
        sees("21 more replays")
        compose.onRoot().captureRoboImage(out("sport-page-more-replays"))
        press(Key.DirectionCenter)
        assertEquals("*", asked?.group?.key)
    }

    // ---------- focus walks ----------

    private fun firstLine() = SportBoardRules.page(board, board.now, 0).first { it.lines.isNotEmpty() }.lines.first()

    @Test
    fun aPollNeverMovesOrSwapsTheFocusedCard() {
        tv { Column(Modifier.padding(top = 150.dp)) { Row() } }
        val old = board.row
        compose.onNodeWithTag("sport-card-${old[0].key}").requestFocus()
        advance()
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        focused("sport-card-${old[2].key}")
        // The next real answer: another order, and this game is not second any more
        board = SportBoardFixtures.board("thu-1100")
        advance()
        sees("19 games on now")
        focused("sport-card-${old[2].key}")
        press(Key.DirectionLeft)
        focused("sport-card-${old[1].key}")
        press(Key.DirectionCenter)
        assertEquals(old[1].key, opened?.key)
        // An answer without the focused game: it keeps its place and the focus
        board = SportBoardFixtures.board("empty")
        advance()
        sees("No longer listed")
        focused("sport-card-${old[1].key}")
    }

    /** The menu counter works: a walk that does go there is seen. */
    @Test
    fun leftFromTheFirstCardIsTheMenu() {
        tv { Column(Modifier.padding(top = 150.dp)) { Row() } }
        compose.onNodeWithTag("sport-card-${board.row[0].key}").requestFocus()
        advance()
        focused("sport-card-${board.row[0].key}")
        press(Key.DirectionLeft)
        compose.onNodeWithTag("menu").assertIsFocused()
        // The way back is the real drawer's own code (SidebarFocusTest), not this stand-in's
        assertEquals(1, menuVisits)
    }

    @Test
    fun leavingTheRowTakesTheNewOrder() {
        var screen by mutableStateOf("home")
        tv {
            Column(Modifier.padding(top = 150.dp)) {
                Row()
                androidx.tv.material3.Button(onClick = {}, modifier = Modifier.testTag("below")) { androidx.tv.material3.Text(screen) }
            }
        }
        val old = board.row
        compose.onNodeWithTag("sport-card-${old[0].key}").requestFocus()
        advance()
        board = SportBoardFixtures.board("thu-1930")
        advance()
        sees("1 game on now")
        focused("sport-card-${old[0].key}")
        press(Key.DirectionDown)
        focused("below")
        press(Key.DirectionUp)
        focused("sport-card-${board.row[0].key}")
        screen = "done"
    }

    @Test
    fun intoThePageAndBackKeepsTheCard() {
        var screen by mutableStateOf("home")
        tv {
            val holder = rememberSaveableStateHolder()
            holder.SaveableStateProvider(screen) {
                if (screen == "home") {
                    val row = remember { FocusRequester() }
                    LaunchedEffect(Unit) { if (allSport) row.tryRequestFocus() }
                    Column(Modifier.padding(top = 150.dp)) { Row(Modifier.focusRequester(row)) }
                } else {
                    Page(board)
                    BackHandler { screen = "home" }
                }
            }
        }
        val third = board.row[2]
        compose.onNodeWithTag("sport-card-${board.row[0].key}").requestFocus()
        advance()
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        focused("sport-card-${third.key}")
        allSport = true
        screen = "page"
        advance(1500)
        focused("sport-line-${firstLine().key}")
        compose.runOnUiThread { back.onBackPressed() }
        advance(1500)
        focused("sport-card-${third.key}")
    }

    @Test
    fun onThePageAPollKeepsTheFocusAndShowComesBackToItsLine() {
        var league by mutableStateOf<List<BoardPageSection>?>(null)
        var open by mutableStateOf(false)
        tv {
            androidx.compose.runtime.key(open) { Page(board, league = league, open = open, onBack = { open = false }, onShow = { open = true }) }
            BackHandler(enabled = open) { open = false }
        }
        val lines = SportBoardRules.page(board, board.now, 0)[0].lines
        val at = lines.indexOfFirst { it is BoardLine.Group }
        repeat(at) { press(Key.DirectionDown) }
        focused("sport-line-${lines[at].key}")
        board = SportBoardFixtures.board("thu-1100")
        advance()
        sees("19 games on now")
        focused("sport-line-${lines[at].key}")
        press(Key.DirectionCenter)
        focused("sport-loading")
        val games = board.byKey.values.filter { it.leagueKey == "nba" && it.state == "live" }
        league = listOf(BoardPageSection(BoardSectionId.Live, games.map { BoardLine.Game(it) }, games.size))
        advance(1500)
        focused("sport-line-${games[0].key}")
        compose.onRoot().captureRoboImage(out("sport-page-league"))
        compose.runOnUiThread { back.onBackPressed() }
        advance(1500)
        focused("sport-line-${lines[at].key}")
    }

    @Test
    fun loadingThenTheListAndFailedThenTheList() {
        var b by mutableStateOf<SportBoard?>(null)
        var failed by mutableStateOf(false)
        tv { Page(b, failed = failed) }
        focused("sport-loading")
        failed = true
        advance()
        focused("sport-retry")
        b = board
        failed = false
        advance(1500)
        focused("sport-line-${firstLine().key}")
    }

    @Test
    fun aLeagueWithNoGamesLeftStillHoldsTheFocus() {
        var open by mutableStateOf(true)
        tv { androidx.compose.runtime.key(open) { Page(board, league = listOf(BoardPageSection(BoardSectionId.Live, emptyList(), 0)), open = open, onBack = { open = false }) } }
        focused("sport-back")
        press(Key.DirectionCenter)
        advance(1500)
        focused("sport-line-${firstLine().key}")
    }

    @Test
    fun aGameThatStartsUnderTheRemindButtonKeepsTheFocus() {
        tv { Page(board) }
        val later = SportBoardRules.page(board, board.now, 0)[1].lines.first()
        press(Key.DirectionUp)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        focused("sport-side-${later.key}")
        board = SportBoardFixtures.board("thu-1100")
        advance()
        sees("19 games on now")
        focused("sport-side-${later.key}")
        compose.onRoot().captureRoboImage(out("sport-page-started-under-focus"))
        press(Key.DirectionCenter)
        assertEquals("now it is More", later.key, menu?.key)
    }

    @Test
    fun comingBackToThePageTakesTheNewOrderAndKeepsTheLine() {
        tv { Page(board) }
        val lines = SportBoardRules.page(board, board.now, 0)[0].lines
        val next = SportBoardFixtures.board("thu-1100")
        val stays = lines.last { l -> SportBoardRules.page(next, next.now, 0).any { s -> s.lines.any { it.key == l.key } } }
        repeat(lines.indexOf(stays)) { press(Key.DirectionDown) }
        focused("sport-line-${stays.key}")
        board = next
        release++
        advance(1500)
        sees("19 games on now")
        focused("sport-line-${stays.key}")
        assertEquals(0, compose.onAllNodes(hasText("No longer listed"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun comingBackTakesTheNewOrderAndKeepsTheGame() {
        tv { Column(Modifier.padding(top = 150.dp)) { Row() } }
        val old = board.row
        // Focus enters the row at its restore point (the first card), so walk to the second
        compose.onNodeWithTag("sport-card-${old[0].key}").requestFocus()
        advance()
        press(Key.DirectionRight)
        focused("sport-card-${old[1].key}")
        val next = SportBoardFixtures.board("thu-1100")
        board = next
        release++
        advance(1500)
        sees("19 games on now")
        assertTrue("it moved in the order", next.row.indexOfFirst { it.key == old[1].key } > 1)
        focused("sport-card-${old[1].key}")
        assertEquals(0, compose.onAllNodes(hasText("No longer listed"), useUnmergedTree = true).fetchSemanticsNodes().size)
    }
}
