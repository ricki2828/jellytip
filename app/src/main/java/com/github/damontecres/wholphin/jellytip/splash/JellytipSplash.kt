package com.github.damontecres.wholphin.jellytip.splash

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.datastore.core.DataStore
import com.github.damontecres.wholphin.jellytip.JellytipOverlayKeys
import com.github.damontecres.wholphin.jellytip.JellytipSession
import com.github.damontecres.wholphin.preferences.AppPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import timber.log.Timber
import java.io.File
import java.util.UUID

/**
 * Cold-start intro overlay. Drawn once per process and skipped immediately by any key (including while
 * preferences load). While active, [MainActivity] defers mounting the heavy Home UI tree so the video plays
 * smoothly on its own SurfaceView while lightweight session and snapshot warm-up finish in the background.
 */
@Composable
fun JellytipSplashOverlay(
    dataStore: DataStore<AppPreferences>,
    coldStart: Boolean,
    onActiveChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(coldStart && !JellytipSession.introHandled) }
    var dismissedThisMount by remember { mutableStateOf(false) }
    val activeChanged by androidx.compose.runtime.rememberUpdatedState(onActiveChanged)
    val focusManager = LocalFocusManager.current
    val dismiss: () -> Unit =
        remember(coldStart) {
            {
                JellytipOverlayKeys.onKey = null
                JellytipSession.introHandled = true
                JellytipSession.setIntroCovering(false)
                if (coldStart) {
                    JellytipSession.introFocusPending = true
                    JellytipSession.introDoneTick.value++
                }
                dismissedThisMount = true
                visible = false
                activeChanged(false)
            }
        }
    DisposableEffect(visible) {
        JellytipSession.setIntroCovering(visible)
        activeChanged(visible)
        if (visible) {
            JellytipOverlayKeys.onKey = {
                JellytipIntroCache.markShownToday(context)
                JellytipSound.stop()
                dismiss()
            }
        }
        onDispose {
            JellytipOverlayKeys.onKey = null
            JellytipSession.setIntroCovering(false)
        }
    }
    if (!visible) {
        // Intro just dismissed: hand focus to the screen that mounted underneath, once
        LaunchedEffect(dismissedThisMount) {
            if (coldStart && dismissedThisMount) {
                withFrameNanos { }
                focusManager.moveFocus(FocusDirection.Enter)
            }
        }
        return
    }
    var loadState by remember { mutableStateOf<Pair<AppPreferences, File?>?>(null) }
    LaunchedEffect(Unit) {
        val reduced = JellytipSession.reducedMotion(context)
        val loaded =
            coroutineScope {
                val fileDeferred =
                    async(Dispatchers.IO) {
                        if (reduced) null else JellytipIntroCache.cached(context)
                    }
                // Don't let a slow datastore hold the intro back: after a short wait play with defaults (sound on)
                val readPrefs =
                    try {
                        withTimeoutOrNull(400) { dataStore.data.first() } ?: AppPreferences.getDefaultInstance()
                    } catch (ex: Exception) {
                        Timber.w(ex, "Jellytip: could not read prefs for splash")
                        AppPreferences.getDefaultInstance()
                    }
                readPrefs to fileDeferred.await()
            }
        Log.i("Jellytip", "splash prefs ready, disabled=${loaded.first.jellytipSplashDisabled}")
        if (loaded.first.jellytipSplashDisabled) {
            dismiss()
        } else {
            loadState = loaded
        }
    }
    // Night background while preferences load, matching the system splash, so the app never flashes through
    Box(Modifier.fillMaxSize().background(JellytipColors.Night)) {
        val state = loadState
        if (state != null && !state.first.jellytipSplashDisabled) {
            JellytipIntroClassy(
                file = state.second,
                soundEnabled = !state.first.jellytipSplashSoundDisabled,
                onFinished = dismiss,
            )
        }
    }
}

/**
 * Wraps playback so the Jelly Tip ident plays first. Plays before a film or the first episode of a
 * viewing session, not for autoplay-next (which stays inside the same playback page) and not when
 * playback is re-entered within a few minutes of leaving it.
 */
@Composable
fun JellytipIdentGate(
    prefs: AppPreferences,
    itemId: UUID,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val backDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current
    var done by remember { mutableStateOf(prefs.jellytipIdentDisabled || JellytipSession.inViewingSession()) }
    // Only a film or episode gets the ident; trailers, extras, theme videos etc. never do.
    if (!done) {
        LaunchedEffect(itemId) {
            if (!JellytipIdentEligibility.eligible(context, itemId)) done = true
        }
    }
    DisposableEffect(Unit) {
        onDispose { JellytipSession.markPlaybackExit() }
    }
    if (done) {
        content()
    } else {
        DisposableEffect(Unit) {
            JellytipOverlayKeys.onKey = {
                JellytipSound.stop()
                done = true
            }
            // Back during the ident cancels (leaves the page) instead of starting the film
            JellytipOverlayKeys.onBack = {
                JellytipSound.stop()
                JellytipOverlayKeys.onKey = null
                JellytipOverlayKeys.onBack = null
                backDispatcher?.onBackPressedDispatcher?.onBackPressed()
            }
            onDispose {
                JellytipOverlayKeys.onKey = null
                JellytipOverlayKeys.onBack = null
            }
        }
        JellytipIdentTv(
            reduced = JellytipSession.reducedMotion(context),
            soundEnabled = !prefs.jellytipSplashSoundDisabled,
            onFinished = { done = true },
        )
    }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface JellytipIdentEntryPoint {
    fun apiClient(): org.jellyfin.sdk.api.client.ApiClient
}

object JellytipIdentEligibility {
    private val kinds =
        setOf(
            org.jellyfin.sdk.model.api.BaseItemKind.MOVIE,
            org.jellyfin.sdk.model.api.BaseItemKind.EPISODE,
            org.jellyfin.sdk.model.api.BaseItemKind.SERIES,
            org.jellyfin.sdk.model.api.BaseItemKind.SEASON,
        )

    /** Fails closed: if the item type can't be resolved, no ident. */
    suspend fun eligible(
        context: android.content.Context,
        itemId: UUID,
    ): Boolean =
        try {
            val api =
                dagger.hilt.android.EntryPointAccessors
                    .fromApplication(context.applicationContext, JellytipIdentEntryPoint::class.java)
                    .apiClient()
            val item = kotlinx.coroutines.withTimeoutOrNull(2_000) { api.userLibraryApi.getItem(itemId = itemId).content }
            item != null && item.type in kinds
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "ident eligibility lookup failed")
            false
        }
}
