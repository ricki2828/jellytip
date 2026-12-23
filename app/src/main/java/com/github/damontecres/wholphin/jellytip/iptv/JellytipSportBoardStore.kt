package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Board = the new row and page; Legacy = today's rows and Game Centre, untouched; Unknown = not answered yet. */
enum class SportBoardMode { Unknown, Board, Legacy }

/** A league opened with "Show". */
data class OpenLeague(
    val section: BoardSectionId,
    val key: String,
    val label: String,
    /** Null = still loading. */
    val games: List<BoardGame>? = null,
    val failed: Boolean = false,
)

data class SportBoardState(
    val mode: SportBoardMode = SportBoardMode.Unknown,
    val board: SportBoard? = null,
    /** This device's clock when [board] came. */
    val receivedAtMs: Long = 0L,
    /** The same for the last answer with the sections in it (the page's). */
    val fullAtMs: Long = 0L,
    /** The last ask failed (500 or no answer); [board] is then the older list, if any. */
    val failed: Boolean = false,
    val open: OpenLeague? = null,
)

/**
 * The person's sport board, one poll for Home's row and the Sport page: only while one of them is resumed ([resume] /
 * [pause]), every 60 s, on return, and just after the next start. 404 (an older server) = Legacy until the next return;
 * 401 / 403 stop it too. A failure keeps the last list (its age is said on screen). Plain StateFlows, collected in
 * composition (snapshot rule: no lazily created snapshot state is read during composition).
 */
@Singleton
class JellytipSportBoardStore
    @Inject
    constructor(
        private val service: JellytipIptvService,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        private val _state = MutableStateFlow(SportBoardState())
        val state: StateFlow<SportBoardState> = _state

        /** Tests fix it. */
        internal var clock: () -> Long = System::currentTimeMillis
        internal var own = UserOwnership.app()

        /** Screens showing it now, and whether each needs the full answer. By owner, not a count: a late pause of the screen left cannot stop the new one. */
        private val holders = LinkedHashMap<Any, Boolean>()
        private var loop: Job? = null

        /** Counts the asks: an answer overtaken by a later ask is dropped. */
        private var asks = 0
        private var failures = 0
        private var lastGoodMs = 0L
        private var lastGoodFull = false

        init {
            scope.launch { service.user.drop(1).collect { u -> switched(u) } }
        }

        /** This device has seen the board work for this person: Home then waits for it instead of drawing the old rows first. */
        fun seen(): Boolean = service.boardSeen()

        /** Every user change (A -> null -> B included): nothing of the previous person stays. */
        private fun switched(user: String?) {
            loop?.cancel()
            loop = null
            asks++
            failures = 0
            lastGoodMs = 0L
            lastGoodFull = false
            _state.value = SportBoardState()
            if (user != null) restart()
        }

        fun resume(
            owner: Any,
            full: Boolean,
        ) {
            holders[owner] = full
            restart()
        }

        fun pause(owner: Any) {
            holders.remove(owner)
            if (holders.isEmpty()) {
                loop?.cancel()
                loop = null
                asks++ // an answer on its way is nobody's
            }
        }

        /** Try again from the failed page. */
        fun retry() {
            lastGoodMs = 0L
            restart()
        }

        private fun wantFull() = holders.values.any { it }

        private fun restart() {
            if (holders.isEmpty()) return
            loop?.cancel()
            loop =
                scope.launch {
                    // Asked a moment ago (Home to the page and back): that answer is this return's answer, if it holds enough
                    val since = clock() - lastGoodMs
                    if (lastGoodMs > 0 && since in 0 until SportBoardRules.MIN_GAP_MS && (lastGoodFull || !wantFull())) {
                        delay(SportBoardRules.nextAskIn(_state.value.board, 0))
                    }
                    while (true) {
                        if (!ask()) return@launch
                        delay(SportBoardRules.nextAskIn(_state.value.board, failures))
                    }
                }
        }

        /** One ask. False = stop: this server has no board, or it is not for this person. */
        private suspend fun ask(): Boolean {
            val who = own.start()
            val n = ++asks
            val full = wantFull()
            val got = service.board(home = !full)
            if (!own.still(who) || n != asks) return true
            val s = _state.value
            val code = got?.first
            val board = got?.second
            when {
                code == 404 || code == 401 || code == 403 -> {
                    JellytipTrace.log("iptv", "sport board $code: today's rows and pages")
                    if (code == 404) service.noteBoard(false)
                    lastGoodMs = 0L
                    failures = 0
                    _state.value = SportBoardState(mode = SportBoardMode.Legacy)
                    return false
                }
                code == 200 && board != null -> {
                    service.noteBoard(true)
                    failures = 0
                    lastGoodMs = clock()
                    lastGoodFull = board.sections != null
                    // A Home answer has the row only: the page keeps the sections it had
                    val merged = if (board.sections == null) board.copy(sections = s.board?.sections) else board
                    _state.value = s.copy(mode = SportBoardMode.Board, board = merged, receivedAtMs = lastGoodMs, fullAtMs = if (lastGoodFull) lastGoodMs else s.fullAtMs, failed = false)
                    if (full && _state.value.open != null) loadOpen(who)
                }
                else -> {
                    failures++
                    JellytipTrace.log("iptv", "sport board failed ${code ?: "no answer"} x$failures")
                    // 500 (or a broken 200) is this route's own failure, so the server has it; a dead network says nothing
                    val has = s.board != null || code == 500 || code == 200 || service.boardSeen()
                    _state.value = s.copy(mode = if (has) SportBoardMode.Board else SportBoardMode.Legacy, failed = true)
                }
            }
            return true
        }

        // ---------- "Show": one league's full list ----------

        fun open(line: BoardLine.Group) {
            val who = own.start()
            _state.value = _state.value.copy(open = OpenLeague(line.section, line.group.key, line.group.label))
            scope.launch { loadOpen(who) }
        }

        fun closeOpen() {
            _state.value = _state.value.copy(open = null)
        }

        private suspend fun loadOpen(who: String) {
            val o = _state.value.open ?: return
            val got = service.boardGames(o.section, o.key)
            val now = _state.value.open
            if (!own.still(who) || now?.key != o.key || now.section != o.section) return
            _state.value = _state.value.copy(open = if (got != null) now.copy(games = got, failed = false) else now.copy(failed = now.games == null))
        }

        /** The game with this fixture id: on the board, else in a folded league's full list. */
        suspend fun findFid(fid: String): BoardGame? {
            val b = _state.value.board ?: return null
            b.byKey.values.firstOrNull { it.fid == fid }?.let { return it }
            val who = own.start()
            for (id in listOf(BoardSectionId.Live, BoardSectionId.Later, BoardSectionId.Week)) {
                if (b.section(id).groups.isEmpty()) continue
                val g = service.boardGames(id, null)?.firstOrNull { it.fid == fid } ?: continue
                return g.takeIf { own.still(who) }
            }
            return null
        }
    }

/**
 * A game to open on the Sport page (the launcher card, a reminder without a stream): set just before navigating to
 * [com.github.damontecres.wholphin.ui.nav.Destination.JellytipUpcomingSport], taken once by the page.
 */
object SportBoardLink {
    private const val FRESH_MS = 60_000L

    @Volatile
    private var pending: Pair<String, Long>? = null

    fun set(fid: String?) {
        pending = fid?.takeIf { it.isNotBlank() }?.let { it to System.currentTimeMillis() }
    }

    fun take(): String? {
        val p = pending
        pending = null
        return p?.takeIf { System.currentTimeMillis() - it.second in 0..FRESH_MS }?.first
    }
}

/** The board works for this person: the menu says "Sport", not "Game Centre". A plain flag, set by [JellytipIptvService]. */
object SportBoardName {
    @Volatile
    var on = false

    fun page(old: String): String = if (on) "Sport" else old
}
