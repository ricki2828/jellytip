package com.github.damontecres.wholphin.jellytip.household

import com.github.damontecres.wholphin.data.JellyfinServerDao
import com.github.damontecres.wholphin.data.ServerRepository
import com.github.damontecres.wholphin.jellytip.JellytipAdmin
import com.github.damontecres.wholphin.jellytip.JellytipApi
import com.github.damontecres.wholphin.util.WholphinDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The people with a profile on this TV and the films each has seen. Only for an administrator (the server refuses anybody
 * else); every failure answers null and the screens leave the line out. Kept [KEEP_MS] for the signed-in person.
 */
@Singleton
class JellytipHouseholdService
    @Inject
    constructor(
        private val api: JellytipApi,
        private val serverRepository: ServerRepository,
        private val serverDao: JellyfinServerDao,
    ) {
        private class Kept(
            val who: String,
            val ids: List<String>,
            val atMs: Long,
            val seen: HouseholdSeen?,
        )

        @Volatile
        private var kept: Kept? = null
        private val lock = Mutex()

        /** The signed-in person first, then the TV's other profiles by name. */
        suspend fun people(): List<HouseholdPerson> {
            val me = serverRepository.currentUser ?: return emptyList()
            val all = withContext(WholphinDispatchers.IO) { serverDao.getServer(me.serverId)?.users.orEmpty() }
            return (listOf(me) + all.filter { it.id != me.id }.sortedBy { it.name.orEmpty().lowercase() })
                .mapNotNull { u -> u.name?.takeIf { it.isNotBlank() }?.let { HouseholdPerson(Household.hex(u.id.toString()), it) } }
                .take(MAX_PEOPLE)
        }

        suspend fun seen(nowMs: Long = System.currentTimeMillis()): HouseholdSeen? {
            if (!JellytipAdmin.isAdmin) return null
            val who = serverRepository.currentUser?.id?.toString() ?: return null
            return lock.withLock {
                val people =
                    try {
                        people()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "household: people not read")
                        emptyList()
                    }
                if (people.isEmpty()) return@withLock null
                val ids = people.map { it.id }
                kept?.takeIf { it.who == who && it.ids == ids && nowMs - it.atMs in 0 until (if (it.seen == null) RETRY_MS else KEEP_MS) }?.let { return@withLock it.seen }
                val r = api.userCall("v1/household/seen?users=${ids.joinToString(",")}", timeoutMs = TIMEOUT_MS)
                val seen = r?.takeIf { it.first == 200 }?.let { Household.parse(it.second, people) }
                // Another person signed in while it was out: their screen must not get this answer
                if (serverRepository.currentUser?.id?.toString() != who) return@withLock null
                kept = Kept(who, ids, nowMs, seen)
                seen
            }
        }

        companion object {
            const val KEEP_MS = 5 * 60_000L

            /** After no answer (an older server, offline) it is not asked again on every screen. */
            const val RETRY_MS = 60_000L
            const val TIMEOUT_MS = 15_000L

            /** The server takes at most 12. */
            const val MAX_PEOPLE = 12
        }
    }
