package com.github.damontecres.wholphin.jellytip.movienight

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.HouseholdPicks
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.JellytipHouseholdService
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.HomeItemFields
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import com.github.damontecres.wholphin.ui.tryRequestFocus
import com.github.damontecres.wholphin.util.GetItemsRequestHandler
import com.github.damontecres.wholphin.util.WholphinDispatchers
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.UserPolicy
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject

/*
 * Movie night on the TV (round 3 item 6, mock-up 06): the TV hosts. It offers a shortlist of unwatched library films,
 * creates the night (POST /v1/me/movienight), shows the join code big and polls every 3 s while posters fill with
 * votes cast on phones (web #/movienight). "Close voting and reveal" closes it; the winner takes the screen with Play and
 * Details & trailer. The code is remembered per person, so leaving and coming back resumes the same night; Cancel and
 * Done close it on the server (a host may only have three open at once).
 *
 * It opens on the quick version (QuickNight.kt: who is watching, when it must finish, three films); "Vote on phones" leads
 * from there to the shortlist. A night that is still open is resumed instead.
 *
 * Shortlist: the films on the quick version's cards first, then: the web ranks Tonight's candidates client-side; the TV takes unstarted library films from the server's
 * Home recommendation rows in server order instead (same row filter as the web's Tonight loader).
 */

private const val POLL_MS = 3_000L

/** The quick version's times ("Ends at …") follow the clock this often. */
private const val QUICK_TICK_MS = 30_000L

/** The films wait this long for the household's answer, so the cards do not change right after they appear. */
private const val SEEN_WAIT_MS = 3_000L

/** Waiting for server picks for the chosen people; after this today's order is used and a late answer is only kept for next time. */
private const val PICKS_WAIT_MS = 4_000L

/** Films asked for at a time; the whole library is read, or the counts would not be true. */
private const val QUICK_PAGE = 500

/** Where phones vote: the web app next to the companion (…/jellytip-api → …/jellytip), Movie night → Join. */
fun movieNightJoinHint(companionBase: String): String {
    val web = companionBase.removePrefix("https://").removePrefix("http://").trimEnd('/').removeSuffix("-api")
    return "$web  →  Movie night  →  Join"
}

data class MnFilm(
    val id: String,
    val uuid: UUID,
    val name: String,
    val year: Int?,
    val poster: String?,
    val backdrop: String?,
)

@HiltViewModel
class JellytipMovieNightViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val jellytipApi: JellytipApi,
        private val rows: JellytipRowsService,
        private val api: ApiClient,
        private val images: ImageUrlService,
        private val serverRepository: ServerRepository,
        private val household: JellytipHouseholdService,
        val navigationManager: NavigationManager,
    ) : ViewModel() {
        sealed interface Phase {
            data object Loading : Phase

            /** The quick version; its own state is in [quick]. */
            data object Quick : Phase

            data class Pick(
                val films: List<MnFilm>,
                val on: Set<String>,
            ) : Phase

            data object Empty : Phase

            data class Night(
                val session: MnSession,
            ) : Phase
        }

        data class State(
            val phase: Phase = Phase.Loading,
            val films: Map<String, MnFilm> = emptyMap(),
            val busy: Boolean = false,
            val error: String? = null,
            val offline: Boolean = false,
            val notice: String? = null,
            val joinHint: String = "",
            /** The companion address, for the join QR (JoinQr.joinUrl; null link = code only). */
            val joinBase: String? = null,
            /** The result was shown once: a late joiner must not flip the screen back to voting. */
            val revealed: Boolean = false,
        )

        private val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state
        private var poll: Job? = null

        /** The quick version: kept while the page is open (also while its film plays), so passes and choices are still there. */
        private val _quick = MutableStateFlow<QuickState?>(null)
        val quick: StateFlow<QuickState?> = _quick
        private var quickJob: Job? = null
        private var picksJob: Job? = null
        private var picksSeq = 0
        private var picksAskedFor: Set<String>? = null
        private var picksWho: String? = null
        private val picksCache = HashMap<Set<String>, Pair<Long, HouseholdPicks>>()
        private var voteJob: Job? = null

        /** The film started from here (Play now, or the vote's winner): not offered again on the way back, also before the server has its mark. */
        private var started: String? = null

        /** The shortlist was made while the signed-in person was not watching: its winner starts at the beginning. */
        private var fromStart = false

        private val prefs by lazy { context.getSharedPreferences("jellytip_movienight", Context.MODE_PRIVATE) }

        private fun codeKey() = "code.${serverRepository.currentUser?.id ?: "none"}"

        private fun remembered(): String? = prefs.getString(codeKey(), null)

        private fun fromStartKey() = "fromStart.${serverRepository.currentUser?.id ?: "none"}"

        /** [beginning]: kept with the night, which may be resumed long after this page is gone. */
        private fun saveCode(
            code: String?,
            beginning: Boolean = false,
        ) {
            prefs
                .edit()
                .apply { if (code == null) remove(codeKey()) else putString(codeKey(), code) }
                .apply { if (code == null || !beginning) remove(fromStartKey()) else putBoolean(fromStartKey(), true) }
                .apply()
        }

        fun start() {
            viewModelScope.launch {
                val base = jellytipApi.companionBase()
                _state.value = _state.value.copy(joinHint = movieNightJoinHint(base), joinBase = base)
            }
            val code = remembered()
            if (code != null) {
                follow(code)
            } else {
                showQuick()
            }
        }

        // ---- The quick version (rules in QuickNight.kt) ----

        /** Back to the quick version; its films are read again (one may have been played since). */
        fun showQuick(reload: Boolean = true) {
            voteJob?.cancel()
            _state.value = _state.value.copy(phase = Phase.Quick, busy = false, error = null)
            if (reload || _quick.value == null) loadQuick()
        }

        private fun changeQuick(f: (QuickState) -> QuickState) {
            _quick.value = _quick.value?.let(f)
        }

        private fun cachedPicks(
            me: String,
            chosen: Set<String>,
            now: Long = System.currentTimeMillis(),
        ): HouseholdPicks? {
            if (!JellytipAdmin.isAdmin || me != picksWho) return null
            return picksCache[chosen]?.takeIf { now - it.first in 0 until JellytipHouseholdService.KEEP_MS }?.second
        }

        private fun rememberPicks(
            me: String,
            picks: HouseholdPicks,
            now: Long = System.currentTimeMillis(),
        ) {
            if (serverRepository.currentUser?.id?.let { Household.hex(it.toString()) } != me) return
            if (me != picksWho) {
                picksCache.clear()
                picksWho = me
            }
            picksCache[picks.users] = now to picks
        }

        /** Runs in [viewModelScope] so a 4 s timeout or faster toggle does not cancel a late answer we can keep for next time. */
        private fun fetchPicks(
            me: String,
            chosen: Set<String>,
        ): Deferred<HouseholdPicks?> =
            viewModelScope.async {
                val got =
                    try {
                        orNull("picks") { household.picks(chosen) }
                    } catch (e: CancellationException) {
                        if (!isActive) throw e
                        Timber.w(e, "movie night quick: picks cancelled")
                        null
                    }
                if (got != null && got.users == chosen) rememberPicks(me, got)
                got
            }

        private fun loadQuick() {
            quickJob?.cancel()
            voteJob?.cancel()
            voteJob = null
            if (_state.value.phase == Phase.Quick && _state.value.busy) _state.value = _state.value.copy(busy = false)
            ++picksSeq
            picksJob?.cancel()
            picksAskedFor = null
            val user = serverRepository.currentUser
            if (user == null) {
                _quick.value = null
                picksCache.clear()
                picksWho = null
                return
            }
            val me = Household.hex(user.id.toString())
            if (me != picksWho) {
                picksCache.clear()
                picksWho = me
            }
            val now = System.currentTimeMillis()
            _quick.value = _quick.value?.takeIf { it.me == me }?.let { QuickNight.revisit(it, now) } ?: QuickNight.open(me, now, ZoneId.systemDefault())
            started?.let { id -> changeQuick { QuickNight.withPlayed(it, id) } }
            started = null
            quickJob =
                viewModelScope.launch {
                    val people = orNull("people") { household.people() }.orEmpty()
                    changeQuick { QuickNight.withPeople(it, people) }
                    val chosen = _quick.value?.chosen ?: setOf(me)
                    val cached = cachedPicks(me, chosen)
                    val wantPicks = picksAskedFor == null && cached == null && JellytipAdmin.isAdmin
                    val films = async { orNull("films") { quickFilms(user.id) } }
                    val others = async { askOthers() }
                    val picksCall = if (wantPicks) fetchPicks(me, chosen) else null
                    val got = films.await()
                    if (got == null) {
                        if (picksJob?.isActive != true) changeQuick { QuickNight.failed(it) }
                        return@launch
                    }
                    val earlyOthers = async { withTimeoutOrNull(SEEN_WAIT_MS) { others.await() } }
                    val needPicks = { picksAskedFor == null && _quick.value?.chosen == chosen }
                    val earlyPicks =
                        if (picksCall != null && needPicks()) {
                            async { withTimeoutOrNull(PICKS_WAIT_MS) { picksCall.await() } }
                        } else {
                            null
                        }
                    val early = earlyOthers.await()
                    val firstPicks =
                        when {
                            !needPicks() -> {
                                earlyPicks?.cancel()
                                null
                            }
                            cached != null -> cached
                            earlyPicks != null -> earlyPicks.await()
                            picksCall != null -> withTimeoutOrNull(PICKS_WAIT_MS) { picksCall.await() }
                            else -> null
                        }
                    val timedOut = wantPicks && needPicks() && firstPicks == null && picksCall?.isCompleted == false
                    val picksFor = if (picksAskedFor == null) chosen else null
                    changeQuick { q ->
                        QuickNight.loaded(
                            q = q,
                            films = got,
                            seen = early,
                            picksFor = picksFor,
                            picks = firstPicks,
                            picksTimedOut = timedOut,
                        )
                    }
                    // Somebody was ticked while loading (before READY) or dropped by seen: ask once for the people now chosen
                    val covered = picksAskedFor ?: chosen
                    val nowQ = _quick.value
                    if (nowQ != null && nowQ.chosen != covered && nowQ.picks?.users != nowQ.chosen && !nowQ.picking && !nowQ.picksTimedOut) {
                        askPicks(nowQ.chosen)
                    }
                    if (early == null) {
                        val late = others.await()
                        val before = _quick.value?.chosen
                        changeQuick { QuickNight.withSeen(it, late.first, late.second) }
                        val after = _quick.value?.chosen
                        if (after != null && after != before) askPicks(after)
                    }
                }
        }

        private fun askPicks(chosen: Set<String>) {
            val q = _quick.value ?: return
            if (q.chosen != chosen) return
            ++picksSeq
            picksJob?.cancel()
            if (q.load != QuickLoad.READY || !JellytipAdmin.isAdmin || q.pool.isEmpty()) {
                if (q.picking) changeQuick { QuickNight.withPicks(it, null) }
                return
            }
            picksAskedFor = chosen
            val cached = cachedPicks(q.me, chosen)
            if (cached != null) {
                changeQuick { QuickNight.withPicks(it, cached) }
                return
            }
            val seq = picksSeq
            changeQuick { QuickNight.startPicking(it) }
            val call = fetchPicks(q.me, chosen)
            picksJob =
                viewModelScope.launch {
                    try {
                        val got = withTimeoutOrNull(PICKS_WAIT_MS) { call.await() }
                        if (seq != picksSeq || _quick.value?.chosen != chosen) return@launch
                        val timedOut = got == null && !call.isCompleted
                        changeQuick {
                            when {
                                got != null -> QuickNight.withPicks(it, got)
                                timedOut -> QuickNight.picksTimedOut(it)
                                else -> QuickNight.withPicks(it, null)
                            }
                        }
                    } finally {
                        if (seq == picksSeq && _quick.value?.picking == true) {
                            changeQuick { QuickNight.withPicks(it, null) }
                        }
                    }
                }
        }

        private suspend fun askOthers(): Pair<HouseholdSeen?, Map<String, QuickProfile>> {
            val seen = orNull("seen") { household.seen() }
            return seen to (if (seen != null) orNull("profiles") { profiles() }.orEmpty() else emptyMap())
        }

        private suspend fun <T> orNull(
            what: String,
            block: suspend () -> T,
        ): T? =
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "movie night quick: %s", what)
                null
            }

        /** Every film in the signed-in person's library, with their own marks. Only the fields the cards and the check need. */
        private suspend fun quickFilms(userId: UUID): List<QuickFilm> =
            withContext(WholphinDispatchers.IO) {
                val out = ArrayList<QuickFilm>()
                var at = 0
                while (true) {
                    val page =
                        GetItemsRequestHandler
                            .execute(
                                api,
                                GetItemsRequest(
                                    userId = userId,
                                    includeItemTypes = listOf(BaseItemKind.MOVIE),
                                    recursive = true,
                                    sortBy = listOf(ItemSortBy.SORT_NAME),
                                    sortOrder = listOf(SortOrder.ASCENDING),
                                    fields = listOf(ItemFields.GENRES, ItemFields.PROVIDER_IDS),
                                    enableUserData = true,
                                    enableImageTypes = listOf(ImageType.BACKDROP),
                                    imageTypeLimit = 1,
                                    enableTotalRecordCount = false,
                                    startIndex = at,
                                    limit = QUICK_PAGE,
                                ),
                            ).content.items
                    page.mapNotNullTo(out) { quickFilm(it) }
                    if (page.size < QUICK_PAGE) break
                    at += page.size
                }
                out
            }

        private fun tmdbId(d: BaseItemDto): Int? =
            d.providerIds
                .orEmpty()
                .entries
                .firstOrNull { it.key.equals("Tmdb", true) }
                ?.value
                ?.toIntOrNull()

        private fun quickFilm(d: BaseItemDto): QuickFilm? {
            if (d.type != BaseItemKind.MOVIE) return null
            val name = d.name?.takeIf { it.isNotBlank() } ?: return null
            return QuickFilm(
                id = Household.hex(d.id.toString()),
                uuid = d.id,
                name = name,
                year = d.productionYear,
                runMs = (d.runTimeTicks ?: 0L) / 10_000L,
                rating = d.communityRating,
                genres = d.genres.orEmpty(),
                tmdb = tmdbId(d),
                mine = d.userData?.let { it.played || it.playbackPositionTicks > 0L } ?: false,
                hasBackdrop = !d.backdropImageTags.isNullOrEmpty(),
            )
        }

        /**
         * What each profile's policy says (an administrator may read them): a kid's by the app's own kids rule; a grown-up's that
         * does not open every library or only films with certain tags is limited.
         * A profile without a policy is left out: not known, so it cannot be chosen.
         */
        private suspend fun profiles(): Map<String, QuickProfile> =
            withContext(WholphinDispatchers.IO) {
                api.userApi
                    .getUsers()
                    .content
                    .mapNotNull { u -> u.policy?.let { Household.hex(u.id.toString()) to profile(it) } }
                    .toMap()
            }

        private fun profile(p: UserPolicy): QuickProfile =
            when {
                JellytipKids.isKid(p) -> QuickProfile.KID
                !p.enableAllFolders || !p.allowedTags.isNullOrEmpty() -> QuickProfile.LIMITED
                else -> QuickProfile.FULL
            }

        /** Every [QUICK_TICK_MS]: the clock, and for an administrator the others again while there is no answer about them. */
        fun quickTick() {
            changeQuick { QuickNight.tick(it, System.currentTimeMillis()) }
            val q = _quick.value ?: return
            if (!JellytipAdmin.isAdmin || !q.asked || quickJob?.isActive == true) return
            if (q.seen != null && q.profiles.isNotEmpty()) return
            // The service itself asks the server at most once a minute after no answer
            quickJob =
                viewModelScope.launch {
                    val (seen, profiles) = askOthers()
                    if (seen != null) {
                        val before = _quick.value?.chosen
                        changeQuick { QuickNight.withSeen(it, seen, profiles) }
                        val after = _quick.value?.chosen
                        if (after != null && after != before) askPicks(after)
                    }
                }
        }

        /** A press on the quick version: a message about the last night has been read by then. */
        private fun pressQuick(f: (QuickState) -> QuickState) {
            val before = _quick.value
            val after = before?.let(f)
            val changed = after != before
            if (changed) {
                voteJob?.cancel()
                voteJob = null
            }
            _state.value = _state.value.copy(busy = if (changed) false else _state.value.busy, notice = null)
            _quick.value = after
        }

        fun quickToggle(id: String) {
            val before = _quick.value?.chosen
            pressQuick { QuickNight.toggle(it, id) }
            val after = _quick.value?.chosen
            if (after != null && after != before) askPicks(after)
        }

        fun quickFinish(by: Long?) = pressQuick { QuickNight.finish(it, by) }

        fun quickShort(on: Boolean) = pressQuick { QuickNight.short(it, on) }

        /** Swaps one card. Nothing is sent: a pass is not a taste. */
        fun quickPass(slot: Int) = pressQuick { QuickNight.pass(it, slot) }

        fun quickAct(slot: Int) {
            val q = _quick.value ?: return
            val a = QuickNight.action(q)
            val before = q.chosen
            pressQuick { QuickNight.act(it, slot) }
            if (a == QuickAction.RETRY) {
                loadQuick()
                return
            }
            val after = _quick.value?.chosen
            if (after != null && after != before) askPicks(after)
        }

        fun quickPlay(f: QuickFilm) {
            // A second press before the player has taken the screen: one player is enough
            if (navigationManager.backStack.lastOrNull() is Destination.Playback) return
            voteJob?.cancel()
            _state.value = _state.value.copy(busy = false, notice = null)
            started = f.id
            JellytipTrailerControl.stop()
            JellytipTrace.log("movienight", "play quick ${f.id}")
            navigationManager.navigateTo(playback(f.uuid, beginning = f.mine), "movie night quick")
        }

        /** [beginning]: offered while the signed-in person was not watching. From the start, not from their place. */
        private fun playback(
            id: UUID,
            beginning: Boolean,
        ) = Destination.Playback(id, 0L, placeOf = if (beginning) null else BaseItemKind.MOVIE)

        fun quickArt(f: QuickFilm): String? =
            if (f.hasBackdrop) images.getItemImageUrl(f.uuid, ImageType.BACKDROP, maxWidth = 960) else images.getItemImageUrl(f.uuid, ImageType.PRIMARY, maxWidth = 600)

        private fun quickMnFilm(f: QuickFilm) =
            MnFilm(
                id = f.id,
                uuid = f.uuid,
                name = f.name,
                year = f.year,
                poster = images.getItemImageUrl(f.uuid, ImageType.PRIMARY, maxHeight = 480),
                backdrop = images.getItemImageUrl(f.uuid, ImageType.BACKDROP, maxWidth = 1920),
            )

        /** "Vote on phones": shown cards first, then the next fitting films in the chosen people's order, then Home rows if fewer than [MovieNight.TV_SHORTLIST]. */
        fun voteOnPhones() {
            if (_state.value.busy) return
            val q = _quick.value
            if (q == null || q.load == QuickLoad.LOADING || q.picking) return
            val first = QuickNight.shortlist(q, MovieNight.TV_SHORTLIST).map { quickMnFilm(it) }
            if (first.size >= MovieNight.TV_SHORTLIST) {
                fromStart = q.me !in q.chosen
                _state.value =
                    _state.value.copy(
                        busy = false,
                        error = null,
                        notice = null,
                        phase = Phase.Pick(first, first.map { it.id }.toSet()),
                        films = _state.value.films + first.associateBy { it.id },
                    )
                return
            }
            // With the other library entries of the same films
            val out = first.map { it.id }.toSet() + q.passed + q.played
            val outFilms = q.films.filter { f -> f.ids.any { it in out } }
            val not = out + outFilms.flatMap { it.ids }
            val notTmdb = outFilms.mapNotNull { it.tmdb?.takeIf { t -> t > 0 } }.toSet()
            _state.value = _state.value.copy(busy = true, error = null, notice = null)
            voteJob =
                viewModelScope.launch {
                    val rest = orNull("shortlist") { shortlist(not, notTmdb, q) }.orEmpty()
                    if (!isActive || _state.value.phase != Phase.Quick) return@launch
                    val cur = _quick.value
                    if (cur == null || cur.picking || cur.chosen != q.chosen || cur.passed != q.passed || cur.played != q.played || cur.finishBy != q.finishBy || cur.short != q.short || cur.seen != q.seen || cur.films != q.films || cur.picks != q.picks) {
                        _state.value = _state.value.copy(busy = false)
                        return@launch
                    }
                    fromStart = cur.me !in cur.chosen
                    val films = (first + rest).take(MovieNight.TV_SHORTLIST)
                    _state.value =
                        _state.value.copy(
                            busy = false,
                            phase = if (films.size < MovieNight.MIN_FILMS) Phase.Empty else Phase.Pick(films, films.map { it.id }.toSet()),
                            films = _state.value.films + films.associateBy { it.id },
                        )
                }
        }

        /** Unstarted library films from the Home recommendation rows, server order, at most [MovieNight.TV_SHORTLIST], unseen by everyone ticked. */
        private suspend fun shortlist(
            not: Set<String>,
            notTmdb: Set<Int>,
            q: QuickState,
        ): List<MnFilm> {
            if (q.chosen.any { it != q.me && q.seen?.known(it) != true }) return emptyList()
            val answer = rows.load("home") ?: return emptyList()
            val recRows =
                answer.rows.filter { r ->
                    r.source != "iptv" && r.person == null && r.collection == null && r.iptvItems.isEmpty() && r.mediaType == "movie" &&
                        r.family !in setOf("fresh", "ratings", "awards") && !r.id.startsWith("trending")
                }
            val ids = LinkedHashSet<UUID>()
            for (r in recRows.take(6)) ids += r.itemIds.take(8)
            if (ids.isEmpty()) return emptyList()
            val seenIds = HashSet(not)
            val seenTmdb = HashSet(notTmdb)
            return load(ids.toList())
                .filter { item ->
                    if (item.type != BaseItemKind.MOVIE) return@filter false
                    if (!QuickNight.lengthOk((item.data.runTimeTicks ?: 0L) / 10_000L, q)) return@filter false
                    val id = MovieNight.itemId(item.id.toString()) ?: return@filter false
                    if (id in seenIds) return@filter false
                    val tmdb = tmdbId(item.data)
                    if (tmdb != null && tmdb > 0 && tmdb in seenTmdb) return@filter false
                    val known = q.films.firstOrNull { id in it.ids || (tmdb != null && tmdb > 0 && it.tmdb == tmdb) }
                    val allIds = known?.ids ?: listOf(id)
                    val filmTmdb = tmdb?.takeIf { it > 0 } ?: known?.tmdb?.takeIf { it > 0 }
                    if (allIds.any { it in seenIds } || (filmTmdb != null && filmTmdb in seenTmdb)) return@filter false
                    val mine = item.played || item.resumeMs > 0L || (known?.mine == true)
                    if (!QuickNight.unseen(q, allIds, filmTmdb, mine)) return@filter false
                    seenIds += allIds
                    if (filmTmdb != null) seenTmdb += filmTmdb
                    true
                }.mapNotNull { film(it) }
                .take(MovieNight.TV_SHORTLIST)
        }

        private suspend fun load(ids: List<UUID>): List<BaseItem> {
            val userId = serverRepository.currentUser?.id
            val byId =
                ids
                    .chunked(40)
                    .flatMap { chunk ->
                        GetItemsRequestHandler
                            .execute(
                                api,
                                GetItemsRequest(userId = userId, ids = chunk, fields = HomeItemFields + ItemFields.PRIMARY_IMAGE_ASPECT_RATIO, enableUserData = true),
                            ).content.items
                            .map { BaseItem(it, false) }
                    }.associateBy { it.id }
            return ids.mapNotNull { byId[it] }
        }

        private fun film(it: BaseItem): MnFilm? {
            val id = MovieNight.itemId(it.id.toString()) ?: return null
            return MnFilm(
                id = id,
                uuid = it.id,
                name = it.name ?: "",
                year = it.data.productionYear,
                poster = images.getItemImageUrl(it.id, ImageType.PRIMARY, maxHeight = 480),
                backdrop = images.getItemImageUrl(it.id, ImageType.BACKDROP, maxWidth = 1920),
            )
        }

        fun toggle(id: String) {
            val p = _state.value.phase as? Phase.Pick ?: return
            val on = if (id in p.on) p.on - id else if (p.on.size < MovieNight.MAX_FILMS) p.on + id else p.on
            _state.value = _state.value.copy(phase = p.copy(on = on), error = null)
        }

        fun create() {
            val p = _state.value.phase as? Phase.Pick ?: return
            val chosen = p.films.filter { it.id in p.on }.map { it.id }
            if (chosen.size < MovieNight.MIN_FILMS || _state.value.busy) return
            _state.value = _state.value.copy(busy = true, error = null)
            viewModelScope.launch {
                val body = JSONObject().put("items", JSONArray(chosen)).toString()
                val r = jellytipApi.userCall("v1/me/movienight", body)
                val s = r?.takeIf { it.first in 200..299 }?.let { MovieNight.parse(it.second) }
                if (s == null) {
                    _state.value = _state.value.copy(busy = false, error = MovieNight.errorText(r?.first ?: 0, r?.second))
                    return@launch
                }
                JellytipTrace.log("movienight", "created ${s.code} with ${s.items.size} films")
                saveCode(s.code, fromStart)
                _state.value = _state.value.copy(busy = false, phase = Phase.Night(s), revealed = false)
                follow(s.code)
            }
        }

        /** Poll the night every [POLL_MS] while this page is up (the page cancels it when it leaves). */
        private fun follow(code: String) {
            poll?.cancel()
            poll =
                viewModelScope.launch {
                    while (isActive) {
                        val epoch = voteEpoch
                        val r = jellytipApi.userCall("v1/me/movienight/$code", timeoutMs = 8_000)
                        when {
                            r == null -> _state.value = _state.value.copy(offline = true)
                            r.first == 200 -> {
                                // An answer that may predate one of your votes (pressed, or still being saved) would undo it on
                                // screen: skip it, the next poll is 3 s away
                                val fresh = epoch == voteEpoch && sending == 0
                                MovieNight.parse(r.second)?.takeIf { fresh }?.let { s ->
                                    _state.value =
                                        _state.value.copy(
                                            phase = Phase.Night(s),
                                            offline = false,
                                            // a vote error goes with the first answer asked after it (a fresh one); close()'s errors stay
                                            error = if (voteError) null else _state.value.error,
                                            revealed = _state.value.revealed || MovieNight.showReveal(s, lastOwnVote, System.currentTimeMillis()),
                                        )
                                    voteError = false
                                    ensureFilms(s.items)
                                }
                            }
                            r.first == 404 -> {
                                saveCode(null)
                                _state.value = _state.value.copy(notice = "That movie night has ended or expired.")
                                showQuick()
                                return@launch
                            }
                            r.first == 401 || r.first == 403 -> {
                                _state.value = _state.value.copy(error = "You're signed out. Sign in again to get back to your movie night.")
                                return@launch
                            }
                            else -> _state.value = _state.value.copy(offline = true)
                        }
                        // Nothing changes after the night closed: one last read is enough
                        if ((_state.value.phase as? Phase.Night)?.session?.open == false) return@launch
                        delay(POLL_MS)
                    }
                }
        }

        /** Bumped by every vote press and every finished save: a poll started before it may not repaint your votes. */
        @Volatile private var voteEpoch = 0

        /** Saves in flight (one at a time, see [sendLock]). */
        @Volatile private var sending = 0
        private val sendLock = kotlinx.coroutines.sync.Mutex()

        /** Your latest wish per film, not yet confirmed by the server: only the newest value is sent. */
        private val wanted = java.util.concurrent.ConcurrentHashMap<String, MnVote>()

        /** What the server last confirmed per film (to undo a vote it didn't save). */
        private val confirmed = java.util.concurrent.ConcurrentHashMap<String, MnVote>()
        private var lastOwnVote = 0L
        /** The error on screen is a vote's (cleared by the next fresh poll), not close()'s. */
        private var voteError = false

        /** OK on a poster: your own vote (the TV's signed-in person is a member as host), Yes → Maybe → No. Shown at once. */
        fun vote(id: String) {
            val s = (_state.value.phase as? Phase.Night)?.session ?: return
            if (!s.open || id !in s.items) return
            if (!wanted.containsKey(id)) s.mine[id]?.let { confirmed[id] = it } ?: confirmed.remove(id)
            val v = MovieNight.nextVote(s.mine[id])
            voteEpoch++
            lastOwnVote = System.currentTimeMillis()
            wanted[id] = v
            _state.value = _state.value.copy(phase = Phase.Night(MovieNight.withVote(s, id, v)), error = null)
            viewModelScope.launch { send(s.code, id) }
        }

        /** One save at a time, in press order; a save sends the newest wish for its film (older presses are dropped). */
        private suspend fun send(
            code: String,
            id: String,
        ) {
            sending++
            try {
                sendLock.withLock {
                    val v = wanted[id] ?: return
                    val body = JSONObject().put("item", id).put("vote", v.wire).toString()
                    val r = jellytipApi.userCall("v1/me/movienight/$code/vote", body, timeoutMs = 8_000)
                    voteEpoch++
                    // A newer press for this film is queued: its own save paints the result
                    val newest = wanted[id] == v
                    if (newest) wanted.remove(id)
                    // Left this night (Cancel / Done / Leave) while the save was out: nothing to paint
                    val here = (_state.value.phase as? Phase.Night)?.session?.code == code
                    when {
                        r?.first == 200 -> {
                            confirmed[id] = v
                            if (newest && here) {
                                MovieNight.parse(r.second)?.let { n ->
                                    // keep any other film's vote still on its way
                                    val shown = wanted.entries.fold(n) { acc, (k, w) -> MovieNight.withVote(acc, k, w) }
                                    _state.value = _state.value.copy(phase = Phase.Night(shown), revealed = _state.value.revealed || MovieNight.showReveal(n, lastOwnVote, System.currentTimeMillis()))
                                }
                            }
                        }
                        !here -> {}
                        else -> {
                            if (newest) {
                                // Put back what the server has, so OK starts again from the truth, and say so
                                val cur = (_state.value.phase as? Phase.Night)?.session
                                if (cur != null) _state.value = _state.value.copy(phase = Phase.Night(MovieNight.withVote(cur, id, confirmed[id])))
                            }
                            voteError = true
                            _state.value = _state.value.copy(error = if (r?.first == 409) "Voting has closed." else "Couldn't save your vote. Press OK to try again.")
                        }
                    }
                }
            } finally {
                sending--
            }
        }

        private suspend fun ensureFilms(ids: List<String>) {
            val missing = ids.filter { it !in _state.value.films }
            if (missing.isEmpty()) return
            val uuids = missing.mapNotNull { dashed(it) }
            val got = runCatching { load(uuids) }.getOrDefault(emptyList()).mapNotNull { film(it) }
            _state.value = _state.value.copy(films = _state.value.films + got.associateBy { it.id })
        }

        fun close() {
            val s = (_state.value.phase as? Phase.Night)?.session ?: return
            if (_state.value.busy) return
            voteError = false // from here the error on screen is close()'s; the poll must not clear it
            _state.value = _state.value.copy(busy = true, error = null)
            viewModelScope.launch {
                val r = jellytipApi.userCall("v1/me/movienight/${s.code}/close", "{}")
                val ns = r?.takeIf { it.first == 200 }?.let { MovieNight.parse(it.second) }
                _state.value =
                    if (ns != null) {
                        _state.value.copy(busy = false, phase = Phase.Night(ns), revealed = _state.value.revealed || MovieNight.finished(ns))
                    } else {
                        _state.value.copy(busy = false, error = MovieNight.errorText(r?.first ?: 0, r?.second))
                    }
            }
        }

        /** Cancel (open) or Done (finished): close it on the server if it's ours and still open, forget it, back to the quick version. */
        fun finish(then: (() -> Unit)? = null) {
            if (_state.value.busy) return
            _state.value = _state.value.copy(busy = true)
            val s = (_state.value.phase as? Phase.Night)?.session
            poll?.cancel()
            saveCode(null)
            // a save still out must not lay this night's wish over the next one
            wanted.clear()
            confirmed.clear()
            viewModelScope.launch {
                if (s != null && s.host && s.open) jellytipApi.userCall("v1/me/movienight/${s.code}/close", "{}")
                _state.value = State(films = _state.value.films, joinHint = _state.value.joinHint, joinBase = _state.value.joinBase)
                if (then != null) then() else showQuick()
            }
        }

        fun play(f: MnFilm) {
            JellytipTrailerControl.stop()
            JellytipTrace.log("movienight", "play winner ${f.id}")
            val beginning = prefs.getBoolean(fromStartKey(), false) // before finish() forgets the night
            finish {
                started = f.id
                navigationManager.navigateTo(playback(f.uuid, beginning), "movie night winner")
            }
        }

        fun details(f: MnFilm) = navigationManager.navigateTo(Destination.MediaItem(f.uuid, BaseItemKind.MOVIE), "movie night winner details")

        fun stopPolling() = poll?.cancel()

        fun showReveal(s: MnSession): Boolean = MovieNight.showReveal(s, lastOwnVote, System.currentTimeMillis())

        fun resume() {
            ((_state.value.phase as? Phase.Night)?.session?.code ?: remembered())?.let { follow(it) }
        }

        private fun dashed(id: String): UUID? =
            runCatching {
                UUID.fromString("${id.substring(0, 8)}-${id.substring(8, 12)}-${id.substring(12, 16)}-${id.substring(16, 20)}-${id.substring(20)}")
            }.getOrNull()
    }

@Composable
fun JellytipMovieNightPage(
    modifier: Modifier = Modifier,
    viewModel: JellytipMovieNightViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()
    LaunchedEffect(Unit) { viewModel.start() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { viewModel.stopPolling() }
    }
    // From the shortlist, Back is one step: to the films it came from
    BackHandler(enabled = !state.busy && (state.phase is JellytipMovieNightViewModel.Phase.Pick || state.phase == JellytipMovieNightViewModel.Phase.Empty)) {
        viewModel.showQuick(reload = false)
    }
    Box(modifier.fillMaxSize().background(JellytipPalette.Night)) {
        when (val p = state.phase) {
            JellytipMovieNightViewModel.Phase.Quick -> QuickPage(state, viewModel)
            JellytipMovieNightViewModel.Phase.Loading ->
                Header(
                    sub =
                        state.error
                            ?: if (state.offline) "Can't reach the server. Trying again…" else "Opening your movie night…",
                )
            JellytipMovieNightViewModel.Phase.Empty ->
                Column {
                    val back = remember { FocusRequester() }
                    LaunchedEffect(Unit) {
                        withFrameNanos { }
                        back.tryRequestFocus()
                    }
                    Header(sub = state.notice ?: "Not enough films in your recommendations to start one yet.")
                    Button(
                        "Back to Movie night",
                        primary = true,
                        modifier = Modifier.padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageStart, top = 16.dp).focusRequester(back),
                    ) { viewModel.showQuick(reload = false) }
                }
            is JellytipMovieNightViewModel.Phase.Pick -> PickScreen(p, state, viewModel)
            is JellytipMovieNightViewModel.Phase.Night -> {
                val s = p.session
                if (state.revealed || viewModel.showReveal(s)) RevealScreen(s, state, viewModel) else NightScreen(s, state, viewModel)
            }
        }
    }
}

/** The quick version with the page's own clock. */
@Composable
private fun QuickPage(
    state: JellytipMovieNightViewModel.State,
    vm: JellytipMovieNightViewModel,
) {
    val quick by vm.quick.collectAsState()
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(QUICK_TICK_MS)
            vm.quickTick()
        }
    }
    quick?.let { q ->
        QuickNightScreen(
            q = q,
            art = vm::quickArt,
            onToggle = vm::quickToggle,
            onFinish = vm::quickFinish,
            onShort = vm::quickShort,
            onPlay = vm::quickPlay,
            onPass = vm::quickPass,
            onAct = vm::quickAct,
            onVote = vm::voteOnPhones,
            voteBusy = state.busy,
            notice = state.notice,
        )
    }
}

@Composable
private fun Header(
    title: String = "Pick tonight's film",
    sub: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageStart, top = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageTop, end = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageEnd)) {
        Text("MOVIE NIGHT", color = JellytipPalette.Jelly, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 1.5.sp)
        Text(title, color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageTitle)
        Text(sub, color = JellytipPalette.Vanilla.copy(alpha = 0.75f), fontFamily = JellytipFontFamily, fontSize = 16.sp, maxLines = 2)
    }
}

@Composable
private fun PickScreen(
    p: JellytipMovieNightViewModel.Phase.Pick,
    state: JellytipMovieNightViewModel.State,
    vm: JellytipMovieNightViewModel,
) {
    val first = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        first.tryRequestFocus()
    }
    Column(Modifier.fillMaxSize()) {
        Header(sub = state.notice ?: "OK ticks or unticks a film. Everyone votes on their phone once it starts.")
        PosterRow(p.films.size) { w ->
            p.films.forEachIndexed { i, f ->
                val on = f.id in p.on
                Column {
                    Poster(f, w, onClick = { vm.toggle(f.id) }, dim = !on, modifier = if (i == 0) Modifier.focusRequester(first) else Modifier)
                    Text(if (on) "✓  In" else "Left out", color = if (on) JellytipPalette.Vanilla else JellytipPalette.Vanilla.copy(alpha = 0.5f), fontFamily = JellytipFontFamily, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        Row(Modifier.padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageStart, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
            val n = p.on.size
            Button(if (state.busy) "Starting…" else "Start movie night ($n film${if (n == 1) "" else "s"})", primary = true, enabled = n >= MovieNight.MIN_FILMS && !state.busy) { vm.create() }
            state.error?.let { Text(it, color = JellytipPalette.Jelly, fontFamily = JellytipFontFamily, fontSize = 14.sp) }
        }
    }
}

@Composable
private fun NightScreen(
    s: MnSession,
    state: JellytipMovieNightViewModel.State,
    vm: JellytipMovieNightViewModel,
) {
    val close = remember { FocusRequester() }
    val firstPoster = remember { FocusRequester() }
    // Open night: land on the first poster (the host votes too); closed: on the buttons
    LaunchedEffect(s.code) {
        withFrameNanos { }
        if (!(s.open && firstPoster.tryRequestFocus())) close.tryRequestFocus()
    }
    val totalVotes = s.counts.values.sumOf { it.votes }
    val joined = s.members.size
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
          Row(verticalAlignment = Alignment.Top) {
            Header(
                modifier = Modifier.weight(1f),
                sub =
                    if (state.offline) {
                        "Can't reach the server. Showing the last update."
                    } else {
                        "Vote here with OK on a poster, or on your phone. $joined ${if (joined == 1) "person has" else "people have"} joined, $totalVotes vote${if (totalVotes == 1) "" else "s"} in."
                    },
            )
            JoinCard(s.code, state.joinHint, state.joinBase?.let { JoinQr.joinUrl(it, s.code) })
          }
            PosterRow(s.items.size) { w ->
                s.items.forEachIndexed { i, id ->
                    val f = state.films[id]
                    val c = s.counts[id] ?: MnCounts()
                    Column {
                        if (s.open) {
                            // OK = your vote, cycling Yes → Maybe → No; the badge shows it
                            VotePoster(f, w, s.mine[id], if (i == 0) Modifier.focusRequester(firstPoster) else Modifier) { vm.vote(id) }
                        } else {
                            PosterBox(f, w)
                        }
                        VoteDots(c.yes + c.maybe, maxOf(joined, c.votes))
                        Text(MovieNight.votesLabel(c), color = JellytipPalette.Vanilla.copy(alpha = 0.8f), fontFamily = JellytipFontFamily, fontSize = 14.sp)
                    }
                }
            }
            Row(Modifier.padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageStart, top = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                if (s.host && s.open) {
                    Button(if (state.busy) "Closing…" else "Close voting and reveal", primary = true, enabled = !state.busy, modifier = Modifier.focusRequester(close)) { vm.close() }
                    Button("Cancel") { vm.finish() }
                } else {
                    Button("Leave", modifier = Modifier.focusRequester(close)) { vm.finish() }
                }
                state.error?.let { Text(it, color = JellytipPalette.Jelly, fontFamily = JellytipFontFamily, fontSize = 14.sp) }
            }
            Text(
                "Back leaves this screen; the night stays open and comes back here.",
                color = JellytipPalette.Vanilla.copy(alpha = com.github.damontecres.wholphin.jellytip.JellytipLayout.TEXT_ALPHA),
                fontFamily = JellytipFontFamily,
                fontSize = 12.sp,
                modifier = Modifier.padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageStart, top = 8.dp),
            )
        }
    }
}

/** Join card (mock-up 06), beside the header so it never covers the posters: the code and, when the web link is known, a QR. */
@Composable
internal fun JoinCard(
    code: String,
    hint: String,
    url: String?,
) {
    Row(
        Modifier
            .padding(top = 24.dp, end = 32.dp)
            .background(Color(0xFFF4DCD0), RoundedCornerShape(10.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (url != null) "Scan, or join with code" else "Join on your phone with code", color = Color(0xFF141414), fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            Text(MovieNight.showCode(code), color = Color(0xFF0A0A0A), fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 44.sp, letterSpacing = 3.sp)
            if (hint.isNotEmpty()) Text(hint, color = Color(0xFF141414).copy(alpha = 0.7f), fontFamily = JellytipFontFamily, fontSize = 12.sp)
        }
        // ~150 dp: about 3.5 dp a module, readable from a sofa a few metres away on a 55" TV (not verified on a device)
        url?.let { QrCode(it, 150.dp) }
    }
}

/** A QR of [text] (dark modules on white, quiet zone included), drawn module by module. */
@Composable
private fun QrCode(
    text: String,
    size: androidx.compose.ui.unit.Dp,
) {
    val m = remember(text) { runCatching { JoinQr.matrix(text) }.getOrNull() } ?: return
    androidx.compose.foundation.Canvas(Modifier.size(size).background(Color.White)) {
        val cell = this.size.width / m.size
        for (y in m.indices) {
            val row = m[y]
            for (x in row.indices) {
                if (row[x]) drawRect(Color.Black, topLeft = androidx.compose.ui.geometry.Offset(x * cell, y * cell), size = androidx.compose.ui.geometry.Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
}

/** A poster you vote on with OK; the badge in the corner is your vote (none yet = no badge). */
@Composable
internal fun VotePoster(
    f: MnFilm?,
    w: androidx.compose.ui.unit.Dp,
    mine: MnVote?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        scale = com.github.damontecres.wholphin.jellytip.jellytipTileScale(w),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF1A1A1A), focusedContainerColor = Color(0xFF1A1A1A)),
        border = com.github.damontecres.wholphin.jellytip.jellytipTileBorder(RoundedCornerShape(10.dp), rest = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)), shape = RoundedCornerShape(10.dp))),
        glow = com.github.damontecres.wholphin.jellytip.jellytipTileGlow(),
        modifier = modifier.size(w, w * 1.5f),
    ) {
        Box(Modifier.fillMaxSize()) {
            PosterArt(f, false)
            mine?.let { v ->
                val (label, bg) =
                    when (v) {
                        MnVote.YES -> "✓ Yes" to Color(0xFF2E9E5B)
                        MnVote.MAYBE -> "~ Maybe" to Color(0xFFFFC72C)
                        MnVote.NO -> "✕ No" to JellytipPalette.Jelly
                    }
                Text(
                    label,
                    color = if (v == MnVote.MAYBE) Color(0xFF111111) else Color.White,
                    fontFamily = JellytipFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(bg, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
    }
}

/**
 * A row of [n] posters that always fits the page (about 870 dp beside the closed rail at 960x540 dp): posters
 * shrink below 140 dp when there are more than five.
 */
@Composable
private fun PosterRow(
    n: Int,
    content: @Composable (androidx.compose.ui.unit.Dp) -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().padding(start = com.github.damontecres.wholphin.jellytip.JellytipLayout.PageStart, top = 16.dp, end = 32.dp)) {
        val gap = 16.dp
        val count = n.coerceAtLeast(1)
        val w = ((maxWidth - gap * (count - 1)) / count).coerceAtMost(140.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) { content(w) }
    }
}

@Composable
private fun RevealScreen(
    s: MnSession,
    state: JellytipMovieNightViewModel.State,
    vm: JellytipMovieNightViewModel,
) {
    val rows = remember(s.items, s.counts) { MovieNight.tally(s.items, s.counts) }
    val top = MovieNight.winner(rows)
    val f = top?.let { state.films[it.id] }
    val play = remember { FocusRequester() }
    LaunchedEffect(top?.id, f != null) {
        withFrameNanos { }
        play.tryRequestFocus()
    }
    Box(Modifier.fillMaxSize()) {
        f?.backdrop?.let {
            AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Box(
                Modifier.fillMaxSize().background(
                    Brush.horizontalGradient(0f to Color.Black.copy(alpha = 0.92f), 0.6f to Color.Black.copy(alpha = 0.35f), 1f to Color.Transparent),
                ),
            )
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 64.dp, bottom = 64.dp, end = 64.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("TONIGHT'S FILM", color = JellytipPalette.Jelly, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 1.5.sp)
            if (top == null) {
                Text("Nobody wanted any of these.", color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 36.sp)
                Button("Start another", primary = true, modifier = Modifier.focusRequester(play)) { vm.finish() }
            } else {
                Text(f?.name ?: "Loading…", color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.SemiBold, fontSize = 48.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(f?.year?.toString(), "${top.counts.yes} yes · ${top.counts.maybe} maybe · ${top.counts.no} no").joinToString(" · "),
                    color = JellytipPalette.Vanilla.copy(alpha = 0.8f),
                    fontFamily = JellytipFontFamily,
                    fontSize = 16.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (f != null) {
                        Button("Play", primary = true, modifier = Modifier.focusRequester(play)) { vm.play(f) }
                        Button("Details & trailer") { vm.details(f) }
                    }
                    Button("Done", modifier = if (f == null) Modifier.focusRequester(play) else Modifier) { vm.finish() }
                }
            }
        }
    }
}

@Composable
private fun Poster(
    f: MnFilm,
    w: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    dim: Boolean,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        scale = com.github.damontecres.wholphin.jellytip.jellytipTileScale(w),
        colors = ClickableSurfaceDefaults.colors(containerColor = Color(0xFF1A1A1A), focusedContainerColor = Color(0xFF1A1A1A)),
        border = com.github.damontecres.wholphin.jellytip.jellytipTileBorder(RoundedCornerShape(10.dp), rest = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.06f)), shape = RoundedCornerShape(10.dp))),
        glow = com.github.damontecres.wholphin.jellytip.jellytipTileGlow(),
        modifier = modifier.size(w, w * 1.5f),
    ) {
        PosterArt(f, dim)
    }
}

@Composable
private fun PosterBox(
    f: MnFilm?,
    w: androidx.compose.ui.unit.Dp,
) {
    Box(Modifier.size(w, w * 1.5f).background(Color(0xFF1A1A1A), RoundedCornerShape(10.dp))) {
        PosterArt(f, false)
    }
}

@Composable
private fun PosterArt(
    f: MnFilm?,
    dim: Boolean,
) {
    Box(Modifier.fillMaxSize()) {
        f?.poster?.let { AsyncImage(model = it, contentDescription = f.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.85f))))
        Text(
            f?.name ?: "…",
            color = Color.White,
            fontFamily = JellytipFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(12.dp),
        )
        if (dim) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)))
    }
}

@Composable
private fun VoteDots(
    filled: Int,
    of: Int,
) {
    Row(Modifier.padding(top = 8.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(of.coerceIn(1, 8)) { i ->
            Box(Modifier.size(13.dp).background(if (i < filled) Color(0xFFFFC72C) else Color.White.copy(alpha = 0.15f), CircleShape))
        }
    }
}

@Composable
internal fun Button(
    label: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = { if (enabled) onClick() },
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        scale = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.scale(),
        colors =
            ClickableSurfaceDefaults.colors(
                containerColor = if (primary) Color(0xFFEDEDED) else Color(0xFF242424),
                focusedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                contentColor = if (primary) Color(0xFF111111) else JellytipPalette.Vanilla,
                focusedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
                pressedContainerColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Pastel,
                pressedContentColor = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.Ink,
            ),
        border = com.github.damontecres.wholphin.jellytip.JellytipSurfaceFocus.border(RoundedCornerShape(8.dp)),
        modifier = modifier.height(48.dp),
    ) {
        Box(Modifier.padding(horizontal = 22.dp).height(48.dp), contentAlignment = Alignment.Center) {
            Text(label, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Medium, fontSize = 17.sp, color = if (enabled) Color.Unspecified else Color.Gray)
        }
    }
}
