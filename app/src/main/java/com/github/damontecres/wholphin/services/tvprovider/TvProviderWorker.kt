package com.github.damontecres.wholphin.services.tvprovider

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import androidx.hilt.work.HiltWorker
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.Channels
import androidx.tvprovider.media.tv.TvContractCompat.WatchNextPrograms
import androidx.tvprovider.media.tv.WatchNextProgram
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.github.damontecres.wholphin.MainActivity
import com.github.damontecres.wholphin.R
import com.github.damontecres.wholphin.data.RestoredSession
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.preferences.AppPreference
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.IntentService
import com.github.damontecres.wholphin.services.LatestNextUpService
import com.github.damontecres.wholphin.ui.SlimItemFields
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.firstOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.request.GetLatestMediaRequest
import org.jellyfin.sdk.model.extensions.ticks
import org.jellyfin.sdk.model.serializer.toUUIDOrNull
import timber.log.Timber
import java.time.ZoneId
import java.util.Date
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

/**
 * Updates the Android OS resume watching row for a given Jellyfin user
 *
 * @see TvProviderSchedulerService
 */
@HiltWorker
class TvProviderWorker
    @AssistedInject
    constructor(
        @Assisted private val context: Context,
        @Assisted workerParams: WorkerParameters,
        private val serverRepository: ServerRepository,
        private val preferences: DataStore<AppPreferences>,
        private val api: ApiClient,
        private val latestNextUpService: LatestNextUpService,
        private val imageUrlService: ImageUrlService,
        private val iptvService: com.github.damontecres.wholphin.jellytip.iptv.JellytipIptvService,
    ) : CoroutineWorker(context, workerParams) {
        private var publishUser: String = ""

        override suspend fun doWork(): Result {
            Timber.d("Start")
            val serverId =
                inputData.getString(PARAM_SERVER_ID)?.toUUIDOrNull() ?: return Result.failure()
            val userId =
                inputData.getString(PARAM_USER_ID)?.toUUIDOrNull() ?: return Result.failure()

            if (api.baseUrl.isNullOrBlank() || api.accessToken.isNullOrBlank()) {
                // Not active
                val result = serverRepository.restoreLastSession()
                if (result !is RestoredSession.Success) {
                    Timber.w("No user found during run")
                    return Result.failure()
                }
            }
            // Jellytip: the launcher is seen by everyone at the TV. Only a signed-in adult publishes; a kids profile or nobody
            // clears every row now; unknown rules publish nothing and delete nothing (retry later)
            val me = serverRepository.current.value?.user?.id?.toString()
            if (me != userId.toString()) return Result.success() // work scheduled for a previous profile
            when (com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.gate(
                com.github.damontecres.wholphin.jellytip.kids.JellytipKids.rulesFlow.value,
                me,
                com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.isEnabled(context),
            )) {
                com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.Gate.Hold -> return Result.retry()
                com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.Gate.Clear -> {
                    com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.clearAll(context)
                    return Result.success()
                }
                com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.Gate.Publish -> {}
            }
            com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.migrateOnce(context)
            publishUser = userId.toString() // the profile this run is for (cards are stamped with it, not with whoever is current at write time)
            val generation = com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.generation
            // Before EVERY write: still an adult, still this profile, switch still on, and no clear since this run started
            val canWrite: () -> Boolean = {
                com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.mayWrite(
                    com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.gate(
                        com.github.damontecres.wholphin.jellytip.kids.JellytipKids.rulesFlow.value,
                        serverRepository.current.value?.user?.id?.toString(),
                        com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.isEnabled(context),
                    ),
                    serverRepository.current.value?.user?.id?.toString(),
                    userId.toString(),
                    generation,
                    com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.generation,
                )
            }
            // Set before each write that can land rows; the finally below takes them back out if a clear ran meanwhile
            var wrote = false
            try {
                val prefs = preferences.data.firstOrNull() ?: AppPreferences.getDefaultInstance()
                val potentialItemsToAdd =
                    getPotentialItems(
                        userId,
                        prefs.homePagePreferences.enableRewatchingNextUp,
                        prefs.homePagePreferences.maxDaysNextUp,
                    )
                val potentialItemsToAddIds = potentialItemsToAdd.map { it.id.toString() }

                Timber.v("potentialItemsToAddIds=%s", potentialItemsToAddIds)
                val currentItems = getCurrentTvChannelNextUp()
                val currentItemIds = currentItems.map { it.internalProviderId }

                // TODO Remove after v0.6.5 release
                // This cleans up movies that are using the poster image, see https://github.com/damontecres/Wholphin/issues/1425
                currentItems
                    .filter {
                        it.type == WatchNextPrograms.TYPE_MOVIE &&
                            it.posterArtUri
                                .toString()
                                .lowercase()
                                .contains("primary")
                    }.map { TvContractCompat.buildWatchNextProgramUri(it.id) }
                    .forEach {
                        context.contentResolver.delete(it, null, null)
                    }
                // End temporary clean up

                val toRemove =
                    currentItems.filterNot { it.internalProviderId in potentialItemsToAddIds }

                val userRemoved = currentItems.filterNot { it.isBrowsable }
                val userRemovedIds = userRemoved.map { it.internalProviderId }
                Timber.v("toRemove (%s)=%s", toRemove.size, toRemove.map { it.internalProviderId })
                val toAdd =
                    potentialItemsToAdd.filter { it.id.toString() !in currentItemIds && it.id.toString() !in userRemovedIds }
                Timber.v("toAdd (%s)=%s", toAdd.size, toAdd.map { it.id })

                // Remove existing items if they are no longer in the next up from server
                (toRemove + userRemoved)
                    .map { TvContractCompat.buildWatchNextProgramUri(it.id) }
                    .forEach {
                        context.contentResolver.delete(it, null, null)
                    }

                // Add new ones
                if (!canWrite()) return Result.success()
                wrote = true
                val addedCount =
                    context.contentResolver.bulkInsert(
                        WatchNextPrograms.CONTENT_URI,
                        toAdd
                            .map { convert(it).toContentValues() }
                            .toTypedArray(),
                    )
                Timber.v("Added %s", addedCount)

                if (!canWrite()) return Result.success()
                wrote = true
                addOtherChannels(userId, canWrite)
                if (!canWrite()) return Result.success()
                wrote = true
                addTonight(userId.toString())

                Timber.d("Completed successfully")
            } catch (_: ApiClientException) {
                return Result.retry()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // sign-out cancels this work: never swallowed (the finally still runs)
            } catch (_: Exception) {
                return Result.failure()
            } finally {
                // Every exit (early return, failure, cancellation): a clear that ran after a write took effect must not leave rows behind.
                // Does not suspend, so it also runs when cancelled.
                if (com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.mustClear(wrote, canWrite())) {
                    com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.clearAll(context)
                }
            }
            return Result.success()
        }

        private suspend fun getPotentialItems(
            userId: UUID,
            enableRewatching: Boolean,
            maxDaysNextUp: Int,
        ): List<BaseItem> {
            val resumeItems = latestNextUpService.getResume(userId, 10, true)
            val seriesIds = resumeItems.mapNotNull { it.data.seriesId }
            val nextUpItems =
                latestNextUpService
                    .getNextUp(userId, 10, enableRewatching, false, maxDaysNextUp)
                    .filter { it.data.seriesId != null && it.data.seriesId !in seriesIds }
            // Films and episodes of the library only (home videos / photos never go on the launcher)
            return latestNextUpService
                .buildCombined(resumeItems, nextUpItems)
                .filter { com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.allowedKind(it.type.serialName) }
        }

        private suspend fun getCurrentTvChannelNextUp(): List<WatchNextProgram> =
            context.contentResolver
                .query(
                    WatchNextPrograms.CONTENT_URI,
                    WatchNextProgram.PROJECTION,
                    null,
                    null,
                    null,
                )?.map(WatchNextProgram::fromCursor)
                .orEmpty()

        private fun convert(item: BaseItem): WatchNextProgram =
            WatchNextProgram
                .Builder()
                .apply {
                    val dto = item.data
                    setInternalProviderId(item.id.toString())

                    val type =
                        when (item.type) {
                            BaseItemKind.EPISODE -> WatchNextPrograms.TYPE_TV_EPISODE
                            BaseItemKind.MOVIE -> WatchNextPrograms.TYPE_MOVIE
                            else -> WatchNextPrograms.TYPE_CLIP
                        }
                    setType(type)

                    val resumePosition = dto.userData?.playbackPositionTicks?.ticks
                    if (resumePosition != null && resumePosition >= 2.minutes) {
                        // https://developer.android.com/training/tv/discovery/guidelines-app-developers#types-of-content
                        setWatchNextType(WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                        setLastPlaybackPositionMillis(resumePosition.inWholeMilliseconds.toInt())
                    } else {
                        setWatchNextType(WatchNextPrograms.WATCH_NEXT_TYPE_NEXT)
                    }
                    dto.runTimeTicks
                        ?.ticks
                        ?.inWholeMilliseconds
                        ?.toInt()
                        ?.let(::setDurationMillis)

                    setLastEngagementTimeUtcMillis(
                        dto.userData
                            ?.lastPlayedDate
                            ?.atZone(ZoneId.systemDefault())
                            ?.toEpochSecond()
                            ?: Date().time, // TODO
                    )

                    setTitle(item.title)
                    setDescription(dto.overview)
                    if (item.type == BaseItemKind.EPISODE) {
                        setEpisodeTitle(item.name)
                        dto.indexNumber?.let(::setEpisodeNumber)
                        dto.parentIndexNumber?.let(::setSeasonNumber)
                    }

                    setPosterArtAspectRatio(TvContractCompat.PreviewProgramColumns.ASPECT_RATIO_16_9)
                    val imageType =
                        when (item.type) {
                            BaseItemKind.EPISODE -> ImageType.THUMB
                            else -> if (ImageType.THUMB in item.data.imageTags.orEmpty()) ImageType.THUMB else ImageType.PRIMARY
                        }
                    setPosterArtUri(imageUrlService.getItemImageUrl(item, imageType)!!.toUri())

                    setIntent(
                        Intent(context, MainActivity::class.java)
                            .putExtra(IntentService.INTENT_ITEM_ID, item.id.toString())
                            .putExtra(IntentService.INTENT_ITEM_TYPE, item.type.serialName)
                            .putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER, publishUser)
                            .apply {
                                // A continue card resumes (library file: no provider); a next card opens the page
                                com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules
                                    .resumeMs(dto.userData?.playbackPositionTicks?.ticks?.inWholeMilliseconds)
                                    ?.let { putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_POSITION_MS, it) }
                                if (item.type == BaseItemKind.EPISODE) {
                                    putExtra(
                                        IntentService.INTENT_SERIES_ID,
                                        dto.seriesId?.toString(),
                                    )
                                    putExtra(
                                        IntentService.INTENT_SEASON_ID,
                                        dto.seasonId?.toString(),
                                    )
                                    dto.parentIndexNumber?.let {
                                        putExtra(
                                            IntentService.INTENT_SEASON_NUMBER,
                                            it,
                                        )
                                    }
                                    dto.indexNumber?.let {
                                        putExtra(
                                            IntentService.INTENT_EPISODE_NUMBER,
                                            it,
                                        )
                                    }
                                }
                            },
                    )
                }.build()

        private suspend fun addOtherChannels(
            userId: UUID,
            canWrite: () -> Boolean,
        ) {
            val preferences = preferences.data.firstOrNull()
            // Jellytip Home Movies: nothing from a home-videos library (by library, as Continue Watching does); a failed lookup throws,
            // so the row is left as it is rather than published unchecked
            val homeVideoIds = latestNextUpService.homeVideoLatestIds(userId)
            val maxItems = preferences?.homePagePreferences?.maxItemsPerRow ?: AppPreference.HomePageItems.defaultValue.toInt()
            val channelsPrefs = context.getSharedPreferences("channels", Context.MODE_PRIVATE)

            val latest =
                api.userLibraryApi
                    .getLatestMedia(
                        GetLatestMediaRequest(
                            fields = SlimItemFields,
                            includeItemTypes = listOf(BaseItemKind.MOVIE, BaseItemKind.EPISODE),
                            imageTypeLimit = 1,
                            parentId = null,
                            groupItems = true,
                            limit = maxItems + homeVideoIds.size,
                            isPlayed = null, // Server will handle user's preference
                        ),
                    ).content
                    .filterNot { it.id in homeVideoIds }
                    .take(maxItems)
                    .map { BaseItem(it, true) }

            var channelId = channelsPrefs.getString("latest", null)?.toUri()
            if (channelId == null) {
                Timber.d("channelId for latest is null")
                val channel =
                    Channel
                        .Builder()
                        .apply {
                            setDisplayName(context.getString(R.string.recently_added))
                            setType(Channels.TYPE_PREVIEW)
                            setAppLinkIntent(Intent(context, MainActivity::class.java))
                        }.build()
                channelId =
                    context.contentResolver.insert(
                        Channels.CONTENT_URI,
                        channel.toContentValues(),
                    )
                if (channelId != null) {
                    channelsPrefs.edit(true) {
                        putString("latest", channelId.toString())
                    }
                    TvContractCompat.requestChannelBrowsable(
                        context,
                        ContentUris.parseId(channelId),
                    )
                } else {
                    Timber.w("channelId was null")
                    throw IllegalStateException("channelId was null")
                }
            }
            val programs = latest.map { convert(channelId, it).toContentValues() }.toTypedArray()
            if (!canWrite()) return

            // Delete & replace: this channel's programs only (the Tonight channel keeps its card)
            context.contentResolver.delete(TvContractCompat.buildPreviewProgramsUriForChannel(ContentUris.parseId(channelId)), null, null)
            val count =
                context.contentResolver.bulkInsert(
                    TvContractCompat.PreviewPrograms.CONTENT_URI,
                    programs,
                )
            Timber.v("Inserted $count records")
        }

        private fun convert(
            channelId: Uri,
            item: BaseItem,
        ): PreviewProgram =
            PreviewProgram
                .Builder()
                .apply {
                    setChannelId(ContentUris.parseId(channelId))

                    val dto = item.data
                    setInternalProviderId(item.id.toString())

                    val type =
                        when (item.type) {
                            BaseItemKind.SERIES -> WatchNextPrograms.TYPE_TV_SERIES
                            BaseItemKind.SEASON -> WatchNextPrograms.TYPE_TV_SEASON
                            BaseItemKind.EPISODE -> WatchNextPrograms.TYPE_TV_EPISODE
                            BaseItemKind.MOVIE -> WatchNextPrograms.TYPE_MOVIE
                            else -> WatchNextPrograms.TYPE_CLIP
                        }
                    setType(type)

                    val resumePosition = dto.userData?.playbackPositionTicks?.ticks
                    if (resumePosition != null && resumePosition >= 2.minutes) {
                        // https://developer.android.com/training/tv/discovery/guidelines-app-developers#types-of-content
                        setLastPlaybackPositionMillis(resumePosition.inWholeMilliseconds.toInt())
                    }
                    dto.runTimeTicks
                        ?.ticks
                        ?.inWholeMilliseconds
                        ?.toInt()
                        ?.let(::setDurationMillis)

                    setTitle(item.title)
                    setDescription(dto.overview)
                    if (item.type == BaseItemKind.EPISODE) {
                        setEpisodeTitle(item.name)
                        dto.indexNumber?.let(::setEpisodeNumber)
                        dto.parentIndexNumber?.let(::setSeasonNumber)
                    }

                    setPosterArtAspectRatio(TvContractCompat.PreviewProgramColumns.ASPECT_RATIO_16_9)
                    setPosterArtUri(imageUrlService.getItemImageUrl(item, ImageType.THUMB)!!.toUri())

                    setIntent(
                        Intent(context, MainActivity::class.java)
                            .putExtra(IntentService.INTENT_ITEM_ID, item.id.toString())
                            .putExtra(IntentService.INTENT_ITEM_TYPE, item.type.serialName)
                            .putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER, publishUser)
                            .apply {
                                if (item.type == BaseItemKind.EPISODE) {
                                    putExtra(
                                        IntentService.INTENT_SERIES_ID,
                                        dto.seriesId?.toString(),
                                    )
                                    putExtra(
                                        IntentService.INTENT_SEASON_ID,
                                        dto.seasonId?.toString(),
                                    )
                                    dto.parentIndexNumber?.let {
                                        putExtra(
                                            IntentService.INTENT_SEASON_NUMBER,
                                            it,
                                        )
                                    }
                                    dto.indexNumber?.let {
                                        putExtra(
                                            IntentService.INTENT_EPISODE_NUMBER,
                                            it,
                                        )
                                    }
                                }
                            },
                    )
                }.build()

        /** The one Tonight card, from fixtures this process already fetched (no request made here); none = keep what is there. */
        private suspend fun addTonight(userId: String) {
            val now = System.currentTimeMillis() / 1000
            val list = iptvService.cachedFixtures(TONIGHT_MAX_AGE_MS)
            val games =
                list?.items?.map {
                    com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.Game(
                        fid = it.fid,
                        title = it.title,
                        league = it.league,
                        kickoffS = it.kickoff,
                        status = it.status,
                        favourite = it.favourite,
                        significance = it.significance,
                    )
                }
            val offset = java.util.TimeZone.getDefault().getOffset(now * 1000) / 1000
            val game = games?.let { com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRowRules.tonight(it, now, offset) }
            com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.updateTonight(context, game, now, userId, fixturesKnown = games != null)
        }

        companion object {
            private const val TONIGHT_MAX_AGE_MS = 12 * 3600_000L
            const val WORK_NAME = "com.github.damontecres.wholphin.services.tvprovider.TvProviderWorker"
            const val PARAM_USER_ID = "userId"
            const val PARAM_SERVER_ID = "serverId"
        }
    }

fun <T> Cursor.map(transform: (Cursor) -> T): List<T> =
    this.use {
        buildList {
            if (moveToFirst()) {
                do {
                    add(transform.invoke(this@map))
                } while (moveToNext())
            }
        }
    }
