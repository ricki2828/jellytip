package com.github.damontecres.wholphin.jellytip.movienight

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.JellytipHouseholdService
import com.github.damontecres.wholphin.jellytip.movienight.JellytipMovieNightViewModel.Phase
import com.github.damontecres.wholphin.jellytip.rows.JellytipRowsAnswer
import com.github.damontecres.wholphin.jellytip.rows.JellytipRowsService
import com.github.damontecres.wholphin.jellytip.rows.JellytipServerRow
import com.github.damontecres.wholphin.services.ImageUrlService
import com.github.damontecres.wholphin.services.NavigationManager
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.test.userDto
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.successQueryResult
import com.github.damontecres.wholphin.ui.successResponse
import com.github.damontecres.wholphin.util.GetItemsRequestHandler
import com.github.damontecres.wholphin.util.WholphinDispatchers
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.api.operations.UserApi
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.jellyfin.sdk.model.api.UserPolicy
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/** Which phase the page is in, on the real view model; the server's answers are made up. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MovieNightFlowTest {
    private val dispatcher = StandardTestDispatcher()
    private val me = user(serverId = UUID(1, 1), userId = UUID(2, 1))
    private val boId = UUID(2, 2)
    private val cyId = UUID(2, 3)
    private val meHex = Household.hex(me.id.toString())
    private val boHex = Household.hex(boId.toString())
    private val cyHex = Household.hex(cyId.toString())
    private val people = listOf(HouseholdPerson(meHex, "Ana"), HouseholdPerson(boHex, "Bo"), HouseholdPerson(cyHex, "Cy"))
    private val films = (1..7).map { movie(id = UUID(3, it.toLong()), name = "Invented Film $it") }
    private val code = "K7M2QX"

    private val companion = mockk<JellytipApi>()
    private val rows = mockk<JellytipRowsService>()
    private val api = mockk<ApiClient>(relaxed = true)
    private val userApi = mockk<UserApi>()
    private val images = mockk<ImageUrlService>(relaxed = true)
    private val repository = mockk<ServerRepository>(relaxed = true)
    private val household = mockk<JellytipHouseholdService>()
    private val nav = mockk<NavigationManager>(relaxed = true)

    private val prefs by lazy {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("jellytip_movienight", Context.MODE_PRIVATE)
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        WholphinDispatchers.IO = dispatcher
        prefs.edit().clear().commit()
        every { repository.currentUser } returns me
        every { api.userApi } returns userApi
        coEvery { companion.companionBase() } returns "http://localhost/jellytip-api"
        coEvery { companion.userCall(any(), any(), any(), any(), any()) } returns null
        coEvery { household.people() } returns people
        coEvery { household.seen(any()) } returns null
        coEvery { rows.load(any()) } returns
            JellytipRowsAnswer(listOf(JellytipServerRow("for-you", "library", "foryou", "For you", "standard", "movie", films.map { it.id }, null)), emptySet())
        mockkObject(GetItemsRequestHandler)
        coEvery { GetItemsRequestHandler.execute(any(), any()) } answers {
            val ids = secondArg<GetItemsRequest>().ids?.toSet()
            successQueryResult(if (ids == null) films else films.filter { it.id in ids })
        }
    }

    @After
    fun tearDown() {
        unmockkObject(GetItemsRequestHandler)
        WholphinDispatchers.IO = Dispatchers.IO
        Dispatchers.resetMain()
    }

    private fun page() =
        JellytipMovieNightViewModel(ApplicationProvider.getApplicationContext(), companion, rows, api, images, repository, household, nav).also {
            it.start()
            run()
        }

    /** What can run now. The poll and the waits need the clock, which stands still. */
    private fun run() = dispatcher.scheduler.runCurrent()

    private fun JellytipMovieNightViewModel.phase() = state.value.phase

    private fun JellytipMovieNightViewModel.q() = quick.value!!

    private fun remember(c: String) = prefs.edit().putString("code.${me.id}", c).commit()

    private fun remembered() = prefs.getString("code.${me.id}", null)

    private fun night(status: String = "open") =
        """{"code":"$code","status":"$status","host":true,"items":["${"1".repeat(32)}","${"2".repeat(32)}"],"expiresAt":4000000000,""" +
            """"counts":{},"mine":{},"members":[{"name":"Ana","voted":0,"me":true,"host":true}]}"""

    @Test
    fun `an open night is resumed in the voting, not on the quick version`() {
        remember(code)
        coEvery { companion.userCall("v1/me/movienight/$code", any(), any(), any(), any()) } returns (200 to night())
        val vm = page()
        assertEquals(code, (vm.phase() as? Phase.Night)?.session?.code)
        assertNull(vm.quick.value)
        assertEquals(code, remembered())
    }

    @Test
    fun `a night that has ended leads to the quick version and is forgotten`() {
        remember(code)
        coEvery { companion.userCall("v1/me/movienight/$code", any(), any(), any(), any()) } returns (404 to "{}")
        val vm = page()
        assertEquals(Phase.Quick, vm.phase())
        assertEquals("That movie night has ended or expired.", vm.state.value.notice)
        assertNull(remembered())
        assertEquals(3, vm.q().shown.size)
    }

    @Test
    fun `cancelling a night comes back to the quick version`() {
        remember(code)
        coEvery { companion.userCall("v1/me/movienight/$code", any(), any(), any(), any()) } returns (200 to night())
        val vm = page()
        vm.finish()
        run()
        assertEquals(Phase.Quick, vm.phase())
        assertNull(remembered())
        coVerify(exactly = 1) { companion.userCall("v1/me/movienight/$code/close", any(), any(), any(), any()) }
    }

    @Test
    fun `without a night it opens on three films, and passing sends nothing`() {
        val vm = page()
        assertEquals(Phase.Quick, vm.phase())
        assertEquals(3, vm.q().shown.size)
        vm.quickPass(1)
        run()
        assertEquals(1, vm.q().passed.size)
        coVerify(exactly = 0) { companion.userCall(any(), any(), any(), any(), any()) }
    }

    @Test
    fun `the shortlist starts with the films on the cards and leaves out the ones passed on`() {
        val vm = page()
        vm.quickPass(0)
        vm.quickPass(0)
        val shown = vm.q().shown.map { it.id }
        val passed = vm.q().passed
        assertEquals(2, passed.size)
        vm.voteOnPhones()
        run()
        val pick = (vm.phase() as Phase.Pick).films.map { it.id }
        assertEquals(shown, pick.take(3))
        assertEquals(5, pick.size)
        assertTrue(pick.none { it in passed })
    }

    @Test
    fun `play starts that film, and it is not offered on the way back`() {
        val vm = page()
        val f = vm.q().shown[0]
        vm.quickPlay(f)
        verify { nav.navigateTo(Destination.Playback(f.uuid, 0L, placeOf = BaseItemKind.MOVIE), any()) }
        vm.start()
        run()
        assertEquals(3, vm.q().shown.size)
        assertFalse(f.id in vm.q().slots)
    }

    @Test
    fun `a film the signed-in person left halfway starts at the beginning for somebody else`() {
        val half =
            UserItemDataDto(playbackPositionTicks = 36_000_000_000L, playCount = 0, isFavorite = false, played = false, key = "", itemId = films[0].id)
        coEvery { GetItemsRequestHandler.execute(any(), any()) } returns successQueryResult(listOf(films[0].copy(userData = half)))
        coEvery { household.seen(any()) } returns HouseholdSeen(people, people.associate { it.id to emptySet() }, emptyMap())
        coEvery { userApi.getUsers(any(), any()) } returns
            successResponse(
                listOf(
                    userDto(boId).copy(
                        policy =
                            mockk<UserPolicy> {
                                every { maxParentalRating } returns null
                                every { blockedTags } returns null
                                every { blockUnratedItems } returns null
                            },
                    ),
                ),
            )
        val vm = page()
        assertEquals(0, vm.q().shown.size)
        vm.quickToggle(boHex)
        vm.quickToggle(meHex)
        val f = vm.q().shown.single()
        vm.quickPlay(f)
        verify { nav.navigateTo(Destination.Playback(f.uuid, 0L, placeOf = null), any()) }
    }

    @Test
    fun `a kid's profile and one with unreadable rules cannot be chosen`() {
        fun policy(rating: Int?) =
            mockk<UserPolicy> {
                every { maxParentalRating } returns rating
                every { blockedTags } returns null
                every { blockUnratedItems } returns null
            }
        coEvery { household.seen(any()) } returns HouseholdSeen(people, people.associate { it.id to emptySet() }, emptyMap())
        coEvery { userApi.getUsers(any(), any()) } returns
            successResponse(listOf(userDto(me.id).copy(policy = policy(null)), userDto(boId).copy(policy = policy(0)), userDto(cyId)))
        val vm = page()
        assertEquals(listOf("Ana", "Cy"), QuickNight.chips(vm.q()).map { it.name })
        vm.quickToggle(boHex)
        vm.quickToggle(cyHex)
        assertEquals(setOf(meHex), vm.q().chosen)
    }
}
