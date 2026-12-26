package com.github.damontecres.wholphin.jellytip.iptv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.JellytipHouseholdService
import com.github.damontecres.wholphin.jellytip.similar.JellytipSimilar
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.util.GetItemsRequestHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.LocationType
import org.jellyfin.sdk.model.api.MediaStreamType
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import java.util.UUID
import javax.inject.Inject

/** Finds what the failed-stream screen offers. Asks Jellyfin and the companion only: never opens a stream. */
@HiltViewModel
class JellytipStreamHelpModel
    @Inject
    constructor(
        private val api: ApiClient,
        private val images: ImageUrlService,
        private val serverRepository: ServerRepository,
        private val household: JellytipHouseholdService,
    ) : ViewModel() {
        data class State(
            val target: IptvTarget? = null,
            /** Still looking for the library's own copy. */
            val looking: Boolean = true,
            val own: HelpCopy? = null,
            val titles: List<HelpTitle> = emptyList(),
            val seen: HouseholdSeen? = null,
        )

        private val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state

        val me: String? get() = serverRepository.currentUser?.name
        val myId: String? get() = serverRepository.currentUser?.id?.toString()

        private var job: Job? = null

        /** Once per target; [detail] is what the player page already loaded (null = the provider did not send it). */
        fun load(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ) {
            if (_state.value.target == target) return
            _state.value = State(target)
            job?.cancel()
            job =
                viewModelScope.launch {
                    launch {
                        val own = quietly("library copy") { ownCopy(target, detail) }
                        change(target) { it.copy(looking = false, own = own) }
                    }
                    launch {
                        val titles = quietly("similar") { similar(target, detail) }.orEmpty()
                        change(target) { it.copy(titles = titles) }
                        if (titles.any { it.film }) {
                            val seen = quietly("who has seen it") { household.seen() }
                            change(target) { it.copy(seen = seen) }
                        }
                    }
                }
        }

        private fun change(
            target: IptvTarget,
            f: (State) -> State,
        ) = _state.update { if (it.target == target) f(it) else it }

        private suspend fun <T : Any> quietly(
            what: String,
            f: suspend () -> T?,
        ): T? =
            try {
                withTimeoutOrNull(TIMEOUT_MS) { f() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JellytipTrace.log("player", "stream help: $what failed ${e.javaClass.simpleName}")
                null
            }

        private suspend fun ownCopy(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ): HelpCopy? {
            val id = (if (target.vodId != null) filmCopy(target.vodId, detail) else episodeCopy(target, detail)) ?: return null
            // Asked for as this person: a title they may not see, or one that is gone, is no copy
            val item = items(listOf(id), COPY_FIELDS).firstOrNull()?.takeIf { it.data.locationType != LocationType.VIRTUAL } ?: return null
            val tracks = item.data.mediaStreams.orEmpty()
            return HelpCopy(
                id = item.id,
                runtimeMs = lengthMs(item),
                placeMs = item.resumeMs,
                languages =
                    StreamHelp.languages(
                        tracks.filter { it.type == MediaStreamType.AUDIO }.map { it.language },
                        tracks.filter { it.type == MediaStreamType.SUBTITLE }.map { it.language },
                    ),
                art = images.getItemImageUrl(item, ImageType.BACKDROP, fillWidth = 1280),
            )
        }

        private fun filmCopy(
            vodId: String,
            detail: IptvVodDetail?,
        ): UUID? = detail?.let { JellytipTitleOpen.libraryIdOf(it.item.libraryId, it.item.sources) } ?: JellytipTitleOpen.libraryPageFor(vodId)?.itemId

        private suspend fun episodeCopy(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ): UUID? {
            val d = detail ?: return null
            val episode = target.episodeId ?: return null
            return NextEpisodeLoader.libraryCopy(api, serverRepository.currentUser?.id, d, episode)
        }

        private suspend fun similar(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ): List<HelpTitle> {
            val film = target.vodId != null
            val path = JellytipSimilar.path(if (film) "movie" else "series", detail?.item?.tmdbId, iptvId = target.vodId ?: target.seriesId) ?: return emptyList()
            // Only titles of the library: another internet TV film could fail the same way
            val ids = JellytipSimilar.row(path)?.itemIds.orEmpty().take(LOOK_AT)
            if (ids.isEmpty()) return emptyList()
            return items(ids, listOf(ItemFields.GENRES, ItemFields.PROVIDER_IDS))
                .filter { !it.played && (it.type == BaseItemKind.MOVIE || it.type == BaseItemKind.SERIES) }
                .take(StreamHelp.MAX_TITLES)
                .map { it.asTitle() }
        }

        private fun BaseItem.asTitle(): HelpTitle =
            HelpTitle(
                id = id,
                title = name.orEmpty(),
                film = type == BaseItemKind.MOVIE,
                year = data.productionYear,
                runtimeMs = lengthMs(this),
                placeMs = resumeMs,
                genres = data.genres.orEmpty(),
                tmdbId =
                    data.providerIds
                        ?.entries
                        ?.firstOrNull { it.key.equals("Tmdb", true) }
                        ?.value
                        ?.toIntOrNull(),
                art = images.getItemImageUrl(this, ImageType.BACKDROP, fillWidth = 640),
            )

        private fun lengthMs(item: BaseItem): Long? = item.data.runTimeTicks?.let { it / 10_000L }?.takeIf { it > 0 }

        private suspend fun items(
            ids: List<UUID>,
            fields: List<ItemFields>,
        ): List<BaseItem> {
            val byId =
                GetItemsRequestHandler
                    .execute(api, GetItemsRequest(userId = serverRepository.currentUser?.id, ids = ids, fields = fields, enableUserData = true))
                    .content.items
                    .map { BaseItem(it, false) }
                    .associateBy { it.id }
            return ids.mapNotNull { byId[it] }
        }

        private companion object {
            const val TIMEOUT_MS = 10_000L
            const val LOOK_AT = 12
            val COPY_FIELDS = listOf(ItemFields.MEDIA_STREAMS)
        }
    }
