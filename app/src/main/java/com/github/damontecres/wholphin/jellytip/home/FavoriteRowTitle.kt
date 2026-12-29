package com.github.damontecres.wholphin.jellytip.home

import androidx.annotation.StringRes
import com.github.damontecres.wholphin.R
import org.jellyfin.sdk.model.api.BaseItemKind

private val MY_LIST_KINDS =
    setOf(BaseItemKind.MOVIE, BaseItemKind.SERIES, BaseItemKind.SEASON, BaseItemKind.EPISODE, BaseItemKind.BOX_SET, BaseItemKind.VIDEO)

/** The title of a row of marked items: what is watched is in "My list"; people, music and channels are favorites. */
@StringRes
fun favoriteRowTitle(kind: BaseItemKind): Int = if (kind in MY_LIST_KINDS) R.string.jellytip_my_list_items else R.string.favorite_items_title
