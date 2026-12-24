package com.github.damontecres.wholphin.jellytip.journeys

import android.content.Context
import android.content.SharedPreferences
import com.github.damontecres.wholphin.data.ServerRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * His order of each journey's strip, on this device: SharedPreferences "jellytip_journeys", key `order.<jellyfinUserId>.<journeyId>`,
 * a JSON array of [JourneyOrder] keys. One store for every place that shows or plays tonight's step (journey page, journeys list
 * hero, Home slide), reached through [JellytipJourneysV1Service.orders].
 */
@Singleton
class JellytipJourneyOrderStore
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val serverRepository: ServerRepository,
    ) {
        private val prefs by lazy { JourneyOrderPrefs(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)) { serverRepository.currentUser?.id?.toString() } }

        /** The film each journey offers this visit, for the same person, in the same file. */
        val picks by lazy { JourneyPicks(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE), { serverRepository.currentUser?.id?.toString() }) }

        fun read(journeyId: String): List<String>? = prefs.read(journeyId)

        /** False when not saved (no signed-in user yet). */
        fun write(
            journeyId: String,
            keys: List<String>?,
        ): Boolean = prefs.write(journeyId, keys)

        companion object {
            const val PREFS = "jellytip_journeys"
        }
    }

/** The storage rules, on any SharedPreferences (tested in JourneyOrderPrefsTest). [userId] null = nobody signed in: nothing read or saved. */
class JourneyOrderPrefs(
    private val prefs: SharedPreferences,
    private val userId: () -> String?,
) {
    fun read(journeyId: String): List<String>? {
        val u = userId()?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { JourneyOrder.decode(prefs.getString(JourneyOrder.storeKey(u, journeyId), null)) }.getOrNull()
    }

    fun write(
        journeyId: String,
        keys: List<String>?,
    ): Boolean {
        // Never under a placeholder user: until the person is known, his order lives only on screen
        val u = userId()?.takeIf { it.isNotBlank() } ?: return false
        val k = JourneyOrder.storeKey(u, journeyId)
        prefs.edit().apply { if (keys.isNullOrEmpty()) remove(k) else putString(k, JourneyOrder.encode(keys)) }.apply()
        return true
    }
}
