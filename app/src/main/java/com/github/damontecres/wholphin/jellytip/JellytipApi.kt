package com.github.damontecres.wholphin.jellytip

import com.github.damontecres.wholphin.jellytip.delete.JellytipDeleteInfo
import com.github.damontecres.wholphin.jellytip.delete.JellytipDeleteResult
import androidx.datastore.core.DataStore
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.update
import com.github.damontecres.wholphin.services.hilt.StandardOkHttpClient
import com.github.damontecres.wholphin.util.WholphinDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.model.api.BaseItemKind
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.util.UUID
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class JellytipScore(
    val source: String,
    val label: String,
    val value: Double,
    val max: Double?,
    val votes: Long?,
    val url: String?,
)

data class JellytipLetterboxd(
    val myRating: Double?,
    val liked: Boolean,
    val watchedDates: List<String>,
    val rewatch: Boolean,
    val url: String?,
)

data class JellytipStill(
    val url: String,
    val width: Int?,
    val height: Int?,
    val lang: String?,
)

data class JellytipExtras(
    val scores: List<JellytipScore> = emptyList(),
    val letterboxd: JellytipLetterboxd? = null,
    val stills: List<JellytipStill> = emptyList(),
    /** Set client-side on read: the signed-in Jellyfin user is Ricki, so his own Letterboxd chip may say "You". */
    val viewerIsOwner: Boolean = false,
) {
    companion object {
        /** Jellyfin account name of the Letterboxd owner. */
        const val OWNER_USER = "ricki28"

        fun parse(json: String): JellytipExtras {
            val root = JSONObject(json)
            val scores =
                root.optJSONArray("scores")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        if (o.isNull("value")) return@mapNotNull null
                        val source = o.optString("source")
                        JellytipScore(
                            source = source,
                            label = o.optString("label", source),
                            value = o.optDouble("value"),
                            max = if (o.isNull("max")) null else o.optDouble("max"),
                            votes = if (o.isNull("votes")) null else o.optLong("votes"),
                            url = o.optString("url").takeIf { it.isNotBlank() && it != "null" },
                        )
                    }
                }.orEmpty()
            val lb =
                root.optJSONObject("letterboxd")?.let { o ->
                    JellytipLetterboxd(
                        myRating = if (o.isNull("myRating")) null else o.optDouble("myRating"),
                        liked = o.optBoolean("liked", false),
                        watchedDates =
                            o.optJSONArray("watchedDates")?.let { a ->
                                (0 until a.length()).map { a.optString(it) }
                            }.orEmpty(),
                        rewatch = o.optBoolean("rewatch", false),
                        url = o.optString("url").takeIf { it.isNotBlank() && it != "null" },
                    )
                }
            val stills =
                root.optJSONArray("stills")?.let { arr ->
                    (0 until arr.length()).mapNotNull { i ->
                        val o = arr.optJSONObject(i) ?: return@mapNotNull null
                        val url = o.optString("url").takeIf { it.isNotBlank() && it != "null" }
                        url?.let {
                            JellytipStill(
                                url = it,
                                width = if (o.isNull("width")) null else o.optInt("width"),
                                height = if (o.isNull("height")) null else o.optInt("height"),
                                lang = o.optString("lang").takeIf { l -> l.isNotBlank() && l != "null" },
                            )
                        }
                    }
                }.orEmpty()
            return JellytipExtras(scores, lb, stills)
        }
    }
}

/**
 * Client for the Jellytip companion service. Everything here fails soft: any problem returns null.
 */
@Singleton
class JellytipApi
    @Inject
    constructor(
        @param:StandardOkHttpClient private val baseClient: OkHttpClient,
        private val preferences: DataStore<AppPreferences>,
        private val api: ApiClient,
        private val serverRepository: ServerRepository,
    ) {
        private data class Entry(
            val value: JellytipExtras?,
            val at: Long,
        )

        private val cache = BoundedCache<UUID, Entry>(MAX_CACHED)
        private val inFlight = ConcurrentHashMap<UUID, Deferred<JellytipExtras?>>()
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private val client by lazy {
            baseClient
                .newBuilder()
                .callTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
                .build()
        }

        /**
         * Fetch extras for the item, cached in memory. Returns null if unconfigured, unreachable or slow.
         */
        suspend fun getExtras(item: BaseItem): JellytipExtras? {
            val owner = serverRepository.currentUser?.name.equals(JellytipExtras.OWNER_USER, ignoreCase = true)
            return fetchExtras(item)?.copy(viewerIsOwner = owner)
        }

        private suspend fun fetchExtras(item: BaseItem): JellytipExtras? {
            val type =
                when (item.type) {
                    BaseItemKind.MOVIE -> "movie"
                    BaseItemKind.SERIES -> "series"
                    else -> return null
                }
            return try {
                val now = System.currentTimeMillis()
                val cached = cache[item.id]
                // Failures are remembered briefly so a dead API doesn't cost 3s per visit
                if (cached != null && (cached.value != null || now - cached.at < FAILURE_TTL_MS)) {
                    return cached.value
                }
                // One request per item in flight; concurrent callers share it and nothing else waits
                var created: Deferred<JellytipExtras?>? = null
                val deferred =
                    inFlight.computeIfAbsent(item.id) {
                        scope
                            .async(start = CoroutineStart.LAZY) {
                                val result = withTimeoutOrNull(TIMEOUT_MS) { fetch(item, type) }
                                cache[item.id] = Entry(result, System.currentTimeMillis())
                                result
                            }.also { created = it }
                    }
                if (deferred === created) {
                    deferred.invokeOnCompletion { inFlight.remove(item.id, deferred) }
                    deferred.start()
                }
                deferred.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Jellytip extras failed")
                null
            }
        }

        private suspend fun fetch(
            item: BaseItem,
            type: String,
        ): JellytipExtras? =
            withContext(WholphinDispatchers.IO) {
                try {
                    val prefs = preferences.data.first()
                    val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl)
                    if (base.isBlank()) return@withContext null
                    val providerIds = item.data.providerIds.orEmpty()
                    val url =
                        "$base/v1/items/${item.id}/extras".toHttpUrlOrNull()?.newBuilder()?.apply {
                            addQueryParameter("tmdb", providerIds.entries.firstOrNull { it.key.equals("Tmdb", true) }?.value.orEmpty())
                            addQueryParameter("imdb", providerIds.entries.firstOrNull { it.key.equals("Imdb", true) }?.value.orEmpty())
                            addQueryParameter("type", type)
                        }?.build() ?: return@withContext null
                    val request =
                        Request
                            .Builder()
                            .url(url)
                            .apply {
                                if (prefs.jellytipApiToken.isNotBlank()) {
                                    header("X-Jellytip-Token", prefs.jellytipApiToken)
                                } else {
                                    // No manual token: authenticate with the current Jellyfin session
                                    api.accessToken?.takeIf { it.isNotBlank() }?.let {
                                        header("Authorization", "MediaBrowser Token=\"$it\"")
                                    }
                                }
                            }.build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            Timber.w("Jellytip API returned %s", response.code)
                            return@withContext null
                        }
                        response.body.string().let { JellytipExtras.parse(it) }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Jellytip API unavailable")
                    null
                }
            }

        init {
            shared = this
        }

        private val infoCache = BoundedCache<UUID, JellytipBackdropInfo>(MAX_CACHED)
        private val backdropFailedAt = BoundedCache<UUID, Long>(MAX_CACHED)
        private val episodeUsable = BoundedCache<UUID, Boolean>(MAX_CACHED)
        private val episodeArtFailedAt = BoundedCache<UUID, Long>(MAX_CACHED)
        private val episodeParentsLoaded = BoundedCache<UUID, Boolean>(MAX_CACHED)

        /** Cached companion answer for [itemId], or null if not fetched (yet) / unreachable. */
        fun peekInfo(itemId: UUID): JellytipBackdropInfo? = infoCache[itemId]

        /** Cached companion `heroIndex` for [itemId], or null if unknown. */
        fun peekHeroIndex(itemId: UUID): Int? = infoCache[itemId]?.heroIndex ?: heroHints[itemId]

        /** heroIndex values that arrived inline (home specials), so focusing those items needs no `/backdrops` call. */
        private val heroHints = BoundedCache<UUID, Int>(MAX_CACHED)

        fun hintHeroIndex(
            itemId: UUID,
            index: Int,
        ) {
            heroHints[itemId] = index
        }

        /** Absolute URL for a companion path such as `v1/closet/x.mp4` (absolute URLs pass through). */
        suspend fun resolveUrl(pathOrUrl: String): String? {
            if (pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://")) return pathOrUrl
            val prefs = preferences.data.first()
            val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl).trimEnd('/')
            if (base.isBlank()) return null
            return "$base/${pathOrUrl.trimStart('/')}"
        }

        /** Cached companion `detailsIndex` for [itemId], or null if unknown. */
        fun peekDetailsIndex(itemId: UUID): Int? = infoCache[itemId]?.detailsIndex

        /** Companion `heroIndex` (a backdrop that does not look like the item's card art); one request shared with [bestBackdropIndex]. */
        suspend fun heroBackdropIndex(itemId: UUID): Int? = backdropInfo(itemId)?.heroIndex ?: heroHints[itemId]

        /** Cached photo-ranked backdrop index for [itemId], or null if unknown / animation / no ranking. */
        fun peekBestBackdropIndex(itemId: UUID): Int? = infoCache[itemId]?.best?.takeIf { it >= 0 }

        /** True unless the companion scored the item's Thumb (titled art) as poor; unknown counts as good. */
        fun isThumbGood(itemId: UUID): Boolean = infoCache[itemId]?.thumbGood ?: true

        /** True unless the companion marked the episode's Primary still unusable (black, blurry, not a photo); unknown counts as usable. */
        fun isEpisodeStillUsable(episodeId: UUID): Boolean = episodeUsable[episodeId] ?: true

        /** Fetch (once per series/season) the usable flags of its episode stills so [isEpisodeStillUsable] can answer. */
        suspend fun loadEpisodeArt(parentId: UUID) {
            val failedAt = episodeArtFailedAt[parentId]
            if (failedAt != null && System.currentTimeMillis() - failedAt < FAILURE_TTL_MS) return
            if (!episodeParentsLoaded.add(parentId, true)) return
            val body = getJson("/v1/items/$parentId/episodes-art")
            if (body == null) {
                episodeParentsLoaded.remove(parentId)
                episodeArtFailedAt[parentId] = System.currentTimeMillis()
                return
            }
            try {
                val arr = org.json.JSONArray(body)
                for (i in 0 until arr.length()) {
                    try {
                        val o = arr.getJSONObject(i)
                        val id = parseUuid(o.optString("episodeId")) ?: continue
                        episodeUsable[id] = o.optBoolean("usable", true)
                    } catch (e: Exception) {
                        Timber.w(e, "episodes-art entry %d skipped", i)
                    }
                }
            } catch (e: Exception) {
                Timber.w(e, "episodes-art parse failed")
                episodeParentsLoaded.remove(parentId)
                episodeArtFailedAt[parentId] = System.currentTimeMillis()
            }
        }

        private fun parseUuid(raw: String): UUID? =
            try {
                UUID.fromString(raw.replaceFirst(Regex("(\\p{XDigit}{8})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{4})(\\p{XDigit}{12})"), "$1-$2-$3-$4-$5"))
            } catch (e: Exception) {
                null
            }

        /**
         * Index of the best real-photography backdrop (companion `/backdrops`), cached per item.
         * Null when unconfigured, failing, `animation` is true or `backdrops` is null; callers keep index 0.
         */
        suspend fun bestBackdropIndex(itemId: UUID): Int? = backdropInfo(itemId)?.best?.takeIf { it >= 0 }

        /** Companion `/backdrops` answer for [itemId] (cached; failures are retried after a minute). */
        suspend fun backdropInfo(itemId: UUID): JellytipBackdropInfo? {
            infoCache[itemId]?.let { return it }
            val failed = backdropFailedAt[itemId]
            if (failed != null && System.currentTimeMillis() - failed < FAILURE_TTL_MS) return null
            return withContext(WholphinDispatchers.IO) {
                try {
                    val prefs = preferences.data.first()
                    val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl)
                    if (base.isBlank()) return@withContext null
                    val request =
                        Request
                            .Builder()
                            .url("$base/v1/items/$itemId/backdrops")
                            .apply {
                                if (prefs.jellytipApiToken.isNotBlank()) {
                                    header("X-Jellytip-Token", prefs.jellytipApiToken)
                                } else {
                                    api.accessToken?.takeIf { it.isNotBlank() }?.let {
                                        header("Authorization", "MediaBrowser Token=\"$it\"")
                                    }
                                }
                            }.build()
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            backdropFailedAt[itemId] = System.currentTimeMillis()
                            return@withContext null
                        }
                        val info = JellytipBackdropInfo.parse(response.body.string())
                        infoCache[itemId] = info
                        com.github.damontecres.wholphin.jellytip.cards.JellytipThumbTitles.set(itemId, info.thumbTitled)
                        JellytipLogoTint.setStyle(itemId, info.logoStyle)
                        info.tech?.let { com.github.damontecres.wholphin.jellytip.cards.JellytipTech.set(itemId, it) }
                        info
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Jellytip backdrops unavailable")
                    backdropFailedAt[itemId] = System.currentTimeMillis()
                    null
                }
            }
        }

        /**
         * GET a companion API path (e.g. `/v1/home/carousels`) and return the body, or null on any failure.
         * Same auth as [getExtras]: the manual token if set, else the current Jellyfin session.
         */
        suspend fun getJson(
            path: String,
            timeoutMs: Long = TIMEOUT_MS,
            /** Also send the Jellyfin session token with a manual token, so per-user routes know who is asking. */
            asUser: Boolean = false,
        ): String? =
            withContext(WholphinDispatchers.IO) {
                try {
                    val prefs = preferences.data.first()
                    val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl)
                    val request =
                        Request
                            .Builder()
                            .url("$base$path".toHttpUrlOrNull() ?: return@withContext null)
                            .apply {
                                if (prefs.jellytipApiToken.isNotBlank()) {
                                    header("X-Jellytip-Token", prefs.jellytipApiToken)
                                }
                                if (prefs.jellytipApiToken.isBlank() || asUser) {
                                    api.accessToken?.takeIf { it.isNotBlank() }?.let {
                                        header("Authorization", "MediaBrowser Token=\"$it\"")
                                    }
                                }
                            }.build()
                    client.newBuilder().callTimeout(timeoutMs, TimeUnit.MILLISECONDS).build().newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            Timber.w("Jellytip API %s returned %s", path, response.code)
                            return@withContext null
                        }
                        response.body.string()
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Jellytip API %s unavailable", path)
                    null
                }
            }

        private val reviewsCache = BoundedCache<UUID, Pair<Long, JellytipReviews?>>(MAX_CACHED)
        private val quoteCache = BoundedCache<UUID, Pair<Long, JellytipQuote?>>(MAX_CACHED)

        /** Companion `/reviews` for a movie or series (Ricki's own first). Null on failure; cached 30 min, failures 1 min. */
        suspend fun getReviews(item: BaseItem): JellytipReviews? {
            if (item.type != BaseItemKind.MOVIE && item.type != BaseItemKind.SERIES) return null
            reviewsCache[item.id]?.let { (at, value) ->
                val ttl = if (value != null) REVIEWS_TTL_MS else FAILURE_TTL_MS
                if (System.currentTimeMillis() - at < ttl) return value
            }
            val value =
                getJson("/v1/items/${item.id}/reviews")?.let {
                    try {
                        JellytipReviews.parse(it)
                    } catch (e: Exception) {
                        Timber.w(e, "Jellytip reviews parse failed")
                        null
                    }
                }
            reviewsCache[item.id] = System.currentTimeMillis() to value
            return value
        }

        /** Short pull-quote for the home hero (Letterboxd only, never a TMDB lookup). Null when there is none. */
        suspend fun getQuote(item: BaseItem): JellytipQuote? {
            if (item.type != BaseItemKind.MOVIE && item.type != BaseItemKind.SERIES) return null
            reviewsCache[item.id]?.let { (at, value) ->
                if (value != null && System.currentTimeMillis() - at < REVIEWS_TTL_MS) return value.quote
            }
            quoteCache[item.id]?.let { (at, value) ->
                if (System.currentTimeMillis() - at < REVIEWS_TTL_MS) return value
            }
            val body = getJson("/v1/items/${item.id}/reviews?fields=quote") ?: return null // not cached: retried next time
            val value =
                try {
                    JSONObject(body).optJSONObject("quote")?.let { JellytipQuote.parse(it) }
                } catch (e: Exception) {
                    null
                }
            quoteCache[item.id] = System.currentTimeMillis() to value
            return value
        }

        private val introRefreshStarted = java.util.concurrent.atomic.AtomicBoolean(false)
        private val introRefreshScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
        private val introRefreshScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + WholphinDispatchers.IO)

        /** Schedule [refreshIntro] on an app-lived background scope so leaving Home early does not cancel tomorrow's cache update. */
        fun scheduleRefreshIntro(
            dir: File,
            delayMs: Long = 15_000L,
        ) {
            if (!introRefreshScheduled.compareAndSet(false, true)) return
            introRefreshScope.launch {
                kotlinx.coroutines.delay(delayMs)
                refreshIntro(dir)
            }
        }

        /**
         * Background, once per process: fetch the newest cold-start intro (~6 MB) into [dir] for the NEXT launch.
         * Skips the download when the cached version is current; replaces the old file only after a complete download.
         * Fails soft; a failure just means the next launch plays the cached (or fallback) intro.
         */
        suspend fun refreshIntro(dir: File) {
            if (!introRefreshStarted.compareAndSet(false, true)) return
            withContext(WholphinDispatchers.IO) {
                try {
                    val metaJson = getJson("/v1/intro", 10_000)
                    if (metaJson == null) android.util.Log.i("JellytipIntro", "refresh: /v1/intro unavailable (see Jellytip API warning)")
                    val meta = JSONObject(metaJson ?: return@withContext)
                    val version = meta.optString("version").ifBlank { return@withContext }
                    val versionFile = File(dir, "intro.version")
                    val video = File(dir, "intro.mp4")
                    if (video.isFile && versionFile.takeIf { it.isFile }?.readText() == version) {
                        android.util.Log.i("JellytipIntro", "refresh: version $version already cached")
                        return@withContext
                    }
                    android.util.Log.i("JellytipIntro", "refresh: downloading version $version")
                    dir.mkdirs()
                    val prefs = preferences.data.first()
                    val base = prefs.jellytipApiUrl.ifBlank { JellytipPreferences.DEFAULT_API_URL }.trimEnd('/')
                    val url = "$base/${meta.optString("url", "v1/intro.mp4").trimStart('/')}".toHttpUrlOrNull() ?: return@withContext
                    val request =
                        Request
                            .Builder()
                            .url(url)
                            .apply {
                                if (prefs.jellytipApiToken.isNotBlank()) {
                                    header("X-Jellytip-Token", prefs.jellytipApiToken)
                                } else {
                                    api.accessToken?.takeIf { it.isNotBlank() }?.let {
                                        header("Authorization", "MediaBrowser Token=\"$it\"")
                                    }
                                }
                            }.build()
                    val tmp = File(dir, "intro.mp4.part")
                    client.newBuilder().callTimeout(120, TimeUnit.SECONDS).build().newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            android.util.Log.i("JellytipIntro", "refresh: download failed HTTP ${response.code} from $url")
                            return@withContext
                        }
                        response.body.byteStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    }
                    if (tmp.length() < 100_000 || !tmp.renameTo(video)) {
                        android.util.Log.i("JellytipIntro", "refresh: bad download (${tmp.length()} bytes)")
                        tmp.delete()
                        return@withContext
                    }
                    versionFile.writeText(version)
                    android.util.Log.i("JellytipIntro", "refresh: ok version $version, ${video.length()} bytes")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    introRefreshStarted.set(false)
                    throw e
                } catch (e: Exception) {
                    android.util.Log.i("JellytipIntro", "refresh: failed ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        }

        // The server builds its Plex history index on the first call, which can exceed the 3 s used elsewhere
        private val audienceClient by lazy { baseClient.newBuilder().callTimeout(20, TimeUnit.SECONDS).build() }
        private val audienceCache = BoundedCache<UUID, Pair<Long, JellytipAudience>>(MAX_CACHED)

        /**
         * Admin-only: who requested / watched [item]. Always authenticates with the Jellyfin session (the shared
         * app token is refused by the server). Null for non-admins, other item kinds, or any failure. Cached 10 min.
         */
        suspend fun getAudience(item: BaseItem): JellytipAudience? {
            if (!JellytipAdmin.isAdmin) return null
            if (item.type !in AUDIENCE_KINDS) return null
            audienceCache[item.id]?.let { (at, value) -> if (System.currentTimeMillis() - at < AUDIENCE_TTL_MS) return value }
            val token = api.accessToken?.takeIf { it.isNotBlank() } ?: return null
            return withContext(WholphinDispatchers.IO) {
                try {
                    val prefs = preferences.data.first()
                    val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl)
                    val request =
                        Request
                            .Builder()
                            .url("$base/v1/items/${item.id}/audience".toHttpUrlOrNull() ?: return@withContext null)
                            .header("Authorization", "MediaBrowser Token=\"$token\"")
                            .build()
                    audienceClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            Timber.w("Jellytip audience returned %s", response.code)
                            return@withContext null
                        }
                        JellytipAudience.parse(response.body.string()).also {
                            audienceCache[item.id] = System.currentTimeMillis() to it
                        }
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Jellytip audience unavailable")
                    null
                }
            }
        }

        /** Admin-only: seedbox quota usage for the drawer meter. Null for non-admins or on any failure. */
        suspend fun getStorage(): JellytipStorage? {
            if (!JellytipAdmin.isAdmin) return null
            val token = api.accessToken?.takeIf { it.isNotBlank() } ?: return null
            return withContext(WholphinDispatchers.IO) {
                try {
                    val prefs = preferences.data.first()
                    val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl)
                    val request =
                        Request
                            .Builder()
                            .url("$base/v1/storage".toHttpUrlOrNull() ?: return@withContext null)
                            .header("Authorization", "MediaBrowser Token=\"$token\"")
                            .build()
                    audienceClient.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) {
                            Timber.w("Jellytip storage returned %s", response.code)
                            return@withContext null
                        }
                        val o = JSONObject(response.body.string())
                        JellytipStorage(o.getDouble("usedGb"), o.getDouble("quotaGb"), o.getDouble("freeGb"))
                    }
                } catch (e: Exception) {
                    Timber.w(e, "Jellytip storage unavailable")
                    null
                }
            }
        }

        /**
         * The person's server-side playback prefs (personalisation) written into this device's settings at sign-in, so
         * intro and trailer behaviour follow them across devices. Only changes what differs.
         */
        suspend fun applyPlaybackPrefs(
            intro: Boolean,
            trailerAutoplay: Boolean,
            trailerSound: Boolean,
        ) {
            preferences.updateData { current ->
                if (current.jellytipSplashDisabled == !intro &&
                    current.jellytipDisableTrailerAutoplay == !trailerAutoplay &&
                    current.jellytipTrailerSound == trailerSound
                ) {
                    current
                } else {
                    current.update {
                        jellytipSplashDisabled = !intro
                        jellytipDisableTrailerAutoplay = !trailerAutoplay
                        jellytipTrailerSound = trailerSound
                    }
                }
            }
        }

        private val deleteInfoCache = BoundedCache<UUID, Pair<Long, JellytipDeleteInfo>>(MAX_CACHED)

        /** Companion delete-info for a library title (what goes, size, whether the caller may delete). Null on failure or 404. */
        suspend fun deleteInfo(itemId: UUID): JellytipDeleteInfo? {
            deleteInfoCache[itemId]?.let { (at, v) -> if (System.currentTimeMillis() - at < DELETE_INFO_TTL_MS) return v }
            val (code, body) = userCall("v1/library/items/$itemId/delete-info") ?: return null
            // 404 = old server without the route: allow the legacy delete path, no size/what-goes info
            if (code == 404) return JellytipDeleteInfo(true, null, null, null, null, "legacy", null)
            if (code != 200) return null
            val info = runCatching { JellytipDeleteInfo.parse(body) }.getOrNull() ?: return null
            deleteInfoCache[itemId] = System.currentTimeMillis() to info
            return info
        }

        /** Companion library delete (Radarr/Sonarr aware). Unreachable gives an error result; [JellytipDeleteResult.unsupported] means an old server without the route (404). */
        suspend fun deleteLibraryItem(itemId: UUID): JellytipDeleteResult {
            val (code, body) = userCall("v1/library/items/$itemId/delete", "{}", timeoutMs = 60_000L)
                ?: return JellytipDeleteResult(false, "Couldn't reach the Jellytip server, try again")
            if (code == 404) return JellytipDeleteResult(false, null, unsupported = true)
            if (code == 422) return JellytipDeleteResult(false, "The server can't delete this kind of item.", unprocessable = true)
            val obj = runCatching { JSONObject(body) }.getOrNull()
            return when {
                code == 403 -> JellytipDeleteResult(false, "You are not allowed to delete this.")
                code in 200..299 && obj?.optBoolean("ok", false) == true -> JellytipDeleteResult(true, null)
                else -> JellytipDeleteResult(false, obj?.optString("error")?.takeIf { it.isNotBlank() } ?: "The server refused (HTTP $code).")
            }
        }

        /** The library item's resume position (ms); 0 when it has none; null when the GET FAILED (one GET, only on a tap). */
        suspend fun libraryResumeMsOrNull(id: UUID): Long? =
            try {
                api.userLibraryApi.getItem(id).content.userData?.playbackPositionTicks?.div(10_000) ?: 0L
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }

        /** [libraryResumeMsOrNull] with a failure read as 0. */
        suspend fun libraryResumeMs(id: UUID): Long = libraryResumeMsOrNull(id) ?: 0L

        /** Cache key part for per-person answers: the signed-in Jellyfin user (by token), "" when signed out. */
        fun currentUserKey(): String = api.accessToken?.hashCode()?.toString() ?: ""

        /** Current Jellyfin session token (used only to cancel an abandoned auto-match job on profile switch). */
        fun currentAccessToken(): String? = api.accessToken?.takeIf { it.isNotBlank() }

        /** The companion base URL (no trailing slash); stream links and image paths from IPTV answers are relative to it. */
        suspend fun companionBase(): String = JellytipPreferences.apiBase(preferences.data.first().jellytipApiUrl)

        /**
         * IPTV: GET (or POST when [body] is set) a companion path with the person's own Jellyfin token, which every
         * `/v1/iptv/...` route needs (the shared app token alone is refused). Returns (http code, body) for any answer,
         * so callers can read error codes (409 holders, 403 disabled); null when the server can't be reached.
         */
        suspend fun userCall(
            path: String,
            body: String? = null,
            timeoutMs: Long = 10_000L,
            /** PATCH / DELETE (personalisation); null = GET, or POST when [body] is set. */
            method: String? = null,
            headers: Map<String, String> = emptyMap(),
        ): Pair<Int, String>? =
            userCallInternal(path, body, timeoutMs, method, headers, expectedUserKey = null, explicitToken = null)

        /** Same as [userCall], but aborts right before building Authorization if the active user changed. */
        suspend fun userCallForUser(
            expectedUserKey: String,
            path: String,
            body: String? = null,
            timeoutMs: Long = 10_000L,
            method: String? = null,
            headers: Map<String, String> = emptyMap(),
        ): Pair<Int, String>? =
            userCallInternal(path, body, timeoutMs, method, headers, expectedUserKey = expectedUserKey, explicitToken = null)

        /** Same as [userCall], authenticating with an already-captured user token (profile-switch cancel only). */
        suspend fun userCallWithToken(
            token: String,
            path: String,
            body: String? = null,
            timeoutMs: Long = 10_000L,
            method: String? = null,
            headers: Map<String, String> = emptyMap(),
        ): Pair<Int, String>? =
            userCallInternal(path, body, timeoutMs, method, headers, expectedUserKey = null, explicitToken = token)

        private suspend fun userCallInternal(
            path: String,
            body: String?,
            timeoutMs: Long,
            method: String?,
            headers: Map<String, String>,
            expectedUserKey: String?,
            explicitToken: String?,
        ): Pair<Int, String>? =
            withContext(WholphinDispatchers.IO) {
                try {
                    if (expectedUserKey != null && currentUserKey() != expectedUserKey) {
                        return@withContext null
                    }
                    val prefs = preferences.data.first()
                    val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl)
                    val token =
                        if (explicitToken != null) {
                            explicitToken.takeIf { it.isNotBlank() } ?: return@withContext 401 to """{"code":"signed_out"}"""
                        } else {
                            val live = api.accessToken?.takeIf { it.isNotBlank() } ?: return@withContext 401 to """{"code":"signed_out"}"""
                            if (expectedUserKey != null && live.hashCode().toString() != expectedUserKey) {
                                return@withContext null
                            }
                            live
                        }
                    val request =
                        Request
                            .Builder()
                            .url("$base/${path.trimStart('/')}".toHttpUrlOrNull() ?: return@withContext null)
                            .header("Authorization", "MediaBrowser Token=\"$token\"")
                            .apply {
                                if (prefs.jellytipApiToken.isNotBlank()) header("X-Jellytip-Token", prefs.jellytipApiToken)
                                headers.forEach { (k, v) -> header(k, v) }
                                val rb = body?.toRequestBody("application/json".toMediaType())
                                when {
                                    method != null -> this.method(method, rb ?: if (method == "DELETE") null else "{}".toRequestBody("application/json".toMediaType()))
                                    rb != null -> post(rb)
                                }
                            }.build()
                    // Cancellable: a cancelled caller (stale typeahead) aborts the HTTP call instead of leaving it running
                    client
                        .newBuilder()
                        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        // The server may stay silent that long before its first byte (OkHttp's own limit is 10 s)
                        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        .build()
                        .newCall(request)
                        .awaitCancellable()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Jellytip IPTV %s unavailable", path)
                    null
                }
            }

        /**
         * POST a JSON body to a companion API path. Always carries the Jellyfin session token (the server names the
         * requester from it) in addition to the manual token if one is set. Returns (http code, body) or null if unreachable.
         */
        suspend fun postJson(
            path: String,
            body: String,
            /** Per-call timeout (chat search waits up to 12 s for its answer); the default is the usual short companion timeout. */
            timeoutMs: Long = TIMEOUT_MS,
        ): Pair<Int, String>? =
            withContext(WholphinDispatchers.IO) {
                try {
                    val prefs = preferences.data.first()
                    val base = JellytipPreferences.apiBase(prefs.jellytipApiUrl)
                    val request =
                        Request
                            .Builder()
                            .url("$base$path".toHttpUrlOrNull() ?: return@withContext null)
                            .post(body.toRequestBody("application/json".toMediaType()))
                            .apply {
                                if (prefs.jellytipApiToken.isNotBlank()) header("X-Jellytip-Token", prefs.jellytipApiToken)
                                api.accessToken?.takeIf { it.isNotBlank() }?.let {
                                    header("Authorization", "MediaBrowser Token=\"$it\"")
                                }
                            }.build()
                    client
                        .newBuilder()
                        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        // The server may stay silent that long before its first byte (OkHttp's own limit is 10 s)
                        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                        .build()
                        .newCall(request)
                        .execute()
                        .use { it.code to it.body.string() }
                } catch (e: Exception) {
                    Timber.w(e, "Jellytip API %s unavailable", path)
                    null
                }
            }

        companion object {
            /** Set when Hilt builds the singleton, so composables can reach it without plumbing. */
            @Volatile
            var shared: JellytipApi? = null
                private set

            private const val MAX_CACHED = 500
            private const val TIMEOUT_MS = 3_000L
            private const val FAILURE_TTL_MS = 60_000L
            private const val DELETE_INFO_TTL_MS = 60_000L
            private const val AUDIENCE_TTL_MS = 10 * 60_000L
            private const val REVIEWS_TTL_MS = 30 * 60_000L
            private val AUDIENCE_KINDS = setOf(BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.SEASON, BaseItemKind.EPISODE)
        }
    }

/** Where the subject sits in an image (0..1); [face] = from a face detector, else saliency. */
/** Seedbox quota in GB (the real limit; the Get-it block kicks in below 30 GB free). */
data class JellytipStorage(
    val usedGb: Double,
    val quotaGb: Double,
    val freeGb: Double,
) {
    val low: Boolean get() = freeGb < LOW_GB
    val fractionUsed: Float get() = if (quotaGb > 0) (usedGb / quotaGb).toFloat().coerceIn(0f, 1f) else 0f

    fun label(): String = "${fmt(freeGb)} free of ${fmt(quotaGb)}"

    private fun fmt(gb: Double) = if (gb >= 1000) String.format("%.1f TB", gb / 1000) else "${gb.toInt()} GB"

    companion object {
        const val LOW_GB = 30.0
    }
}

data class JellytipFocal(
    val x: Float,
    val y: Float,
    val face: Boolean,
    /** Top of the highest face incl. hair room (0-1 of image height), the line that must stay visible; null = no face. */
    val headTop: Float? = null,
)

/** Companion `/v1/items/{id}/backdrops` answer. [best] = photo-ranked index (-1: none/animation). */
data class JellytipBackdropInfo(
    val best: Int,
    val heroIndex: Int?,
    val detailsIndex: Int?,
    val thumbGood: Boolean,
    val focal: Map<Int, JellytipFocal>,
    /** Image tag the companion scored at each backdrop index; used to re-find the image when the item's set changed. */
    val tags: Map<Int, String> = emptyMap(),
    /** Whether the Thumb has title text baked in: false = textless (the tile overlays the title), null = unknown/no Thumb. */
    val thumbTitled: Boolean? = null,
    /** "white" | "mono" | "original" (null = not answered): see [JellytipLogoTint]. */
    val logoStyle: String? = null,
    /** Premium formats (`tech`), null = not sent: see [com.github.damontecres.wholphin.jellytip.cards.JellytipTech]. */
    val tech: List<String>? = null,
    /** Where this title's trailer starts when it plays by itself (`trailerStartMs`); null = not known. */
    val trailerStartMs: Long? = null,
    /** Where that trailer's end cards begin (`trailerEndMs`); null = plays to the end. */
    val trailerEndMs: Long? = null,
) {
    companion object {
        fun parse(json: String): JellytipBackdropInfo {
            val root = JSONObject(json)
            val arr = root.optJSONArray("backdrops")
            val best =
                if (root.optBoolean("animation", false) || arr == null || arr.length() == 0) {
                    -1
                } else {
                    arr.optJSONObject(0)?.optInt("index", -1) ?: -1
                }
            val focal = mutableMapOf<Int, JellytipFocal>()
            val tags = mutableMapOf<Int, String>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    o.optString("tag").takeIf { it.isNotBlank() && it != "null" }?.let { tags[o.optInt("index", i)] = it }
                    if (o.isNull("focalX") || o.isNull("focalY")) continue
                    focal[o.optInt("index", i)] =
                        JellytipFocal(
                            o.optDouble("focalX").toFloat(),
                            o.optDouble("focalY").toFloat(),
                            o.optBoolean("face", false),
                            if (!o.has("headTop") || o.isNull("headTop")) null else o.optDouble("headTop").toFloat().takeIf { !it.isNaN() }?.coerceIn(0f, 1f),
                        )
                }
            }
            fun idx(key: String) = if (root.isNull(key)) null else root.optInt(key, -1).takeIf { it >= 0 }
            val thumb = root.optJSONObject("thumb")
            val thumbTitled = if (!root.has("thumbTitled") || root.isNull("thumbTitled")) null else root.optBoolean("thumbTitled")
            return JellytipBackdropInfo(
                best,
                idx("heroIndex"),
                idx("detailsIndex"),
                thumb?.optBoolean("good", true) ?: true,
                focal,
                tags,
                thumbTitled,
                root.optString("logoStyle").takeIf { it.isNotBlank() && !root.isNull("logoStyle") },
                root.optJSONArray("tech")?.let { a -> (0 until a.length()).map { a.optString(it) } },
                if (root.isNull("trailerStartMs")) null else root.optLong("trailerStartMs", -1L).takeIf { it >= 0L },
                if (root.isNull("trailerEndMs")) null else root.optLong("trailerEndMs", -1L).takeIf { it > 0L },
            )
        }
    }
}

/** Small thread-safe LRU map so per-item caches cannot grow without bound over a long session. */
internal class BoundedCache<K : Any, V : Any>(
    private val max: Int,
) {
    private val map =
        object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > max
        }

    @Synchronized
    operator fun get(key: K): V? = map[key]

    @Synchronized
    operator fun set(
        key: K,
        value: V,
    ) {
        map[key] = value
    }

    @Synchronized
    fun remove(key: K) {
        map.remove(key)
    }

    /** True if [key] was not present (and is now stored with [marker]). */
    @Synchronized
    fun add(
        key: K,
        marker: V,
    ): Boolean = map.put(key, marker) == null
}

/** Runs the call on OkHttp's dispatcher and cancels it when the coroutine is cancelled -> (http code, body). */
private suspend fun okhttp3.Call.awaitCancellable(): Pair<Int, String> =
    kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { runCatching { cancel() } }
        enqueue(
            object : okhttp3.Callback {
                override fun onFailure(
                    call: okhttp3.Call,
                    e: java.io.IOException,
                ) {
                    if (cont.isActive) cont.resumeWith(Result.failure(e))
                }

                override fun onResponse(
                    call: okhttp3.Call,
                    response: okhttp3.Response,
                ) {
                    val r = runCatching { response.use { it.code to it.body.string() } }
                    if (cont.isActive) cont.resumeWith(r)
                }
            },
        )
    }
