package com.github.damontecres.wholphin.jellytip.person

import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import com.github.damontecres.wholphin.data.model.BaseItem
import com.github.damontecres.wholphin.data.model.DiscoverItem
import com.github.damontecres.wholphin.data.model.SeerrAvailability
import com.github.damontecres.wholphin.data.model.SeerrItemType
import com.github.damontecres.wholphin.jellytip.discover.RequestState
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import com.github.damontecres.wholphin.jellytip.search.SearchResult
import com.github.damontecres.wholphin.jellytip.search.SearchStage
import com.github.damontecres.wholphin.jellytip.search.focusedTag
import com.github.damontecres.wholphin.jellytip.search.press
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.ui.detail.PersonPageContent
import com.github.damontecres.wholphin.util.RowLoadingState
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ImageType
import org.junit.Assert.assertEquals
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.LocalDate
import java.util.UUID

/** A TV's own scrolling (the focused row comes to rest near the top), as on the device. */
internal fun beATv() = shadowOf(RuntimeEnvironment.getApplication().packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)

internal fun films(vararg names: String): RowLoadingState =
    RowLoadingState.Success(
        names.mapIndexed { i, n ->
            BaseItem(BaseItemDto(id = UUID(0, 100L + i), type = BaseItemKind.MOVIE, name = n, productionYear = 2020 - i, imageTags = mapOf(ImageType.PRIMARY to "made-up-$i")))
        },
    )

/** Cards of the page's own Discover row (only with a Seerr server). */
internal fun discovered(vararg names: String): List<DiscoverItem> =
    names.mapIndexed { i, n ->
        DiscoverItem(
            id = 500 + i,
            type = SeerrItemType.MOVIE,
            title = n,
            subtitle = null,
            overview = null,
            availability = SeerrAvailability.UNKNOWN,
            releaseDate = null,
            posterUrl = "made-up-discover-$i",
            backDropUrl = null,
            logoUrl = null,
            jellyfinItemId = null,
        )
    }

/** The person page as it is drawn, for an invented person. */
@Composable
internal fun PersonStage(
    credits: PersonCredits,
    movies: RowLoadingState = films("Glass Harbour", "Nine Lanterns", "The Orchard"),
    requests: Map<String, RequestState> = emptyMap(),
    onOpenIptv: (IptvVodItem) -> Unit = {},
    onOpenMissing: (SearchResult) -> Unit = {},
    discovered: List<DiscoverItem> = emptyList(),
) = SearchStage {
    PersonPageContent(
        preferences = UserPreferences(AppPreferences.getDefaultInstance(), null),
        name = "Ana Storm",
        personId = UUID(0, 1),
        overview = "Ana Storm is an actor and director. This person is made up.",
        imageUrl = "made-up-portrait",
        birthdate = LocalDate.of(1975, 3, 22),
        deathdate = LocalDate.of(2020, 3, 23),
        birthPlace = "Port Haven",
        favorite = false,
        movies = movies,
        series = RowLoadingState.Success(emptyList()),
        episodes = RowLoadingState.Success(emptyList()),
        discovered = discovered,
        onClickItem = { _, _ -> },
        overviewOnClick = {},
        favoriteOnClick = {},
        onClickDiscover = { _, _ -> },
        onClickViewMoreDiscover = {},
        enableViewMoreDiscover = false,
        credits = credits,
        requests = requests,
        onOpenIptv = onOpenIptv,
        onOpenMissing = onOpenMissing,
    )
}

/** Down until [tag] has the focus; the header has more than one stop. */
internal fun ComposeContentTestRule.downTo(tag: String) {
    var n = 0
    while (focusedTag() != tag && n++ < 10) press(Key.DirectionDown)
    assertEquals(tag, focusedTag())
}
