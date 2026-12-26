package com.github.damontecres.wholphin.jellytip.stage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.JellytipExtras
import com.github.damontecres.wholphin.jellytip.JellytipQuote
import com.github.damontecres.wholphin.jellytip.cards.JellytipTech
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvPlayback
import com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvService
import com.github.damontecres.wholphin.jellytip.iptv.SportEventRules
import com.github.damontecres.wholphin.jellytip.iptv.SportFixtures
import com.github.damontecres.wholphin.jellytip.iptv.launchFixture
import com.github.damontecres.wholphin.jellytip.iptv.nowSec
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecial
import com.github.damontecres.wholphin.jellytip.specials.JellytipSpecialsPage
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineRules
import com.github.damontecres.wholphin.jellytip.tonighttl.JellytipTonightTimelineService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.tryRequestFocus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.serializer.toUUID
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

/** The pick on Home's stage: a library film ([item]) or an IPTV-only one ([iptv]); exactly one is set. */
data class JellytipStagePick(
    val special: JellytipSpecial.TonightsPick,
    val item: BaseItem?,
    val iptv: IptvVodItem?,
) {
    val key: String get() = special.id
}

/** Today's Tonight's pick that can be drawn (its library item loaded, or an IPTV item); null = no stage (the old hero stays). */
fun jellytipStagePick(page: JellytipSpecialsPage?): JellytipStagePick? {
    page ?: return null
    page.specials.forEach { sp ->
        if (sp is JellytipSpecial.TonightsPick) {
            val item = sp.itemId?.let { page.items[it] }
            if (item != null) return JellytipStagePick(sp, item, null)
            if (sp.itemId == null && sp.iptvItem != null) return JellytipStagePick(sp, null, sp.iptvItem)
        }
    }
    return null
}

/**
 * The stage reads the newest specials answer ([live]), not the copy Home holds back ([shown]) while a late row would move
 * the focused one: the stage is not a row, so a pick arriving after first focus (slow network, cold launch) shows at once
 * on the top row, with its Play one Up away. A live answer with no drawable pick keeps the shown copy's pick until that copy
 * is replaced (the stage never vanishes under focus because of a late answer alone).
 */
fun jellytipStagePick(
    live: JellytipSpecialsPage?,
    shown: JellytipSpecialsPage?,
): JellytipStagePick? = jellytipStagePick(live) ?: jellytipStagePick(shown)

private const val QUOTE_MAX_CHARS = 120
private const val EXTRAS_SETTLE_MS = 300L

/**
 * The stage's text for [pick]: title, meta (year · runtime · Ends at), quality chips, critic strip + his gold rating and the
 * pull-quote (the same extras / quote calls the Home header makes), the special's reason. IPTV picks have no extras.
 */
@Composable
fun rememberJellytipStageModel(pick: JellytipStagePick): StageModel {
    val item = pick.item
    val itemId: UUID? = item?.id
    val extras by produceState<Pair<UUID, JellytipExtras?>?>(null, itemId) {
        val target = item
        if (target == null || (target.type != BaseItemKind.MOVIE && target.type != BaseItemKind.SERIES)) {
            value = null
        } else {
            delay(EXTRAS_SETTLE_MS)
            value = target.id to JellytipApi.shared?.getExtras(target)
        }
    }
    val quote by produceState<Pair<UUID, JellytipQuote?>?>(null, extras) {
        val (id, _) = extras ?: return@produceState
        val target = item?.takeIf { it.id == id } ?: return@produceState
        value = id to JellytipApi.shared?.getQuote(target)?.takeIf { it.text.length <= QUOTE_MAX_CHARS }
    }
    // "Ends at" follows the clock (checked every 30 s)
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis()
        }
    }
    val zone = remember { ZoneId.systemDefault() }
    val ex = extras?.takeIf { it.first == itemId }?.second
    val q = quote?.takeIf { it.first == itemId }?.second
    val techs = if (itemId != null) JellytipTech.of(itemId) else emptySet()
    return if (item != null) {
        val runtimeMin = item.data.runTimeTicks?.let { (it / 600_000_000L).toInt() }
        val remainingMs = item.timeRemainingOrRuntime?.inWholeMilliseconds
        StageModel(
            eyebrow = JellytipStageRules.eyebrow(pick.special.kicker),
            title = item.title ?: item.name ?: "",
            meta =
                JellytipStageRules.meta(
                    item.data.productionYear,
                    runtimeMin,
                    if (item.type == BaseItemKind.SERIES) null else JellytipStageRules.endsAt(nowMs, remainingMs, zone),
                ),
            chips = JellytipTech.tileBadges(techs),
            scores = JellytipStageRules.scores(ex?.scores.orEmpty()),
            mine = JellytipStageRules.mine(ex?.letterboxd),
            reason = pick.special.reason.takeIf { it.isNotBlank() },
            quote = q?.text,
            quoteSource = q?.source?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.titlecase(Locale.ENGLISH) },
            overview = item.data.overview?.trim()?.takeIf { it.isNotEmpty() },
            genres = item.data.genres.orEmpty(),
            source = "Own library",
        )
    } else {
        val iptv = pick.iptv
        StageModel(
            eyebrow = JellytipStageRules.eyebrow(pick.special.kicker),
            title = iptv?.title.orEmpty(),
            meta = JellytipStageRules.meta(iptv?.year, null, null),
            chips = iptv?.tech.orEmpty().take(2),
            reason = pick.special.reason.takeIf { it.isNotBlank() },
            overview = iptv?.overview?.trim()?.takeIf { it.isNotEmpty() },
            source = "Internet TV",
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------------
// Living Night Ribbon: data hook + Home wrapper

/**
 * Home: the ribbon's slots (empty = no ribbon, no gap). The timeline part is adults only (an unknown rule asks nothing and
 * shows nothing): one request per return to Home and none while the last answer is under 10 minutes old; ONE timer sleeps
 * until the next slot ends or a game starts (no polling); 404 / failure / empty = no timeline slots. Ported from the
 * reviewed Tonight row hook. [liveGames] / [journey] are what the hero carousel showed as slides (owner 16-Dec: the stage
 * keeps them): they fill the ribbon even when the timeline has nothing, as the carousel did for everyone.
 */
@Composable
fun rememberHomeNightRibbon(
    liveGames: List<JellytipStageRules.LiveGame> = emptyList(),
    journey: JellytipStageRules.ActiveJourney? = null,
    /** False = Home's Sport row has the games. */
    withGames: Boolean = true,
): List<JellytipStageRules.Slot> {
    val svc = JellytipTonightTimelineService.shared
    val rules by JellytipKids.rulesFlow.collectAsState()
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val adult = rules == KidsRules.Adult
    var resumes by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose { }
    }
    LaunchedEffect(user, adult, resumes) {
        // resumes == 0 is the first composition: the resume effect bumps it straight after, which would cancel this run and
        // start a second request; the visit waits for that first resume instead (one request on a cold Home)
        if (resumes == 0) return@LaunchedEffect
        if (svc != null && adult && user.isNotEmpty()) {
            // Left on Home for hours: look again whenever the answer is over 10 minutes old (visit() itself skips a fresh one)
            while (true) {
                if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    svc.touch()
                    svc.visit()
                }
                delay(JellytipTonightTimelineRules.FRESH_MS + 5_000L)
                // Never swap the slots under someone who is on the ribbon: wait until focus has left it
                while (NightRibbonFocus.held) delay(5_000L)
            }
        }
    }
    val heldFlow = remember(svc) { svc?.row ?: MutableStateFlow<JellytipTonightTimelineService.Held?>(null) }
    val tickFlow = remember(svc) { svc?.tick ?: MutableStateFlow(0L) }
    val held by heldFlow.collectAsState()
    val tick by tickFlow.collectAsState()
    val t = held?.takeIf { it.user == user }?.timeline
    LaunchedEffect(t, tick) {
        val wait = t?.let { JellytipTonightTimelineRules.nextChangeMs(it, System.currentTimeMillis()) } ?: return@LaunchedEffect
        delay(wait)
        svc?.touch()
    }
    val zone = remember { ZoneId.systemDefault() }
    val timeline = t?.takeIf { JellytipTonightTimelineRules.visible(adult, it, tick) }
    return remember(timeline, tick, liveGames, journey, withGames) { JellytipStageRules.slots(timeline, zone, tick, liveGames, journey, withGames) }
}

/**
 * Whether the ribbon is in Home this visit (lead 16-Dec, after the late reveal failed on the TV twice): only if its data was
 * there when Home first composed for this visit ([now] at the first composition). Data that arrives later waits for the next
 * Home visit (Home leaves composition when another page opens). Data that goes away takes the ribbon out for the rest of the
 * visit: coming back would be a mid-visit insert at entry 0 again.
 */
@Composable
fun rememberNightRibbonThisVisit(now: Boolean): Boolean {
    // A latch, not snapshot state: it only changes in the same composition as [now], which is what recomposes the caller
    val open = remember { booleanArrayOf(now) }
    if (!now) open[0] = false
    return JellytipStageRules.ribbonThisVisit(open[0], now)
}

/**
 * The ribbon's live games from the last Home visit, for the same person: Home's fixtures answer starts unknown (null) on every
 * visit, so without this a live game could never be there at Home's first composition. Kept only [MAX_AGE_MS] (about two of
 * Home's one-minute polls, so an ended game is not "LIVE NOW" for long); the fresh answer replaces it.
 */
object NightRibbonLiveMemory {
    const val MAX_AGE_MS = 2 * 60_000L

    private class Kept(
        val user: String,
        val atMs: Long,
        val games: List<JellytipStageRules.LiveGame>,
    )

    @Volatile
    private var last: Kept? = null

    fun keep(
        user: String,
        games: List<JellytipStageRules.LiveGame>,
        nowMs: Long,
    ) {
        last = Kept(user, nowMs, games)
    }

    fun recall(
        user: String,
        nowMs: Long,
    ): List<JellytipStageRules.LiveGame> =
        last
            ?.takeIf { it.user == user && user.isNotEmpty() && nowMs - it.atMs in 0..MAX_AGE_MS }
            ?.games
            .orEmpty()
}

private const val GAME_SOON_MS = 5 * 60_000L
private const val FIXTURE_CACHE_MS = 10 * 60_000L

@HiltViewModel
class JellytipNightRibbonViewModel
    @Inject
    constructor(
        val navigationManager: NavigationManager,
        val service: JellytipIptvService,
        val playback: JellytipIptvPlayback,
    ) : ViewModel() {
        fun open(target: JellytipStageRules.Target) {
            when (target) {
                // A game: play live when started (or within 5 min) and a cached fixture has a channel; else Game Centre
                is JellytipStageRules.Target.Game -> {
                    val nowMs = System.currentTimeMillis()
                    val startsAtMs = JellytipTonightTimelineRules.ms(target.startsAt)
                    val startedOrSoon = startsAtMs == null || startsAtMs <= nowMs + GAME_SOON_MS
                    val fixture =
                        if (startedOrSoon) {
                            val fixtures = service.cachedFixtures(maxAgeMs = FIXTURE_CACHE_MS)?.items.orEmpty()
                            JellytipStageRules
                                .matchFixture(target.title, startsAtMs, fixtures)
                                ?.takeIf { JellytipStageRules.playableNow(it, nowMs, GAME_SOON_MS) }
                        } else {
                            null
                        }
                    val ch = fixture?.let { SportFixtures.pickChannel(it, nowSec()).channel }
                    if (fixture != null && ch != null) {
                        launchFixture(playback, navigationManager, fixture, ch, false, "night ribbon game", surface = SportEventRules.HOME_HERO)
                    } else {
                        JellytipTrailerControl.stop()
                        navigationManager.navigateToChecked(Destination.JellytipUpcomingSport, "night ribbon game")
                    }
                }
                // A film: its details page (navigate only; nothing plays)
                is JellytipStageRules.Target.Film -> {
                    val id = runCatching { target.itemId.toUUID() }.getOrNull() ?: return
                    JellytipTrailerControl.stop()
                    navigationManager.navigateToChecked(Destination.MediaItem(itemId = id, type = BaseItemKind.MOVIE), "night ribbon film")
                }
                // The active journey: its page (as the old slide's "See the path")
                is JellytipStageRules.Target.Journey -> {
                    JellytipTrailerControl.stop()
                    navigationManager.navigateToChecked(Destination.JellytipJourney(target.id, v1 = true), "night ribbon journey")
                }
                // A carousel live game plays through Home's match actions (JellytipNightRibbon's onOpenMatch), not here
                is JellytipStageRules.Target.Match -> Unit
            }
        }
    }

/** Whether a ribbon slot has focus now: the timed re-ask waits for it to leave. Main thread only. */
object NightRibbonFocus {
    var held: Boolean = false
}

/**
 * The ribbon as a Home entry: reads the timeline service, draws [JellytipNightRibbonView]. A slot about to leave while
 * focused first hands focus to the nearest slot that stays (or up to the stage when none stays), as the reviewed row did.
 */
@Composable
fun JellytipNightRibbon(
    /** From [rememberHomeNightRibbon] (Home holds it: it also decides whether the entry exists). */
    slots: List<JellytipStageRules.Slot>,
    onFocus: () -> Unit,
    /** OK on a carousel live game: the old slide's OK (Watch on the best channel, else Game Centre). */
    onOpenMatch: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: JellytipNightRibbonViewModel = hiltViewModel(),
) {
    val user = JellytipApi.shared?.currentUserKey().orEmpty()
    val cand = slots
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    var focusedKey by remember { mutableStateOf<String?>(null) }
    var lastKey by rememberSaveable { mutableStateOf<String?>(null) }
    var shown by remember { mutableStateOf(cand) }
    var shownUser by remember { mutableStateOf(user) }
    val focusManager = LocalFocusManager.current
    DisposableEffect(focusedKey, shown) {
        // Only a slot that is still drawn counts: one removed under the focus may never report losing it
        NightRibbonFocus.held = focusedKey != null && shown.any { it.key == focusedKey }
        onDispose { NightRibbonFocus.held = false }
    }
    LaunchedEffect(cand, focusedKey, user) {
        // Another person: the old ribbon goes at once, whatever has focus (privacy before focus)
        if (shownUser != user) {
            shown = emptyList()
            shownUser = user
            return@LaunchedEffect
        }
        val newKeys = cand.map { it.key }
        val fk = focusedKey
        if (fk != null && fk !in newKeys) {
            val next = JellytipTonightTimelineRules.neighbour(shown.map { it.key }, fk, newKeys)
            if (next != null) requesters[next]?.tryRequestFocus() else focusManager.moveFocus(FocusDirection.Up)
            withFrameNanos { }
        }
        shown = cand
    }
    JellytipNightRibbonView(
        slots = shown,
        restoreKey = JellytipStageRules.restoreKey(shown, lastKey),
        onFocusSlot = { key ->
            focusedKey = key
            lastKey = key
            onFocus()
        },
        onOpen = { slot ->
            val target = slot.target
            if (target is JellytipStageRules.Target.Match) onOpenMatch(target.fid) else viewModel.open(target)
        },
        modifier = modifier,
        onBlurSlot = { key -> if (focusedKey == key) focusedKey = null },
        requesters = requesters,
    )
}
