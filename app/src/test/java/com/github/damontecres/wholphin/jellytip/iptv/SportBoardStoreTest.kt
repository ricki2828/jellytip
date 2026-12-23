package com.github.damontecres.wholphin.jellytip.iptv

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** One poll, only while a screen shows it; 404 = today's pages; a failure keeps the list; nothing crosses a user switch. */
@OptIn(ExperimentalCoroutinesApi::class)
class SportBoardStoreTest {
    private val dispatcher = StandardTestDispatcher()
    private val service = mockk<JellytipIptvService>()
    private val user = MutableStateFlow<String?>("A")
    private var answer: Pair<Int, SportBoard?>? = null
    private var asked = 0
    private var seen = false
    private lateinit var store: JellytipSportBoardStore
    private val home = Any()
    private val page = Any()

    private fun game(key: String) =
        BoardGame(key, "Game $key", null, null, null, null, null, null, null, 10_000_000, 10_007_200, "later", false, false, false, emptyList(), emptyMap(), null, null, null, null, null, false, null, null, null, false)

    private fun board(
        key: String,
        full: Boolean = true,
    ): SportBoard {
        val s = BoardSection(1, listOf(game(key)), emptyList())
        return SportBoard(1_000, 1_000, false, listOf(game(key)), 0, if (full) BoardSectionId.entries.associateWith { if (it == BoardSectionId.Later) s else BoardSection(0, emptyList(), emptyList()) } else null)
    }

    private fun run(ms: Long = 0) {
        dispatcher.scheduler.advanceTimeBy(ms)
        dispatcher.scheduler.runCurrent()
    }

    private fun row() = store.state.value.board?.row?.map { it.key }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { service.user } returns user
        every { service.boardSeen() } answers { seen }
        every { service.noteBoard(any()) } just runs
        coEvery { service.board(any()) } answers {
            asked++
            answer
        }
        store = JellytipSportBoardStore(service)
        store.clock = { 1_000_000 + dispatcher.scheduler.currentTime }
        store.own = UserOwnership { user.value.orEmpty() }
        run()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun pollsOnlyWhileAScreenShowsIt() {
        answer = 200 to board("a")
        run(300_000)
        assertEquals(0, asked)
        store.resume(home, full = false)
        run()
        assertEquals(1, asked)
        run(60_000)
        assertEquals(2, asked)
        store.pause(home)
        run(600_000)
        assertEquals(2, asked)
        store.resume(home, full = false)
        run()
        assertEquals("asked again on return", 3, asked)
    }

    @Test
    fun twoScreensAreOnePollAndALatePauseDoesNotStopTheNewOne() {
        answer = 200 to board("a")
        store.resume(home, full = false)
        run()
        store.resume(page, full = true)
        store.pause(home)
        run(1)
        val n = asked
        run(60_000)
        assertEquals(n + 1, asked)
        store.pause(page)
    }

    @Test
    fun homeAsksForTheRowAndThePageForEverything() {
        answer = 200 to board("a", full = false)
        store.resume(home, full = false)
        run()
        coVerify(exactly = 1) { service.board(true) }
        answer = 200 to board("a")
        store.resume(page, full = true)
        run()
        coVerify(exactly = 1) { service.board(false) }
        store.pause(page)
        // Back on Home later: a row-only answer keeps the page's sections
        run(30_000)
        answer = 200 to board("b", full = false)
        store.resume(home, full = false)
        run()
        assertEquals(listOf("b"), row())
        assertNotNull(store.state.value.board?.sections)
        assertTrue("the page knows its sections are older", store.state.value.fullAtMs < store.state.value.receivedAtMs)
        store.pause(home)
    }

    @Test
    fun anOldServerKeepsTodaysPages() {
        answer = 404 to null
        store.resume(home, full = false)
        run()
        assertEquals(SportBoardMode.Legacy, store.state.value.mode)
        assertNull(homeSport(store.state.value, seen))
        verify { service.noteBoard(false) }
        run(600_000)
        assertEquals("not asked again while it stays on", 1, asked)
        store.pause(home)
        answer = 200 to board("a")
        store.resume(home, full = false)
        run()
        assertEquals("but on the next return", SportBoardMode.Board, store.state.value.mode)
        store.pause(home)
    }

    @Test
    fun notForThisPersonStopsIt() {
        for (code in listOf(401, 403)) {
            asked = 0
            answer = code to null
            store.resume(home, full = false)
            run(300_000)
            assertEquals(1, asked)
            assertEquals(SportBoardMode.Legacy, store.state.value.mode)
            store.pause(home)
        }
    }

    @Test
    fun aFailureKeepsTheListAndItsAge() {
        answer = 200 to board("a")
        store.resume(home, full = false)
        run()
        val at = store.state.value.receivedAtMs
        for (bad in listOf(null, 500 to null, 200 to null)) {
            answer = bad
            run(60_000)
            assertEquals(listOf("a"), row())
            assertTrue(store.state.value.failed)
            assertEquals(at, store.state.value.receivedAtMs)
            assertEquals(SportBoardMode.Board, store.state.value.mode)
        }
        store.pause(home)
    }

    @Test
    fun aFirstFailureIsTheFailedPageOnlyWhenTheServerHasABoard() {
        answer = null
        store.resume(page, full = true)
        run()
        assertEquals("a dead network on an unknown server", SportBoardMode.Legacy, store.state.value.mode)
        answer = 500 to null
        store.retry()
        run()
        assertEquals(SportBoardMode.Board, store.state.value.mode)
        assertTrue(store.state.value.failed && store.state.value.board == null)
        store.pause(page)
    }

    @Test
    fun aUserSwitchLeavesNothingBehind() {
        answer = 200 to board("a")
        store.resume(home, full = false)
        run()
        val late = CompletableDeferred<Pair<Int, SportBoard?>?>()
        coEvery { service.board(any()) } coAnswers { late.await() }
        run(60_000)
        coEvery { service.board(any()) } answers { null }
        user.value = "B"
        run()
        assertNull(row())
        late.complete(200 to board("a2"))
        run()
        assertNull("the late answer was A's", row())
        coEvery { service.board(any()) } answers { 200 to board("b") }
        run(60_000)
        assertEquals(listOf("b"), row())
        store.pause(home)
    }

    @Test
    fun anAnswerAfterTheScreenLeftIsDropped() {
        val late = CompletableDeferred<Pair<Int, SportBoard?>?>()
        coEvery { service.board(any()) } coAnswers { late.await() }
        store.resume(home, full = false)
        run()
        store.pause(home)
        late.complete(200 to board("a"))
        run()
        assertNull(row())
    }

    @Test
    fun showLoadsOneLeagueAndBackClosesIt() {
        answer = 200 to board("a")
        coEvery { service.boardGames(BoardSectionId.Live, "nba") } answers { listOf(game("n1"), game("n2")) }
        store.resume(page, full = true)
        run()
        store.open(BoardLine.Group(BoardSectionId.Live, BoardGroup("nba", "NBA", 2), 0))
        run()
        assertEquals(2, store.state.value.open?.games?.size)
        coEvery { service.boardGames(BoardSectionId.Live, "nba") } answers { null }
        run(60_000)
        assertEquals("a failed refresh keeps it", 2, store.state.value.open?.games?.size)
        store.closeOpen()
        assertNull(store.state.value.open)
        store.pause(page)
    }

    @Test
    fun moreReplaysAsksForTheWholeSection() {
        answer = 200 to board("a")
        coEvery { service.boardGames(BoardSectionId.Replays, null) } answers { listOf(game("r1")) }
        store.resume(page, full = true)
        run()
        store.open(BoardLine.Group(BoardSectionId.Replays, BoardGroup(BOARD_REST, "Replays", 1), 0))
        run()
        assertEquals("r1", store.state.value.open?.games?.single()?.key)
        store.pause(page)
    }

    @Test
    fun aLinkedGameIsFoundOnTheBoardOrInAFoldedLeague() {
        val nba = BoardSection(9, emptyList(), listOf(BoardGroup("nba", "NBA", 9)))
        val b = board("a").copy(row = listOf(game("a").copy(fid = "f-a")))
        answer = 200 to b.copy(sections = b.sections!! + (BoardSectionId.Live to nba))
        coEvery { service.boardGames(BoardSectionId.Live, null) } answers { listOf(game("n1").copy(fid = "f-n")) }
        store.resume(page, full = true)
        run()
        assertEquals("a", kotlinx.coroutines.runBlocking { store.findFid("f-a") }?.key)
        coVerify(exactly = 0) { service.boardGames(any(), any()) }
        assertEquals("n1", kotlinx.coroutines.runBlocking { store.findFid("f-n") }?.key)
        assertNull(kotlinx.coroutines.runBlocking { store.findFid("f-x") })
        store.pause(page)
    }

    @Test
    fun aLinkIsTakenOnce() {
        SportBoardLink.set("f1")
        assertEquals("f1", SportBoardLink.take())
        assertNull(SportBoardLink.take())
        SportBoardLink.set("")
        assertNull(SportBoardLink.take())
    }
}
