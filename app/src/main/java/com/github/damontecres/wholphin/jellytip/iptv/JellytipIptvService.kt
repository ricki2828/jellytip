package com.github.damontecres.wholphin.jellytip.iptv

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import androidx.compose.runtime.collectAsState
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/** Companion IPTV calls for the TV: guide groups/channels/EPG, favourites, /play. Every call carries the person's token. */
@Singleton
class JellytipIptvService
    @Inject
    constructor(
        private val api: JellytipApi,
        @param:ApplicationContext private val context: Context,
    ) {
        @Volatile
        private var base: String? = null

        @Volatile
        private var liveCheck: Pair<Long, Boolean>? = null

        /**
         * One stable id for this TV, sent as `device` on every /play: the guide preview and the full-screen player are the
         * same screen, so a new /play replaces the old stream (zap) instead of taking a second connection.
         */
        @SuppressLint("HardwareIds")
        val deviceId: String =
            "tv-" + (Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "jellytip")

        private suspend fun base(): String = base ?: api.companionBase().also { base = it }

        /** Absolute link for a relative companion path (`v1/iptv/s/…`, `v1/iptv/img/…`); raw provider URLs are refused. */
        fun resolve(
            base: String,
            rel: String,
        ): String? {
            if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(rel) || rel.startsWith("//")) return null
            return "$base/${rel.trimStart('/')}"
        }

        suspend fun streamUrl(rel: String): String? = resolve(base(), rel)

        private suspend fun get(path: String): Pair<Int, String>? = api.userCall(path)

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** Opted-in groups in the server's order (`fav` first when there are favourites); null = unavailable. */
        suspend fun groups(): List<IptvGroup>? {
            val (code, body) = get("v1/iptv/live/groups") ?: return null
            if (code != 200) return null
            return runCatching { IptvParse.groups(body) }.getOrNull()
        }

        @Volatile
        private var userKey: String? = null

        private val prefs by lazy { context.getSharedPreferences("jellytip_iptv", Context.MODE_PRIVATE) }

        private val _user = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

        /** Answers for the caches below (on now, upcoming, fixtures, recordings, space) are written only for the person who asked. */
        private val own = UserOwnership { api.currentUserKey() }

        /** The signed-in Jellyfin user id (null = nobody yet / signed out); per-person singletons reset when it changes. */
        val user: kotlinx.coroutines.flow.StateFlow<String?> = _user

        /** Callback notified when [switchUser] runs so active IPTV playback / auto-match stops cleanly. */
        @Volatile
        var onUserSwitched: (() -> Unit)? = null

        /** The signed-in person changed: forget the last answer and start from the one saved for them (null = never asked). */
        fun switchUser(id: String?) {
            if (id == userKey) return
            userKey = id
            liveCheck = null
            // Every change (A -> null -> B included): nothing of the previous person survives; callers fetch again
            onNowCache = null
            upcomingCache = null
            fixturesCache = null
            recordingsCache = null
            lastSpace = null
            hasRecordings.value = false
            JellytipFantasy.switched()
            IptvSubAvailability.reset()
            IptvSubSyncAvailability.reset()
            subPersistScope.coroutineContext.cancelChildren()
            onUserSwitched?.invoke()
            _user.value = id
            SportBoardName.on = boardSeen()
            JellytipIptvState.hasIptv.value = id?.let { k -> prefs.takeIf { it.contains("has_$k") }?.getBoolean("has_$k", false) }
        }

        /** "Live TV" in the sidebar only when the person has IPTV (a provider or opted-in channels); asked at most every 10 minutes. */
        suspend fun hasLiveTv(force: Boolean = false): Boolean {
            val cached = liveCheck
            if (!force && cached != null && System.currentTimeMillis() - cached.first < LIVE_CHECK_TTL_MS) {
                JellytipIptvState.hasIptv.value = cached.second
                return cached.second
            }
            val asked = userKey
            // IPTV configured = the person has a provider (empty list / 403 disabled|no_user / failure = none), or opted-in channels
            val hasProvider = ownProviderIds()?.isNotEmpty() == true
            val has = hasProvider || groups()?.any { it.id != FAV && it.count > 0 } == true
            // A person switched meanwhile: this answer is for someone else
            if (asked == userKey) {
                liveCheck = System.currentTimeMillis() to has
                JellytipIptvState.hasIptv.value = has
                asked?.let { prefs.edit().putBoolean("has_$it", has).apply() }
            }
            return has
        }

        /** Every channel of [group] (pages of 500, capped at [MAX_CHANNELS]); null = unavailable. */
        suspend fun channels(group: String): List<IptvChannel>? {
            val b = base()
            val out = ArrayList<IptvChannel>()
            var offset = 0
            while (offset < MAX_CHANNELS) {
                val (code, body) = get("v1/iptv/live/channels?group=${enc(group)}&offset=$offset&limit=$PAGE") ?: return null
                if (code != 200) return if (out.isEmpty()) null else out
                val (total, page) = runCatching { IptvParse.channels(body) { resolve(b, it) } }.getOrNull() ?: return null
                out += page
                offset += page.size
                if (page.isEmpty() || offset >= total) break
            }
            return out
        }

        @Volatile
        private var onNowCache: Pair<Long, List<IptvOnNow>>? = null

        /** Last "on now" answer if it is younger than 2 minutes (Home shows it on the first frame). */
        fun peekOnNow(): List<IptvOnNow>? = onNowCache?.takeIf { System.currentTimeMillis() - it.first < ON_NOW_TTL_MS }?.second

        /** Channels with something on now (live sport first); empty for people without a provider. */
        suspend fun onNow(limit: Int = 40): List<IptvOnNow> {
            val b = base()
            val who = own.start()
            val (code, body) = get("v1/iptv/live/onnow?limit=$limit") ?: return emptyList()
            // Only a definite answer is cached (403 = no IPTV, 404 = no route); a 5xx / other failure is asked again next time
            if (code != 200) return emptyList<IptvOnNow>().also { if ((code == 403 || code == 404) && own.still(who)) onNowCache = System.currentTimeMillis() to it }
            val list = runCatching { IptvParse.onNow(body, System.currentTimeMillis() / 1000) { resolve(b, it) } }.getOrDefault(emptyList())
            if (own.still(who)) onNowCache = System.currentTimeMillis() to list
            return list
        }

        /** Recently watched channels (recorded by /play), newest first. */
        suspend fun recent(): List<IptvChannel> {
            val b = base()
            val (code, body) = get("v1/iptv/recent") ?: return emptyList()
            if (code != 200) return emptyList()
            return runCatching { IptvParse.channels(body) { resolve(b, it) }.second }.getOrDefault(emptyList())
        }

        /** Programmes for [ids] in [from, to) (epoch s); asked in batches of 300. Channels without data map to empty lists. */
        suspend fun epg(
            ids: List<String>,
            from: Long,
            to: Long,
        ): Map<String, List<IptvProg>>? {
            if (ids.isEmpty()) return emptyMap()
            val out = HashMap<String, List<IptvProg>>()
            for (chunk in ids.chunked(EPG_BATCH)) {
                val path = "v1/iptv/epg?channels=${chunk.joinToString(",") { enc(it) }}&from=$from&to=$to"
                val (code, body) = get(path) ?: return null
                if (code != 200) return null
                val map = runCatching { IptvParse.epg(body) }.getOrNull() ?: return null
                chunk.forEach { id -> out[id] = map[id].orEmpty() }
            }
            return out
        }

        /** Now/next for a whole group in one call (decides which event channels are dark before the list shows). */
        suspend fun epgNow(group: String): Map<String, IptvNowNext> {
            val (code, body) = get("v1/iptv/epg/now?group=${enc(group)}") ?: return emptyMap()
            if (code != 200) return emptyMap()
            return runCatching { IptvParse.epgNow(body) }.getOrDefault(emptyMap())
        }

        suspend fun epgNowFor(ids: List<String>): Map<String, IptvNowNext> {
            if (ids.isEmpty()) return emptyMap()
            val (code, body) = get("v1/iptv/epg/now?channels=${ids.take(EPG_BATCH).joinToString(",") { enc(it) }}") ?: return emptyMap()
            if (code != 200) return emptyMap()
            return runCatching { IptvParse.epgNow(body) }.getOrDefault(emptyMap())
        }

        suspend fun setFavourite(
            channelId: String,
            on: Boolean,
        ): Boolean {
            val body = JSONObject().put("channel", channelId).put("on", on).toString()
            val ok = api.userCall("v1/iptv/favourites", body)?.first == 200
            JellytipTrace.log("iptv", "favourite $channelId on=$on ok=$ok")
            return ok
        }

        /** `/play` for live [channelId], or catch-up when [start]/[stop] are set. */
        suspend fun playChannel(
            channelId: String,
            start: Long? = null,
            stop: Long? = null,
            /** Live only: "ts" (default) or "m3u8" (stream recovery's backup format). */
            format: String = "ts",
        ): IptvPlayResult {
            val q =
                buildString {
                    append("v1/iptv/play?channel=").append(enc(channelId))
                    if (start != null && stop != null) append("&start=$start&stop=$stop") else append("&format=").append(if (format == "m3u8") "m3u8" else "ts")
                    append("&device=").append(enc(deviceId)).append("&client=native")
                }
            return play(q)
        }

        /** `/play` for a recording, an IPTV film, or an episode of an IPTV series. */
        suspend fun playItem(
            target: IptvTarget,
            format: String = "ts",
            /** Films / episodes: ask for the server's remux (fMP4 + AAC from [startSec]); for containers ExoPlayer can't parse. */
            remux: Boolean = false,
            startSec: Long = 0,
        ): IptvPlayResult {
            val q =
                buildString {
                    append("v1/iptv/play?")
                    when {
                        target.recordingId != null -> append("recording=").append(enc(target.recordingId))
                        target.episodeId != null -> append("series=").append(enc(target.seriesId.orEmpty())).append("&episode=").append(enc(target.episodeId))
                        target.vodId != null -> append("vod=").append(enc(target.vodId))
                        else -> return playChannel(target.channelId, target.start, target.stop, format)
                    }
                    append("&device=").append(enc(deviceId)).append("&client=native")
                    if (remux && target.recordingId == null) {
                        append("&compat=web&remux=1")
                        if (startSec > 0) append("&start=").append(startSec)
                    }
                }
            return play(q)
        }

        @Volatile
        private var upcomingCache: Pair<Long, List<IptvUpcoming>>? = null

        /** Last upcoming-sport answer if younger than 10 minutes (Home draws its row on the first frame). */
        fun peekUpcoming(): List<IptvUpcoming>? = upcomingCache?.takeIf { System.currentTimeMillis() - it.first < UPCOMING_TTL_MS }?.second

        /** Upcoming sport (next [days] days), server order; null = route missing (older server) or unreachable. */
        suspend fun upcoming(
            days: Int = 3,
            limit: Int = 60,
        ): List<IptvUpcoming>? {
            val b = base()
            val who = own.start()
            val (code, body) = get("v1/iptv/sport/upcoming?days=$days&limit=$limit") ?: return null
            if (code != 200) return null
            val list = runCatching { IptvParse.upcoming(body) { resolve(b, it) } }.getOrNull() ?: return null
            if (own.still(who)) upcomingCache = System.currentTimeMillis() to list
            return list
        }

        /**
         * The person's reminders (plan "Remind me"), soonest first; first = HTTP code (404 = older server, hide the
         * feature). Null = unreachable or unreadable.
         */
        suspend fun reminders(): Pair<Int, List<IptvUpcoming>>? {
            val b = base()
            val (code, body) = get("v1/iptv/reminders") ?: return null
            if (code != 200) return code to emptyList()
            val list = runCatching { IptvParse.upcoming(body, reminders = true) { resolve(b, it) } }.getOrNull() ?: return null
            return code to list
        }

        /** Remind me for [u]; the new reminder's id, null = failed. */
        suspend fun addReminder(u: IptvUpcoming): String? {
            val body =
                JSONObject()
                    .put("key", u.key)
                    .put("channelId", u.channel.id)
                    .put("start", u.start)
                    .put("stop", u.stop)
                    .put("title", u.title)
                    .apply { u.league?.let { put("league", it) } }
                    // Plan "Match info": a reminder set for a known fixture names it
                    .apply { u.matchInfo?.id?.let { put("matchId", it) } }
                    .toString()
            val res = api.userCall("v1/iptv/reminders", body) ?: return null
            JellytipTrace.log("iptv", "reminder ${u.key} -> ${res.first}")
            if (res.first != 200 && res.first != 201) return null
            return runCatching { JSONObject(res.second).optString("id").takeIf { it.isNotBlank() } }.getOrNull()
        }

        /** The person's own providers (owner only; plan "Refresh guide on demand"); null = no answer / no route. */
        suspend fun ownProviderIds(): List<String>? {
            val who = api.currentUserKey()
            val (code, body) = get("v1/iptv/providers") ?: return null
            noteLoginHealth(who, code, body)
            if (code != 200) return null
            return runCatching {
                val a = JSONObject(body).optJSONArray("providers") ?: return@runCatching emptyList<String>()
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotBlank() } }
            }.getOrNull()
        }

        /** Own providers with their Direct switch (gap row 8); null = no answer / no route. */
        suspend fun directPrefs(): List<IptvDirectPref>? {
            val who = api.currentUserKey()
            val (code, body) = get("v1/iptv/providers") ?: return null
            noteLoginHealth(who, code, body)
            if (code != 200) return null
            return runCatching { IptvDirectLogic.parse(body) }.getOrNull()
        }

        /** Remember the `login` health of a providers answer we already have (no request of its own); 403 / 404 = no IPTV, nothing to show. */
        private fun noteLoginHealth(
            who: String,
            code: Int,
            body: String,
        ) {
            when (code) {
                200 -> JellytipLoginHealthStore.feed(who, body)
                403, 404 -> JellytipLoginHealthStore.clear(who)
            }
        }

        /** Hide / show one channel of an own provider (PUT …/groups/{cat}/channels {hide:{sid:bool}}): the http code, 0 = no answer. */
        suspend fun hideChannel(
            t: HideTarget,
            hide: Boolean,
        ): Int =
            api.userCall(
                "v1/iptv/providers/${enc(t.pid)}/groups/${enc(t.cat)}/channels",
                JSONObject().put("hide", JSONObject().put(t.sid, hide)).toString(),
                method = "PUT",
            )?.first ?: 0

        /** POST v1/iptv/providers/{pid} {"direct": on}: the http code (0 = no answer). */
        suspend fun setDirect(
            pid: String,
            on: Boolean,
        ): Int = api.userCall("v1/iptv/providers/${enc(pid)}", JSONObject().put("direct", on).toString())?.first ?: 0

        /** Guide refresh status of [pid]: (lastRun epoch s or null, running); null = no answer / old server (no `guide`). */
        suspend fun guideStatus(pid: String): Pair<Long?, Boolean>? {
            val (code, body) = get("v1/iptv/providers/${enc(pid)}/status") ?: return null
            if (code != 200) return null
            return runCatching {
                val o = JSONObject(body)
                val g = o.optJSONObject("guide") ?: return@runCatching null
                val ch = o.optJSONObject("channels")
                val last = if (g.isNull("lastRun")) null else IptvParse.isoSeconds(g.optString("lastRun").takeIf { it.isNotBlank() })
                last to (g.optBoolean("running", false) || ch?.optBoolean("running", false) == true)
            }.getOrNull()
        }

        /** `POST .../refresh {what: "all"}`: (http code, retryAfter_s on 429). */
        suspend fun refreshGuide(pid: String): Pair<Int, Int?> {
            val res = api.userCall("v1/iptv/providers/${enc(pid)}/refresh", JSONObject().put("what", "all").toString()) ?: return 0 to null
            val retry = if (res.first == 429) runCatching { JSONObject(res.second).optInt("retryAfter_s", 0).takeIf { it > 0 } }.getOrNull() else null
            JellytipTrace.log("iptv", "refresh guide $pid -> ${res.first}")
            return res.first to retry
        }

        suspend fun deleteReminder(id: String): Boolean = api.userCall("v1/iptv/reminders/${enc(id)}/delete", "{}")?.first == 200

        // ---------- Game Centre over fixtures (web parity, 21-Nov; contract in SportFixtures.kt) ----------

        /**
         * `GET v1/iptv/sport/fixtures` for 2 days back to 4 ahead, the device's timezone; [capOff] asks for every game
         * ("Show all"). First = HTTP code (404 = older server: Game Centre falls back to the upcoming list).
         */
        suspend fun fixtures(
            capOff: Boolean = false,
            /** Reuse an answer younger than this (the player resolving a directly opened channel); 0 = always fetch. */
            maxAgeMs: Long = 0,
        ): Pair<Int, FxList?>? {
            if (!capOff && maxAgeMs > 0) fixturesCache?.takeIf { System.currentTimeMillis() - it.first < maxAgeMs }?.let { return 200 to it.second }
            val b = base()
            val now = System.currentTimeMillis() / 1000
            val tz = enc(java.util.TimeZone.getDefault().id)
            val path = "v1/iptv/sport/fixtures?from=${now - SportFixtures.PAST_S}&to=${now + SportFixtures.AHEAD_S}&limit=120&tz=$tz" + if (capOff) "&cap=0" else ""
            val who = own.start()
            val (code, body) = api.userCall(path, timeoutMs = 15_000) ?: return null
            if (code != 200) return code to null
            val list = runCatching { SportFixtures.parse(body) { resolve(b, it) } }.getOrNull()
            if (list != null && !capOff && own.still(who)) fixturesCache = System.currentTimeMillis() to list
            return code to list
        }

        @Volatile
        private var fixturesCache: Pair<Long, FxList>? = null

        /** The fixtures this process already fetched for the signed-in person, if younger than [maxAgeMs]; NEVER makes a request. */
        fun cachedFixtures(maxAgeMs: Long): FxList? = fixturesCache?.takeIf { System.currentTimeMillis() - it.first < maxAgeMs }?.second

        /** The board worked last time this person was here (kept on this device). */
        fun boardSeen(): Boolean = userKey?.let { prefs.getBoolean("board_$it", false) } ?: false

        fun noteBoard(works: Boolean) {
            SportBoardName.on = works
            if (boardSeen() != works) userKey?.let { prefs.edit().putBoolean("board_$it", works).apply() }
        }

        /** Logos come as companion paths or as plain links (as match info has them). */
        private fun boardImage(
            base: String,
            v: String,
        ): String? = if (v.startsWith("https://") || v.startsWith("http://")) v else resolve(base, v)

        /** The sport board; [home] = the row only (a server that ignores `view` sends everything). Null = no answer. */
        suspend fun board(home: Boolean): Pair<Int, SportBoard?>? {
            val b = base()
            val tz = enc(java.util.TimeZone.getDefault().id)
            val (code, body) = api.userCall("v1/iptv/sport/board?tz=$tz" + if (home) "&view=home" else "", timeoutMs = 15_000) ?: return null
            if (code != 200) return code to null
            // The full answer is large: never parsed on the main thread
            return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                code to runCatching { SportBoardParse.board(body) { boardImage(b, it) } }.getOrNull()
            }
        }

        /** One section's full list, or one league of it; null = failed. */
        suspend fun boardGames(
            section: BoardSectionId,
            group: String?,
        ): List<BoardGame>? {
            val b = base()
            val tz = enc(java.util.TimeZone.getDefault().id)
            val path = "v1/iptv/sport/board?tz=$tz&section=${section.key}" + (group?.let { "&group=${enc(it)}" } ?: "")
            val (code, body) = api.userCall(path, timeoutMs = 15_000) ?: return null
            if (code != 200) return null
            return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                runCatching { SportBoardParse.list(body) { boardImage(b, it) } }.getOrNull()
            }
        }

        /** Remind me for a fixture: `{fid}` first (no channel needed), then `{matchId}` on an older server. New id or null. */
        suspend fun addFixtureReminder(
            fid: String?,
            matchId: String?,
        ): String? {
            var res = fid?.let { api.userCall("v1/iptv/reminders", JSONObject().put("fid", it).toString()) }
            if ((res == null || res.first == 400 || res.first == 404) && matchId != null) {
                res = api.userCall("v1/iptv/reminders", JSONObject().put("matchId", matchId).toString())
            }
            JellytipTrace.log("iptv", "fixture reminder fid=$fid match=$matchId -> ${res?.first}")
            if (res == null || (res.first != 200 && res.first != 201)) return null
            return runCatching { JSONObject(res.second).opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } }.getOrNull() ?: ""
        }

        /** Every reminder row for the same game (fixture id, match id or the given id), so switching off leaves no twin. */
        suspend fun removeFixtureReminders(
            id: String?,
            fid: String?,
            matchId: String?,
        ): Boolean {
            val ids = LinkedHashSet<String>()
            id?.let { ids += it }
            val (code, body) = get("v1/iptv/reminders") ?: (0 to "")
            if (code == 200) {
                runCatching {
                    val t = body.trim()
                    val a = if (t.startsWith("[")) org.json.JSONArray(t) else JSONObject(t).optJSONArray("items") ?: org.json.JSONArray()
                    for (i in 0 until a.length()) {
                        val o = a.optJSONObject(i) ?: continue
                        val rid = o.opt("id")?.toString()?.takeIf { it.isNotBlank() && it != "null" } ?: continue
                        val rf = o.optString("fid").takeIf { it.isNotBlank() }
                        val rm = o.optString("matchId").takeIf { it.isNotBlank() }
                        if ((fid != null && rf == fid) || (matchId != null && rm == matchId)) ids += rid
                    }
                }
            }
            var ok = true
            for (x in ids) {
                val r = api.userCall("v1/iptv/reminders/${enc(x)}/delete", "{}")?.first
                if (r != 200 && r != 204 && r != 404) ok = false
            }
            JellytipTrace.log("iptv", "fixture reminder off fid=$fid ids=$ids ok=$ok")
            return ok
        }

        /** The person's saved spoiler delay for one channel (s); null = never set, or no route. */
        suspend fun channelDelay(channelId: String): Int? {
            val (pid, sid) = DelayMath.parseChannelKey(channelId)
            val (code, body) = get("v1/me/sport/delay?pid=${enc(pid)}&sid=${enc(sid)}") ?: return null
            if (code != 200) return null
            return runCatching {
                val o = JSONObject(body)
                if (!o.has("sec") || o.isNull("sec")) null else DelayMath.clampDelay(o.optDouble("sec"))
            }.getOrNull()
        }

        /** Save one channel's delay; false = the server could not take it (the TV keeps it for this session). */
        suspend fun putChannelDelay(
            channelId: String,
            sec: Int,
        ): Boolean {
            val (pid, sid) = DelayMath.parseChannelKey(channelId)
            val body = JSONObject().put("pid", pid).put("sid", sid).put("sec", sec).toString()
            val r = api.userCall("v1/me/sport/delay", body, method = "PUT")?.first
            JellytipTrace.log("iptv", "channel delay $channelId = $sec s -> $r")
            return r == 200 || r == 204
        }

        @Volatile
        private var recordingsCache: List<IptvRecording>? = null

        /** True once a recordings answer had any live recording (scheduled, recording, done): sidebar "Recordings". */
        val hasRecordings = kotlinx.coroutines.flow.MutableStateFlow(false)

        /** Last recordings answer of this process (Home draws its row on the first frame). */
        fun peekRecordings(): List<IptvRecording>? = recordingsCache

        /** The server's recording space from the last recordings answer (can it record now, and why not). */
        @Volatile
        var lastSpace: IptvSpace? = null
            private set

        /** Recordings and the server's space; null = unavailable. */
        suspend fun recordings(): Pair<IptvSpace?, List<IptvRecording>>? {
            val b = base()
            val who = own.start()
            val (code, body) = get("v1/iptv/recordings") ?: return null
            if (code != 200) return null
            val got = runCatching { IptvParse.recordings(body) { resolve(b, it) } }.getOrNull() ?: return null
            // Another person signed in while this was in flight: not theirs, keep nothing
            if (!own.still(who)) return null
            recordingsCache = got.second
            // An answer without `space` clears it: an old "paused" must not outlive the server that said it
            lastSpace = got.first
            hasRecordings.value = got.second.any { it.state != "cancelled" && it.state != "failed" }
            return got
        }

        /** Record the guide programme of [channelId] starting at [programmeStart] (epoch s). */
        suspend fun record(
            channelId: String,
            programmeStart: Long,
        ): IptvRecordResult {
            val body = JSONObject().put("channel", channelId).put("programme", programmeStart).toString()
            val res = api.userCall("v1/iptv/recordings", body) ?: return IptvRecordResult(false, "The server can't be reached.")
            JellytipTrace.log("iptv", "record $channelId@$programmeStart -> ${res.first}")
            return IptvParse.recordResult(res.first, res.second)
        }

        /** Record a game the guide has no programme for (an event channel): its own start and stop. */
        suspend fun recordWindow(
            channelId: String,
            start: Long,
            stop: Long,
            title: String,
        ): IptvRecordResult {
            val body = JSONObject().put("channel", channelId).put("start", start).put("stop", stop).put("title", title).toString()
            val res = api.userCall("v1/iptv/recordings", body) ?: return IptvRecordResult(false, "The server can't be reached.")
            JellytipTrace.log("iptv", "record window $channelId@$start -> ${res.first}")
            return IptvParse.recordResult(res.first, res.second)
        }

        suspend fun cancelRecording(id: String): Boolean = api.userCall("v1/iptv/recordings/${enc(id)}/cancel", "{}")?.first == 200

        suspend fun deleteRecording(id: String): Boolean = api.userCall("v1/iptv/recordings/${enc(id)}/delete", "{}")?.first == 200

        /** Resume point for a recording ("rec:<id>"), IPTV film or episode id; the server marks it played at 90 %. */
        suspend fun saveProgress(
            item: String,
            positionSecs: Double,
            durationSecs: Double,
            series: String? = null,
        ) {
            val body =
                JSONObject()
                    .put("item", item)
                    .put("position", positionSecs)
                    .put("duration", durationSecs)
                    .apply { series?.let { put("series", it) } }
                    .toString()
            api.userCall("v1/iptv/progress", body)
        }

        fun currentUserKey(): String = api.currentUserKey()

        /** What the player measured ([StreamMeter]), only for the person who watched -> the server's answer code, null = not reached. */
        suspend fun sendSamples(
            m: StreamMeter,
            samples: List<StreamMeter.Sample>,
        ): Int? = api.userCallForUser(m.user, "v1/iptv/play/samples", m.body(samples, android.os.SystemClock.elapsedRealtime()))?.first

        /** A Direct film / episode is still playing: renews its hold on the connection like [saveProgress], and saves nothing. */
        suspend fun keepAlive(item: String) {
            api.userCall("v1/iptv/direct/ping", JSONObject().put("id", item).toString())
        }

        suspend fun play(query: String): IptvPlayResult {
            val res = api.userCall(query) ?: return IptvPlayResult.Failed("network", "The server can't be reached.")
            return IptvParse.play(res.first, res.second)
        }

        /** Scope that outlives the player screen so flush-on-leave subtitle state saves complete in order. */
        val subPersistScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        /** Scope that outlives the player screen so auto-match cancel + release-gate settle finish on leave or user switch. */
        val subSyncScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

        private val subSaveMutex = Mutex()

        /** Transport for `/v1/iptv/subs/…` (films and series episodes only). */
        fun subtitleTransport(): IptvSubTransport {
            val who = own.start()
            return object : IptvSubTransport {
                private suspend fun call(
                    path: String,
                    body: String? = null,
                    timeoutMs: Long,
                ): IptvSubHttp {
                    if (!own.still(who)) throw CancellationException("user switched")
                    val res = api.userCall(path, body, timeoutMs = timeoutMs)
                    if (!own.still(who)) throw CancellationException("user switched")
                    return res?.let { IptvSubHttp(it.first, it.second) } ?: IptvSubHttp(0, null)
                }

                override suspend fun search(path: String): IptvSubHttp = call(path, timeoutMs = SUB_SEARCH_TIMEOUT_MS)

                override suspend fun get(body: String): IptvSubHttp = call("v1/iptv/subs/get", body, timeoutMs = SUB_GET_TIMEOUT_MS)

                override suspend fun fetchVtt(path: String): IptvSubHttp = call(path, timeoutMs = IPTV_SUB_FILE_TIMEOUT_MS)

                override suspend fun saveState(body: String) {
                    subSaveMutex.withLock {
                        if (!own.still(who)) return@withLock
                        api.userCallForUser(who, "v1/iptv/subs/state", body, timeoutMs = SUB_STATE_TIMEOUT_MS)
                    }
                }
            }
        }

        /** Transport for `/v1/iptv/subs/sync` and `/v1/iptv/direct/stop` (films and series episodes only). */
        fun subSyncTransport(): IptvSubSyncTransport {
            val who = own.start()
            val capturedToken = api.currentAccessToken()
            return object : IptvSubSyncTransport {
                private suspend fun callForOwner(
                    path: String,
                    body: String? = null,
                    timeoutMs: Long,
                ): IptvSubSyncHttp {
                    // Never throw CancellationException on profile switch: before sending, return 0 so no job starts
                    // for the new user; after sending, pass the response back so IptvSubSyncController can cancel jobId.
                    if (!own.still(who)) return IptvSubSyncHttp(0, null)
                    val res = api.userCallForUser(who, path, body, timeoutMs = timeoutMs)
                    return res?.let { IptvSubSyncHttp(it.first, it.second) } ?: IptvSubSyncHttp(0, null)
                }

                private suspend fun callForOwnerOrCaptured(
                    path: String,
                    body: String? = null,
                    timeoutMs: Long,
                ): IptvSubSyncHttp {
                    val res =
                        if (own.still(who)) {
                            api.userCallForUser(who, path, body, timeoutMs = timeoutMs)
                        } else if (!capturedToken.isNullOrBlank()) {
                            api.userCallWithToken(capturedToken, path, body, timeoutMs = timeoutMs)
                        } else {
                            null
                        }
                    return res?.let { IptvSubSyncHttp(it.first, it.second) } ?: IptvSubSyncHttp(0, null)
                }

                override suspend fun directStop(item: String): IptvSubSyncHttp =
                    callForOwner("v1/iptv/direct/stop", IptvSubSyncRules.directStopBody(item), timeoutMs = SUB_SYNC_DIRECT_STOP_TIMEOUT_MS)

                override suspend fun start(body: String): IptvSubSyncHttp =
                    callForOwner("v1/iptv/subs/sync", body, timeoutMs = SUB_SYNC_START_TIMEOUT_MS)

                override suspend fun status(jobId: String): IptvSubSyncHttp {
                    val path = IptvSubSyncRules.statusPath(jobId) ?: return IptvSubSyncHttp(400, null)
                    return callForOwnerOrCaptured(path, timeoutMs = SUB_SYNC_POLL_TIMEOUT_MS)
                }

                override suspend fun cancel(jobId: String): IptvSubSyncHttp {
                    val path = IptvSubSyncRules.cancelPath(jobId) ?: return IptvSubSyncHttp(400, null)
                    return callForOwnerOrCaptured(path, "{}", timeoutMs = SUB_SYNC_CANCEL_TIMEOUT_MS)
                }
            }
        }

        companion object {
            const val FAV = "fav"
            const val RECENT = "recent"
            private const val PAGE = 500
            private const val MAX_CHANNELS = 3000
            private const val EPG_BATCH = 300
            private const val LIVE_CHECK_TTL_MS = 10 * 60_000L
            private const val ON_NOW_TTL_MS = 2 * 60_000L
            private const val UPCOMING_TTL_MS = 10 * 60_000L
            private const val SUB_SEARCH_TIMEOUT_MS = 20_000L
            private const val SUB_GET_TIMEOUT_MS = 25_000L
            private const val SUB_STATE_TIMEOUT_MS = 10_000L
            private const val SUB_SYNC_DIRECT_STOP_TIMEOUT_MS = 8_000L
            private const val SUB_SYNC_START_TIMEOUT_MS = 15_000L
            private const val SUB_SYNC_POLL_TIMEOUT_MS = 10_000L
            private const val SUB_SYNC_CANCEL_TIMEOUT_MS = 10_000L
        }
    }

/** One source of truth for "this person has IPTV" (null = not known yet = hide every live-sport / Live TV entry). */
object JellytipIptvState {
    val hasIptv = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)

    /** Composable read: true only once known to be true. */
    @androidx.compose.runtime.Composable
    fun rememberHasIptv(): Boolean = hasIptv.collectAsState().value == true
}
