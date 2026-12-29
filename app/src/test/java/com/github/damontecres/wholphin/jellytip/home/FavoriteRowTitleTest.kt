package com.github.damontecres.wholphin.jellytip.home

import com.github.damontecres.wholphin.R
import org.jellyfin.sdk.model.api.BaseItemKind
import org.junit.Assert.assertEquals
import org.junit.Test

class FavoriteRowTitleTest {
    @Test
    fun filmsAndShowsAreInMyListPeopleMusicAndChannelsAreFavorites() {
        listOf(BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.EPISODE, BaseItemKind.BOX_SET)
            .forEach { assertEquals("$it", R.string.jellytip_my_list_items, favoriteRowTitle(it)) }
        listOf(BaseItemKind.PERSON, BaseItemKind.MUSIC_ARTIST, BaseItemKind.MUSIC_ALBUM, BaseItemKind.AUDIO, BaseItemKind.TV_CHANNEL)
            .forEach { assertEquals("$it", R.string.favorite_items_title, favoriteRowTitle(it)) }
    }
}
