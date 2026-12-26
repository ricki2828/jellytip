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
import com.github.damontecres.wholphin.ui.toServerString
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

            val intent = Intent()
            val result = intentService.prepare(intent)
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

            val intent = Intent()
            val result = intentService.prepare(intent)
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

            val intent = Intent()
            val result = intentService.prepare(intent)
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

            val intent = Intent()
            val result = intentService.prepare(intent)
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

            val intent = Intent()
            val result = intentService.prepare(intent)
            assertTrue(result is IntentResult.Error)

            coVerify(exactly = 0) { serverRepository.tryChangeUser(serverId, userId) }
        }

    @Test
    fun `Test user specified with unprotected profile`() =
        runTest {
            setupPreferences {
                signInAutomatically = true
            }
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(null)
            coEvery { serverRepository.tryChangeUser(serverId, userId) } returns currentUser
            coEvery { serverRepository.restoreLastSession() } returns
                RestoredSession.Success(currentUser)

            val intent =
                Intent().apply {
                    putExtra(IntentService.INTENT_SERVER_ID, serverId.toServerString())
                    putExtra(IntentService.INTENT_USER_ID, userId.toServerString())
                }
            val result = intentService.prepare(intent)
            assertNull(result)

            coVerify(exactly = 1) { serverRepository.tryChangeUser(serverId, userId) }
        }

    @Test
    fun `Test user specified with protected profile`() =
        runTest {
            setupPreferences {
                signInAutomatically = true
            }
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(null)
            coEvery { serverRepository.tryChangeUser(serverId, userId) } returns null
//            coEvery { serverRepository.restoreLastSession() } returns
//                RestoredSession.ServerOnly(protectedCurrentUser.server)

            val intent =
                Intent().apply {
                    putExtra(IntentService.INTENT_SERVER_ID, serverId.toServerString())
                    putExtra(IntentService.INTENT_USER_ID, userId.toServerString())
                }
            val result = intentService.prepare(intent)
            assertTrue(result is IntentResult.Error)

            coVerify(exactly = 1) { serverRepository.tryChangeUser(serverId, userId) }
        }

    @Test
    fun `Test user specified does not exist`() =
        runTest {
            setupPreferences {
                signInAutomatically = true
            }
            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(null)
            coEvery { serverRepository.tryChangeUser(serverId, userId) } returns null

            val intent =
                Intent().apply {
                    putExtra(IntentService.INTENT_SERVER_ID, serverId.toServerString())
                    putExtra(IntentService.INTENT_USER_ID, userId.toServerString())
                }
            val result = intentService.prepare(intent)
            assertTrue(result is IntentResult.Error)

            coVerify(exactly = 1) { serverRepository.tryChangeUser(serverId, userId) }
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
    fun `Test parseIntent with view and switch user`() =
        runTest {
            setupAutoSignInUnprotected()

            val newUserId = UUID.randomUUID()
            val newServerId = UUID.randomUUID()
            val newCurrentUser = currentUser(newServerId, newUserId)

            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(currentUser)
            coEvery {
                serverRepository.tryChangeUser(
                    newServerId,
                    newUserId,
                )
            } returns newCurrentUser

            val intent =
                Intent().apply {
                    action = Intent.ACTION_VIEW
                    putExtra("userId", newUserId.toString())
                    putExtra("serverId", newServerId.toString())
                }
            val result = intentService.parseIntent(intent)
            assertIs<IntentResult.Target>(result)

            val destinations = result.destinations
            assertEquals(0, destinations.size)
            assertTrue(result.addHomeToBackStack)

            coVerify(exactly = 0) { serverRepository.tryChangeUser(serverId, userId) }
            coVerify { serverRepository.tryChangeUser(newServerId, newUserId) }
            coVerify(exactly = 0) { userLibraryApi.getItem(itemId) }
        }

    @Test
    fun `Test parseIntent with view, itemId, and switch user`() =
        runTest {
            setupAutoSignInUnprotected()

            val newUserId = UUID.randomUUID()
            val newServerId = UUID.randomUUID()
            val newCurrentUser = currentUser(newServerId, newUserId)

            every { serverRepository.current } returns MutableStateFlow<CurrentUser?>(currentUser)
            coEvery {
                serverRepository.tryChangeUser(
                    newServerId,
                    newUserId,
                )
            } returns newCurrentUser

            val intent =
                Intent().apply {
                    action = Intent.ACTION_VIEW
                    putExtra("userId", newUserId.toString())
                    putExtra("serverId", newServerId.toString())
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

            coVerify(exactly = 0) { serverRepository.tryChangeUser(serverId, userId) }
            coVerify { serverRepository.tryChangeUser(newServerId, newUserId) }
            coVerify { userLibraryApi.getItem(itemId) }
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

    // ---- "OK to watch" on the screensaver's game card ----

    private fun policy(rating: Int?) =
        mockk<org.jellyfin.sdk.model.api.UserPolicy>(relaxed = true) {
            every { maxParentalRating } returns rating
            every { blockedTags } returns null
            every { blockUnratedItems } returns null
        }

    private fun watch(channel: String? = "p:1") =
        Intent(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.ACTION_WATCH).apply {
            putExtra(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.EXTRA_CHANNEL, channel)
            putExtra(com.github.damontecres.wholphin.jellytip.iptv.SportAmbientIntent.EXTRA_MATCH, "m1")
        }

    /** The app was closed: nobody is signed in until the last session is restored, and the rules are unknown until then. */
    private fun closedApp(
        rating: Int? = null,
        auto: Boolean = true,
        rulesCome: Boolean = true,
    ) {
        com.github.damontecres.wholphin.jellytip.kids.JellytipKids
            .clear()
        val signedIn = MutableStateFlow<CurrentUser?>(null)
        setupPreferences { signInAutomatically = auto }
        every { serverRepository.current } returns signedIn
        coEvery { serverRepository.restoreLastSession() } answers {
            signedIn.value = currentUser
            if (rulesCome) {
                com.github.damontecres.wholphin.jellytip.kids.JellytipKids
                    .set(policy(rating))
            }
            RestoredSession.Success(currentUser)
        }
    }

    @org.junit.After
    fun rulesBack() =
        com.github.damontecres.wholphin.jellytip.kids.JellytipKids
            .clear()

    @Test
    fun `OK to watch with the app closed signs in first, then opens the channel`() =
        runTest {
            closedApp()
            val result = intentService.parseIntent(watch())
            assertIs<IntentResult.Target>(result)
            assertEquals(listOf(Destination.JellytipLiveTvPlayer("p:1", "m1")), result.destinations)
            coVerify(exactly = 1) { serverRepository.restoreLastSession() }
        }

    @Test
    fun `OK to watch never opens a channel for a kid who is signed in by itself`() =
        runTest {
            closedApp(rating = 7)
            assertEquals(IntentResult.NoOp, intentService.parseIntent(watch()))
        }

    @Test
    fun `OK to watch waits for the rules of the profile`() =
        runTest {
            closedApp(rulesCome = false)
            assertEquals(IntentResult.NoOp, intentService.parseIntent(watch()))
        }

    @Test
    fun `OK to watch without auto sign-in or with a PIN is a normal start`() =
        runTest {
            closedApp(auto = false)
            assertEquals(IntentResult.NoOp, intentService.parseIntent(watch()))
            coVerify(exactly = 0) { serverRepository.restoreLastSession() }

            closedApp()
            coEvery { serverRepository.restoreLastSession() } returns RestoredSession.ServerOnly(protectedCurrentUser.server)
            assertEquals(IntentResult.NoOp, intentService.parseIntent(watch()))
        }

    @Test
    fun `OK to watch never chooses the person`() =
        runTest {
            closedApp()
            val intent =
                watch().apply {
                    putExtra(IntentService.INTENT_USER_ID, UUID.randomUUID().toString())
                    putExtra(IntentService.INTENT_SERVER_ID, serverId.toString())
                }
            assertIs<IntentResult.Target>(intentService.parseIntent(intent))
            coVerify(exactly = 0) { serverRepository.tryChangeUser(any(), any()) }
        }

    @Test
    fun `OK to watch with someone signed in opens the channel at once`() =
        runTest {
            setupAutoSignInUnprotected()
            com.github.damontecres.wholphin.jellytip.kids.JellytipKids
                .set(policy(null))
            assertIs<IntentResult.Target>(intentService.parseIntent(watch()))
            assertEquals(IntentResult.NoOp, intentService.parseIntent(watch(channel = null)))
            coVerify(exactly = 0) { serverRepository.restoreLastSession() }
        }
}
