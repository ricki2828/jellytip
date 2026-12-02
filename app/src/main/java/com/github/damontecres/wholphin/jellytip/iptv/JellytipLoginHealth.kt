package com.github.damontecres.wholphin.jellytip.iptv

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * "IPTV login warning": what to show for the server's additive `login` key on `GET /v1/iptv/providers`
 * (`{state, expiresAt, daysLeft, checkedAt, message}`; absent on a server without it = nothing is shown anywhere).
 * Read only from answers the app already gets: no request, probe or stream is made for it, and which login or host it is
 * is never shown. Pure rules, unit tested.
 */
object JellytipLoginHealth {
    enum class State { Ok, Expiring, Expired, Refused, Down, Unknown }

    data class Health(
        val state: State,
        val daysLeft: Int?,
        val checkedAt: Long?,
        /** The server's own sentence: a fallback only, and only when it is plain (see [plain]). */
        val message: String?,
    )

    /** The `login` object of a providers answer, or null when the key is absent or unreadable (show nothing). */
    fun parse(providersBody: String): Health? =
        runCatching {
            val o = JSONObject(providersBody).optJSONObject("login") ?: return null
            parseObject(o)
        }.getOrNull()

    fun parseObject(o: JSONObject): Health? {
        val state =
            when (o.optString("state")) {
                "ok" -> State.Ok
                "expiring" -> State.Expiring
                "expired" -> State.Expired
                "refused" -> State.Refused
                "down" -> State.Down
                "unknown" -> State.Unknown
                else -> return null
            }
        val days = if (o.isNull("daysLeft") || !o.has("daysLeft")) null else o.optInt("daysLeft", -1).takeIf { it >= 0 }
        val checked = if (o.isNull("checkedAt") || !o.has("checkedAt")) null else o.optLong("checkedAt", -1L).takeIf { it >= 0 }
        return Health(state, days, checked, o.optString("message").takeIf { it.isNotBlank() })
    }

    /** A server sentence is shown only as a fallback and only when it reads as plain words (short, no URL, host or code). */
    fun plain(message: String?): String? =
        message?.trim()?.takeIf { it.isNotEmpty() && it.length <= 120 && !it.contains("://") && !HOSTISH.containsMatchIn(it) }

    private val HOSTISH = Regex("""[A-Za-z0-9-]+\.[A-Za-z]{2,}""")

    private fun expiresIn(days: Int?): String? =
        when {
            days == null -> null
            days <= 0 -> "Your IPTV login expires in less than a day."
            days == 1 -> "Your IPTV login expires in 1 day."
            else -> "Your IPTV login expires in $days days."
        }

    /**
     * The one quiet line on Home (at most once a day per state, see [Ledger]). ok / unknown / absent: nothing.
     * Expired and refused say it plainly; down names the provider generally, never which one.
     */
    fun homeLine(h: Health?): String? =
        when (h?.state) {
            State.Expiring -> expiresIn(h.daysLeft) ?: plain(h.message) ?: "Your IPTV login expires soon."
            State.Expired -> "Your IPTV login has expired."
            State.Refused -> "The provider refused your IPTV login."
            State.Down -> "The IPTV provider isn't answering right now."
            else -> null
        }

    /** The permanent Settings line: always something once the server sends the key (unknown = "Not checked yet"). */
    fun settingsLine(h: Health?): String? =
        when (h?.state) {
            null -> null
            State.Ok -> "Working"
            State.Expiring -> expiresIn(h.daysLeft)?.removePrefix("Your IPTV login ")?.replaceFirstChar { it.uppercase() } ?: "Expires soon"
            State.Expired -> "Expired"
            State.Refused -> "Refused by the provider"
            State.Down -> "The provider isn't answering right now"
            State.Unknown -> "Not checked yet"
        }

    /** True when IPTV content (Live TV, IPTV films) is known to be off: show the card instead of dead streams. */
    fun blocked(h: Health?): Boolean = h?.state == State.Expired || h?.state == State.Refused

    /** The card where IPTV content would be, for expired / refused (null for every other state). */
    fun cardText(h: Health?): String? =
        when (h?.state) {
            State.Expired -> "Your IPTV login has expired. Live TV and IPTV films are off until it is renewed."
            State.Refused -> "The provider refused your IPTV login. Live TV and IPTV films are off until it is fixed."
            else -> null
        }

    /** A "provider is down" note (not a block: the provider may come back by itself). */
    fun downText(h: Health?): String? = if (h?.state == State.Down) "The IPTV provider isn't answering right now." else null

    /** The player's failure sentence when the stored state explains the failure; null = keep the stock text. */
    fun playerFailure(
        code: String?,
        h: Health?,
    ): String? =
        when {
            code == "provider_auth" && h?.state == State.Expired -> cardText(h)
            code == "provider_auth" && h?.state == State.Refused -> cardText(h)
            code == "provider_unreachable" && h?.state == State.Down -> downText(h)
            else -> null
        }

    /** At most one Home notice per state per person per day (epoch day); remembered by the caller (see the store). */
    class Ledger(
        private val shown: MutableMap<String, Long> = HashMap(),
    ) {
        fun snapshot(): Map<String, Long> = shown.toMap()

        /** Stored keys that are not [epochDay] (only today's entries matter; the rest is dropped so the store cannot grow). */
        fun staleKeys(epochDay: Long): List<String> = shown.filterValues { it != epochDay }.keys.toList()

        private fun key(
            user: String,
            state: State,
        ) = "$user|${state.name}"

        fun shouldShow(
            user: String,
            state: State,
            epochDay: Long,
        ): Boolean = shown[key(user, state)] != epochDay

        fun mark(
            user: String,
            state: State,
            epochDay: Long,
        ) {
            shown[key(user, state)] = epochDay
        }
    }

    /** The person's LOCAL calendar day number: [offsetMs] is the zone's offset from UTC at [nowMs]. */
    fun localDay(
        nowMs: Long,
        offsetMs: Int,
    ): Long = Math.floorDiv(nowMs + offsetMs, 86_400_000L)

    /** Whether the Home notice may be drawn at all: a known adult profile, and a line to say. */
    fun mayShowOnHome(
        adultKnown: Boolean,
        h: Health?,
    ): Boolean = adultKnown && homeLine(h) != null
}

/** The last answer per signed-in person, fed by every existing read of `/v1/iptv/providers` (never by a request of its own). */
object JellytipLoginHealthStore {
    /** The signed-in Jellyfin user id, set by ServerRepository where the kids rules are set ("" = nobody: nothing is shown or remembered). */
    @Volatile
    var userId: String = ""

    private val _health = MutableStateFlow<JellytipLoginHealth.Health?>(null)
    val health: StateFlow<JellytipLoginHealth.Health?> = _health

    @Volatile
    private var user: String? = null

    /** The app's providers answer for [userKey]: remember its `login` (absent = forget; a different person's answer replaces). */
    fun feed(
        userKey: String,
        providersBody: String,
    ) {
        user = userKey
        _health.value = JellytipLoginHealth.parse(providersBody)
    }

    /** The person has no IPTV (403 / 404): nothing to show. */
    fun clear(userKey: String) {
        if (user == userKey || user == null) _health.value = null
    }

    /** The health for [userKey] only (a stale answer for the previous person is never shown to the next). */
    fun forUser(userKey: String): JellytipLoginHealth.Health? = if (user == userKey) _health.value else null
}
