package com.github.damontecres.wholphin.jellytip.kids

import java.util.concurrent.ConcurrentHashMap

/** What the app knows about the signed-in profile's rules. Unknown shows a loading screen, never any shell. */
enum class KidsRules { Unknown, Adult, Kids }

/** The decision, on plain values (unit tested). */
object KidsRulesLogic {
    /**
     * [policyPresent]: the server's answer carried a policy. A present policy decides (kid or adult). Without one the
     * rules are Unknown, unless THIS user was already known to be an adult earlier in this app session ([cachedAdult]),
     * which spares a loading flash on every return.
     */
    fun resolve(
        policyPresent: Boolean,
        isKid: Boolean,
        cachedAdult: Boolean,
    ): KidsRules =
        when {
            policyPresent && isKid -> KidsRules.Kids
            policyPresent -> KidsRules.Adult
            cachedAdult -> KidsRules.Adult
            else -> KidsRules.Unknown
        }
}

/** Users (by id) whose policy was seen to be an adult in this app session. Never another user's answer, never persisted. */
class KnownAdults {
    private val ids = ConcurrentHashMap.newKeySet<String>()

    fun note(userId: String?) {
        if (!userId.isNullOrBlank()) ids.add(userId)
    }

    fun forget(userId: String?) {
        if (userId != null) ids.remove(userId)
    }

    fun has(userId: String?): Boolean = userId != null && userId in ids
}
