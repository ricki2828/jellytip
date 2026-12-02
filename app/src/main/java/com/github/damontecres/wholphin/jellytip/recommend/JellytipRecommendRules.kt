package com.github.damontecres.wholphin.jellytip.recommend

import com.github.damontecres.wholphin.jellytip.kids.KidsRules
import org.json.JSONObject

/*
 * Recommend to a friend, pure rules (server contract ~/ai/state/jellytip-recommend-server-report.md): who may see the feature,
 * what each server answer means, the one-request-per-send guard, and the inbox line texts. Sender text (title, note) is data:
 * shown as plain text, never interpreted. Tested in JellytipRecommendRulesTest.
 */
object JellytipRecommendRules {
    const val NOTE_MAX = 200
    const val TITLE_MAX = 150

    const val BUTTON = "Recommend to…"
    const val PICKER_TITLE = "Recommend to a friend"
    const val NOTE_HINT = "Add a note (optional)"
    const val AVAILABLE = "Available for you"
    const val NOT_AVAILABLE = "Not in your library yet"
    const val FAILED = "This may not have sent. Try again."
    const val RATE_LIMITED = "You've sent a lot today. Try again tomorrow."
    const val PICK_AGAIN = "Pick someone else."
    const val COULDNT_OPEN = "Couldn't open it right now. Try again."
    const val OPEN = "Open"
    const val DISMISS = "Dismiss"
    const val SENT_HEADING = "Sent"
    const val TAKE_BACK = "Take back"
    const val TAKE_BACK_FAILED = "That may not have gone through. Check Sent."
    const val SENT_LOAD_FAILED = "Couldn't load Sent. Try again."
    const val REFRESH_FAILED = "Couldn't refresh. Try again."

    /** Only a signed-in adult sees the feature; kids and not-yet-known rules never do, and make no request. */
    fun mayUse(rules: KidsRules): Boolean = rules == KidsRules.Adult

    /** The TMDB id of a library item from its provider ids (key case varies); null = it can't be recommended. */
    fun tmdbOf(providerIds: Map<String, String?>?): Int? =
        providerIds?.entries?.firstOrNull { it.key.equals("Tmdb", true) }?.value?.toIntOrNull()?.takeIf { it > 0 }

    fun sentText(name: String) = "Sent to $name"

    fun alreadySentText(name: String) = "You already sent this to $name."

    fun fromLine(name: String) = "From $name"

    /** "The Matrix (1999)" */
    fun titleLine(
        title: String,
        year: Int?,
    ) = if (year != null && year > 0) "$title ($year)" else title

    /** Blank = no note; plain text capped at [NOTE_MAX] (the server strips control characters too). */
    fun note(raw: String?): String? =
        raw
            ?.map { if (it.isISOControl()) ' ' else it }
            ?.joinToString("")
            ?.trim()
            ?.take(NOTE_MAX)
            ?.takeIf { it.isNotEmpty() }

    /** null = nothing shown (the lookup failed on the server: not an error). */
    fun availabilityText(a: Availability?): String? =
        when {
            a == null -> null
            a.library != null || a.iptv -> AVAILABLE
            else -> NOT_AVAILABLE
        }

    data class Availability(
        val library: String?,
        val iptv: Boolean,
    )

    data class Friend(
        val id: String,
        val name: String,
    )

    data class Rec(
        val id: String,
        val from: Friend,
        /** movie | series */
        val media: String,
        val tmdbId: Int?,
        val title: String,
        val year: Int?,
        val note: String?,
        val read: Boolean,
        val available: Availability?,
    )

    data class Inbox(
        val recs: List<Rec>,
        val unread: Int,
    )

    /** What a friends answer means. Hidden = this person can't use the feature (kid 403, route 404): no button, no error. */
    sealed interface Friends {
        data class Ok(
            val friends: List<Friend>,
        ) : Friends

        data object Hidden : Friends

        data object Error : Friends
    }

    fun friends(
        status: Int?,
        body: String?,
    ): Friends {
        if (status == 403 || status == 404) return Friends.Hidden
        if (status != 200 || body == null) return Friends.Error
        val arr = runCatching { JSONObject(body).optJSONArray("friends") }.getOrNull() ?: return Friends.Error
        val out = mutableListOf<Friend>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val name = o.optString("name").takeIf { it.isNotBlank() } ?: continue
            out += Friend(id, name)
        }
        return Friends.Ok(out)
    }

    /** The button shows only for a signed-in adult who has at least one friend to send to. */
    fun buttonVisible(
        rules: KidsRules,
        f: Friends?,
    ): Boolean = mayUse(rules) && f is Friends.Ok && f.friends.isNotEmpty()

    /** What a send answer means for the person. */
    sealed interface SendResult {
        data class Sent(
            val existing: Boolean,
        ) : SendResult

        /** The button goes away, no error text (kid / route missing). */
        data object Hidden : SendResult

        /** A definite refusal with its own words (retrying the same pick will not help). */
        data class Refused(
            val text: String,
        ) : SendResult

        /** Timeout / 5xx: it may or may not have arrived; the same request is safe to repeat (server idempotent). */
        data object MayNotHaveSent : SendResult
    }

    fun sendResult(
        status: Int?,
        body: String?,
    ): SendResult =
        when (status) {
            200 -> SendResult.Sent(existing = runCatching { JSONObject(body ?: "").optBoolean("existing", false) }.getOrDefault(false))
            403, 404 -> SendResult.Hidden
            400 -> SendResult.Refused(PICK_AGAIN)
            429 -> SendResult.Refused(RATE_LIMITED)
            else -> SendResult.MayNotHaveSent
        }

    /** The one-request guard: a second press of the same send while it is in flight is not a second request. */
    class SendGate {
        private var key: String? = null

        /** true = go ahead (and the send is now in flight); false = the same send is already under way. */
        fun begin(
            friendId: String,
            media: String,
            tmdbId: Int?,
        ): Boolean {
            if (key != null) return false
            key = "$friendId|$media|$tmdbId"
            return true
        }

        fun end() {
            key = null
        }
    }

    /** The JSON body of a send (note omitted when blank). */
    fun sendBody(
        to: String,
        media: String,
        tmdbId: Int,
        title: String,
        year: Int?,
        note: String?,
    ): String {
        val o =
            JSONObject()
                .put("to", to)
                .put("media", media)
                .put("tmdbId", tmdbId)
                .put("title", title.take(TITLE_MAX))
        if (year != null && year > 0) o.put("year", year)
        note(note)?.let { o.put("note", it) }
        return o.toString()
    }

    sealed interface InboxLoad {
        data class Ok(
            val inbox: Inbox,
        ) : InboxLoad

        data object Hidden : InboxLoad

        /** A failed read is never shown as an empty inbox: retry with backoff. */
        data object Error : InboxLoad
    }

    fun inbox(
        status: Int?,
        body: String?,
    ): InboxLoad {
        if (status == 403 || status == 404) return InboxLoad.Hidden
        if (status != 200 || body == null) return InboxLoad.Error
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return InboxLoad.Error
        val arr = root.optJSONArray("recommendations") ?: return InboxLoad.Error
        val out = mutableListOf<Rec>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val from = o.optJSONObject("from") ?: continue
            val title = o.optString("title").takeIf { it.isNotBlank() } ?: continue
            val av =
                o.optJSONObject("available")?.let {
                    Availability(it.optString("library").takeIf { s -> s.isNotBlank() && !it.isNull("library") }, it.optBoolean("iptv", false))
                }
            out +=
                Rec(
                    id = id,
                    from = Friend(from.optString("id"), from.optString("name").ifBlank { "a friend" }),
                    media = if (o.optString("media") == "series") "series" else "movie",
                    tmdbId = o.optInt("tmdbId", 0).takeIf { it > 0 },
                    title = title,
                    year = o.optInt("year", 0).takeIf { it > 0 },
                    note = note(o.optString("note").takeIf { !o.isNull("note") }),
                    read = o.optBoolean("read", false),
                    available = av,
                )
        }
        return InboxLoad.Ok(Inbox(out, out.count { !it.read }))
    }

    /** One recommendation the person sent (box=out). The server never says whether it was opened, so there is no seen state. */
    data class Sent(
        val id: String,
        val to: Friend,
        val media: String,
        val tmdbId: Int?,
        val title: String,
        val year: Int?,
        val note: String?,
    )

    sealed interface OutboxLoad {
        data class Ok(
            val sent: List<Sent>,
        ) : OutboxLoad

        /** 403 / 404: this person or server has no Sent list: no section, no error. */
        data object Hidden : OutboxLoad

        data object Error : OutboxLoad
    }

    fun outbox(
        status: Int?,
        body: String?,
    ): OutboxLoad {
        if (status == 403 || status == 404) return OutboxLoad.Hidden
        if (status != 200 || body == null) return OutboxLoad.Error
        val arr = runCatching { JSONObject(body).optJSONArray("recommendations") }.getOrNull() ?: return OutboxLoad.Error
        val out = mutableListOf<Sent>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val to = o.optJSONObject("to") ?: continue
            val title = o.optString("title").takeIf { it.isNotBlank() } ?: continue
            out +=
                Sent(
                    id = id,
                    to = Friend(to.optString("id"), to.optString("name").ifBlank { "a friend" }),
                    media = if (o.optString("media") == "series") "series" else "movie",
                    tmdbId = o.optInt("tmdbId", 0).takeIf { it > 0 },
                    title = title,
                    year = o.optInt("year", 0).takeIf { it > 0 },
                    note = note(o.optString("note").takeIf { !o.isNull("note") }),
                )
        }
        return OutboxLoad.Ok(out)
    }

    fun toLine(name: String) = "To $name"

    /** A take-back answer: 200 and 404 (already gone) both end with the row gone; anything else may not have gone through. */
    fun takeBackGone(status: Int?): Boolean = status == 200 || status == 404

    /** What happens when a row is opened: its library item, else an IPTV details lookup, else nothing to open. */
    sealed interface OpenTarget {
        data class Library(
            val itemId: String,
        ) : OpenTarget

        data object Iptv : OpenTarget

        data object None : OpenTarget
    }

    fun openTarget(r: Rec): OpenTarget =
        when {
            r.available?.library != null -> OpenTarget.Library(r.available.library)
            r.available?.iptv == true && r.tmdbId != null -> OpenTarget.Iptv
            else -> OpenTarget.None
        }

    /** An answer for a previous person is dropped: [asked] was read before the request, [now] after it. */
    fun stillSamePerson(
        asked: String,
        now: String,
    ): Boolean = asked.isNotEmpty() && asked == now
}
