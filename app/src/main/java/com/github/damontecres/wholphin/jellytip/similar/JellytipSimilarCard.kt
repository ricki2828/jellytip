package com.github.damontecres.wholphin.jellytip.similar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.jellytip.home.LocalJellytipHome
import com.github.damontecres.wholphin.ui.Cards
import com.github.damontecres.wholphin.ui.cards.BannerCard

/**
 * "More like this" from the library alone (the companion has no answer): Home's landscape tile, with the film's wide picture and
 * its name on it. It was a portrait card, which stood out from every other row and left a gap over the name when the picture was wide.
 */
@Composable
fun JellytipSimilarCard(
    item: BaseItem?,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalJellytipHome provides true) {
        BannerCard(
            name = item?.name,
            item = item,
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = modifier,
            played = item?.data?.userData?.played ?: false,
            favorite = item?.favorite ?: false,
            playPercent = item?.data?.userData?.playedPercentage ?: 0.0,
            cardHeight = Cards.heightEpisode,
        )
    }
}
