package com.github.damontecres.wholphin.jellytip.journeys

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.home.HeroAction
import com.github.damontecres.wholphin.jellytip.home.JellytipHomeTokens
import com.github.damontecres.wholphin.jellytip.home.JellytipPalette
import com.github.damontecres.wholphin.jellytip.kit.JtIcons
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.theme.JellytipFontFamily
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/*
 * The active journey as one slide of the Home hero carousel (Journeys v1, Ricki's B2): the film's backdrop, "<JOURNEY> · STEP n OF m",
 * tonight's film, ▶ Play (one OK from Home plays it) and See the path. Only while it has a playable step tonight.
 */

/** Home: the active journey of whoever is signed in, refreshed each time Home shows; null = no slide. */
@Composable
fun rememberJellytipJourneySlide(service: JellytipJourneysV1Service): JvSummary? {
    LaunchedEffect(Unit) { service.refreshActive() }
    val active by service.active.collectAsState()
    val user = JellytipApi.shared?.currentUserKey() ?: return null
    val base = active?.takeIf { it.first == user }?.second
    // His order (set on the journey page): tonight's title and chapter follow it; that needs the steps, fetched only when an order
    // exists. The last result is kept (per person and journey, across Home visits) while it refetches, and when a refetch fails, so
    // the slide never flips back to the server's tonight and its title never disagrees with what Play plays.
    var mine by remember(user, base?.id) { mutableStateOf(base?.let { JourneySlideCache[user, it.id] }) }
    LaunchedEffect(base) {
        val s = base ?: return@LaunchedEffect
        mine = JourneySlideCache.refresh(user, s, service.orders.read(s.id)) { (service.journey(s.id) as? JvLoad.Ok)?.value }
    }
    return (mine?.takeIf { it.id == base?.id } ?: base)?.takeIf { it.nowIndex != null && it.nowTitle != null }
}

/**
 * The Home slide in his order, last computed, per person and journey: kept while a refetch runs or fails (title and Play never
 * disagree), dropped when the order is reset or rewritten ([JourneyOrderPrefs.write]) so a reorder never shows the old tonight.
 */
internal object JourneySlideCache {
    private val map = java.util.concurrent.ConcurrentHashMap<String, JvSummary>()

    private fun key(
        user: String,
        journeyId: String,
    ) = "$user|$journeyId"

    operator fun get(
        user: String,
        journeyId: String,
    ): JvSummary? = map[key(user, journeyId)]

    /** Every person's entry for [journeyId] (his order changed). */
    fun forget(journeyId: String) {
        map.keys.removeIf { it.endsWith("|$journeyId") }
    }

    fun clear() = map.clear()

    /**
     * One refresh of the slide for [s]: no saved order = the server's summary (null here, entry dropped); fetched steps = his order
     * (stored); a failed fetch ([fetch] null) = the last result kept.
     */
    suspend fun refresh(
        user: String,
        s: JvSummary,
        saved: List<String>?,
        fetch: suspend () -> JvJourney?,
    ): JvSummary? {
        val k = key(user, s.id)
        if (saved == null) {
            map.remove(k)
            return null
        }
        val j = fetch() ?: return map[k]
        return JourneyOrder.slideSummary(s, j, saved).also { map[k] = it }
    }
}

/** The slide's step label ("THE ROAD TO HEAT · STEP 3 OF 6"). */
fun journeySlideKicker(s: JvSummary): String = JourneysV1.kicker(s.title, s.nowIndex ?: 0, s.total.coerceAtLeast((s.nowIndex ?: 0) + 1))

@Composable
fun JourneyHeroBackdrop(
    s: JvSummary,
    modifier: Modifier = Modifier,
) {
    var failed by remember(s.backdrop) { mutableStateOf(false) }
    Box(modifier.fillMaxSize().background(JellytipPalette.Night)) {
        if (s.backdrop != null && !failed) {
            AsyncImage(model = s.backdrop, contentDescription = null, contentScale = ContentScale.Crop, onError = { failed = true }, modifier = Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to JellytipPalette.Night, 1f to Color(0xFF3A2A20))))
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to JellytipPalette.Night.copy(alpha = 0.85f), 0.45f to JellytipPalette.Night.copy(alpha = 0.55f), 0.8f to Color.Transparent)))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.6f to Color.Transparent, 0.95f to JellytipPalette.Night)))
    }
}

/** In the film hero header's place (bottom left of the header area). */
@Composable
fun JourneyHeroHeader(
    s: JvSummary,
    modifier: Modifier = Modifier,
) {
    val screenHeight = LocalConfiguration.current.screenHeightDp
    with(LocalDensity.current) {
        Box(modifier.fillMaxWidth().height((screenHeight * JellytipHomeTokens.HEADER_HEIGHT_FRACTION).dp), contentAlignment = Alignment.BottomStart) {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier =
                    Modifier
                        .padding(start = JellytipHomeTokens.START_PAD_PX.toDp(), bottom = JellytipHomeTokens.BOTTOM_PAD_PX.toDp())
                        .width(JellytipHomeTokens.TEXT_BLOCK_W_PX.toDp())
                        .testTag("journey-slide"),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(journeySlideKicker(s), color = JvColors.Peach, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 13.sp, letterSpacing = 1.2.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (s.curated) CuratedPill()
                }
                Text(s.nowTitle.orEmpty(), color = JellytipPalette.Vanilla, fontFamily = JellytipFontFamily, fontWeight = FontWeight.Bold, fontSize = 36.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Your journey · ${s.done} of ${s.total} seen", color = JvColors.Dim, fontFamily = JellytipFontFamily, fontSize = 14.sp)
            }
        }
    }
}

/** The hero button row for a journey slide: Play <film> (plays tonight's step), See the path. */
fun journeyHeroButtons(
    s: JvSummary,
    scope: CoroutineScope,
    navigationManager: NavigationManager,
): List<HeroAction> =
    listOf(
        HeroAction("Play ${s.nowTitle.orEmpty()}", JtIcons.Play) { playTonight(s, scope, navigationManager) },
        HeroAction("See the path", JtIcons.Journeys) { navigationManager.navigateTo(Destination.JellytipJourney(s.id, v1 = true), "home hero journey path") },
    )

/** Home's Play: the journey's steps fresh (tonight's may have moved), then the same play as the journeys page. Failed: the journey page. */
private fun playTonight(
    s: JvSummary,
    scope: CoroutineScope,
    navigationManager: NavigationManager,
) {
    val service = JellytipJourneysV1Service.shared
    val api = JellytipApi.shared
    if (service == null || api == null) {
        navigationManager.navigateTo(Destination.JellytipJourney(s.id, v1 = true), "home hero journey (no service)")
        return
    }
    // One at a time: a second OK while tonight's step is being fetched does nothing
    if (jvPlayBusy.get() || !tonightBusy.compareAndSet(false, true)) return
    scope.launch {
        try {
            val j = (service.journey(s.id) as? JvLoad.Ok)?.value
            // Tonight in his order (the journey page's saved order; none = the server's)
            val tonight = j?.let { JourneyOrder.tonightPlay(it, service.orders.read(s.id)) }
            if (tonight == null) {
                navigationManager.navigateTo(Destination.JellytipJourney(s.id, v1 = true), "home hero journey (no step)")
            } else {
                jvPlay(scope, service, api, navigationManager, tonight.first, tonight.second)
            }
        } finally {
            tonightBusy.set(false)
        }
    }.invokeOnCompletion { tonightBusy.set(false) } // also when cancelled before it ever ran (Home left)
}

private val tonightBusy = java.util.concurrent.atomic.AtomicBoolean(false)
