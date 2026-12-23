package com.github.damontecres.wholphin.ui.nav

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import androidx.tv.material3.DrawerValue
import androidx.tv.material3.rememberDrawerState
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinServer
import com.github.damontecres.wholphin.data.model.JellyfinUser
import com.github.damontecres.wholphin.jellytip.JellytipBackoff
import com.github.damontecres.wholphin.jellytip.debug.JtPlayMeasure
import com.github.damontecres.wholphin.jellytip.iptv.JellytipReminderBanner
import com.github.damontecres.wholphin.jellytip.iptv.JellytipReminderBannerViewModel
import com.github.damontecres.wholphin.jellytip.kids.JellytipKids
import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import com.github.damontecres.wholphin.jellytip.kids.KidsRulesLoading
import com.github.damontecres.wholphin.jellytip.kit.JtPlayLayer
import com.github.damontecres.wholphin.jellytip.kit.JtPlayMoment
import com.github.damontecres.wholphin.jellytip.kit.JtPlayOrigin
import com.github.damontecres.wholphin.jellytip.kit.rememberJtPlayMoment
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.MusicService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SetupDestination
import com.github.damontecres.wholphin.services.SetupNavigationManager
import com.github.damontecres.wholphin.ui.components.ErrorMessage
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.launchIO
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import timber.log.Timber

// Top scrim configuration for text readability (clock, season tabs)
const val TOP_SCRIM_ALPHA = 0.55f
const val TOP_SCRIM_END_FRACTION = 0.25f // Fraction of backdrop image height

@HiltViewModel
class ApplicationContentViewModel
    @Inject
    constructor(
        val backdropService: BackdropService,
        private val serverRepository: ServerRepository,
        private val setupNavigationManager: SetupNavigationManager,
        private val musicService: MusicService,
    ) : ViewModel() {
        fun clearBackdrop() {
            viewModelScope.launchIO { backdropService.clearBackdrop() }
        }

        /**
         * While the profile's rules are unknown: ask the server for the user's policy again, now and then with the shared
         * backoff (5 s doubling to 5 min), until the answer carries one. Cancelled when the loading screen goes away.
         */
        suspend fun resolveRules() {
            var attempt = 0
            while (JellytipKids.rulesFlow.value == KidsRules.Unknown) {
                try {
                    serverRepository.updateUserDto()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "kids rules: user policy request failed")
                }
                if (JellytipKids.rulesFlow.value != KidsRules.Unknown) break
                delay(JellytipBackoff.delayMs(attempt++))
            }
        }

        /** The existing profile list, so nobody is trapped on the loading screen. */
        fun switchProfile(server: JellyfinServer) {
            viewModelScope.launchDefault {
                musicService.stop()
                setupNavigationManager.navigateTo(SetupDestination.UserList(server))
            }
        }
    }

/**
 * This is generally the root composable of the of the app
 *
 * Here the navigation backstack is used and pages are rendered in the nav drawer or full screen
 */
@Composable
fun ApplicationContent(
    server: JellyfinServer,
    user: JellyfinUser,
    navigationManager: NavigationManager,
    preferences: UserPreferences,
    modifier: Modifier = Modifier,
    enableTopScrim: Boolean = true,
    viewModel: ApplicationContentViewModel = hiltViewModel(),
) {
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    // Jellytip Kids mode: a kid's profile gets the Kids shell instead of the nav drawer (the one branch; adults are untouched)
    val rules by JellytipKids.rulesFlow.collectAsState()
    val kidsShell = rules == KidsRules.Kids
    // Only a known adult gets the adult extras (kick-off, reminders); an unknown profile gets nothing but the loading screen
    val adultOk = rules == KidsRules.Adult
    // Unknown rules: ask again with backoff while the loading screen is up; "Try again" restarts the schedule at once
    var rulesTry by remember { mutableIntStateOf(0) }
    LaunchedEffect(rules, rulesTry) { if (rules == KidsRules.Unknown) viewModel.resolveRules() }
    // Jellytip: the reminder nudge banner takes OK (Watch) and Back while it shows
    val reminderBanner: JellytipReminderBannerViewModel = hiltViewModel()
    // Jellytip: the kick-off takeover card (favourite teams) takes OK (watch) and Back while it shows
    val kickoff: com.github.damontecres.wholphin.jellytip.iptv.JellytipKickoffViewModel = hiltViewModel()
    // Kids mode: no kick-off card, no reminder banner (sport takeovers are not for a kid's profile)
    androidx.compose.runtime.LaunchedEffect(adultOk) { if (adultOk) kickoff.kickoff.start() }
    // Jellytip: the Play moment, above the pages it swaps. Adults only: the Kids shell opens its players as before
    val play = rememberJtPlayMoment()
    DisposableEffect(adultOk, play) {
        val moment: (open: () -> Unit) -> Unit = { open ->
            JtPlayMeasure.start()
            if (JtPlayMeasure.plain) {
                open()
                JtPlayMeasure.mark("swap")
            } else {
                val icon = JtPlayOrigin.focused
                play.play(JtPlayOrigin.bounds()) {
                    open()
                    JtPlayMeasure.mark("swap")
                }
                if (play.running) {
                    JtPlayOrigin.lifted = icon
                    JtPlayMeasure.mark("sheet fromIcon=${icon != null}")
                }
            }
        }
        if (adultOk) navigationManager.playMoment = moment
        onDispose { if (navigationManager.playMoment === moment) navigationManager.playMoment = null }
    }
    // A Back whose key-down came before the rise keeps its key-up: MainActivity's rule, a Back press is never split
    val backBefore = remember { booleanArrayOf(false) }
    // Leaving the app during the rise: open now, so that coming back finds a player to step out of, as without the moment
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        play.cancel()
        JtPlayOrigin.lifted = null
    }
    Box(
        modifier =
            modifier.onPreviewKeyEvent {
                // During the rise the page below is on its way out: no key may act on it
                val key = it.nativeKeyEvent
                val back = key.keyCode == android.view.KeyEvent.KEYCODE_BACK
                val down = key.action == android.view.KeyEvent.ACTION_DOWN
                if (back && down && key.repeatCount == 0) backBefore[0] = !play.rising
                (play.rising && !(back && !down && backBefore[0])) ||
                    (adultOk && (reminderBanner.reminders.onKey(it.nativeKeyEvent) || kickoff.kickoff.onKey(it.nativeKeyEvent))) ||
                    com.github.damontecres.wholphin.jellytip.JellytipUndo.onKey(it.nativeKeyEvent)
            },
    ) {
        val backdropStyle = preferences.appPreferences.interfacePreferences.backdropStyle
        Backdrop(
            drawerIsOpen = drawerState.isOpen,
            backdropStyle = backdropStyle,
            enableTopScrim = enableTopScrim,
            viewModel = viewModel,
        )
        val navDrawerListState = rememberLazyListState()
        NavDisplay(
            backStack = navigationManager.backStack,
            onBack = { navigationManager.goBack() },
            entryDecorators =
                listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
            entryProvider = { key ->
                key as Destination
                val contentKey = "${key}_${server?.id}_${user?.id}"
                NavEntry(key, contentKey = contentKey) {
                    if (rules == KidsRules.Unknown) {
                        // Never any shell (not even a player) until the profile's rules are known
                        KidsRulesLoading(
                            onTryAgain = { rulesTry++ },
                            onSwitchProfile = { viewModel.switchProfile(server) },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else
                    // Kids mode: only the players are allowed full screen; Settings, Now playing, Update... never open for a kid
                    if (key.fullScreen && (!kidsShell || com.github.damontecres.wholphin.jellytip.kids.kidsAllowsFullScreen(key))) {
                        DestinationContent(
                            destination = key,
                            preferences = preferences,
                            onClearBackdrop = viewModel::clearBackdrop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (user != null && server != null && kidsShell) {
                        com.github.damontecres.wholphin.jellytip.kids.KidsShell(
                            destination = key,
                            preferences = preferences,
                            user = user,
                            server = server,
                            onClearBackdrop = viewModel::clearBackdrop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (user != null && server != null) {
                        NavDrawer(
                            destination = key,
                            preferences = preferences,
                            user = user,
                            server = server,
                            drawerState = drawerState,
                            navDrawerListState = navDrawerListState,
                            onClearBackdrop = viewModel::clearBackdrop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        ErrorMessage("Trying to go to $key without a user logged in", null)
                    }
                }
            },
        )
        if (adultOk) {
            JellytipReminderBanner(reminderBanner.reminders)
            com.github.damontecres.wholphin.jellytip.iptv.JellytipKickoffCard(kickoff.kickoff)
        }
        com.github.damontecres.wholphin.jellytip.JellytipUndoBar()
        JtPlayLayer(play)
        PlaySheetEnd(play)
    }
}

/** Brings the button's own Play icon back when the sheet has gone. Its own scope: the whole app must not redraw for it. */
@Composable
private fun PlaySheetEnd(play: JtPlayMoment) {
    if (!play.running) return
    DisposableEffect(play) {
        onDispose {
            JtPlayOrigin.lifted = null
            JtPlayMeasure.mark("gone")
        }
    }
}
