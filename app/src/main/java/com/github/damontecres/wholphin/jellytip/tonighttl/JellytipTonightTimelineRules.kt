package com.github.damontecres.wholphin.jellytip.tonighttl

import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Home "Tonight" row (server: GET /v1/me/tonight/timeline, ~/ai/state/jellytip-tonight-timeline-server-report.md): which answer
 * means what, and every line of text (wording of the web row, ~/ai/state/jellytip-tonighttl-web-report.md). Pure; tested in
 * JellytipTonightTimelineRulesTest. Titles come from the person's own library and guide and are drawn as plain text.
 */
object JellytipTonightTimelineRules {
    const val HEADING = "Tonight"
    const val OR = "or"

    /** Bounded quiet retries after a 503 / other failure while Home stays on screen (delays from JourneysV1.backoffMs). */
    const val MAX_TRIES = 3

    sealed interface Slot {
        data class Game(
            val title: String,
            val startsAt: String?,
            val timeNote: String?,
            val inProgress: Boolean,
        ) : Slot

        data class Film(
            val itemId: String,
            val title: String,
            val year: Int?,
            val runtimeMin: Int?,
            val endsBy: String?,
        ) : Slot
    }

    data class Timeline(
        val empty: Boolean,
        val slots: List<Slot>,
    )

    sealed interface Load {
        data class Ok(
            val timeline: Timeline,
        ) : Load

        /** 404 (and 501): this server has no timeline: no row, no error. Not remembered. */
        data object NotFound : Load

        /** 503, anything else, an unreadable body: no row, a quiet retry, never cached as empty. */
        data object Error : Load
    }

    fun parse(
        status: Int?,
        body: String?,
    ): Load {
        if (status == 404 || status == 501) return Load.NotFound
        if (status != 200 || body == null) return Load.Error
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return Load.Error
        val arr = o.optJSONArray("slots") ?: return Load.Error
        fun str(
            j: JSONObject,
            k: String,
        ): String? = if (j.isNull(k)) null else j.optString(k).takeIf { it.isNotBlank() }

        fun int(
            j: JSONObject,
            k: String,
        ): Int? = if (j.isNull(k)) null else j.optInt(k, 0).takeIf { it > 0 }
        val slots =
            (0 until arr.length()).mapNotNull { i ->
                val s = arr.optJSONObject(i) ?: return@mapNotNull null
                val title = str(s, "title") ?: return@mapNotNull null
                when (s.optString("kind")) {
                    "game" -> Slot.Game(title, str(s, "startsAt"), str(s, "timeNote"), s.optBoolean("inProgress", false))
                    "film" -> str(s, "itemId")?.let { Slot.Film(it, title, int(s, "year"), int(s, "runtimeMin"), str(s, "endsBy")) }
                    else -> null // episodes (and kinds this build does not know) are left out
                }
            }
        return Load.Ok(Timeline(o.optBoolean("empty", false), slots))
    }

    /** The row shows only for an adult, when the answer has something to say. */
    fun visible(
        adultRule: Boolean,
        t: Timeline?,
    ): Boolean = adultRule && t != null && !t.empty && t.slots.isNotEmpty()

    fun games(t: Timeline): List<Slot.Game> = t.slots.filterIsInstance<Slot.Game>()

    /** The films are ALTERNATIVES: at most two. */
    fun films(t: Timeline): List<Slot.Film> = t.slots.filterIsInstance<Slot.Film>().take(2)

    private val clock: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)

    /** "10:40 pm" in [zone]; null when [iso] is missing or unreadable. */
    fun clockText(
        iso: String?,
        zone: ZoneId,
    ): String? {
        val t = iso?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() } ?: return null
        return clock.format(t.atZoneSameInstant(zone)).lowercase(Locale.ENGLISH)
    }

    /** "1 h 52 m", "45 m", "2 h"; null for an unknown length. */
    fun runtimeText(min: Int?): String? =
        when {
            min == null || min <= 0 -> null
            min < 60 -> "$min m"
            min % 60 == 0 -> "${min / 60} h"
            else -> "${min / 60} h ${min % 60} m"
        }

    /** "Home v Away · On now" / "... · Kick-off 7:40 pm" (the server's note as given) / "... · at 7:40 pm" / the title alone. */
    fun gameText(
        g: Slot.Game,
        zone: ZoneId,
    ): String {
        val tail =
            when {
                g.inProgress -> "On now"
                g.timeNote != null -> g.timeNote
                else -> clockText(g.startsAt, zone)?.let { "at $it" }
            }
        return if (tail == null) g.title else "${g.title} · $tail"
    }

    /** "Then: Example Film (2001) · 1 h 52 m · ends by 10:40 pm" (missing parts are left out). */
    fun filmText(
        f: Slot.Film,
        zone: ZoneId,
    ): String {
        val head = "Then: " + (if (f.year != null) "${f.title} (${f.year})" else f.title)
        val parts = listOfNotNull(head, runtimeText(f.runtimeMin), clockText(f.endsBy, zone)?.let { "ends by $it" })
        return parts.joinToString(" · ")
    }

    fun stillSamePerson(
        asked: String,
        now: String,
    ): Boolean = asked.isNotEmpty() && asked == now
}
