package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheetContent
import com.github.damontecres.wholphin.jellytip.JellytipCinemaSheetModel
import com.github.damontecres.wholphin.jellytip.JellytipSheetRow
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.kit.JtIcon
import com.github.damontecres.wholphin.jellytip.kit.JtIconData
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.components.DialogItem
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

/*
 * What Home's Sport row and the Sport page share: the view model (play, record, remind: all through the paths that already
 * exist), the game's sheet (everything Game Centre's menu could do) and the small drawn parts.
 */

@HiltViewModel
class JellytipSportBoardViewModel
    @Inject
    constructor(
        val store: JellytipSportBoardStore,
        val service: JellytipIptvService,
        private val playback: JellytipIptvPlayback,
        val navigationManager: NavigationManager,
        val reminders: JellytipReminders,
        val teamReminders: JellytipTeamReminders,
    ) : ViewModel() {
        init {
            // Before a sheet opens: from a launcher card no other screen has asked for them
            if (teamReminders.items.value == null) teamReminders.refresh()
        }

        /** The line last focused on the page: focus returns to it from the player and from an opened league. */
        var lastKey: String? = null

        /** The game named by a link was opened (or said to be gone): not again on Back. */
        var linkDone = false

        /** Full screen on [channelId] (null = the best one); the game's other channels are the switcher's and the failover's. */
        fun watch(
            g: BoardGame,
            surface: String,
            channelId: String? = null,
            fromStart: Boolean = g.full,
        ) {
            val now = nowSec()
            val f = SportBoardRules.toFixture(g, now)
            val ch = f.channels.firstOrNull { it.id == channelId } ?: SportFixtures.pickChannel(f, now).channel ?: return
            // A game without a fixture has no id the event log knows
            launchFixture(playback, navigationManager, f, ch, fromStart, "sport board", surface = surface.takeIf { g.fid != null })
        }

        fun remind(
            g: BoardGame,
            surface: String,
            say: (String) -> Unit,
        ) {
            val id = SportBoardRules.reminderId(g, reminders.items.value)
            if (id != null) {
                reminders.remove(id) { ok -> if (!ok) say("Couldn't change the reminder") }
            } else {
                reminders.add(SportBoardRules.toUpcoming(g)) { ok ->
                    if (ok) JellytipSportEvents.logFid(SportEventRules.REMIND, g.fid, surface) else say("Couldn't set the reminder")
                }
            }
        }

        fun record(
            g: BoardGame,
            surface: String,
            say: (String) -> Unit,
        ) {
            val ch = g.channels.firstOrNull() ?: return
            viewModelScope.launch {
                val slot = g.slotStart
                val r = if (slot != null) service.record(ch.id, slot) else service.recordWindow(ch.id, g.start, g.stop, g.title)
                JellytipTrace.log("iptv", "sport board record ${g.key} ok=${r.ok}")
                if (r.ok) JellytipSportEvents.logFid(SportEventRules.RECORD, g.fid, surface)
                say(if (r.ok) "Recording ${SportBoardRules.shortTitle(g)}" else (r.message ?: "Couldn't set the recording"))
                if (r.ok) {
                    service.recordings()
                    store.retry() // the sheet and the row learn that it is being recorded
                }
            }
        }
    }

internal fun toaster(context: Context): (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() }

/** Epoch s, every 15 s, and at once when the screen comes back. */
@Composable
internal fun rememberBoardNow(): Long {
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    val now by produceState(nowSec(), resumes) {
        while (true) {
            value = nowSec()
            delay(15_000)
        }
    }
    return now
}

private const val RELEASE_MS = 3_000L

/**
 * Counts up once per return to the screen, with the first answer that came after it: the list on screen is then taken as it
 * is even with focus on it (nobody was looking), the focused game kept by key.
 */
@Composable
internal fun rememberBoardRelease(receivedAtMs: Long): Int {
    var resumedAt by remember { mutableLongStateOf(Long.MAX_VALUE) }
    var releases by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumedAt = System.currentTimeMillis()
        onPauseOrDispose { }
    }
    LaunchedEffect(receivedAtMs, resumedAt) {
        if (receivedAtMs >= resumedAt) {
            // Slow answer: they are looking again by now, so the focus rule holds as usual
            if (receivedAtMs - resumedAt <= RELEASE_MS) releases++
            resumedAt = Long.MAX_VALUE
        }
    }
    return releases
}

// ---------- the sheet ----------

/** What the sheet can offer for one game; plain values, so a test can draw it. */
internal class GameSheetActions(
    val onWatch: (channelId: String, fromStart: Boolean) -> Unit = { _, _ -> },
    val onRecording: () -> Unit = {},
    val onRecord: () -> Unit = {},
    val onRemind: () -> Unit = {},
    val onMatchInfo: () -> Unit = {},
    val onTeam: (TeamSide, Boolean) -> Unit = { _, _ -> },
    val onReveal: () -> Unit = {},
)

/** The game's channels, best first; playable only while it is on. */
private fun channelItems(
    g: BoardGame,
    now: Long,
    on: Boolean,
    actions: GameSheetActions,
): List<DialogItem> =
    buildList {
        val order = SportFixtures.pickChannel(SportBoardRules.toFixture(g, now), now).order
        order.forEachIndexed { i, c ->
            val quality = g.channels.firstOrNull { it.id == c.id }?.quality
            val lead = if (!on) "On " else if (i == 0) "Watch on " else "Also on "
            add(
                DialogItem(
                    headlineContent = { Text(lead + SportBoardRules.cleanChannel(c.name), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { QualityChips(quality) },
                    onClick = { if (on) actions.onWatch(c.id, false) },
                    enabled = on,
                    dismissOnClick = true,
                    key = "channel:${c.id}",
                ),
            )
            if (i == 0 && SportBoardRules.fromStart(g, now)) {
                val first = g.channels.first()
                add(DialogItem("From the start on ${SportBoardRules.cleanChannel(first.name)}", dismissOnClick = true) { actions.onWatch(first.id, true) }.copy(key = "start"))
            }
        }
        if (order.isEmpty()) add(DialogItem("No stream found yet", dismissOnClick = true) {}.copy(key = "none"))
    }

/** Play, record, remind, more about it, teams, the score, not interested (Game Centre's menu; for a later game the channels stand after what can be done now). */
internal fun gameSheetItems(
    g: BoardGame,
    now: Long,
    /** Null = reminders are not known here (an older server, or not loaded). */
    reminderOn: Boolean?,
    /** "Recording is paused…", when it is. */
    recordPaused: String?,
    hasRecording: Boolean,
    matchInfo: Boolean,
    /** Null = no team reminders on this server. */
    teams: List<TeamReminder>?,
    /** The score's line: "Reveal score", then what it is; null = this game has none to show. */
    score: String?,
    muteItems: List<DialogItem>,
    actions: GameSheetActions,
): List<DialogItem> =
    buildList {
        val on = SportBoardRules.isOn(g, now)
        if (hasRecording) add(DialogItem("Your recording, from the start", dismissOnClick = true) { actions.onRecording() }.copy(key = "recording"))
        // On now: the channels first. Later: what can be done now first, then where it will be on (not playable yet)
        if (on) addAll(channelItems(g, now, on, actions))
        if (g.full) {
            val ch = g.channels.firstOrNull()
            if (ch != null && SportBoardRules.fromStart(g, now)) {
                add(DialogItem("Watch from the start on ${SportBoardRules.cleanChannel(ch.name)}", dismissOnClick = true) { actions.onWatch(ch.id, true) }.copy(key = "start"))
            } else if (!hasRecording) {
                add(DialogItem("Not available to watch", dismissOnClick = true) {}.copy(key = "none"))
            }
        }
        // Later: Remind me first (it is what most people want then, and a second OK by accident must not record)
        val remind = {
            // A game already on can still switch its reminder off
            if (reminderOn == true || (reminderOn == false && !g.gone && !g.replay && !on && SportBoardRules.canRemind(g))) {
                add(DialogItem(if (reminderOn) "Reminder on. Turn it off" else "Remind me", dismissOnClick = true) { actions.onRemind() }.copy(key = "remind"))
            }
        }
        if (!on) remind()
        when {
            g.recordingId != null && !hasRecording -> add(DialogItem("Recording scheduled", dismissOnClick = true) {}.copy(key = "record"))
            g.recordingId == null && !g.gone && !g.replay && now < g.stop && g.channels.isNotEmpty() ->
                if (recordPaused != null) {
                    add(DialogItem(recordPaused, dismissOnClick = true) {}.copy(key = "record"))
                } else if (g.recordable) {
                    add(DialogItem("Record", dismissOnClick = true) { actions.onRecord() }.copy(key = "record"))
                }
        }
        if (on) remind()
        if (!on && !g.full) addAll(channelItems(g, now, on, actions))
        if (matchInfo) add(DialogItem("Match info", dismissOnClick = false) { actions.onMatchInfo() }.copy(key = "info"))
        if (teams != null) {
            val sides = listOfNotNull(g.home, g.away).map { TeamSide(it.teamId, it.name, it.short, g.sportName ?: g.sport, g.league) }
            TeamReminderLogic.offerSides(sides).forEach { side ->
                val known = teams.any { it.teamId == side.teamId }
                val name = TeamReminderLogic.shortTeam(side)
                add(DialogItem(if (known) TeamReminderLogic.remindingText(name) else TeamReminderLogic.remindEveryText(name), dismissOnClick = true) { actions.onTeam(side, !known) }.copy(key = "team:${side.teamId}"))
            }
        }
        if (score != null) {
            add(DialogItem(score, dismissOnClick = false) { actions.onReveal() }.copy(key = "score"))
        }
        addAll(muteItems.mapIndexed { i, item -> item.copy(key = "mute:$i") })
    }

/** The quiet line under the game's name: "Live now · NBA". */
internal fun gameSheetSubtitle(
    g: BoardGame,
    now: Long,
): String = listOfNotNull(SportBoardRules.tag(g, now, java.time.ZoneId.systemDefault()), g.stage ?: g.league).joinToString(" · ")

/** The icon in front of a line, by what the line does (its key). */
private fun gameSheetIcon(key: String): JtIconData =
    when (key.substringBefore(':')) {
        "channel" -> JtIcons.Play
        "start" -> JtIcons.Restart
        "recording" -> JtIcons.Recordings
        "record" -> JtIcons.Record
        "remind", "team" -> JtIcons.Reminder
        "score" -> JtIcons.Reveal
        "mute" -> JtIcons.NotInterested
        "none" -> JtIcons.Unavailable
        else -> JtIcons.Info
    }

/** A game's menu as the app's one side sheet. Its lines come and go while it is open (a game starts, an answer arrives). */
@Composable
internal fun GameSheet(
    g: BoardGame,
    now: Long,
    items: List<DialogItem>,
    onDismissRequest: () -> Unit,
    waitToLoad: Boolean = true,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GameSheetContent(g, now, items, onDismissRequest, waitToLoad)
    }
}

/** The sheet without its window (tests). */
@Composable
internal fun GameSheetContent(
    g: BoardGame,
    now: Long,
    items: List<DialogItem>,
    onDismissRequest: () -> Unit,
    waitToLoad: Boolean = true,
) = JellytipCinemaSheetContent(
    title = g.title,
    subtitle = gameSheetSubtitle(g, now),
    rows =
        items.map { item ->
            val key = item.key?.toString().orEmpty()
            JellytipSheetRow(
                id = JellytipCinemaSheetModel.Id.PAGE,
                label = key,
                enabled = item.enabled,
                dismissOnClick = item.dismissOnClick,
                content = item.headlineContent,
                leading = { JtIcon(gameSheetIcon(key), size = 16.dp) },
                trailing = item.trailingContent,
                key = item.key,
                onClick = item.onClick,
            )
        },
    onDismissRequest = onDismissRequest,
    // Nothing in this sheet is for an admin only
    isAdmin = false,
    waitToLoad = waitToLoad,
    viewerTitle = "This game",
    titleLines = 2,
)

/** On now or finished, and something the server can look the score up by. */
private fun BoardGame.hasScore(now: Long): Boolean = !gone && (full || (!replay && SportBoardRules.isOn(this, now))) && (fid != null || matchId != null)

internal fun scoreText(
    home: String,
    homePoints: String,
    away: String,
    awayPoints: String,
    clock: String?,
): String = "$home $homePoints, $away $awayPoints" + (clock?.let { " · $it" } ?: "")

/** The fixture's score when it carries one, else match info is asked for it; null = none yet. */
private suspend fun fetchScoreLine(
    g: BoardGame,
    service: JellytipIptvService,
): String? {
    val f = service.fixtures(maxAgeMs = 60_000L)?.second?.items?.firstOrNull { (g.fid != null && it.fid == g.fid) || (g.matchId != null && it.matchId == g.matchId) }
    f?.score?.let { return scoreText(f.home, it.home.toString(), f.away, it.away.toString(), it.clock) }
    val m = fetchMatch(g.matchId ?: g.fid ?: return null, withScore = true)?.second?.match ?: return null
    val sc = m.score ?: return null
    return scoreText(m.home?.name ?: "Home", sc.home, m.away?.name ?: "Away", sc.away, sc.clock)
}

/** The sheet for [g], wired. [g] is the newest copy the caller has, so its words stay right while it is open. */
@Composable
internal fun SportGameSheet(
    g: BoardGame,
    surface: String,
    onDismiss: () -> Unit,
    viewModel: JellytipSportBoardViewModel,
) {
    val context = LocalContext.current
    val say = remember(context) { toaster(context) }
    val now = rememberBoardNow()
    val remindersOn by viewModel.reminders.available.collectAsState()
    val reminderList by viewModel.reminders.items.collectAsState()
    val teamsOn by viewModel.teamReminders.available.collectAsState()
    val teamItems by viewModel.teamReminders.items.collectAsState()
    var showMatch by remember(g.key) { mutableStateOf(false) }
    // The score is only asked for when the person says so, and says whose points are whose (the title may have the away team first)
    var scoreLine by remember(g.key) { mutableStateOf("Reveal score") }
    var revealing by remember(g.key) { mutableStateOf(false) }
    LaunchedEffect(revealing) {
        if (!revealing) return@LaunchedEffect
        scoreLine = "Getting the score…"
        scoreLine = fetchScoreLine(g, viewModel.service) ?: "No score yet"
        revealing = false
    }
    val recordings by produceState(viewModel.service.peekRecordings()) {
        if (viewModel.teamReminders.items.value == null) viewModel.teamReminders.refresh()
        viewModel.service.recordings()?.second?.let { value = it }
    }
    val match = remember(g, now) { SportBoardRules.toMatch(g, now) }
    val muteItems = rememberSportMuteItems(g.league, g.sportName, onMuted = { JellytipSportEvents.logFid(SportEventRules.NOT_INTERESTED, g.fid, surface) })
    val reminder = SportBoardRules.reminderId(g, reminderList) != null
    val recording = SportFixtures.yourRecording(SportBoardRules.toFixture(g, now), recordings)
    if (showMatch && match != null) {
        JellytipMatchModal(
            match,
            onWatch = { ch ->
                onDismiss()
                viewModel.watch(g, surface, ch.id)
            },
            onDismiss = onDismiss,
            onRemind =
                if (remindersOn == true && !reminder && SportBoardRules.act(g, now) == BoardAct.Remind) {
                    {
                        onDismiss()
                        viewModel.remind(g, surface, say)
                    }
                } else {
                    null
                },
            onRecord =
                if (g.recordable && g.recordingId == null && now < g.stop) {
                    {
                        onDismiss()
                        viewModel.record(g, surface, say)
                    }
                } else {
                    null
                },
        )
        return
    }
    GameSheet(
        g = g,
        now = now,
        items =
            gameSheetItems(
                g = g,
                now = now,
                reminderOn = reminder.takeIf { remindersOn == true },
                // the space is known once the recordings answered (read above, so this redraws then)
                recordPaused = JellytipRecordPause.headline(viewModel.service.lastSpace),
                hasRecording = recording != null,
                matchInfo = match != null && !MatchInfoRoute.missing && !MatchHidden.hides(match.id),
                teams = teamItems.takeIf { teamsOn == true },
                score = scoreLine.takeIf { g.hasScore(now) },
                muteItems = if (g.gone) emptyList() else muteItems,
                actions =
                    GameSheetActions(
                        onWatch = { id, fromStart -> viewModel.watch(g, surface, id, fromStart) },
                        onRecording = {
                            recording?.let {
                                JellytipTrailerControl.stop()
                                viewModel.navigationManager.navigateTo(Destination.JellytipIptvPlay(title = g.title, recordingId = it.id), "sport board recording")
                            }
                        },
                        onRecord = { viewModel.record(g, surface, say) },
                        onRemind = { viewModel.remind(g, surface, say) },
                        onMatchInfo = { showMatch = true },
                        onTeam = { side, turnOn -> viewModel.teamReminders.toggle(side, turnOn = turnOn) { err -> err?.let(say) } },
                        onReveal = { if (scoreLine == "Reveal score" || scoreLine == "No score yet") revealing = true },
                    ),
            ),
        onDismissRequest = onDismiss,
    )
}

// ---------- drawn parts ----------

internal object BoardColours {
    val Card = Color(0xFF18181D)
    val Line = Color.White.copy(alpha = 0.09f)
    val Live = Brush.linearGradient(listOf(Color(0xFF4C1322), Color(0xFF240D15)))
    val Gold = Color(0xFFE8B838)
    val Muted = JellytipPalette.Vanilla.copy(alpha = 0.72f)
    val Crest = Color(0xFF34343C)
}

@Composable
internal fun BoardText(
    text: String,
    size: Int,
    modifier: Modifier = Modifier,
    color: Color = JellytipPalette.Vanilla,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
) = Text(
    text,
    color = color,
    fontFamily = JellytipFontFamily,
    fontWeight = weight,
    fontSize = size.sp,
    maxLines = maxLines,
    overflow = TextOverflow.Ellipsis,
    modifier = modifier,
)

/** A team's square: its logo on a quiet ground, else its code on its colour. */
@Composable
internal fun BoardCrest(
    team: BoardTeam,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    var failed by remember(team.logo) { mutableStateOf(false) }
    val logo = team.logo?.takeIf { !failed }
    val bg = if (logo != null) BoardColours.Crest else teamColor(team.color, BoardColours.Crest)
    Box(modifier.size(size).clip(RoundedCornerShape(6.dp)).background(bg), contentAlignment = Alignment.Center) {
        if (logo != null) {
            AsyncImage(model = logo, contentDescription = null, contentScale = ContentScale.Fit, onError = { failed = true }, modifier = Modifier.fillMaxSize().padding(2.dp))
        } else {
            Text(
                SportBoardRules.code(team),
                color = contrastOn(bg),
                fontFamily = JellytipFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = if (size > 24.dp) 10.sp else 9.sp,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** True from the first time on: one answer without photos must not change the height of every card. */
@Composable
internal fun rememberOnce(now: Boolean): Boolean {
    var was by remember { mutableStateOf(now) }
    if (now && !was) was = true
    return was || now
}

@Composable
internal fun NoPhotoSign(modifier: Modifier = Modifier) = JtIcon(JtIcons.Live, modifier, tint = JellytipPalette.Vanilla.copy(alpha = 0.4f))

/** The photo that shows which sport it is; [blank] (a TV set; the ball of the menu would say "basketball") when there is none or it fails to load. Fills [modifier]. */
@Composable
internal fun BoardPhoto(
    art: String?,
    modifier: Modifier = Modifier,
    blank: @Composable () -> Unit = { NoPhotoSign() },
) {
    var failed by remember(art) { mutableStateOf(false) }
    Box(modifier.background(Color.White.copy(alpha = 0.05f)), contentAlignment = Alignment.Center) {
        if (art != null && !failed) {
            AsyncImage(
                model = FixtureArt.sized(art, 480),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // Heads are in the upper half of a sport photo
                alignment = BiasAlignment(0f, -0.4f),
                onError = { failed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            blank()
        }
    }
}

/** The tag of a game: a red dot only when it is surely live. */
@Composable
internal fun BoardTag(
    text: String,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (live) Box(Modifier.size(7.dp).background(JellytipPalette.Jelly, CircleShape))
        BoardText(text, 12, weight = FontWeight.SemiBold)
    }
}
