package com.github.damontecres.wholphin.jellytip.movienight

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.jellytip.household.Household
import com.github.damontecres.wholphin.jellytip.household.HouseholdPerson
import com.github.damontecres.wholphin.jellytip.household.HouseholdPick
import com.github.damontecres.wholphin.jellytip.household.HouseholdPicks
import com.github.damontecres.wholphin.jellytip.household.HouseholdSeen
import com.github.damontecres.wholphin.jellytip.household.HouseholdWhy
import com.github.damontecres.wholphin.jellytip.household.HouseholdWhyKind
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userApi
import org.jellyfin.sdk.api.operations.UserApi
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.UserItemDataDto
import org.jellyfin.sdk.model.api.UserPolicy
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    private val stack = mutableListOf<Destination>(Destination.Home())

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
        every { nav.backStack } returns stack
        every { nav.navigateTo(any(), any()) } answers { stack.add(firstArg()) }
        coEvery { companion.companionBase() } returns "http://localhost/jellytip-api"
        coEvery { companion.userCall(any(), any(), any(), any(), any()) } returns null
        coEvery { household.people() } returns people
        coEvery { household.seen(any()) } returns null
        coEvery { household.picks(any(), any()) } returns null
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
        JellytipAdmin.set(false)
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
        vm.back()
        assertEquals(3, vm.q().shown.size)
        assertFalse(f.id in vm.q().slots)
    }

    private fun policy(
        rating: Int? = null,
        allFolders: Boolean = true,
        onlyTags: List<String>? = null,
    ) = mockk<UserPolicy> {
        every { maxParentalRating } returns rating
        every { blockedTags } returns null
        every { blockUnratedItems } returns null
        every { enableAllFolders } returns allFolders
        every { allowedTags } returns onlyTags
    }

    private fun profiles(vararg by: Pair<UUID, UserPolicy>) {
        coEvery { userApi.getUsers(any(), any()) } returns successResponse(by.map { (id, p) -> userDto(id).copy(policy = p) })
    }

    /** Nobody has seen anything, as far as the household knows. */
    private val nothingSeen = HouseholdSeen(people, people.associate { it.id to emptySet() }, emptyMap())

    private fun everybodyChecked() {
        coEvery { household.seen(any()) } returns nothingSeen
        profiles(me.id to policy(), boId to policy(), cyId to policy())
    }

    /** The library's first film was left halfway by the signed-in person. */
    private fun firstLeftHalfway(library: List<BaseItemDto> = films) {
        val half =
            UserItemDataDto(playbackPositionTicks = 36_000_000_000L, playCount = 0, isFavorite = false, played = false, key = "", itemId = films[0].id)
        serve { listOf(library[0].copy(userData = half)) + library.drop(1) }
    }

    /** The library as [all] says at that moment; a request for certain films gets those. */
    private fun serve(all: () -> List<BaseItemDto>) {
        coEvery { GetItemsRequestHandler.execute(any(), any()) } answers {
            val ids = secondArg<GetItemsRequest>().ids?.toSet()
            successQueryResult(all().filter { ids == null || it.id in ids })
        }
    }

    private fun played() = stack.filterIsInstance<Destination.Playback>()

    /** Back from the player: the page starts again. */
    private fun JellytipMovieNightViewModel.back() {
        stack.removeAt(stack.lastIndex)
        start()
        run()
    }

    private fun seconds(n: Int) {
        dispatcher.scheduler.advanceTimeBy(n * 1000L)
        run()
    }

    /** The companion makes the night with [code] out of the films it is sent, all votes in when [status] is closed. */
    private fun nights(status: String) {
        coEvery { companion.userCall("v1/me/movienight", any(), any(), any(), any()) } returns (200 to night(status))
        coEvery { companion.userCall("v1/me/movienight/$code", any(), any(), any(), any()) } returns (200 to night(status))
    }

    @Test
    fun `a film the signed-in person left halfway starts at the beginning for somebody else`() {
        firstLeftHalfway(films.take(1))
        everybodyChecked()
        val vm = page()
        assertEquals(0, vm.q().shown.size)
        vm.quickToggle(boHex)
        vm.quickToggle(meHex)
        val f = vm.q().shown.single()
        vm.quickPlay(f)
        assertEquals(listOf(Destination.Playback(f.uuid, 0L, placeOf = null)), played())
    }

    /** The vote is made with (Bo) or without the signed-in person; [later]: played by a new page that resumes the night. */
    private fun winner(
        onlyBo: Boolean,
        later: Boolean,
    ): Destination.Playback {
        firstLeftHalfway()
        everybodyChecked()
        nights("open")
        var vm = page()
        vm.quickToggle(boHex)
        if (onlyBo) vm.quickToggle(meHex)
        vm.voteOnPhones()
        run()
        vm.create()
        run()
        assertEquals(code, remembered())
        if (later) {
            vm.stopPolling()
            vm = page()
        }
        assertTrue(vm.phase() is Phase.Night)
        vm.play(MnFilm(Household.hex(films[0].id.toString()), films[0].id, "Invented Film 1", null, null, null))
        run()
        return played().single()
    }

    @Test
    fun `a vote's winner starts at the beginning when the signed-in person is not watching`() = assertNull(winner(onlyBo = true, later = false).placeOf)

    @Test
    fun `the same when the night was left and resumed`() {
        assertNull(winner(onlyBo = true, later = true).placeOf)
        // Forgotten with the night
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `a vote's winner starts at their place when the signed-in person is watching`() =
        assertEquals(BaseItemKind.MOVIE, winner(onlyBo = false, later = true).placeOf)

    @Test
    fun `a film played after a vote is not offered again, also not by start again`() {
        everybodyChecked()
        nights("open")
        val vm = page()
        vm.voteOnPhones()
        run()
        vm.create()
        run()
        val won = vm.state.value.films.values.first()
        vm.play(won)
        run()
        assertEquals(won.uuid, played().single().itemId)
        vm.back()
        assertEquals(Phase.Quick, vm.phase())
        assertEquals(6, vm.q().pool.size)
        repeat(6) { vm.quickPass(vm.q().slots.indexOfFirst { it != null }) }
        assertEquals(0, vm.q().shown.size)
        vm.quickAct(0)
        assertEquals(3, vm.q().shown.size)
        assertTrue(vm.q().pool.none { it.id == won.id })
        vm.voteOnPhones()
        run()
        assertTrue((vm.phase() as Phase.Pick).films.none { it.id == won.id })
    }

    @Test
    fun `two presses on play start one player, and it can be started again later`() {
        val vm = page()
        val f = vm.q().shown[0]
        vm.quickPlay(f)
        vm.quickPlay(f)
        assertEquals(1, played().size)
        vm.back()
        vm.quickPlay(vm.q().shown[0])
        assertEquals(1, played().size)
        verify(exactly = 2) { nav.navigateTo(any(), any()) }
    }

    @Test
    fun `back from the player the marks are read again and the passes are kept`() {
        var seen = emptySet<UUID>()
        serve {
            films.map {
                if (it.id !in seen) it else it.copy(userData = UserItemDataDto(playbackPositionTicks = 0L, playCount = 1, isFavorite = false, played = true, key = "", itemId = it.id))
            }
        }
        val vm = page()
        vm.quickPass(2)
        val passed = vm.q().passed
        val other = vm.q().shown[1]
        vm.quickPlay(vm.q().shown[0])
        seen = setOf(other.uuid)
        vm.back()
        assertEquals(passed, vm.q().passed)
        assertEquals(5, vm.q().pool.size)
        assertFalse(other.id in vm.q().slots)
    }

    @Test
    fun `the films do not wait for a slow household answer, which counts when it comes`() {
        val saw = Household.hex(films[0].id.toString())
        coEvery { household.seen(any()) } coAnswers {
            delay(8_000)
            HouseholdSeen(people, mapOf(meHex to setOf(saw), boHex to emptySet(), cyHex to emptySet()), emptyMap())
        }
        profiles(me.id to policy(), boId to policy(), cyId to policy())
        val vm = page()
        assertEquals(QuickLoad.LOADING, vm.q().load)
        seconds(4)
        assertEquals(QuickLoad.READY, vm.q().load)
        assertEquals(7, vm.q().pool.size)
        assertEquals("Checking the others…", QuickNight.note(vm.q()))
        assertTrue(QuickNight.countParts(vm.q())[1].first.contains("not marked as seen by Ana"))
        seconds(5)
        assertEquals(6, vm.q().pool.size)
        assertFalse(saw in vm.q().slots)
        assertTrue(QuickNight.countParts(vm.q())[1].first.contains("Ana has not seen"))
        vm.quickToggle(boHex)
        assertEquals(setOf(meHex, boHex), vm.q().chosen)
    }

    @Test
    fun `films that did not load can be asked for again`() {
        coEvery { GetItemsRequestHandler.execute(any(), any()) } throws IllegalStateException("no answer")
        val vm = page()
        assertEquals(QuickLoad.FAILED, vm.q().load)
        assertEquals(QuickAction.RETRY, QuickNight.action(vm.q()))
        serve { films }
        vm.quickAct(0)
        assertEquals(QuickLoad.LOADING, vm.q().load)
        run()
        assertEquals(QuickLoad.READY, vm.q().load)
        assertEquals(3, vm.q().shown.size)
    }

    @Test
    fun `an administrator's missing household answer is asked for again by the clock`() {
        JellytipAdmin.set(true)
        val vm = page()
        assertFalse(QuickNight.canChoose(vm.q(), boHex))
        vm.quickTick()
        run()
        coVerify(exactly = 2) { household.seen(any()) }
        assertFalse(QuickNight.canChoose(vm.q(), boHex))
        val cards = vm.q().slots
        everybodyChecked()
        vm.quickTick()
        run()
        assertTrue(QuickNight.canChoose(vm.q(), boHex))
        assertEquals(cards, vm.q().slots)
        // Answered: not again
        vm.quickTick()
        run()
        coVerify(exactly = 3) { household.seen(any()) }
    }

    @Test
    fun `the clock does not ask for somebody who is not an administrator, nor while the first question is out`() {
        val vm = page()
        vm.quickTick()
        run()
        coVerify(exactly = 1) { household.seen(any()) }
        JellytipAdmin.set(true)
        coEvery { household.seen(any()) } coAnswers {
            delay(10_000)
            null
        }
        val slow = page()
        seconds(4)
        slow.quickTick()
        run()
        coVerify(exactly = 2) { household.seen(any()) }
    }

    @Test
    fun `a new night does not open on the last one's result`() {
        remember(code)
        nights("closed")
        val vm = page()
        assertTrue(vm.state.value.revealed)
        // It expires; the next one starts from here
        coEvery { companion.userCall("v1/me/movienight/$code", any(), any(), any(), any()) } returns (404 to "{}")
        vm.start()
        run()
        assertEquals(Phase.Quick, vm.phase())
        nights("open")
        vm.voteOnPhones()
        run()
        vm.create()
        run()
        assertTrue((vm.phase() as Phase.Night).session.open)
        assertFalse(vm.state.value.revealed)
    }

    @Test
    fun `a kid's profile and one with unreadable rules cannot be chosen`() {
        coEvery { household.seen(any()) } returns nothingSeen
        coEvery { userApi.getUsers(any(), any()) } returns
            successResponse(listOf(userDto(me.id).copy(policy = policy()), userDto(boId).copy(policy = policy(rating = 0)), userDto(cyId)))
        val vm = page()
        assertEquals(listOf("Ana", "Cy"), QuickNight.chips(vm.q()).map { it.name })
        vm.quickToggle(boHex)
        vm.quickToggle(cyHex)
        assertEquals(setOf(meHex), vm.q().chosen)
    }

    @Test
    fun `a profile without every library or with only certain tags is shown but cannot be chosen`() {
        coEvery { household.seen(any()) } returns nothingSeen
        profiles(me.id to policy(), boId to policy(allFolders = false), cyId to policy(onlyTags = listOf("family")))
        val vm = page()
        assertEquals(listOf("Ana", "Bo", "Cy"), QuickNight.chips(vm.q()).map { it.name })
        vm.quickToggle(boHex)
        vm.quickToggle(cyHex)
        assertEquals(setOf(meHex), vm.q().chosen)
        assertEquals("Bo and Cy can't open every film", QuickNight.note(vm.q()))
    }

    private fun filmHex(n: Int) = Household.hex(UUID(3, n.toLong()).toString())

    private fun distinctMovies(count: Int = 9): List<BaseItemDto> {
        val genres = listOf("Crime", "Comedy", "Mystery", "Drama", "Sci-Fi", "Horror", "Action", "Western", "Fantasy")
        return (1..count).map { i ->
            movie(id = UUID(3, i.toLong()), name = "Invented Film $i").copy(
                genres = listOf(genres[(i - 1) % genres.size]),
                runTimeTicks = 100L * 60_000L * 10_000L,
            )
        }
    }

    private fun picksOf(
        users: Set<String>,
        vararg ranked: Pair<Int, Float>,
        why: List<HouseholdWhy> = emptyList(),
    ) = HouseholdPicks(
        users = users,
        unknown = emptySet(),
        films = ranked.map { (n, s) -> HouseholdPick(filmHex(n), null, s, emptyMap(), why) },
    )

    @Test
    fun `first opening asks for picks of the first set and falls back after 4 seconds`() {
        JellytipAdmin.set(true)
        val lib = distinctMovies(9)
        serve { lib }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 9 to 0.99f, 8 to 0.90f, 7 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } coAnswers {
            delay(1_000)
            pAna
        }
        val vm = page()
        assertEquals(QuickLoad.LOADING, vm.q().load)
        seconds(1)
        assertEquals(QuickLoad.READY, vm.q().load)
        assertEquals(setOf(filmHex(9), filmHex(8), filmHex(7)), vm.q().shown.map { it.id }.toSet())

        // Slow first opening (> 4 s): uses today's order at 4 s and late answer does not move cards
        coEvery { household.picks(setOf(meHex), any()) } coAnswers {
            delay(6_000)
            pAna
        }
        val slow = page()
        assertEquals(QuickLoad.LOADING, slow.q().load)
        seconds(3)
        assertEquals(QuickLoad.LOADING, slow.q().load)
        seconds(1)
        assertEquals(QuickLoad.READY, slow.q().load)
        assertNull(slow.q().picks)
        val shownAtTimeout = slow.q().slots
        seconds(3)
        assertEquals(shownAtTimeout, slow.q().slots)
        assertNull(slow.q().picks)
    }

    @Test
    fun `picks for Ana, Bo and both give different cards with loading state`() {
        JellytipAdmin.set(true)
        serve { distinctMovies(9) }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        val pBoth = picksOf(setOf(meHex, boHex), 4 to 0.99f, 5 to 0.90f, 6 to 0.80f)
        val pBo = picksOf(setOf(boHex), 7 to 0.99f, 8 to 0.90f, 9 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(1_000)
            pBoth
        }
        coEvery { household.picks(setOf(boHex), any()) } coAnswers {
            delay(1_000)
            pBo
        }

        val vm = page()
        assertEquals(setOf(filmHex(1), filmHex(2), filmHex(3)), vm.q().shown.map { it.id }.toSet())

        vm.quickToggle(boHex)
        run()
        assertTrue(vm.q().picking)
        assertEquals("Finding films for Ana and Bo", QuickNight.pickingText(vm.q()))
        assertTrue(vm.q().shown.isEmpty())
        seconds(1)
        assertFalse(vm.q().picking)
        assertEquals(setOf(filmHex(4), filmHex(5), filmHex(6)), vm.q().shown.map { it.id }.toSet())

        vm.quickToggle(meHex)
        run()
        assertTrue(vm.q().picking)
        assertEquals("Finding films for Bo", QuickNight.pickingText(vm.q()))
        seconds(1)
        assertFalse(vm.q().picking)
        assertEquals(setOf(filmHex(7), filmHex(8), filmHex(9)), vm.q().shown.map { it.id }.toSet())
    }

    @Test
    fun `a late picks answer after 4 seconds does not move cards and is kept for the next change`() {
        JellytipAdmin.set(true)
        serve { distinctMovies(9) }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        val pBoth = picksOf(setOf(meHex, boHex), 9 to 0.99f, 8 to 0.90f, 7 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(6_000)
            pBoth
        }

        val vm = page()
        vm.quickToggle(boHex)
        run()
        assertTrue(vm.q().picking)
        seconds(4)
        assertFalse(vm.q().picking)
        assertNull(vm.q().picks)
        val fallback = vm.q().slots
        assertEquals(3, vm.q().shown.size)

        // Late answer arrives at 6 s: does not move shown cards
        seconds(3)
        assertEquals(fallback, vm.q().slots)
        assertNull(vm.q().picks)

        // Next change back to Ana and Bo uses the kept answer immediately without waiting
        vm.quickToggle(boHex)
        run()
        assertEquals(pAna, vm.q().picks)
        vm.quickToggle(boHex)
        run()
        assertFalse(vm.q().picking)
        assertEquals(pBoth, vm.q().picks)
        assertEquals(setOf(filmHex(9), filmHex(8), filmHex(7)), vm.q().shown.map { it.id }.toSet())
    }

    @Test
    fun `fast ticking uses only the answer for the set chosen now`() {
        JellytipAdmin.set(true)
        serve { distinctMovies(9) }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        val pBoth = picksOf(setOf(meHex, boHex), 4 to 0.99f, 5 to 0.90f, 6 to 0.80f)
        val pThree = picksOf(setOf(meHex, boHex, cyHex), 7 to 0.99f, 8 to 0.90f, 9 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(2_000)
            pBoth
        }
        coEvery { household.picks(setOf(meHex, boHex, cyHex), any()) } coAnswers {
            delay(1_000)
            pThree
        }

        val vm = page()
        vm.quickToggle(boHex)
        vm.quickToggle(cyHex)
        run()
        assertTrue(vm.q().picking)
        seconds(1)
        assertFalse(vm.q().picking)
        assertEquals(pThree, vm.q().picks)
        assertEquals(setOf(filmHex(7), filmHex(8), filmHex(9)), vm.q().shown.map { it.id }.toSet())

        // Earlier {Ana, Bo} call finishes later: must not overwrite {Ana, Bo, Cy}
        seconds(2)
        assertEquals(pThree, vm.q().picks)
        assertEquals(setOf(filmHex(7), filmHex(8), filmHex(9)), vm.q().shown.map { it.id }.toSet())
    }

    @Test
    fun `failed picks falls back to today's order with no why line`() {
        JellytipAdmin.set(true)
        serve { distinctMovies(9) }
        everybodyChecked()
        coEvery { household.picks(setOf(meHex), any()) } returns picksOf(setOf(meHex), 9 to 0.99f, 8 to 0.90f, 7 to 0.80f, why = listOf(HouseholdWhy(HouseholdWhyKind.GENRE, "Crime", setOf(meHex))))
        coEvery { household.picks(setOf(meHex, boHex), any()) } throws IllegalStateException("server down")

        val vm = page()
        assertEquals("For Ana: Crime", QuickNight.why(vm.q().shown[0], vm.q()))
        vm.quickToggle(boHex)
        run()
        assertFalse(vm.q().picking)
        assertNull(vm.q().picks)
        assertEquals(3, vm.q().shown.size)
        assertTrue(vm.q().shown.all { QuickNight.why(it, vm.q()) == null })
    }

    @Test
    fun `passed and played films stay out and chosen finish time stays across picks changes`() {
        JellytipAdmin.set(true)
        serve { distinctMovies(9) }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        val pBoth = picksOf(setOf(meHex, boHex), 1 to 0.99f, 2 to 0.95f, 3 to 0.90f, 4 to 0.85f, 5 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        coEvery { household.picks(setOf(meHex, boHex), any()) } returns pBoth

        val vm = page()
        vm.quickFinish(null)
        val playedFilm = vm.q().shown[0]
        val passedFilm = vm.q().shown[1]
        vm.quickPass(1)
        vm.quickPlay(playedFilm)
        vm.back()
        vm.quickToggle(boHex)
        run()
        assertNull(vm.q().finishBy)
        assertFalse(playedFilm.id in vm.q().slots)
        assertFalse(passedFilm.id in vm.q().slots)
        assertTrue(vm.q().pool.none { it.id == playedFilm.id })
        assertNotEquals(pAna, vm.q().picks)
    }

    @Test
    fun `vote shortlist uses shown cards then next fitting films in chosen order, and Home rows only when fewer than five`() {
        JellytipAdmin.set(true)
        val lib = distinctMovies(7)
        serve { lib }
        everybodyChecked()
        val pBoth = picksOf(setOf(meHex, boHex), 7 to 0.99f, 6 to 0.90f, 5 to 0.80f, 4 to 0.70f, 3 to 0.60f, 2 to 0.50f, 1 to 0.40f)
        coEvery { household.picks(setOf(meHex, boHex), any()) } returns pBoth

        val vm = page()
        vm.quickToggle(boHex)
        run()
        vm.voteOnPhones()
        run()
        val pick = (vm.phase() as Phase.Pick).films.map { it.id }
        assertEquals(listOf(filmHex(7), filmHex(6), filmHex(5), filmHex(4), filmHex(3)), pick)
        coVerify(exactly = 0) { rows.load(any()) }

        // Fewer than 5 fitting films (pass 3 out of 7, leaving 4): falls back to Home rows with same exclusions
        vm.showQuick(reload = false)
        vm.quickPass(0)
        vm.quickPass(0)
        vm.quickPass(0)
        val passed = vm.q().passed
        assertEquals(3, passed.size)
        vm.voteOnPhones()
        run()
        val fallbackPick = (vm.phase() as Phase.Pick).films.map { it.id }
        assertEquals(4, fallbackPick.size)
        assertTrue(fallbackPick.none { it in passed })
        coVerify(exactly = 1) { rows.load("home") }
    }

    @Test
    fun `loading look always ends after reload, failed film load, failed or cancelled picks`() {
        JellytipAdmin.set(true)
        val lib = distinctMovies(9)
        serve { lib }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        val pBoth = picksOf(setOf(meHex, boHex), 4 to 0.99f, 5 to 0.90f, 6 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(3_000)
            pBoth
        }

        // Reload while picking followed by failed film load
        val vm = page()
        vm.quickToggle(boHex)
        run()
        assertTrue(vm.q().picking)
        coEvery { GetItemsRequestHandler.execute(any(), any()) } throws IllegalStateException("offline")
        vm.showQuick(reload = true)
        run()
        assertFalse(vm.q().picking)
        assertEquals(QuickLoad.READY, vm.q().load)
        assertEquals(3, vm.q().shown.size)

        // Reload while picking followed by fast-failing picks
        serve { lib }
        vm.quickToggle(boHex)
        run()
        vm.quickToggle(boHex)
        run()
        assertTrue(vm.q().picking)
        coEvery { household.picks(setOf(meHex, boHex), any()) } returns null
        vm.showQuick(reload = true)
        run()
        assertFalse(vm.q().picking)
        assertEquals(QuickLoad.READY, vm.q().load)
        assertEquals(3, vm.q().shown.size)

        // Cancelled picks call
        coEvery { household.picks(setOf(meHex, boHex, cyHex), any()) } throws CancellationException("cancelled")
        vm.quickToggle(cyHex)
        run()
        assertFalse(vm.q().picking)
        assertEquals(3, vm.q().shown.size)
    }

    @Test
    fun `returning from playback keeps qualifying shown cards and fills only empty places from new picks`() {
        JellytipAdmin.set(true)
        val lib = distinctMovies(9)
        var watched = emptySet<UUID>()
        serve {
            lib.map {
                if (it.id in watched) {
                    it.copy(userData = UserItemDataDto(playbackPositionTicks = 0L, playCount = 1, isFavorite = false, played = true, key = "", itemId = it.id))
                } else {
                    it
                }
            }
        }
        everybodyChecked()
        coEvery { household.picks(setOf(meHex), any()) } returns null

        val vm = page()
        val played = vm.q().film(0)!!
        val keep1 = vm.q().film(1)!!
        val gone2 = vm.q().film(2)!!
        var pNew: HouseholdPicks? = null
        coEvery { household.picks(setOf(meHex), any()) } coAnswers {
            delay(1_000)
            pNew
        }

        // Play slot 0 and mark slot 2 watched while away: shown qualifying cards stay, only slot 2 fills from new picks
        vm.quickPlay(played)
        watched = setOf(gone2.uuid)
        stack.removeAt(stack.lastIndex)
        vm.start()
        run()
        val beforePicks = vm.q().slots
        assertEquals(keep1.id, beforePicks[1])
        assertNotEquals(played.id, beforePicks[0])

        val unshown = (1..9).filter { filmHex(it) !in beforePicks && filmHex(it) != played.id && filmHex(it) != gone2.id }
        pNew = picksOf(setOf(meHex), unshown[0] to 0.99f, unshown[1] to 0.90f, unshown[2] to 0.80f)
        seconds(1)
        assertEquals(beforePicks[0], vm.q().slots[0])
        assertEquals(keep1.id, vm.q().slots[1])
        assertEquals(filmHex(unshown[0]), vm.q().slots[2])
        assertEquals(pNew, vm.q().picks)

        // A tick by the person still replaces all three cards
        val pBoth = picksOf(setOf(meHex, boHex), unshown[1] to 0.99f, unshown[2] to 0.90f, unshown[3] to 0.80f)
        coEvery { household.picks(setOf(meHex, boHex), any()) } returns pBoth
        vm.quickToggle(boHex)
        run()
        assertEquals(setOf(filmHex(unshown[1]), filmHex(unshown[2]), filmHex(unshown[3])), vm.q().shown.map { it.id }.toSet())
    }

    @Test
    fun `vote on phones ignores clicks while loading or picking and leaves out seen films from Home rows`() {
        JellytipAdmin.set(true)
        val genres = listOf("Crime", "Comedy", "Mystery", "Drama", "Sci-Fi", "Horror", "Action")
        val lib =
            (1..7).map { i ->
                movie(id = UUID(3, i.toLong()), name = "Invented Film $i").copy(
                    genres = listOf(genres[i - 1]),
                    runTimeTicks = (if (i == 7) 200L else 100L) * 60_000L * 10_000L,
                    providerIds = mapOf("Tmdb" to "${1000 + i}"),
                )
            }
        serve { lib }
        coEvery { rows.load(any()) } returns
            JellytipRowsAnswer(listOf(JellytipServerRow("for-you", "library", "foryou", "For you", "standard", "movie", lib.map { it.id }, null)), emptySet())
        val seen =
            HouseholdSeen(
                people = people,
                items = mapOf(meHex to emptySet(), boHex to setOf(filmHex(4)), cyHex to emptySet()),
                tmdb = mapOf(meHex to setOf(1006), boHex to setOf(1005)),
            )
        coEvery { household.seen(any()) } returns seen
        profiles(me.id to policy(), boId to policy(), cyId to policy())
        coEvery { household.picks(setOf(meHex), any()) } coAnswers {
            delay(2_000)
            picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        }
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(2_000)
            picksOf(setOf(meHex, boHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        }

        // Ignored while initial films/picks are loading
        val vm = page()
        assertEquals(QuickLoad.LOADING, vm.q().load)
        vm.voteOnPhones()
        run()
        assertEquals(Phase.Quick, vm.phase())
        seconds(2)
        assertEquals(QuickLoad.READY, vm.q().load)

        // Ignored while picks are being looked for after a tick
        vm.quickToggle(boHex)
        run()
        assertTrue(vm.q().picking)
        vm.voteOnPhones()
        run()
        assertEquals(Phase.Quick, vm.phase())
        seconds(2)
        assertFalse(vm.q().picking)

        // Home rows fill leaves out 4 (Bo id), 5 (Bo TMDB), 6 (Ana TMDB) and keeps unseen 7
        vm.voteOnPhones()
        run()
        val bothIds = (vm.phase() as Phase.Pick).films.map { it.id }
        assertEquals(setOf(filmHex(1), filmHex(2), filmHex(3), filmHex(7)), bothIds.toSet())

        // Unreadable seen list for signed-in person: behaves as the three cards (own Jellyfin marks exclude, Home rows still fill)
        val playedFlag = UserItemDataDto(playbackPositionTicks = 0L, playCount = 1, isFavorite = false, played = true, key = "", itemId = lib[5].id)
        serve { lib.mapIndexed { idx, d -> if (idx == 5) d.copy(userData = playedFlag) else d } }
        coEvery { household.seen(any()) } returns
            HouseholdSeen(people, mapOf(boHex to setOf(filmHex(4)), cyHex to emptySet()), mapOf(boHex to setOf(1005)))
        vm.showQuick(reload = true)
        run()
        vm.voteOnPhones()
        run()
        val withUnreadableMe = (vm.phase() as Phase.Pick).films.map { it.id }
        assertEquals(setOf(filmHex(1), filmHex(2), filmHex(3), filmHex(7)), withUnreadableMe.toSet())
    }

    @Test
    fun `a new visit is not bound by the previous visit's picks timeout`() {
        JellytipAdmin.set(true)
        serve { distinctMovies(9) }
        everybodyChecked()
        val pAna =
            picksOf(
                setOf(meHex),
                9 to 0.99f,
                8 to 0.90f,
                7 to 0.80f,
                why = listOf(HouseholdWhy(HouseholdWhyKind.GENRE, "Crime", setOf(meHex))),
            )
        coEvery { household.picks(setOf(meHex), any()) } coAnswers {
            delay(6_000)
            pAna
        }

        val vm = page()
        seconds(4)
        assertTrue(vm.q().picksTimedOut)
        assertNull(vm.q().picks)
        seconds(3)
        assertNull(vm.q().picks)

        vm.quickPlay(vm.q().shown[0])
        vm.back()
        assertFalse(vm.q().picksTimedOut)
        assertEquals(pAna, vm.q().picks)
    }

    @Test
    fun `ticking a chip during reload sends only one picks request for that set`() {
        JellytipAdmin.set(true)
        val lib = distinctMovies(9)
        serve { lib }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        val pBoth = picksOf(setOf(meHex, boHex), 4 to 0.99f, 5 to 0.90f, 6 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        val vm = page()

        coEvery { GetItemsRequestHandler.execute(any(), any()) } coAnswers {
            delay(2_000)
            successQueryResult(lib)
        }
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(1_000)
            pBoth
        }
        vm.showQuick(reload = true)
        run()
        vm.quickToggle(boHex)
        run()
        seconds(2)
        assertFalse(vm.q().picking)
        assertEquals(pBoth, vm.q().picks)
        coVerify(exactly = 1) { household.picks(setOf(meHex, boHex), any()) }

        coEvery { household.picks(setOf(meHex, boHex, cyHex), any()) } returns null
        vm.showQuick(reload = true)
        run()
        vm.quickToggle(cyHex)
        run()
        seconds(2)
        assertFalse(vm.q().picking)
        coVerify(exactly = 1) { household.picks(setOf(meHex, boHex, cyHex), any()) }
    }

    @Test
    fun `under 100m also holds for the films Home adds to the vote`() {
        // 1 to 3 are short, 4 and 5 long, 6 has no known length
        val lib =
            (1..6).map { i ->
                movie(id = UUID(3, i.toLong()), name = "Invented Film $i").copy(
                    runTimeTicks = if (i == 6) null else (if (i <= 3) 90L else 150L) * 60_000L * 10_000L,
                )
            }
        serve { lib }
        everybodyChecked()
        coEvery { rows.load("home") } returns
            JellytipRowsAnswer(listOf(JellytipServerRow("for-you", "library", "foryou", "For you", "standard", "movie", lib.map { it.id }, null)), emptySet())
        val vm = page()
        vm.quickShort(true)
        vm.voteOnPhones()
        run()
        assertEquals(setOf(filmHex(1), filmHex(2), filmHex(3)), (vm.phase() as Phase.Pick).films.map { it.id }.toSet())
    }

    @Test
    fun `any change while getting the vote shortlist cancels it and leaves the page usable`() {
        val lib =
            (1..6).map { i ->
                movie(id = UUID(3, i.toLong()), name = "Invented Film $i").copy(
                    runTimeTicks = (if (i <= 3) 100L else 200L) * 60_000L * 10_000L,
                )
            }
        serve { lib }
        coEvery { household.seen(any()) } returns
            HouseholdSeen(people, mapOf(meHex to emptySet(), boHex to setOf(filmHex(4)), cyHex to emptySet()), emptyMap())
        profiles(me.id to policy(), boId to policy(), cyId to policy())
        coEvery { rows.load("home") } coAnswers {
            delay(2_000)
            JellytipRowsAnswer(listOf(JellytipServerRow("for-you", "library", "foryou", "For you", "standard", "movie", lib.map { it.id }, null)), emptySet())
        }

        val vm = page()
        assertEquals(3, QuickNight.fitting(vm.q()))

        // Tick Bo while vote shortlist is fetching: cancels fetch, clears busy, stays on Quick
        vm.voteOnPhones()
        run()
        assertTrue(vm.state.value.busy)
        vm.quickToggle(boHex)
        run()
        assertFalse(vm.state.value.busy)
        seconds(3)
        assertEquals(Phase.Quick, vm.phase())
        vm.voteOnPhones()
        run()
        seconds(2)
        assertFalse(filmHex(4) in (vm.phase() as Phase.Pick).films.map { it.id })

        // Pass a shown film while fetching: cancels fetch and leaves passed film out when pressed again
        vm.showQuick(reload = false)
        val passedId = vm.q().shown[0].id
        vm.voteOnPhones()
        run()
        assertTrue(vm.state.value.busy)
        vm.quickPass(0)
        run()
        assertFalse(vm.state.value.busy)
        seconds(3)
        assertEquals(Phase.Quick, vm.phase())
        vm.voteOnPhones()
        run()
        seconds(2)
        assertFalse(passedId in (vm.phase() as Phase.Pick).films.map { it.id })

        // Change finish time while fetching: cancels fetch and page stays usable
        vm.showQuick(reload = false)
        vm.voteOnPhones()
        run()
        assertTrue(vm.state.value.busy)
        vm.quickFinish(null)
        run()
        assertFalse(vm.state.value.busy)
        seconds(3)
        assertEquals(Phase.Quick, vm.phase())
        vm.voteOnPhones()
        run()
        seconds(2)
        assertTrue(vm.phase() is Phase.Pick)

        // Play while fetching: cancels fetch and opens playback
        vm.showQuick(reload = false)
        vm.quickFinish(vm.q().choices.last())
        run()
        vm.voteOnPhones()
        run()
        assertTrue(vm.state.value.busy)
        vm.quickPlay(vm.q().shown[0])
        run()
        assertFalse(vm.state.value.busy)
        seconds(3)
        assertEquals(Phase.Quick, vm.phase())
        assertEquals(1, played().size)
    }

    @Test
    fun `loadQuick skips waiting for a discarded picks call and avoids duplicate fetches after a tick`() {
        JellytipAdmin.set(true)
        val lib = distinctMovies(9)
        serve { lib }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 1 to 0.99f, 2 to 0.90f, 3 to 0.80f)
        val pBoth = picksOf(setOf(meHex, boHex), 4 to 0.99f, 5 to 0.90f, 6 to 0.80f)

        // (c) Tick during household.people() on READY revisit sends only one picks request
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        val vmC = page()
        coEvery { household.people() } coAnswers {
            delay(1_000)
            people
        }
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(2_000)
            pBoth
        }
        vmC.showQuick(reload = true)
        run()
        vmC.quickToggle(boHex)
        run()
        seconds(2)
        assertFalse(vmC.q().picking)
        assertEquals(pBoth, vmC.q().picks)
        coVerify(exactly = 1) { household.picks(setOf(meHex, boHex), any()) }

        // (a) Revisit while picking for {Ana, Bo}, then untick Bo during films load: does not wait 4 s for discarded picks
        coEvery { household.people() } returns people
        coEvery { household.picks(setOf(meHex), any()) } returns pAna
        coEvery { household.picks(setOf(meHex, boHex), any()) } coAnswers {
            delay(6_000)
            pBoth
        }
        val vmA = page()
        vmA.quickToggle(boHex)
        run()
        assertTrue(vmA.q().picking)
        coEvery { GetItemsRequestHandler.execute(any(), any()) } coAnswers {
            delay(1_000)
            successQueryResult(lib)
        }
        vmA.showQuick(reload = true)
        run()
        assertEquals(QuickLoad.LOADING, vmA.q().load)
        vmA.quickToggle(boHex)
        run()
        seconds(1)
        assertEquals(QuickLoad.READY, vmA.q().load)
        assertEquals(pAna, vmA.q().picks)
        assertFalse(vmA.q().picking)

        // (b) READY revisit with expired/uncached picks for {Ana}, tick Bo during films load: refreshed films apply without 4 s wait
        serve { lib }
        coEvery { household.picks(setOf(meHex), any()) } returns null
        val vmB = page()
        val played1 =
            UserItemDataDto(playbackPositionTicks = 0L, playCount = 1, isFavorite = false, played = true, key = "", itemId = lib[0].id)
        coEvery { GetItemsRequestHandler.execute(any(), any()) } coAnswers {
            delay(1_000)
            successQueryResult(listOf(lib[0].copy(userData = played1)) + lib.drop(1))
        }
        coEvery { household.picks(setOf(meHex), any()) } coAnswers {
            delay(6_000)
            pAna
        }
        coEvery { household.picks(setOf(meHex, boHex), any()) } returns pBoth
        vmB.showQuick(reload = true)
        run()
        vmB.quickToggle(boHex)
        run()
        seconds(1)
        assertTrue(vmB.q().pool.none { it.id == filmHex(1) })
        assertEquals(pBoth, vmB.q().picks)
    }

    @Test
    fun `Home-row shortlist fill keeps only one copy of a multi-copy film`() {
        val hdId = UUID(3, 10)
        val uhdId = UUID(3, 11)
        val otherId = UUID(3, 12)
        val lib =
            (1..3).map { i ->
                movie(id = UUID(3, i.toLong()), name = "Invented Film $i").copy(
                    runTimeTicks = 100L * 60_000L * 10_000L,
                    providerIds = mapOf("Tmdb" to "${1000 + i}"),
                )
            } +
                listOf(
                    movie(id = hdId, name = "Twin Film HD").copy(runTimeTicks = 200L * 60_000L * 10_000L, providerIds = mapOf("Tmdb" to "777")),
                    movie(id = uhdId, name = "Twin Film 4K").copy(runTimeTicks = 200L * 60_000L * 10_000L, providerIds = mapOf("Tmdb" to "777")),
                    movie(id = otherId, name = "Other Long Film").copy(runTimeTicks = 200L * 60_000L * 10_000L, providerIds = mapOf("Tmdb" to "1012")),
                )
        serve { lib }
        everybodyChecked()
        coEvery { rows.load("home") } returns
            JellytipRowsAnswer(
                listOf(JellytipServerRow("for-you", "library", "foryou", "For you", "standard", "movie", listOf(hdId, uhdId, otherId), null)),
                emptySet(),
            )

        val vm = page()
        vm.voteOnPhones()
        run()
        val pick = (vm.phase() as Phase.Pick).films.map { it.id }
        assertEquals(5, pick.size)
        assertTrue(Household.hex(hdId.toString()) in pick)
        assertFalse(Household.hex(uhdId.toString()) in pick)
        assertTrue(Household.hex(otherId.toString()) in pick)
    }

    @Test
    fun `loadQuick clears quick state when signed out and drops cached picks when admin rights are revoked`() {
        JellytipAdmin.set(true)
        serve { distinctMovies(9) }
        everybodyChecked()
        val pAna = picksOf(setOf(meHex), 9 to 0.99f, 8 to 0.90f, 7 to 0.80f)
        coEvery { household.picks(setOf(meHex), any()) } returns pAna

        val vm = page()
        assertEquals(pAna, vm.q().picks)

        JellytipAdmin.set(false)
        vm.showQuick(reload = true)
        run()
        assertNull(vm.q().picks)

        every { repository.currentUser } returns null
        vm.showQuick(reload = true)
        run()
        assertNull(vm.quick.value)
    }
}
