package com.github.damontecres.wholphin.ui.setup

import android.content.Context
import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.services.IntentResult
import com.github.damontecres.wholphin.services.IntentService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.services.SetupDestination
import com.github.damontecres.wholphin.services.SetupNavigationManager
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.util.WholphinDispatchers
import com.github.damontecres.wholphin.util.configure
import com.github.damontecres.wholphin.util.reset
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** After the PIN the profile list goes to the link that waited, and only when signing in worked. */
@OptIn(ExperimentalCoroutinesApi::class)
class SwitchUserWaitingLinkTest {
    private val testDispatcher = StandardTestDispatcher()
    private val context: Context = mockk(relaxed = true)
    private val serverRepository: ServerRepository = mockk()
    private val navigationManager: NavigationManager = mockk(relaxed = true)
    private val setupNavigationManager: SetupNavigationManager = mockk(relaxed = true)
    private val intentService: IntentService = mockk()
    private val server = server()
    private val person = CurrentUser(server, user(server.id).copy(pin = "1234"))
    private val pages = mutableListOf<Destination>()

    /** What was on the page stack at the moment the app was shown. */
    private val shown = mutableListOf<List<Destination>>()

    private val viewModel by lazy {
        SwitchUserViewModel(
            context,
            mockk(relaxed = true),
            serverRepository,
            mockk(relaxed = true),
            navigationManager,
            setupNavigationManager,
            mockk(relaxed = true),
            intentService,
            server,
        )
    }

    @Before
    fun setUp() {
        WholphinDispatchers.configure(testDispatcher)
        every { navigationManager.backStack } returns pages
        every { serverRepository.current } returns MutableStateFlow(person)
        every { setupNavigationManager.navigateTo(SetupDestination.AppContent(person)) } answers { shown.add(pages.toList()) }
    }

    @After
    fun tearDown() = WholphinDispatchers.reset()

    @Test
    fun `the link is open before the app shows`() =
        runTest(testDispatcher) {
            coEvery { serverRepository.changeUser(server, person.user) } returns person
            coEvery { intentService.openWaiting(person) } returns IntentResult.Target(listOf(Destination.Favorites))
            assertEquals(SwitchUserResult.Success, viewModel.trySwitchUser(person.user).await())
            assertEquals(listOf(listOf<Destination>(Destination.Favorites)), shown)
        }

    @Test
    fun `without a waiting link the app shows as always`() =
        runTest(testDispatcher) {
            coEvery { serverRepository.changeUser(server, person.user) } returns person
            coEvery { intentService.openWaiting(person) } returns null
            assertEquals(SwitchUserResult.Success, viewModel.trySwitchUser(person.user).await())
            assertEquals(listOf(emptyList<Destination>()), shown)
            verify { navigationManager.reloadHome() }
        }

    @Test
    fun `somebody who signed in meanwhile keeps the app`() =
        runTest(testDispatcher) {
            val current = MutableStateFlow<CurrentUser?>(person)
            every { serverRepository.current } returns current
            coEvery { serverRepository.changeUser(server, person.user) } returns person
            coEvery { intentService.openWaiting(person) } answers {
                current.value = CurrentUser(server, user(server.id))
                IntentResult.Target(listOf(Destination.Favorites))
            }
            viewModel.trySwitchUser(person.user).await()
            assertEquals(emptyList<List<Destination>>(), shown)
            assertEquals(emptyList<Destination>(), pages)
        }

    @Test
    fun `when signing in fails the link does not open`() =
        runTest(testDispatcher) {
            coEvery { serverRepository.changeUser(server, person.user) } throws IllegalStateException("no")
            viewModel.trySwitchUser(person.user).await()
            coVerify(exactly = 0) { intentService.openWaiting(any()) }
            assertEquals(emptyList<List<Destination>>(), shown)
        }
}
