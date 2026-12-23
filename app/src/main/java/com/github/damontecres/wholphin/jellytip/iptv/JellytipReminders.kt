package com.github.damontecres.wholphin.jellytip.iptv

import com.github.damontecres.wholphin.jellytip.JellytipInputGuard
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** The top banner (plan "Remind me", in-app nudge): [live] = kick-off, else "starts in N min". */
data class ReminderNudge(
    val item: IptvUpcoming,
    val live: Boolean,
) {
    fun text(now: Long): String =
        (
            if (live) {
                "${item.title} is on now"
            } else {
                "${item.title} starts in ${((item.start - now + 59) / 60).coerceAtLeast(1)} min"
            }
        ) + if (item.noStream) " · no stream found yet" else ""
}

/**
 * The person's sport reminders (~/ai/plans/jellytip-live-sport.md, "Remind me"): GET /v1/iptv/reminders, polled every
 * 60 s while any exist and every 5 min while none do (the first one may be set on the web or the phone), plus the nudge when one turns `soon` and again at kick-off. Plain StateFlows, collected in
 * composition (snapshot rule: no lazily created snapshot state is read during composition). A 404 hides everything.
 */
@Singleton
class JellytipReminders
    @Inject
    constructor(
        private val service: JellytipIptvService,
        private val playback: JellytipIptvPlayback,
        private val navigationManager: NavigationManager,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        /** True once the server answered 200, false on 404 (older server); null = not known yet. */
        private val _available = MutableStateFlow<Boolean?>(null)
        val available: StateFlow<Boolean?> = _available

        /** Not yet ended, soonest first; null = not loaded. */
        private val _items = MutableStateFlow<List<IptvUpcoming>?>(null)
        val items: StateFlow<List<IptvUpcoming>?> = _items

        private val _nudge = MutableStateFlow<ReminderNudge?>(null)
        val nudge: StateFlow<ReminderNudge?> = _nudge

        private var loop: Job? = null
        private var lastFetch = 0L

        /** Counts the asks: an answer overtaken by a later ask is dropped (it may predate a reminder just set). */
        private var asks = 0

        /** "<id>:soon" / "<id>:live" already nudged (or already past when first seen). */
        private val nudged = HashSet<String>()

        /** A late answer fetched for the previous person is dropped ([UserOwnership]). */
        private val own = UserOwnership.app()

        /** Home asked for the poll ([start]); it is restarted for each new person. */
        private var wanted = false

        init {
            scope.launch { service.user.drop(1).collect { u -> switched(u) } }
        }

        /** Every user change (A -> null -> B included): drop everything of the previous person, poll again for the new one. */
        private fun switched(user: String?) {
            JellytipTrace.log("iptv", "reminders: user switch, cleared")
            loop?.cancel()
            loop = null
            _available.value = null
            _items.value = null
            _nudge.value = null
            nudged.clear()
            lastFetch = 0L
            if (user != null && wanted) start()
        }

        /** Start loading and polling (Home calls it; idempotent). */
        fun start() {
            wanted = true
            if (loop?.isActive == true) return
            loop =
                scope.launch {
                    refresh()
                    while (true) {
                        if (_available.value == false) return@launch
                        if (_available.value == null) {
                            // Unreachable so far: try again later
                            delay(POLL_MS)
                            refresh()
                            continue
                        }
                        if (_items.value.isNullOrEmpty()) {
                            // None yet: go on as soon as one is added here, else look now and then for one set elsewhere
                            withTimeoutOrNull(IDLE_POLL_MS) { _items.first { !it.isNullOrEmpty() } } ?: refresh()
                            continue
                        }
                        check()
                        delay(TICK_MS)
                        if (System.currentTimeMillis() - lastFetch >= POLL_MS) refresh()
                    }
                }
        }

        /** A reminder was set or removed past this class (Game Centre): load the list now, and start the check if it isn't running. */
        fun changed() {
            if (loop?.isActive == true) scope.launch { refresh() } else start()
        }

        /** True when the list on hand is now the server's. */
        suspend fun refresh(): Boolean {
            val who = own.start()
            val ask = ++asks
            val got = service.reminders() ?: return false
            if (!own.still(who) || ask != asks) return false
            lastFetch = System.currentTimeMillis()
            when (got.first) {
                200 -> {
                    _available.value = true
                    val first = _items.value == null
                    _items.value = got.second
                    // Already soon or live when first seen this process: one nudge for the current phase only
                    if (first) {
                        val now = nowSec()
                        got.second.forEach { if (it.isLive(now)) nudged += "${it.reminderId}:soon" }
                    }
                }

                404 -> {
                    _available.value = false
                    _items.value = null
                }
            }
            return got.first == 200
        }

        private fun check() {
            val now = nowSec()
            val list = _items.value.orEmpty().filter { it.stop > now }
            for (u in list) {
                val id = u.reminderId ?: u.key
                val phase =
                    when {
                        u.isLive(now) -> "live"
                        u.isSoon(now) -> "soon"
                        else -> null
                    } ?: continue
                if (nudged.add("$id:$phase")) {
                    val playing = playback.state.value
                    val ids = (listOf(u.channel) + u.alternateChannels).map { it.id }
                    // Already watching it: no nudge
                    if (playing is IptvPlayState.Playing && playing.target.channelId in ids) continue
                    if (phase == "live") nudged += "$id:soon"
                    JellytipTrace.log("iptv", "reminder nudge $phase ${u.key}")
                    keyGuard.reset()
                    _nudge.value = ReminderNudge(u, phase == "live")
                    return
                }
            }
        }

        private val keyGuard = NudgeKeyGuard()

        /** While the banner shows: OK = Watch, Back = dismiss, for a press the banner saw start (swallowed down and up); anything else passes. */
        fun onKey(e: android.view.KeyEvent): Boolean {
            val n = _nudge.value ?: return false
            val isOk =
                e.keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || e.keyCode == android.view.KeyEvent.KEYCODE_ENTER ||
                    e.keyCode == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER
            if (!isOk && e.keyCode != android.view.KeyEvent.KEYCODE_BACK) return false
            // Only a press the banner saw start is consumed; a stale UP / repeat (the press began before) goes on to its owner
            when (e.action) {
                android.view.KeyEvent.ACTION_DOWN -> {
                    // A remote's duplicate repeat-0 DOWN of an OK held from before the banner is a repeat, not a new press
                    // (JellytipInputGuard.onKey ran first in dispatchKeyEvent and set the flag for this event)
                    return keyGuard.down(e.keyCode, if (isOk && JellytipInputGuard.duplicateDown) 1 else e.repeatCount)
                }

                android.view.KeyEvent.ACTION_UP -> {
                    if (!keyGuard.up(e.keyCode)) return false
                    _nudge.value = null
                    if (isOk) watch(n.item)
                    return true
                }
            }
            return false
        }

        fun dismissNudge(n: ReminderNudge) {
            if (_nudge.value == n) {
                keyGuard.reset()
                _nudge.value = null
            }
        }

        /** The reminder id for [u]: the loaded list wins (it reflects adds and removes), else the item's own. */
        fun reminderIdFor(
            u: IptvUpcoming,
            list: List<IptvUpcoming>?,
        ): String? = if (list != null) list.firstOrNull { it.sameGame(u) }?.reminderId else u.reminderId

        fun add(
            u: IptvUpcoming,
            /** True when the server took it (called on the main thread). */
            onDone: (Boolean) -> Unit = {},
        ) {
            scope.launch {
                val who = own.start()
                val id = post(u)
                if (id != null && own.still(who)) {
                    _items.value = (_items.value.orEmpty().filter { it.key != u.key } + u.copy(reminderId = id)).sortedBy { it.start }
                    refresh()
                }
                onDone(id != null)
            }
        }

        /** Fixture path first when the game is known (web a9b66910): one row per game, whoever sets it. Null = refused. */
        private suspend fun post(u: IptvUpcoming): String? {
            val fixtureId = u.fid
            val matchId = u.matchId ?: u.matchInfo?.id
            return (if (fixtureId != null || matchId != null) service.addFixtureReminder(fixtureId, matchId)?.takeIf { it.isNotBlank() } else null)
                ?: service.addReminder(u)
        }

        /**
         * [add] for a page that says "on" only when the server's own list has it (the server may answer "you have one" for another game):
         * nothing is put in the list by hand. False = refused; null = taken, but the list couldn't be read again.
         */
        fun addThenRead(
            u: IptvUpcoming,
            onDone: (Boolean?) -> Unit,
        ) {
            scope.launch {
                if (post(u) == null) return@launch onDone(false)
                if (refresh()) return@launch onDone(true)
                delay(REREAD_MS)
                onDone(if (refresh()) true else null)
            }
        }

        fun remove(
            id: String,
            /** True when at least one row was removed (called on the main thread). */
            onDone: (Boolean) -> Unit = {},
        ) {
            scope.launch {
                // Switching off removes every row of the same game (key, fixture id, match id), so no twin keeps
                // nudging (web f452ce07)
                val list = _items.value.orEmpty()
                val me = list.firstOrNull { it.reminderId == id }
                val ids = (listOf(id) + (me?.let { m -> list.filter { it.sameGame(m) }.mapNotNull { it.reminderId } } ?: emptyList())).distinct()
                val who = own.start()
                var anyOk = false
                for (x in ids) if (service.deleteReminder(x)) anyOk = true
                JellytipTrace.log("iptv", "reminder off ${ids.size} row(s) for ${me?.key ?: id}")
                if (anyOk && own.still(who)) {
                    _items.value = _items.value?.filter { it.reminderId !in ids }
                    refresh()
                }
                onDone(anyOk)
            }
        }

        /** Full screen on the reminder's best channel; Up/Down and failover go through the event's other channels. */
        fun watch(
            u: IptvUpcoming,
            ch: IptvChannel = u.channel,
        ) {
            JellytipTrailerControl.stop()
            if (u.noStream) {
                // No channel linked yet: Game Centre (it shows the fixture, and a channel once one is found)
                SportBoardLink.set(u.fid)
                navigationManager.navigateToChecked(Destination.JellytipUpcomingSport, "reminder without a stream ${u.key}")
                return
            }
            val all = listOf(u.channel) + u.alternateChannels
            // The page first: a blocked navigation must not leave a stream playing with no screen (sound, no picture)
            if (!navigationManager.navigateToChecked(Destination.JellytipLiveTvPlayer(ch.id), "reminder watch ${ch.name}")) return
            playback.lineup = all
            playback.alternates = all.associate { c -> c.id to all.filter { it.id != c.id } }
            playback.play(IptvTarget(ch.id, ch.name), "reminder watch")
        }

        companion object {
            private const val TICK_MS = 15_000L
            private const val POLL_MS = 60_000L
            private const val REREAD_MS = 1_500L

            /** Well inside the 15 minutes before a start, so the first banner is not missed. */
            private const val IDLE_POLL_MS = 5 * 60_000L
        }
    }

@dagger.hilt.android.lifecycle.HiltViewModel
class JellytipReminderBannerViewModel
    @Inject
    constructor(
        val reminders: JellytipReminders,
    ) : androidx.lifecycle.ViewModel()

/**
 * Press tracking for the reminder banner: a key only counts when its DOWN (first press, not a held-key repeat) was
 * seen while the banner was up. An UP with no matching DOWN, or a repeat of a key that began earlier, never acts.
 */
class NudgeKeyGuard {
    private var pressed: Int? = null

    /** Banner appeared or went away: forget any press. */
    fun reset() {
        pressed = null
    }

    /**
     * A DOWN of [keyCode]; [repeat] is the event's repeatCount. A first press (repeat 0) is remembered. True = the
     * banner owns this press (consume it); false = it began before the banner (let it through).
     */
    fun down(
        keyCode: Int,
        repeat: Int,
    ): Boolean {
        if (repeat == 0) {
            pressed = keyCode
            return true
        }
        return pressed == keyCode
    }

    /** An UP of [keyCode]: true when its DOWN was seen (and consumes it). */
    fun up(keyCode: Int): Boolean {
        val ok = pressed == keyCode
        pressed = null
        return ok
    }
}
