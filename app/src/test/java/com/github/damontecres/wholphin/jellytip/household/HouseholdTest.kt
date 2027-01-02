package com.github.damontecres.wholphin.jellytip.household

import com.github.damontecres.wholphin.data.JellyfinServerDao
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.data.model.JellyfinServerUsers
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.test.server
import com.github.damontecres.wholphin.test.user
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class HouseholdTest {
    private val ana = HouseholdPerson("a".repeat(32), "Ana")
    private val bo = HouseholdPerson("b".repeat(32), "Bo")
    private val cy = HouseholdPerson("c".repeat(32), "Cy")
    private val film = "0f".repeat(16)
    private val dashed = "0F0F0F0F-0F0F-0F0F-0F0F-0F0F0F0F0F0F"

    private fun answer(people: String) = Household.parse("""{"people":[$people],"failed":["${cy.id}"],"plex":true}""", listOf(bo, ana, cy))!!

    private val seen = answer("""{"id":"${ana.id}","items":["$film"],"tmdb":[101]},{"id":"${bo.id}","items":[],"tmdb":[]}""")

    @Test
    fun anEmailAddressIsNotShownAsAName() {
        assertEquals("Ana", Household.shownName("ana.lee@example.org"))
        assertEquals("Bo", Household.shownName("bo@example.org"))
        assertEquals("Cy 2", Household.shownName(" Cy 2 "))
        assertEquals("cy.k", Household.shownName("cy.k"))
        assertEquals("@", Household.shownName("@"))
    }

    @Test
    fun `colliding shown first names are told apart without showing full e-mail addresses`() =
        runTest {
            val initials =
                Household.people(
                    listOf(
                        ana.id to "ana.lee@example.org",
                        bo.id to "ana.kim@example.org",
                        cy.id to "bo@example.org",
                    ),
                )
            assertEquals(listOf("Ana L", "Ana K", "Bo"), initials.map { it.name })

            val sameInitial =
                Household.people(
                    listOf(
                        ana.id to "ana.lee@example.org",
                        bo.id to "ana.lin@example.org",
                    ),
                )
            assertEquals(listOf("Ana Lee", "Ana Lin"), sameInitial.map { it.name })

            val singleAndTwo =
                Household.people(
                    listOf(
                        ana.id to "ana@example.org",
                        bo.id to "ana.lee@example.org",
                    ),
                )
            assertEquals(listOf("Ana", "Ana L"), singleAndTwo.map { it.name })

            val sameLocal =
                Household.people(
                    listOf(
                        ana.id to "ana@home.example",
                        bo.id to "ana@work.example",
                    ),
                )
            assertEquals(listOf("Ana", "Ana 2"), sameLocal.map { it.name })
            assertTrue((initials + sameInitial + singleAndTwo + sameLocal).none { '@' in it.name })

            val sid = UUID(1, 1)
            val u1 = user(serverId = sid, userId = UUID(2, 1)).copy(name = "ana.lee@example.org")
            val u2 = user(serverId = sid, userId = UUID(2, 2)).copy(name = "ana.kim@example.org")
            val api = mockk<JellytipApi>()
            val repo = mockk<ServerRepository>(relaxed = true)
            val dao = mockk<JellyfinServerDao>(relaxed = true)
            every { repo.currentUser } returns u1
            every { dao.getServer(sid) } returns JellyfinServerUsers(server(sid), listOf(u1, u2))
            val service = JellytipHouseholdService(api, repo, dao)
            assertEquals(listOf("Ana L", "Ana K"), service.people().map { it.name })
        }

    @Test
    fun `a film is seen by its library id or by its TMDB id`() {
        assertEquals(true, seen.saw(ana.id, dashed, null))
        assertEquals(true, seen.saw(ana.id, null, 101))
        assertEquals(false, seen.saw(ana.id, "1".repeat(32), 7))
        assertEquals(listOf("Ana"), seen.others(bo.id, dashed, null))
        assertEquals(emptyList<String>(), seen.others(ana.id, dashed, null))
    }

    @Test
    fun `a person the server could not read is unknown, never unseen`() {
        assertNull(seen.saw(cy.id, film, 101))
        assertTrue(seen.unseenByAll(listOf(ana.id, bo.id), "1".repeat(32), 7))
        assertFalse(seen.unseenByAll(listOf(ana.id, bo.id, cy.id), "1".repeat(32), 7))
        assertFalse(seen.unseenByAll(listOf(ana.id, bo.id), film, null))
        assertFalse(seen.unseenByAll(emptyList(), film, null))
        // No list of films in the answer is not an empty list
        assertFalse(answer("""{"id":"${ana.id}"}""").known(ana.id))
    }

    @Test
    fun `somebody who was not asked for is dropped`() {
        val r = answer("""{"id":"${"d".repeat(32)}","items":["$film"],"tmdb":[]}""")
        assertTrue(r.items.isEmpty())
    }

    @Test
    fun `anything else is no answer`() {
        listOf(null, "", "[]", """{"error":"admin only"}""").forEach { assertNull(Household.parse(it, listOf(ana))) }
    }

    @After
    fun tearDown() {
        JellytipAdmin.set(false)
    }

    @Test
    fun `the words`() {
        assertEquals("Seen by Ana · Unseen for Bo", Household.line(listOf("Ana"), "Bo", false))
        assertEquals("Seen by Ana, Cy and Bo", Household.line(listOf("Ana", "Cy"), "Bo", true))
        assertEquals("Seen by Ana, Cy and Dee", Household.line(listOf("Ana", "Cy", "Dee"), null, false))
        assertEquals("Seen by Ana, Cy and 2 others", Household.line(listOf("Ana", "Cy", "Dee"), "Bo", true))
        assertEquals("Unseen for Bo", Household.line(emptyList(), "Bo", false))
        assertNull(Household.line(emptyList(), " ", false))
    }

    @Test
    fun `parsePicks reads scores, unknown people, why reasons and matches by library or tmdb id`() {
        val json =
            """{"users":["${ana.id}","${bo.id}","${cy.id}"],"unknown":["${cy.id}"],"films":[""" +
                """{"id":"$film","tmdb":101,"score":0.87,"fit":{"${ana.id}":0.9,"${bo.id}":0.8},""" +
                """"why":[{"kind":"genre","name":"Crime","for":["${ana.id}","${bo.id}"]},""" +
                """{"kind":"person","name":"Maren Sol","for":["${ana.id}"]},""" +
                """{"kind":"list","name":"","for":["${bo.id}"]}]},""" +
                """{"id":"${"2".repeat(32)}","tmdb":null,"score":0.5,"fit":{},"why":[]}]}"""
        val picks = Household.parsePicks(json, listOf(bo.id, ana.id, cy.id))
        assertNotNull(picks)
        assertEquals(setOf(ana.id, bo.id, cy.id), picks!!.users)
        assertEquals(setOf(cy.id), picks.unknown)
        assertEquals(2, picks.films.size)
        val first = picks.forFilm(listOf(film), null)!!
        assertEquals(0.87f, first.score, 0.0001f)
        assertEquals(3, first.why.size)
        assertEquals(HouseholdWhyKind.GENRE, first.why[0].kind)
        assertEquals("Crime", first.why[0].name)
        assertEquals(setOf(ana.id, bo.id), first.why[0].forUsers)
        assertEquals(HouseholdWhyKind.PERSON, first.why[1].kind)
        assertEquals(HouseholdWhyKind.LIST, first.why[2].kind)
        assertEquals(first, picks.forFilm(listOf("9".repeat(32)), 101))
        assertNull(picks.forFilm(listOf("9".repeat(32)), 999))
    }

    @Test
    fun `parsePicks rejects wrong users, missing films or error bodies and allows empty films`() {
        val empty = Household.parsePicks("""{"users":["${ana.id}"],"unknown":["${ana.id}"],"films":[]}""", listOf(ana.id))
        assertNotNull(empty)
        assertTrue(empty!!.films.isEmpty())
        assertEquals(setOf(ana.id), empty.unknown)
        assertNull(Household.parsePicks("""{"users":["${ana.id}"],"unknown":[],"films":[]}""", listOf(ana.id, bo.id)))
        assertNull(Household.parsePicks("""{"users":["${ana.id}"]}""", listOf(ana.id)))
        listOf(null, "", "[]", """{"error":"admin only"}""").forEach { assertNull(Household.parsePicks(it, listOf(ana.id))) }
    }

    @Test
    fun `parsePicks reads failed separately from unknown and treats missing failed as empty`() {
        val extra = "d".repeat(32)
        val withFailed =
            Household.parsePicks(
                """{"users":["${ana.id}","${bo.id}","${cy.id}"],"unknown":["${bo.id}"],"failed":["${cy.id}","$extra"],"films":[]}""",
                listOf(ana.id, bo.id, cy.id),
            )
        assertNotNull(withFailed)
        assertEquals(setOf(bo.id), withFailed!!.unknown)
        assertEquals(setOf(cy.id), withFailed.failed)

        val withoutFailed =
            Household.parsePicks(
                """{"users":["${ana.id}","${bo.id}"],"unknown":["${bo.id}"],"films":[]}""",
                listOf(ana.id, bo.id),
            )
        assertNotNull(withoutFailed)
        assertEquals(setOf(bo.id), withoutFailed!!.unknown)
        assertTrue(withoutFailed.failed.isEmpty())
    }

    @Test
    fun `service picks caches 5 minutes per set, refuses non-admin, returns null on failure and drops on user switch`() =
        runTest {
            val api = mockk<JellytipApi>()
            val repo = mockk<ServerRepository>(relaxed = true)
            val dao = mockk<JellyfinServerDao>(relaxed = true)
            val service = JellytipHouseholdService(api, repo, dao)
            val u1 = user(serverId = UUID(1, 1), userId = UUID(2, 1))
            val u2 = user(serverId = UUID(1, 1), userId = UUID(2, 2))
            every { repo.currentUser } returns u1
            val bodyBoth = """{"users":["${ana.id}","${bo.id}"],"unknown":[],"films":[{"id":"$film","tmdb":101,"score":0.8,"fit":{},"why":[]}]}"""
            val bodyAna = """{"users":["${ana.id}"],"unknown":[],"films":[]}"""
            coEvery { api.userCall("v1/household/picks?users=${ana.id},${bo.id}", any(), any(), any(), any()) } returns (200 to bodyBoth)
            coEvery { api.userCall("v1/household/picks?users=${ana.id}", any(), any(), any(), any()) } returns (200 to bodyAna)

            // Non-administrator: refused without calling the server
            JellytipAdmin.set(false)
            assertNull(service.picks(listOf(ana.id, bo.id), nowMs = 1_000L))
            coVerify(exactly = 0) { api.userCall(any(), any(), any(), any(), any()) }

            // Administrator: fetched once, cached for 5 minutes regardless of id order, separate per set
            JellytipAdmin.set(true)
            val p1 = service.picks(listOf(bo.id, ana.id), nowMs = 1_000L)
            assertNotNull(p1)
            val p2 = service.picks(listOf(ana.id, bo.id), nowMs = 1_000L + JellytipHouseholdService.KEEP_MS - 1L)
            assertEquals(p1, p2)
            coVerify(exactly = 1) { api.userCall("v1/household/picks?users=${ana.id},${bo.id}", any(), any(), any(), any()) }
            assertNotNull(service.picks(listOf(ana.id), nowMs = 2_000L))
            // Expired after 5 minutes: fetched again
            assertNotNull(service.picks(listOf(ana.id, bo.id), nowMs = 1_000L + JellytipHouseholdService.KEEP_MS))
            coVerify(exactly = 2) { api.userCall("v1/household/picks?users=${ana.id},${bo.id}", any(), any(), any(), any()) }

            // Failure returns null and is not cached
            coEvery { api.userCall("v1/household/picks?users=${cy.id}", any(), any(), any(), any()) } returns (503 to """{"error":"no data"}""")
            assertNull(service.picks(listOf(cy.id), nowMs = 10_000L))
            coEvery { api.userCall("v1/household/picks?users=${cy.id}", any(), any(), any(), any()) } throws IllegalStateException("offline")
            assertNull(service.picks(listOf(cy.id), nowMs = 11_000L))

            // Another person signs in while the call is out: answer is dropped and not cached
            var active = u1
            every { repo.currentUser } answers { active }
            val bodyBo = """{"users":["${bo.id}"],"unknown":[],"films":[]}"""
            coEvery { api.userCall("v1/household/picks?users=${bo.id}", any(), any(), any(), any()) } coAnswers {
                active = u2
                200 to bodyBo
            }
            assertNull(service.picks(listOf(bo.id), nowMs = 20_000L))
            // New user still fetches cleanly (previous user's answer was not cached)
            coEvery { api.userCall("v1/household/picks?users=${bo.id}", any(), any(), any(), any()) } returns (200 to bodyBo)
            assertNotNull(service.picks(listOf(bo.id), nowMs = 21_000L))
            coVerify(exactly = 2) { api.userCall("v1/household/picks?users=${bo.id}", any(), any(), any(), any()) }
        }
}
