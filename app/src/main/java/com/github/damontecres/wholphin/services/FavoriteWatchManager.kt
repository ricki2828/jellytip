package com.github.damontecres.wholphin.services

import com.github.damontecres.wholphin.data.model.BaseItem
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.playStateApi
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.model.api.UserItemDataDto
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles toggling media as favorited or watched
 */
@Singleton
class FavoriteWatchManager
    @Inject
    constructor(
        private val api: ApiClient,
        private val datePlayedService: DatePlayedService,
    ) {
        suspend fun setWatched(
            itemId: UUID,
            played: Boolean,
        ): UserItemDataDto {
            datePlayedService.invalidate(itemId)
            val who = com.github.damontecres.wholphin.jellytip.JellytipApi.shared?.currentUserKey()
            // Jellytip server rows holding this item reload their watched state on their next draw
            val result =
                if (played) {
                    api.playStateApi.markPlayedItem(itemId).content
                } else {
                    api.playStateApi.markUnplayedItem(itemId).content
                }
            // A journey's next answer can still have the old state for a minute
            who?.let { com.github.damontecres.wholphin.jellytip.journeys.JourneyMarks.note(it, itemId.toString(), played) }
            // After the server has it: the rows' reload (the bump) must see the new state
            com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService.markChanged(itemId)
            com.github.damontecres.wholphin.jellytip.home.HomeStaleSignal.bump()
            return result
        }

        suspend fun setFavorite(
            itemId: UUID,
            favorite: Boolean,
        ): UserItemDataDto {
            val result =
                if (favorite) {
                    api.userLibraryApi.markFavoriteItem(itemId).content
                } else {
                    api.userLibraryApi.unmarkFavoriteItem(itemId).content
                }
            // Jellytip server rows holding this item reload their heart (after the server has the change)
            com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService.markChanged(itemId)
            com.github.damontecres.wholphin.jellytip.home.HomeStaleSignal.bump()
            return result
        }

        suspend fun removeContinueWatching(item: BaseItem) {
        }
    }
