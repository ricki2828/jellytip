package com.github.damontecres.wholphin.jellytip.iptv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.cards.JellytipTitleOpen
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.JellytipHouseholdService
import com.github.damontecres.wholphin.jellytip.similar.JellytipSimilar
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.util.GetItemsRequestHandler
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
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
            /** The library was really asked: without [own] it has no copy. */
            val ownKnown: Boolean = false,
            val titles: List<HelpTitle> = emptyList(),
            val seen: HouseholdSeen? = null,
        )

        private val _state = MutableStateFlow(State())
        val state: StateFlow<State> = _state

        val me: String? get() = serverRepository.currentUser?.name?.let { Household.shownName(it) }
        val myId: String? get() = serverRepository.currentUser?.id?.toString()

        private var detail: IptvVodDetail? = null
        private var asks: List<UntilAnswered> = emptyList()

        /**
         * Asked while the stream still reconnects and again when it gives up: what could not be read the first time (the network
         * was down) is read then. [detail] is what the player page already loaded (null = not known).
         */
        fun load(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ) {
            if (detail != null || _state.value.target != target) this.detail = detail
            if (_state.value.target != target) {
                asks.forEach { it.cancel() }
                _state.value = State(target)
                asks = listOf(UntilAnswered(viewModelScope) { askOwn(target) }, UntilAnswered(viewModelScope) { askSimilar(target) })
            }
            asks.forEach { it.ask() }
        }

        private suspend fun askOwn(target: IptvTarget): Boolean {
            change(target) { it.copy(looking = true) }
            val found = quietly("library copy") { ownCopy(target, detail) }
            change(target) { it.copy(looking = false, own = found?.value, ownKnown = found != null) }
            return found != null
        }

        private suspend fun askSimilar(target: IptvTarget): Boolean {
            val found = quietly("similar") { similar(target, detail) } ?: return false
            change(target) { it.copy(titles = found.value) }
            if (found.value.any { it.film }) {
                // Longer than the call itself waits, so "no answer" is kept there and not asked again at once
                val seen = quietly("who has seen it", JellytipHouseholdService.TIMEOUT_MS + 1_000) { household.seen() }
                change(target) { it.copy(seen = seen) }
            }
            return true
        }

        private fun change(
            target: IptvTarget,
            f: (State) -> State,
        ) = _state.update { if (it.target == target) f(it) else it }

        private suspend fun <T : Any> quietly(
            what: String,
            timeoutMs: Long = TIMEOUT_MS,
            f: suspend () -> T?,
        ): T? =
            try {
                withTimeoutOrNull(timeoutMs) { f() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JellytipTrace.log("player", "stream help: $what failed ${e.javaClass.simpleName}")
                null
            }

        /** The copy, "has none" (an answer without a value), or null = not known. */
        private suspend fun ownCopy(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ): Answer<HelpCopy?>? {
            val asked = if (target.vodId != null) filmCopy(target.vodId, detail) else episodeCopy(target, detail)
            val id = (asked ?: return null).value ?: return Answer(null)
            // Asked for as this person: a title they may not see, or one that is gone, is no copy
            val item = items(listOf(id), COPY_FIELDS).firstOrNull()?.takeIf { it.data.locationType != LocationType.VIRTUAL } ?: return Answer(null)
            val tracks = item.data.mediaStreams.orEmpty()
            return Answer(HelpCopy(
                id = item.id,
                runtimeMs = lengthMs(item),
                placeMs = item.resumeMs,
                languages =
                    StreamHelp.languages(
                        tracks.filter { it.type == MediaStreamType.AUDIO }.map { it.language },
                        tracks.filter { it.type == MediaStreamType.SUBTITLE }.map { it.language },
                    ),
                art = images.getItemImageUrl(item, ImageType.BACKDROP, fillWidth = 1280),
            ))
        }

        private fun filmCopy(
            vodId: String,
            detail: IptvVodDetail?,
        ): Answer<UUID?>? {
            val id = detail?.let { JellytipTitleOpen.libraryIdOf(it.item.libraryId, it.item.sources) } ?: JellytipTitleOpen.libraryPageFor(vodId)?.itemId
            // Without a TMDB id nobody could match it: that is no "has none"
            return if (id == null && detail?.item?.tmdbId == null) null else Answer(id)
        }

        private suspend fun episodeCopy(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ): Answer<UUID?>? {
            val d = detail ?: return null
            val episode = target.episodeId ?: return null
            return NextEpisodeLoader.libraryCopy(api, serverRepository.currentUser?.id, d, episode)
        }

        private suspend fun similar(
            target: IptvTarget,
            detail: IptvVodDetail?,
        ): Answer<List<HelpTitle>>? {
            val film = target.vodId != null
            val path = JellytipSimilar.path(if (film) "movie" else "series", detail?.item?.tmdbId, iptvId = target.vodId ?: target.seriesId) ?: return null
            // Only titles of the library: another internet TV film could fail the same way
            val ids = (JellytipSimilar.row(path) ?: return null).itemIds.take(LOOK_AT)
            if (ids.isEmpty()) return Answer(emptyList())
            val titles =
                items(ids, listOf(ItemFields.GENRES, ItemFields.PROVIDER_IDS))
                .filter { !it.played && (it.type == BaseItemKind.MOVIE || it.type == BaseItemKind.SERIES) }
                .take(StreamHelp.MAX_TITLES)
                .map { it.asTitle() }
            return Answer(titles)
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
