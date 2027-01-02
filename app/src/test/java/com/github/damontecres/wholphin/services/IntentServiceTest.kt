package com.github.damontecres.wholphin.services

import android.app.SearchManager
import android.content.Intent
import com.github.damontecres.wholphin.data.CurrentUser
import com.github.damontecres.wholphin.data.RestoredSession
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.preferences.AppPreferences
import com.github.damontecres.wholphin.preferences.UserPreferences
import com.github.damontecres.wholphin.preferences.update
import com.github.damontecres.wholphin.test.assertIs
import com.github.damontecres.wholphin.test.currentUser
import com.github.damontecres.wholphin.test.movie
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import com.github.damontecres.wholphin.ui.nav.Destination
import com.github.damontecres.wholphin.ui.successResponse
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.userLibraryApi
import org.jellyfin.sdk.api.operations.UserLibraryApi
import org.jellyfin.sdk.model.UUID
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class IntentServiceTest {
    private val api: ApiClient = mockk()
    private val serverRepository: ServerRepository = mockk()
    private val userPreferencesService: UserPreferencesService = mockk()
    private val userLibraryApi: UserLibraryApi = mockk()

    lateinit var intentService: IntentService

    private val serverId = UUID.randomUUID()
    private val userId = UUID.randomUUID()
    private val currentUser = currentUser(serverId, userId)
    private val itemId = UUID.randomUUID()

    private val protectedCurrentUser =
        CurrentUser(
            server(serverId),
            user(serverId, userId).copy(pin = "1234"),
        )

    @Before
    fun setup() {
        intentService = IntentService(api, serverRepository, userPreferencesService)
        every { api.userLibraryApi } returns userLibraryApi
        coEvery { serverRepository.lastPerson() } returns null
        coEvery { userLibraryApi.getItem(itemId) } returns successResponse(movie(itemId))
    }

    private fun setupPreferences(block: AppPreferences.Builder.() -> Unit) {
        every { userPreferencesService.flow } returns
            flow {
                emit(
                    UserPreferences(
                        AppPreferences.getDefaultInstance().update(block),
                        null,
                    ),
                )
            }
    }

    private fun setupAutoSignInUnprotected() {
        setupPreferences {
            signInAutomatically = true
        }
        every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(currentUser)
        coEvery { serverRepository.restoreLastSession() } returns
            RestoredSession.Success(currentUser)
        coEvery { serverRepository.tryChangeUser(serverId, userId) } returns currentUser
    }

    @Test
    fun `Test auto sign in with unprotected profile`() =
        runTest {
            setupAutoSignInUnprotected()

            val result = intentService.prepare()
            assertNull(result)

            coVerify { serverRepository.restoreLastSession() }
        }

    @Test
    fun `Test auto sign disabled in with unprotected profile`() =
        runTest {
            setupPreferences {
                signInAutomatically = false
            }
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(currentUser)
            coEvery { serverRepository.restoreLastSession() } returns
                RestoredSession.Success(currentUser)
            coEvery { serverRepository.tryChangeUser(serverId, userId) } returns currentUser

            val result = intentService.prepare()
            assertTrue(result is IntentResult.Error)

            coVerify(exactly = 0) { serverRepository.tryChangeUser(serverId, userId) }
        }

    @Test
    fun `Test auto sign in, hot load, with protected profile`() =
        runTest {
            setupPreferences {
                signInAutomatically = true
            }
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(protectedCurrentUser)
            coEvery { serverRepository.tryChangeUser(serverId, userId) } returns null
            coEvery { serverRepository.restoreLastSession() } returns
                RestoredSession.ServerOnly(protectedCurrentUser.server)

            val result = intentService.prepare()
            assertTrue(result is IntentResult.Error)

            coVerify(exactly = 0) { serverRepository.tryChangeUser(serverId, userId) }
        }

    @Test
    fun `Test auto sign in, cold load, with protected profile`() =
        runTest {
            setupPreferences {
                signInAutomatically = true
            }
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(null)
            coEvery { serverRepository.tryChangeUser(serverId, userId) } returns null
            coEvery { serverRepository.restoreLastSession() } returns
                RestoredSession.ServerOnly(protectedCurrentUser.server)

            val result = intentService.prepare()
            assertTrue(result is IntentResult.Error)

            coVerify(exactly = 1) { serverRepository.restoreLastSession() }
        }

    @Test
    fun `Test auto sign in, no current user`() =
        runTest {
            setupPreferences {
                signInAutomatically = true
            }
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(null)
            coEvery { serverRepository.restoreLastSession() } returns RestoredSession.None
//            coEvery { serverRepository.restoreSession(serverId, userId) } returns protectedCurrentUser

            val result = intentService.prepare()
            assertTrue(result is IntentResult.Error)

            coVerify(exactly = 0) { serverRepository.tryChangeUser(serverId, userId) }
        }

    @Test
    fun `Test parseIntent with view item`() =
        runTest {
            setupAutoSignInUnprotected()

            val intent =
                Intent().apply {
                    action = Intent.ACTION_VIEW
                    putExtra("itemId", itemId.toString())
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Target>(result)

            val destinations = result.destinations
            assertEquals(1, destinations.size)
            assertTrue(result.addHomeToBackStack)
            val first = destinations.first()
            assertIs<Destination.MediaItem>(first)

            assertEquals(itemId, first.itemId)

            coVerify { userLibraryApi.getItem(itemId) }
        }

    @Test
    fun `Test parseIntent with view and no itemId`() =
        runTest {
            setupAutoSignInUnprotected()

            val intent =
                Intent().apply {
                    action = Intent.ACTION_VIEW
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Target>(result)

            val destinations = result.destinations
            assertEquals(0, destinations.size)
            assertTrue(result.addHomeToBackStack)

            coVerify(exactly = 0) { userLibraryApi.getItem(itemId) }
        }

    @Test
    fun `Test parseIntent with search`() =
        runTest {
            setupAutoSignInUnprotected()

            val intent =
                Intent().apply {
                    action = Intent.ACTION_SEARCH
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Target>(result)

            val destinations = result.destinations
            assertEquals(1, destinations.size)
            assertTrue(result.addHomeToBackStack)
            val first = destinations.first()
            assertIs<Destination.Search>(first)

            assertEquals("", first.query)
        }

    @Test
    fun `Test parseIntent with search query`() =
        runTest {
            setupAutoSignInUnprotected()

            val query = "query123"
            val intent =
                Intent().apply {
                    action = Intent.ACTION_SEARCH
                    putExtra(SearchManager.QUERY, query)
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Target>(result)

            val destinations = result.destinations
            assertEquals(1, destinations.size)
            assertTrue(result.addHomeToBackStack)
            val first = destinations.first()
            assertIs<Destination.Search>(first)

            assertEquals(query, first.query)
        }

    @Test
    fun `Test parseIntent with play but no itemId`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)

            val intent =
                Intent().apply {
                    action = IntentService.ACTION_PLAYBACK
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Error>(result)
        }

    @Test
    fun `Test parseIntent with play itemId`() =
        runTest {
            setupAutoSignInUnprotected()

            val intent =
                Intent().apply {
                    action = IntentService.ACTION_PLAYBACK
                    putExtra("itemId", itemId.toString())
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Target>(result)

            val destinations = result.destinations
            assertEquals(2, destinations.size)
            assertTrue(result.addHomeToBackStack)
            val first = destinations.first()
            val second = destinations[1]
            assertIs<Destination.MediaItem>(first)
            assertIs<Destination.Playback>(second)

            assertEquals(itemId, first.itemId)
            assertEquals(itemId, second.itemId)
            assertEquals("no position given: the saved place", first.type, second.placeOf)

            coVerify { userLibraryApi.getItem(itemId) }
        }

    @Test
    fun `Test parseIntent with play itemId and params`() =
        runTest {
            setupAutoSignInUnprotected()

            val position = 4_000L
            val shuffle = true
            val intent =
                Intent().apply {
                    action = IntentService.ACTION_PLAYBACK
                    putExtra("itemId", itemId.toString())
                    putExtra("position", position)
                    putExtra("shuffle", shuffle)
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Target>(result)

            val destinations = result.destinations
            assertEquals(2, destinations.size)
            assertTrue(result.addHomeToBackStack)
            val first = destinations.first()
            val second = destinations[1]
            assertIs<Destination.MediaItem>(first)
            assertIs<Destination.Playback>(second)

            assertEquals(itemId, first.itemId)
            assertEquals(itemId, second.itemId)
            assertEquals(shuffle, second.shuffle)
            assertEquals(position, second.positionMs)
            assertEquals("a position given is the one used", null, second.placeOf)

            coVerify { userLibraryApi.getItem(itemId) }
        }

    @Test
    fun `a continue card asks the server for the place, the card's own can be old`() =
        runTest {
            setupAutoSignInUnprotected()
            com.github.damontecres.wholphin.jellytip.kids.JellytipKids
                .set(
                    mockk<org.jellyfin.sdk.model.api.UserPolicy>(relaxed = true) {
                        every { maxParentalRating } returns null
                        every { blockedTags } returns null
                        every { blockUnratedItems } returns null
                    },
                )
            val intent =
                Intent().apply {
                    putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER, currentUser.user.id.toString())
                    putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_POSITION_MS, 300_000L)
                    putExtra(IntentService.INTENT_ITEM_ID, itemId.toString())
                    putExtra(IntentService.INTENT_ITEM_TYPE, "Movie")
                }
            val result = intentService.parseIntent(intent)
            com.github.damontecres.wholphin.jellytip.kids.JellytipKids
                .clear()
            assertIs<IntentResult.Target>(result)
            val play = result.destinations.last()
            assertIs<Destination.Playback>(play)
            assertEquals(org.jellyfin.sdk.model.api.BaseItemKind.MOVIE, play.placeOf)
            // What the player makes of it: the server's place, not the card's
            val now = movie(itemId).copy(userData = org.jellyfin.sdk.model.api.UserItemDataDto(playbackPositionTicks = 24_000_000_000L, playCount = 0, isFavorite = false, played = false, key = "", itemId = itemId))
            assertEquals(
                2_400_000L,
                com.github.damontecres.wholphin.jellytip.playback.JellytipStartPlace
                    .firstMs(play, com.github.damontecres.wholphin.data.model.BaseItem(now)),
            )
        }

    private fun signedInAs(kid: Boolean) =
        com.github.damontecres.wholphin.jellytip.kids.JellytipKids
            .set(
                mockk<org.jellyfin.sdk.model.api.UserPolicy>(relaxed = true) {
                    every { maxParentalRating } returns if (kid) 0 else null
                    every { blockedTags } returns null
                    every { blockUnratedItems } returns null
                },
            )

    private fun watchLink(
        uri: String,
        withAction: Boolean = true,
    ) = Intent().apply {
        if (withAction) action = IntentService.ACTION_WATCH_LINK
        data = android.net.Uri.parse(uri)
    }

    @After
    fun clearKids() =
        com.github.damontecres.wholphin.jellytip.kids.JellytipKids
            .clear()

    @Test
    fun `a watch link opens the live channel with its match`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            for (withAction in listOf(true, false)) {
                val result = intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1&match=m1", withAction))
                assertIs<IntentResult.Target>(result)
                assertEquals(listOf(Destination.JellytipLiveTvPlayer("p1:1", "m1")), result.destinations)
                assertTrue("Back goes Home", result.addHomeToBackStack)
            }
        }

    @Test
    fun `a watch link without a match opens the channel`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            val result = intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1"))
            assertIs<IntentResult.Target>(result)
            assertEquals(listOf(Destination.JellytipLiveTvPlayer("p1:1", null)), result.destinations)
        }

    @Test
    fun `a watch link never opens a channel for a kid`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = true)
            assertEquals(IntentResult.NoOp, intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1&match=m1")))
            assertEquals("no channel: still no profile list", IntentResult.NoOp, intentService.parseIntent(watchLink("wholphin://watch")))
        }

    @Test
    fun `a watch link never switches the profile`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = true)
            for (who in listOf("userId=$userId&serverId=$serverId", "userId=$userId", "serverId=$serverId")) {
                assertEquals(who, IntentResult.NoOp, intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1&$who")))
            }
            coVerify(exactly = 0) { serverRepository.tryChangeUser(any(), any()) }
        }

    @Test
    fun `a watch link never passes a PIN`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            coEvery { serverRepository.restoreLastSession() } returns RestoredSession.Success(protectedCurrentUser)
            assertTrue(intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1")) is IntentResult.Error)
        }

    @Test
    fun `a watch link without a channel is an error`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            assertTrue(intentService.parseIntent(watchLink("wholphin://watch?match=m1")) is IntentResult.Error)
            assertTrue(intentService.parseIntent(watchLink("wholphin://watch?channel=%20")) is IntentResult.Error)
        }

    private fun searchLink(
        query: String,
        action: String? = Intent.ACTION_VIEW,
    ) = Intent().apply {
        this.action = action
        data = android.net.Uri.parse("wholphin://search$query")
    }

    @Test
    fun `a search link opens search with its words, however it is sent`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_SEARCH, null)) {
                val result = intentService.parseIntent(searchLink("?query=salt%20%26%20tin%20", action))
                assertIs<IntentResult.Target>(result)
                assertEquals("$action", listOf(Destination.Search("salt & tin")), result.destinations)
                assertTrue("Back goes Home", result.addHomeToBackStack)
            }
            for (empty in listOf("", "?query=", "?query=%20")) {
                val result = intentService.parseIntent(searchLink(empty))
                assertIs<IntentResult.Target>(result)
                assertEquals("an empty box", listOf(Destination.Search("")), result.destinations)
            }
        }

    @Test
    fun `a search link keeps the rules for kids, profiles and PINs`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = true)
            assertEquals(IntentResult.NoOp, intentService.parseIntent(searchLink("?query=tin")))
            com.github.damontecres.wholphin.jellytip.kids.JellytipKids.clear()
            assertEquals("not known yet", IntentResult.NoOp, intentService.parseIntent(searchLink("?query=tin")))
            signedInAs(kid = false)
            for (who in listOf("userId=$userId&serverId=$serverId", "userId=$userId", "serverId=$serverId")) {
                assertEquals(who, IntentResult.NoOp, intentService.parseIntent(searchLink("?query=tin&$who")))
            }
            // Nobody signed in, and the link carries the stamp of our own launcher cards: still no way to another profile
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(null)
            val stamped =
                searchLink("?query=tin&userId=$userId&serverId=$serverId")
                    .putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER, userId.toString())
            assertEquals("stamped", IntentResult.NoOp, intentService.parseIntent(stamped))
            coVerify(exactly = 0) { serverRepository.tryChangeUser(any(), any()) }
            coEvery { serverRepository.restoreLastSession() } returns RestoredSession.Success(protectedCurrentUser)
            assertTrue(intentService.parseIntent(searchLink("?query=tin")) is IntentResult.Error)
        }

    /** Every kind of link, sent every way: an address of ours, one nobody knows, or none. */
    private fun everyLink(): Map<String, Intent> {
        val addresses = listOf("view", "play", "watch", "resume", "search", "other", null)
        val actions =
            listOf(
                Intent.ACTION_VIEW,
                Intent.ACTION_SEARCH,
                Intent.ACTION_MAIN,
                "com.github.damontecres.wholphin.PLAYBACK",
                IntentService.ACTION_WATCH_LINK,
                IntentService.ACTION_RESUME_LINK,
                com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.ACTION_WATCH,
                "nobody.knows.THIS",
                null,
            )
        return addresses
            .flatMap { address ->
                actions.map { action ->
                    "$address $action" to
                        Intent().apply {
                            this.action = action
                            putExtra(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.EXTRA_CHANNEL, "p1:1")
                            if (address != null) data = android.net.Uri.parse("wholphin://$address?itemId=$itemId&channel=p1%3A1&kind=movie&id=m1&query=tin")
                        }
                }
            }.toMap()
    }

    private val other = UUID.randomUUID()

    /** Puts a profile in the link; false when it can't be put there. */
    private fun nameProfile(
        how: String,
        link: Intent,
    ): Boolean {
        when (how) {
            "both in the address" -> {
                val address = link.data ?: return false
                link.data =
                    address
                        .buildUpon()
                        .appendQueryParameter("userId", other.toString())
                        .appendQueryParameter("serverId", serverId.toString())
                        .build()
            }

            "only the person" -> {
                link.putExtra("userId", other.toString())
            }

            "only the server" -> {
                link.putExtra("serverId", serverId.toString())
            }

            "the one signed in" -> {
                link.putExtra("userId", userId.toString())
                link.putExtra("serverId", serverId.toString())
            }

            else -> {
                link.putExtra("userId", other.toString())
                link.putExtra("serverId", serverId.toString())
                if (how == "with a launcher card's stamp") {
                    link.putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER, other.toString())
                }
            }
        }
        return true
    }

    @Test
    fun `no link that names a profile switches to it or opens anything`() =
        runTest {
            setupAutoSignInUnprotected()
            coEvery { serverRepository.tryChangeUser(any(), any()) } returns currentUser(serverId, other)
            var tried = 0
            for (who in listOf("a kid", "a grown-up", "not known yet", "nobody")) {
                when (who) {
                    "a kid" -> signedInAs(kid = true)
                    "a grown-up" -> signedInAs(kid = false)
                    else -> com.github.damontecres.wholphin.jellytip.kids.JellytipKids.clear()
                }
                if (who == "nobody") every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(null)
                for (how in listOf("both in the address", "both as extras", "the one signed in", "only the person", "only the server", "with a launcher card's stamp")) {
                    for ((what, link) in everyLink()) {
                        if (!nameProfile(how, link)) continue
                        assertEquals("$who, $how: $what", IntentResult.NoOp, intentService.parseIntent(link))
                        tried++
                    }
                }
            }
            assertEquals("all but the 9 without an address to put it in", 4 * (6 * 7 * 9 - 9), tried)
            coVerify(exactly = 0) { serverRepository.tryChangeUser(any(), any()) }
            coVerify(exactly = 0) { serverRepository.restoreLastSession() }
        }

    /** [everyLink] and a card of our own launcher rows, for [person]. */
    private fun everyLinkAndCard(person: CurrentUser) =
        everyLink() +
            (
                "launcher card" to
                    Intent(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.ACTION_TONIGHT)
                        .putExtra(com.github.damontecres.wholphin.jellytip.tvrow.JellytipTvRows.EXTRA_USER, person.user.id.toString())
            )

    @Test
    fun `no link opens anything in a profile with a PIN, also when it is still the current one`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(protectedCurrentUser)
            for (restored in listOf(RestoredSession.ServerOnly(protectedCurrentUser.server), RestoredSession.Success(protectedCurrentUser))) {
                coEvery { serverRepository.restoreLastSession() } returns restored
                for ((what, link) in everyLinkAndCard(protectedCurrentUser)) {
                    assertTrue(what, intentService.parseIntent(link) !is IntentResult.Target)
                }
            }
        }

    @Test
    fun `no link takes a kid, or somebody not known yet, to the profile list`() =
        runTest {
            setupAutoSignInUnprotected()
            coEvery { userLibraryApi.getItem(itemId) } throws IllegalStateException("not there")
            for (who in listOf("a kid", "not known yet")) {
                if (who == "a kid") signedInAs(kid = true) else com.github.damontecres.wholphin.jellytip.kids.JellytipKids.clear()
                for ((what, link) in everyLinkAndCard(currentUser)) {
                    assertTrue("$who: $what", intentService.parseIntent(link) !is IntentResult.Error)
                }
            }
        }

    @Test
    fun `a launcher card and the screensaver still open for a grown-up without a PIN`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            assertIs<IntentResult.Target>(intentService.parseIntent(everyLinkAndCard(currentUser).getValue("launcher card")))
            val watch =
                Intent(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.ACTION_WATCH)
                    .putExtra(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.EXTRA_CHANNEL, "p1:1")
            val result = intentService.parseIntent(watch)
            assertIs<IntentResult.Target>(result)
            assertEquals(listOf(Destination.JellytipLiveTvPlayer("p1:1", null)), result.destinations)
            signedInAs(kid = true)
            assertEquals("never for a kid", IntentResult.NoOp, intentService.parseIntent(watch))
        }

    private val place = com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart
    private val readPlace = place.read
    private val readRecordingPlace = place.readRecording

    @After
    fun restorePlaces() {
        place.read = readPlace
        place.readRecording = readRecordingPlace
    }

    private fun resumeLink(query: String) =
        Intent(IntentService.ACTION_RESUME_LINK, android.net.Uri.parse("wholphin://resume?$query"))

    @Test
    fun `a resume link plays at the saved place`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            place.read = { id, ep -> IptvPlace(0L, 40_000L).takeIf { (id to ep) in listOf("p:s:1" to "p:e:2", "p:m:3" to null) } }
            place.readRecording = { id -> IptvPlace(90_000L).takeIf { id == "rec" } }
            val expected =
                mapOf(
                    "kind=episode&id=p%3Ae%3A2&series=p%3As%3A1&title=A%20%26%20B&started=1" to
                        Destination.JellytipIptvPlay(title = "A & B", seriesId = "p:s:1", episodeId = "p:e:2", resumeMs = 40_000L),
                    "kind=episode&id=p%3Ae%3A2&series=p%3As%3A1&title=A" to
                        Destination.JellytipIptvPlay(title = "A", seriesId = "p:s:1", episodeId = "p:e:2", resumeMs = 0L),
                    "kind=movie&id=p%3Am%3A3&title=F&started=1" to Destination.JellytipIptvPlay(title = "F", vodId = "p:m:3", resumeMs = 40_000L),
                    "kind=recording&id=rec&title=R&started=1" to Destination.JellytipIptvPlay(title = "R", recordingId = "rec", resumeMs = 90_000L),
                )
            for ((query, destination) in expected) {
                val result = intentService.parseIntent(resumeLink(query))
                assertIs<IntentResult.Target>(result)
                assertEquals(query, listOf(destination), result.destinations)
                assertTrue("Back goes Home", result.addHomeToBackStack)
            }
        }

    @Test
    fun `a place read for one person never starts for the next`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            val current = MutableStateFlow<CurrentUser?>(currentUser)
            every { serverRepository.current } returns current
            place.read = { _, _ ->
                current.value = currentUser(serverId, UUID.randomUUID())
                IptvPlace(90_000L)
            }
            assertEquals(IntentResult.NoOp, intentService.parseIntent(resumeLink("kind=movie&id=m&title=F&started=1")))
        }

    @Test
    fun `a page link opens the title and plays nothing`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            val result = intentService.parseIntent(resumeLink("kind=page&id=p%3As%3A1&title=A"))
            assertIs<IntentResult.Target>(result)
            assertEquals(listOf(Destination.JellytipIptvDetails(id = "p:s:1", title = "A")), result.destinations)
        }

    @Test
    fun `a resume link plays nothing when the place can't be read`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            place.read = { _, _ -> null }
            place.readRecording = { null }
            val episode = intentService.parseIntent(resumeLink("kind=episode&id=e&series=s&title=A&started=1"))
            assertIs<IntentResult.Target>(episode)
            assertEquals(listOf(Destination.JellytipIptvDetails(id = "s", title = "A", pick = true)), episode.destinations)
            assertEquals(place.UNREADABLE, episode.toast)
            val recording = intentService.parseIntent(resumeLink("kind=recording&id=r&title=A"))
            assertIs<IntentResult.Target>(recording)
            assertEquals(emptyList<Destination>(), recording.destinations)
        }

    @Test
    fun `a resume link keeps the rules for kids, profiles and PINs`() =
        runTest {
            setupAutoSignInUnprotected()
            var asked = 0
            place.read = { _, _ ->
                asked++
                IptvPlace(1_000L)
            }
            val movie = "kind=movie&id=m&title=F&started=1"
            signedInAs(kid = true)
            assertEquals(IntentResult.NoOp, intentService.parseIntent(resumeLink(movie)))
            for (who in listOf("userId=$userId&serverId=$serverId", "userId=$userId", "serverId=$serverId")) {
                assertEquals(who, IntentResult.NoOp, intentService.parseIntent(resumeLink("$movie&$who")))
            }
            com.github.damontecres.wholphin.jellytip.kids.JellytipKids.clear()
            for (link in listOf(movie, "kind=page&id=m&title=F")) assertEquals("not known yet: $link", IntentResult.NoOp, intentService.parseIntent(resumeLink(link)))
            signedInAs(kid = false)
            for (broken in listOf("kind=movie", "id=m", "kind=episode&id=e", "kind=other&id=m")) {
                assertEquals(broken, IntentResult.NoOp, intentService.parseIntent(resumeLink(broken)))
            }
            coEvery { serverRepository.restoreLastSession() } returns RestoredSession.Success(protectedCurrentUser)
            assertTrue(intentService.parseIntent(resumeLink(movie)) is IntentResult.Error)
            assertEquals("no place was asked for", 0, asked)
            coVerify(exactly = 0) { serverRepository.tryChangeUser(any(), any()) }
        }

    private val noPin = CurrentUser(server(serverId), user(serverId, userId))
    private val pinned = CurrentUser(noPin.server, noPin.user.copy(pin = "1234"))

    private fun signedIn(person: CurrentUser?) = every { serverRepository.current } returns MutableStateFlow(person)

    /** Every link and card but the start from the icon, for the person with [userId]. */
    private fun everyOpening() = everyLinkAndCard(noPin).filterKeys { it != "null null" && it != "null ${Intent.ACTION_MAIN}" }

    @Test
    fun `a link waits for the PIN and then opens what it opens without a PIN`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            place.read = { _, _ -> IptvPlace(1_000L) }
            var opened = 0
            for (start in listOf("still the current one", "nobody signed in yet")) {
                for ((what, link) in everyOpening()) {
                    signedIn(noPin)
                    coEvery { serverRepository.restoreLastSession() } returns RestoredSession.Success(noPin)
                    val without = intentService.parseIntent(link)
                    // With a PIN the app can't sign in by itself
                    coEvery { serverRepository.restoreLastSession() } returns RestoredSession.ServerOnly(pinned.server)

                    if (start == "still the current one") signedIn(pinned) else signedIn(null)
                    coEvery { serverRepository.lastPerson() } returns pinned
                    assertEquals("$start: $what", IntentResult.Locked(pinned.server), intentService.parseIntent(link))

                    signedIn(pinned)
                    val after = intentService.openWaiting(pinned)
                    when (without) {
                        is IntentResult.Target -> {
                            opened++
                            assertEquals("$start: $what", without, after)
                        }

                        is IntentResult.Error -> {
                            assertEquals("$start: $what", IntentResult.Target(emptyList(), toast = without.message), after)
                        }

                        else -> {
                            assertNull("$start: $what", after)
                        }
                    }
                    assertNull("only once: $what", intentService.openWaiting(pinned))
                }
            }
            assertTrue("$opened opened", opened > 40)
            coVerify(exactly = 0) { serverRepository.tryChangeUser(any(), any()) }
        }

    @Test
    fun `before the PIN a link reads nothing and signs nobody in`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            var asked = 0
            place.read = { _, _ ->
                asked++
                IptvPlace(1_000L)
            }
            signedIn(pinned)
            for ((what, link) in everyOpening()) assertEquals(what, IntentResult.Locked(pinned.server), intentService.parseIntent(link))
            assertEquals(0, asked)
            coVerify(exactly = 0) { serverRepository.restoreLastSession() }
            coVerify(exactly = 0) { serverRepository.tryChangeUser(any(), any()) }
            coVerify(exactly = 0) { userLibraryApi.getItem(any()) }
        }

    @Test
    fun `a waiting link opens for nobody else`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            val somebody = CurrentUser(pinned.server, user(serverId, other))
            signedIn(pinned)
            assertIs<IntentResult.Locked>(intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1")))
            signedIn(somebody)
            assertNull(intentService.openWaiting(somebody))
            signedIn(pinned)
            assertNull("gone for good", intentService.openWaiting(pinned))

            assertIs<IntentResult.Locked>(intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1")))
            assertNull("same person on another server", intentService.openWaiting(CurrentUser(server(other), pinned.user)))

            assertIs<IntentResult.Locked>(intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1")))
            signedIn(somebody)
            assertNull("somebody else signed in meanwhile", intentService.openWaiting(pinned))
        }

    @Test
    fun `a waiting link is forgotten after a while, by a normal start and by a newer link`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            signedIn(pinned)
            var time = 1_000L
            intentService.now = { time }
            val watch = watchLink("wholphin://watch?channel=p1%3A1")
            val channel = listOf(Destination.JellytipLiveTvPlayer("p1:1", null))

            intentService.parseIntent(watch)
            time += IntentService.KEEP_LINK_MS
            assertEquals("just in time", channel, intentService.openWaiting(pinned)?.destinations)
            intentService.parseIntent(watch)
            time += IntentService.KEEP_LINK_MS + 1
            assertNull("too late", intentService.openWaiting(pinned))

            for (icon in listOf(Intent(Intent.ACTION_MAIN), Intent())) {
                intentService.parseIntent(watch)
                assertEquals("the icon is a normal start", IntentResult.NoOp, intentService.parseIntent(icon))
                assertNull(intentService.openWaiting(pinned))
            }

            intentService.parseIntent(watch)
            assertEquals("names a profile", IntentResult.NoOp, intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A2&userId=$userId")))
            assertNull("and does not wait itself", intentService.openWaiting(pinned))

            intentService.parseIntent(watch)
            intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A2"))
            assertEquals(listOf(Destination.JellytipLiveTvPlayer("p1:2", null)), intentService.openWaiting(pinned)?.destinations)
        }

    @Test
    fun `a second link finds the person when the profile list has forgotten them`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            signedIn(null)
            coEvery { serverRepository.lastPerson() } returns pinned
            assertNull("nothing waits", intentService.waitingAt())
            assertIs<IntentResult.Locked>(intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A1")))
            assertEquals(pinned.server, intentService.waitingAt())
            coEvery { serverRepository.lastPerson() } returns null
            assertEquals(IntentResult.Locked(pinned.server), intentService.parseIntent(watchLink("wholphin://watch?channel=p1%3A2")))
            signedIn(pinned)
            assertEquals(listOf(Destination.JellytipLiveTvPlayer("p1:2", null)), intentService.openWaiting(pinned)?.destinations)
            assertNull("nothing waits any more", intentService.waitingAt())
        }

    @Test
    fun `a waiting link keeps the rules for a kid, also with a PIN`() =
        runTest {
            setupAutoSignInUnprotected()
            place.read = { _, _ -> IptvPlace(1_000L) }
            val links = listOf(watchLink("wholphin://watch?channel=p1%3A1"), searchLink("?query=tin"), resumeLink("kind=movie&id=m&title=F&started=1"), resumeLink("kind=page&id=m&title=F"))
            for (who in listOf("a kid", "not known yet")) {
                for (link in links) {
                    if (who == "a kid") signedInAs(kid = true) else com.github.damontecres.wholphin.jellytip.kids.JellytipKids.clear()
                    signedIn(pinned)
                    assertIs<IntentResult.Locked>(intentService.parseIntent(link))
                    assertNull("$who: ${link.data}", intentService.openWaiting(pinned))
                }
            }
        }

    @Test
    fun `a waiting title that can't be fetched says so`() =
        runTest {
            setupAutoSignInUnprotected()
            signedInAs(kid = false)
            signedIn(pinned)
            coEvery { userLibraryApi.getItem(itemId) } throws IllegalStateException("not there")
            assertIs<IntentResult.Locked>(intentService.parseIntent(everyLink().getValue("play null")))
            val said = intentService.openWaiting(pinned)
            assertEquals(emptyList<Destination>(), said?.destinations)
            assertTrue(!said?.toast.isNullOrBlank())
        }
}

private typealias IptvPlace = com.github.damontecres.wholphin.jellytip.iptv.IptvFilmStart.Place
