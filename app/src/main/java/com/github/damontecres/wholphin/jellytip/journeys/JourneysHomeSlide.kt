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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * The active journey as one slide of the Home hero carousel (Journeys v1, Ricki's B2): the film's backdrop, "<JOURNEY>",
 * the film it offers, ▶ Play (one OK from Home plays it) and See the path. Only while it has a playable step tonight.
 */

/**
 * Home: the active journey of whoever is signed in with the film it offers this visit ([JourneyPicks]), refreshed each time Home
 * shows and when a new visit starts. null = no slide: no journey, nothing left, or its steps are not here yet (the server's own
 * nowTitle is another film than Play would start).
 */
@Composable
fun rememberJellytipJourneySlide(
    service: JellytipJourneysV1Service,
    /** This slide's buttons have focus: the film stays as it is until they lose it ([JourneyHeldSlide]). */
    held: Boolean = false,
): JvSummary? {
    val visit by service.picks.visit.collectAsState()
    // One failed request (the network is not up yet, say) must not cost him the slide: asked again, only while Home is showing
    val showing = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value.isAtLeast(Lifecycle.State.STARTED)
    var listHere by remember(visit) { mutableStateOf(false) }
    LaunchedEffect(visit, showing) { if (showing && !listHere) listHere = untilAnswered { service.refreshActive() } }
    val active by service.active.collectAsState()
    val offers by service.picks.offers.collectAsState()
    val user = JellytipApi.shared?.currentUserKey() ?: return null
    val base = active?.takeIf { it.first == user }?.second
    // Its steps, so the film can be picked; the service keeps the answer, and a failure keeps what was there
    var stepsHere by remember(base, visit) { mutableStateOf(false) }
    LaunchedEffect(base, visit, showing) { if (base != null && showing && !stepsHere) stepsHere = untilAnswered { service.journey(base.id) } }
    val latest = remember(base, offers) { base?.let { service.picks.slide(it) } }
    val slide = remember(user) { JourneyHeldSlide() }
    return slide.next(latest, held, service.picks::stillThere)
}

/**
 * The film on Home never changes under focus: he would press OK on one film and start another. A new one waits until focus leaves the
 * buttons. Only a film that was just seen or went away makes room at once, and then OK does nothing for [GUARD_MS] ([justChanged]).
 */
internal class JourneyHeldSlide {
    private var shown: JvSummary? = null

    fun next(
        latest: JvSummary?,
        held: Boolean,
        stillThere: (JvSummary) -> Boolean,
    ): JvSummary? {
        val s = shown
        if (held && s != null && latest != null && (s.id != latest.id || s.nowKey != latest.nowKey)) {
            if (stillThere(s)) return s
            changed = latest.nowKey to android.os.SystemClock.elapsedRealtime()
        }
        shown = latest
        return latest
    }

    companion object {
        const val GUARD_MS = 1_000L

        @Volatile
        private var changed: Pair<String?, Long>? = null

        /** [s] took another film's place under his finger less than [GUARD_MS] ago. */
        fun justChanged(s: JvSummary): Boolean = changed?.let { (key, at) -> key == s.nowKey && android.os.SystemClock.elapsedRealtime() - at < GUARD_MS } == true
    }
}

/** [ask] again after a failure, a few times with growing pauses; true when it was answered. */
private suspend fun untilAnswered(ask: suspend () -> JvLoad<*>): Boolean {
    for (n in 0..RETRIES) {
        if (ask() !is JvLoad.Failed) return true
        if (n < RETRIES) delay(JourneysV1.backoffMs(n))
    }
    return false
}

private const val RETRIES = 4

/** The slide's top line ("THE ROAD TO HEAT"); how many are seen stands under the film. */
fun journeySlideKicker(s: JvSummary): String = s.title.uppercase()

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
                Text("Your journey · ${JourneysV1.progressLabel(s)}", color = JvColors.Dim, fontFamily = JellytipFontFamily, fontSize = 14.sp)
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
        HeroAction("See the path") { navigationManager.navigateTo(Destination.JellytipJourney(s.id, v1 = true), "home hero journey path") },
    )

/** Home's Play: the journey's steps fresh, then the film shown, played as the journeys page does. Failed: the journey page. */
internal fun playTonight(
    s: JvSummary,
    scope: CoroutineScope,
    navigationManager: NavigationManager,
) {
    if (JourneyHeldSlide.justChanged(s)) return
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
            // The film the button named, never another one: seen meanwhile (on the phone, say), the journey's page shows what is next
            val at = j?.let { JourneyOrder.shownStep(it, s.nowKey) }
            if (j == null || at == null) {
                navigationManager.navigateTo(Destination.JellytipJourney(s.id, v1 = true), "home hero journey (no step)")
            } else {
                jvPlay(scope, service, api, navigationManager, j, at)
            }
        } finally {
            tonightBusy.set(false)
        }
    }.invokeOnCompletion { tonightBusy.set(false) } // also when cancelled before it ever ran (Home left)
}

private val tonightBusy = java.util.concurrent.atomic.AtomicBoolean(false)
