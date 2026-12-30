package com.github.damontecres.wholphin

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.datastore.core.DataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavBackStack
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.jellytip.JellytipInputGuard
import com.github.damontecres.wholphin.jellytip.JellytipOverlayKeys
import com.github.damontecres.wholphin.jellytip.home.JellytipTrailerControl
import com.github.damontecres.wholphin.jellytip.cache.HomeCache
import com.github.damontecres.wholphin.jellytip.splash.JellytipSplashOverlay
import com.github.damontecres.wholphin.jellytip.subtitles.JellytipSeasonSubtitles
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.PlayerBackend
import com.github.damontecres.wholphin.services.AppUpgradeHandler
import com.github.damontecres.wholphin.services.BackdropService
import com.github.damontecres.wholphin.services.DatePlayedInvalidationService
import com.github.damontecres.wholphin.services.DeviceProfileService
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.IntentResult
import com.github.damontecres.wholphin.services.IntentService
import com.github.damontecres.wholphin.services.LatestNextUpSchedulerService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.PlaybackLifecycleObserver
import com.github.damontecres.wholphin.services.RefreshRateService
import com.github.damontecres.wholphin.services.ScreensaverService
import com.github.damontecres.wholphin.services.ServerEventListener
import com.github.damontecres.wholphin.services.SetupDestination
import com.github.damontecres.wholphin.services.SetupNavigationManager
import com.github.damontecres.wholphin.services.SuggestionsSchedulerService
import com.github.damontecres.wholphin.services.UpdateChecker
import com.github.damontecres.wholphin.services.UserPreferencesService
import com.github.damontecres.wholphin.services.UserSwitchListener
import com.github.damontecres.wholphin.services.hilt.AuthOkHttpClient
import com.github.damontecres.wholphin.services.tvprovider.TvProviderSchedulerService
import com.github.damontecres.wholphin.ui.CoilConfig
import com.github.damontecres.wholphin.ui.LocalImageUrlService
import com.github.damontecres.wholphin.ui.collectLatestIn
import com.github.damontecres.wholphin.ui.components.LoadingPage
import com.github.damontecres.wholphin.ui.launchDefault
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.playback.PlayExternalViewModel
import com.github.damontecres.wholphin.ui.showToast
import com.github.damontecres.wholphin.ui.theme.WholphinTheme
import com.github.damontecres.wholphin.ui.theme.colors.Jellytip2030ThemeColors
import com.github.damontecres.wholphin.ui.util.ProvideLocalClock
import com.github.damontecres.wholphin.util.DebugLogTree
import com.github.damontecres.wholphin.util.ExceptionHandler
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.requestSerializersModule
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    private val viewModel: MainActivityViewModel by viewModels()
    private val playExternalViewModel: PlayExternalViewModel by viewModels()

    @Inject
    lateinit var userPreferencesDataStore: DataStore<AppPreferences>

    @Inject
    lateinit var userPreferencesService: UserPreferencesService

    @AuthOkHttpClient
    @Inject
    lateinit var okHttpClient: OkHttpClient

    @Inject
    lateinit var navigationManager: NavigationManager

    @Inject
    lateinit var homeCache: HomeCache

    /** Injected only so Hilt builds it at startup; the context menu reaches it through its `shared` reference. */
    @Inject
    lateinit var jellytipSeasonSubtitles: JellytipSeasonSubtitles

    /** Injected so Hilt builds the companion client at startup: the composable helpers that read `JellytipApi.shared` never see null. */
    @Inject
    lateinit var jellytipApi: com.github.damontecres.wholphin.jellytip.JellytipApi

    @Inject
    lateinit var setupNavigationManager: SetupNavigationManager

    @Inject
    lateinit var updateChecker: UpdateChecker

    @Inject
    lateinit var playbackLifecycleObserver: PlaybackLifecycleObserver

    @Inject
    lateinit var imageUrlService: ImageUrlService

    @Inject
    lateinit var refreshRateService: RefreshRateService

    @Inject
    lateinit var userSwitchListener: UserSwitchListener

    @Inject
    lateinit var tvProviderSchedulerService: TvProviderSchedulerService

    @Inject
    lateinit var suggestionsSchedulerService: SuggestionsSchedulerService

    @Inject
    lateinit var latestNextUpSchedulerService: LatestNextUpSchedulerService

    @Inject
    lateinit var backdropService: BackdropService

    // Note: unused but injected to ensure it is created
    @Inject
    lateinit var serverEventListener: ServerEventListener

    // Note: unused but injected to ensure it is created
    @Inject
    lateinit var datePlayedInvalidationService: DatePlayedInvalidationService

    @Inject
    lateinit var screensaverService: ScreensaverService

    @Inject
    lateinit var intentService: IntentService

    private var signInAuto = true
    private var playerBackend: PlayerBackend? = null

    private val json =
        Json {
            classDiscriminator = "_type"
            serializersModule = requestSerializersModule
        }

    @OptIn(ExperimentalTvMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        // A fresh start by the person (launcher, deep link) ends a sleep hold; a configuration-change recreate (saved state) does not
        if (savedInstanceState == null) com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.userLaunched()
        super.onCreate(savedInstanceState)
        instance = this
        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.init(applicationContext)
        val appContext = applicationContext
        com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate.onBlocked = { what ->
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(appContext, "Didn't open that: press OK on it again", android.widget.Toast.LENGTH_SHORT).show()
            }
            com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.log("nav", "blocked launch shown to the viewer: $what")
        }
        lifecycleScope.launch {
            // A crash last time: send its trace once the app (and the companion client) is up
            kotlinx.coroutines.delay(20_000)
            com.github.damontecres.wholphin.jellytip.debug.JellytipDebugReport
                .sendPendingCrash(applicationContext)
        }
        Timber.i("MainActivity.onCreate: savedInstanceState is null=${savedInstanceState == null}")
        lifecycle.addObserver(playbackLifecycleObserver)
        com.github.damontecres.wholphin.jellytip.debug.JellytipPerf.attach(this) {
            // Readable names in release builds (class names are minified: "ao1"); data class toString keeps the name
            navigationManager.backStack.lastOrNull()?.let { d ->
                val name = d.toString().substringBefore('(')
                if (d is Destination.MediaItem) "$name:${d.type}:${d.collectionType ?: "-"}" else name
            } ?: "-"
        }

        val backStackStr = savedInstanceState?.getString(KEY_BACK_STACK)
        val restoredBackStack =
            if (backStackStr != null) {
                try {
                    json.decodeFromString<List<Destination>>(backStackStr)
                } catch (ex: Exception) {
                    // Best-effort: a previously persisted back stack we can no longer decode
                    // must not crash startup; fall back to a fresh start destination.
                    Timber.w(ex, "Could not restore back stack; starting fresh")
                    null
                }
            } else {
                null
            }
        if (restoredBackStack != null) {
            Timber.d("Restoring back stack")
            var backStack = restoredBackStack
            if (!playExternalViewModel.launched.value) {
                val lastDest = backStack.lastOrNull()
                if (lastDest.isPlayback) {
                    Timber.v("Restoring back stack without playback")
                    backStack = backStack.toMutableList().apply { removeAt(lastIndex) }
                }
            }
            navigationManager.backStack = NavBackStack(*backStack.toTypedArray())
        } else {
            navigationManager.backStack = NavBackStack(Destination.Home())
        }

        viewModel.serverRepository.currentUserFlow
            .onEach { user ->
                withContext(WholphinDispatchers.Main) {
                    if (user?.hasPin == true) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                }
            }.catch { ex ->
                Timber.e(ex, "Error with settings flag secure")
            }.launchIn(lifecycleScope)

        // Blank-text hunt: the in-app screensaver's end is a wake with no lifecycle event
        screensaverService.state
            .onEach { com.github.damontecres.wholphin.jellytip.debug.JellytipTextProbe.screensaver(it.show, it.showDim) }
            .catch { ex -> Timber.e(ex, "Error tracing the screensaver") }
            .launchIn(lifecycleScope)

        screensaverService.keepScreenOn
            .onEach { keepScreenOn ->
                Timber.v("keepScreenOn: %s", keepScreenOn)
                withContext(WholphinDispatchers.Main) {
                    if (keepScreenOn) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }.catch { ex ->
                Timber.e(ex, "Error with keepScreenOn")
            }.launchIn(lifecycleScope)

        // Jellytip one-shot preference moves (e.g. the old 25-per-row default -> 50)
        lifecycleScope.launchDefault {
            com.github.damontecres.wholphin.jellytip.home.JellytipPrefMigrations.run(applicationContext, userPreferencesDataStore)
        }

        userPreferencesDataStore.data.collectLatestIn(lifecycleScope) { prefs ->
            signInAuto = prefs.signInAutomatically
            playerBackend = prefs.playbackPreferences.playerBackend
        }

        // Play the cold-start intro at most once per local calendar day; mark covering before appStart / warmUp launch
        val appCtx = applicationContext
        val showIntroThisLaunch =
            com.github.damontecres.wholphin.jellytip.splash.JellytipIntroCache
                .shouldPlayToday(appCtx, savedInstanceState == null)
        if (savedInstanceState == null && !showIntroThisLaunch) {
            com.github.damontecres.wholphin.jellytip.JellytipSession.introHandled = true
        }
        com.github.damontecres.wholphin.jellytip.JellytipSession.setIntroCovering(showIntroThisLaunch)
        viewModel.appStart(intent)
        // Overlaps the cold-start intro: open the server connection and warm home images from the last session
        homeCache.warmUp()
        setContent {
            MaterialTheme(colorScheme = Jellytip2030ThemeColors.darkScheme) {
                Surface(Modifier.fillMaxSize()) {
                    var introActive by remember {
                        mutableStateOf(savedInstanceState == null && !com.github.damontecres.wholphin.jellytip.JellytipSession.introHandled)
                    }
                    val userPreferences by userPreferencesService.flow.collectAsState(null)
                    userPreferences?.let { loadedPreferences ->
                        CoilConfig(
                            prefs = loadedPreferences.appPreferences,
                            okHttpClient = okHttpClient,
                            debugLogging = false,
                            enableCache = true,
                        )
                    }
                    if (!introActive) {
                        if (userPreferences == null) {
                            // Show loading page if it is taking a while to get app preferences
                            var showLoading by remember { mutableStateOf(false) }
                            LaunchedEffect(Unit) {
                                delay(500.milliseconds)
                                Timber.i("Showing loading page")
                                showLoading = true
                            }
                            if (showLoading) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxSize()
                                            .background(Color.Black),
                                ) {
                                    LoadingPage()
                                }
                            }
                        } else {
                            userPreferences?.let { userPreferences ->
                                val appPreferences = userPreferences.appPreferences
                                LaunchedEffect(appPreferences.debugLogging) {
                                    DebugLogTree.INSTANCE.enabled = appPreferences.debugLogging
                                }
                                CompositionLocalProvider(LocalImageUrlService provides imageUrlService) {
                                    WholphinTheme(
                                        true,
                                        appThemeColors = appPreferences.interfacePreferences.appThemeColors,
                                    ) {
                                        ProvideLocalClock {
                                            MainContent(
                                                backStack = setupNavigationManager.backStack,
                                                navigationManager = navigationManager,
                                                userPreferences = userPreferences,
                                                backdropService = backdropService,
                                                screensaverService = screensaverService,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    JellytipSplashOverlay(
                        dataStore = userPreferencesDataStore,
                        coldStart = savedInstanceState == null,
                        onActiveChanged = { introActive = it },
                    )
                }
            }
        }
    }

    /** A Back key-down went on to the system (which starts predictive back on it): its key-up must follow it there. */
    private var backDownToSystem = false

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.key(event)
        com.github.damontecres.wholphin.jellytip.debug.JellytipNavGate.onKey(event)
        JellytipInputGuard.onKey(event)
        // A sleep stop holds every stream shut until the first key press
        if (event.action == KeyEvent.ACTION_DOWN) com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.userKey()
        // Never split a Back press: an interceptor that turns on between key-down and key-up (trailer sound, overlay,
        // screensaver) must not eat the key-up of a press the system already started handling, or predictive back is
        // left half done and the screen stops following the back stack (29-Oct P0)
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) backDownToSystem = false
            if (event.action == KeyEvent.ACTION_UP && backDownToSystem) {
                backDownToSystem = false
                com.github.damontecres.wholphin.jellytip.debug.JellytipTrace.log("key", "back key-up follows its key-down to the system")
                return super.dispatchKeyEvent(event)
            }
        }
        val consumed = jellytipInterceptKey(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_DOWN && !consumed) backDownToSystem = true
        return consumed || super.dispatchKeyEvent(event)
    }

    /** The app's own key interceptors; true = consumed (the event does not reach the views / system). */
    private fun jellytipInterceptKey(event: KeyEvent): Boolean {
        if (JellytipInputGuard.shouldSwallow(event)) return true
        if (JellytipTrailerControl.onBackKey(event)) return true
        if (JellytipOverlayKeys.intercept(event)) return true
        val saverUp = screensaverService.state.value.run { show || showDim }
        // Jellytip (23-Nov): the remote's Search key, press = Search, hold = Chat (if this remote sends one at all)
        if (!saverUp && com.github.damontecres.wholphin.jellytip.search.JellytipSearchButton.onRemoteKey(event, navigationManager)) {
            screensaverService.pulse()
            return true
        }
        if (saverUp) {
            // Jellytip (t5n): OK on the ambient scoreboard opens the game it shows
            val ok = event.action == KeyEvent.ACTION_UP && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)
            val okDown = event.action == KeyEvent.ACTION_DOWN && (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER)
            if (okDown && !com.github.damontecres.wholphin.jellytip.kids.JellytipKids.active && com.github.damontecres.wholphin.jellytip.iptv.SportAmbientKeys.onOk != null) return true
            if (ok && !com.github.damontecres.wholphin.jellytip.kids.JellytipKids.active && com.github.damontecres.wholphin.jellytip.iptv.SportAmbientKeys.ok()) {
                screensaverService.stop(false)
                screensaverService.pulse()
                return true
            }
            screensaverService.stop(false)
            screensaverService.pulse()
            return true
        } else {
            screensaverService.pulse()
            return false
        }
    }

    override fun onResume() {
        super.onResume()
        Timber.d("onResume")
        viewModel.appResume()
        lifecycleScope.launchDefault {
            screensaverService.pulse()
        }
    }

    override fun onRestart() {
        super.onRestart()
        Timber.d("onRestart")
        viewModel.appStart(null)
        if (!playExternalViewModel.launched.value) {
            // If restarting during playback that is not external, go back a page
            val lastDest = navigationManager.backStack.lastOrNull()
            if (lastDest.isPlayback) {
                Timber.v("onRestart: go back from playback")
                navigationManager.goBack()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        com.github.damontecres.wholphin.jellytip.debug.JellytipPerf.setForeground(false)
        com.github.damontecres.wholphin.jellytip.debug.JellytipPerf.maybeUpload(this)
        Timber.d("onStop")
        com.github.damontecres.wholphin.jellytip.debug.JellytipTextProbe.stopped()
        screensaverService.stop(true)
        tvProviderSchedulerService.launchOneTimeRefresh()
    }

    override fun onPause() {
        super.onPause()
        Timber.d("onPause")
    }

    override fun onStart() {
        super.onStart()
        com.github.damontecres.wholphin.jellytip.debug.JellytipPerf.setForeground(true)
        Timber.d("onStart")
        com.github.damontecres.wholphin.jellytip.debug.JellytipTextProbe.started(this)

        lifecycleScope.launchDefault {
            val appPreferences = userPreferencesDataStore.data.first()
            if (UpdateChecker.ACTIVE && appPreferences.autoCheckForUpdates) {
                try {
                    updateChecker.maybeShowUpdateToast(
                        appPreferences.updateUrl,
                    )
                } catch (ex: Exception) {
                    Timber.w(
                        ex,
                        "Exception during update check",
                    )
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        Timber.d("onSaveInstanceState")
        try {
            val str = json.encodeToString(navigationManager.backStack.toList())
            outState.putString(KEY_BACK_STACK, str)
        } catch (ex: Exception) {
            // Best-effort: some destinations carry types we can't serialize; skip persisting
            // the back stack rather than crashing in onSaveInstanceState.
            Timber.w(ex, "Could not persist back stack; skipping")
        }
        outState.putBoolean(KEY_EXTERNAL_PLAYER, playerBackend == PlayerBackend.EXTERNAL_PLAYER)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        Timber.d("onRestoreInstanceState")
    }

    override fun onDestroy() {
        super.onDestroy()
        com.github.damontecres.wholphin.jellytip.debug.JellytipPerf.detach(this)
        Timber.d("onDestroy")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Timber.d("onConfigurationChanged: newConfig=%s", newConfig)
        com.github.damontecres.wholphin.jellytip.debug.JellytipTextProbe.config(newConfig)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        com.github.damontecres.wholphin.jellytip.debug.JellytipTextProbe.focus(hasFocus)
        com.github.damontecres.wholphin.jellytip.home.JellytipAmbient.windowFocused = hasFocus
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.github.damontecres.wholphin.jellytip.debug.JellytipTextProbe.trim(level)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Timber.v("onNewIntent")
        // A notification tap / deep link / launcher start is a person acting: a sleep hold on streams ends
        com.github.damontecres.wholphin.jellytip.sleep.JellytipSleepTimer.userLaunched()
        setIntent(intent)
        viewModel.appStart(intent)
    }

    fun changeDisplayMode(modeId: Int) {
        lifecycleScope.launch(WholphinDispatchers.Main + ExceptionHandler(autoToast = true)) {
            try {
                val attrs = window.attributes
                if (attrs.preferredDisplayModeId != modeId) {
                    Timber.d("Switch preferredDisplayModeId to %s", modeId)
                    window.attributes = attrs.apply { preferredDisplayModeId = modeId }
                }
            } catch (ex: Exception) {
                Timber.e(ex, "Error switching preferredDisplayModeId to %s", modeId)
                Toast
                    .makeText(this@MainActivity, "Error changing display mode", Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    companion object {
        private const val KEY_BACK_STACK = "backStack"
        private const val KEY_EXTERNAL_PLAYER = "extPlayer"

        lateinit var instance: MainActivity
            private set
    }
}

@HiltViewModel
class MainActivityViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val preferences: DataStore<AppPreferences>,
        val serverRepository: ServerRepository,
        private val setupNavigationManager: SetupNavigationManager,
        private val navigationManager: NavigationManager,
        private val deviceProfileService: DeviceProfileService,
        private val backdropService: BackdropService,
        private val appUpgradeHandler: AppUpgradeHandler,
        private val intentService: IntentService,
    ) : ViewModel() {
        private val mutex = Mutex()

        fun appStart(intent: Intent?) {
            viewModelScope.launchDefault {
                mutex.withLock {
                    try {
                        handleAppUpgrade()
                    } catch (ex: Exception) {
                        Timber.e(ex, "Error during app upgrade!")
                        showToast(
                            context,
                            "Error during app upgrade: ${ex.localizedMessage}",
                        )
                    }

                    try {
                        val result = handleIntent(intent)
                        if (result) {
                            Timber.i("appStart was handled by intent")
                            return@withLock
                        }
                    } catch (ex: Exception) {
                        Timber.e(ex, "Error parsing intent")
                    }

                    try {
                        handleAppStart()
                    } catch (ex: Exception) {
                        Timber.e(ex, "Error during appStart")
                        setupNavigationManager.navigateTo(SetupDestination.ServerList)
                    }
                }
            }
            viewModelScope.launchDefault {
                // Defer the ~200 MediaCodecList probes until the cold-start intro finishes opening its decoder
                com.github.damontecres.wholphin.jellytip.JellytipSession.awaitIntroDone()
                // Create the mediaCodecCapabilitiesTest if needed
                deviceProfileService.mediaCodecCapabilitiesTest.supportsAVC()
            }
        }

        fun appResume() {
            viewModelScope.launchDefault {
                mutex.withLock {
                    try {
                        Timber.v("Updating userDto")
                        serverRepository.updateUserDto()
                    } catch (ex: Exception) {
                        Timber.w(ex, "Error during appResume")
                    }
                }
            }
        }

        /**
         * Handle an [Intent], navigating if needed
         *
         * @return true if the intent was handled, false if normal app start should proceed
         */
        @VisibleForTesting
        internal suspend fun handleIntent(intent: Intent?): Boolean {
            val result = intent?.let { intentService.parseIntent(intent) }
            when (result) {
                is IntentResult.Error -> {
                    val current = serverRepository.current.value
                    val destination =
                        if (current != null) {
                            SetupDestination.UserList(current.server)
                        } else {
                            SetupDestination.ServerList
                        }
                    setupNavigationManager.navigateTo(destination)
                    Timber.e("Error parsing intent: %s", result.message)
                    showToast(context, result.message)
                    return true
                }

                is IntentResult.Target -> {
                    val current = serverRepository.current.value
                    if (current != null) {
                        Timber.i("Received valid intent, switching to AppContent")

                        if (result.addHomeToBackStack) {
                            navigationManager.reloadHome()
                        } else {
                            navigationManager.backStack.clear()
                        }
                        navigationManager.backStack.addAll(result.destinations)
                        result.removeCardItemId?.let { com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.removeItemCard(context, it) }
                        result.toast?.let { showToast(context, it) }
                        com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
                            .nav("intent", null, result.destinations.lastOrNull(), "intent ${intent?.action}")

                        setupNavigationManager.navigateTo(
                            SetupDestination.AppContent(current),
                        )
                    } else {
                        // This should never happen, but just reset app state if it does
                        setupNavigationManager.navigateTo(SetupDestination.ServerList)
                        Timber.e("Error parsing intent, no user is active")
                        showToast(context, "An error occurred parsing the intent")
                    }
                    return true
                }

                IntentResult.NoOp,
                null,
                -> {
                    // Not handled
                    return false
                }
            }
        }

        private suspend fun handleAppUpgrade() {
            val needUpgrade = appUpgradeHandler.needUpgrade()
            if (needUpgrade) {
                showToast(
                    context,
                    context.getString(
                        R.string.updated_toast,
                        appUpgradeHandler.currentVersion.toString(),
                    ),
                )
                appUpgradeHandler.run()
            }
            appUpgradeHandler.copySubfont(false)
        }

        /**
         * Handle starting the app including auto sign in and navigating to the right starting page
         */
        @VisibleForTesting
        internal suspend fun handleAppStart() {
            val signInAutomatically = preferences.data.first().signInAutomatically
            val currentUser = serverRepository.current.value
            if (signInAutomatically && currentUser != null && !currentUser.user.isProtected) {
                // Hot reload
                Timber.v("Hot reload restoring state")
                setupNavigationManager.navigateTo(
                    SetupDestination.AppContent(currentUser),
                )
            } else {
                val restoredSession =
                    if (signInAutomatically) {
                        Timber.v("Sign in automatically")
                        serverRepository.restoreLastSession()
                    } else {
                        serverRepository.getMostRecentServer()
                    }
                Timber.d("Restore last session result=%s", restoredSession)
                setupNavigationManager.navigateTo(restoredSession.destination)
            }
        }
    }

private val Destination?.isPlayback: Boolean
    get() =
        this is Destination.Playback ||
            this is Destination.PlaybackList ||
            this is Destination.Slideshow
