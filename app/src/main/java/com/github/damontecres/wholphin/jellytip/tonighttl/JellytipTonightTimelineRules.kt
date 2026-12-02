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
            val endsAtApprox: String? = null,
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
                    "game" -> Slot.Game(title, str(s, "startsAt"), str(s, "timeNote"), s.optBoolean("inProgress", false), str(s, "endsAtApprox"))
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
        nowMs: Long = Long.MIN_VALUE,
    ): Boolean = adultRule && t != null && !t.empty && live(t, nowMs).slots.isNotEmpty()

    fun games(t: Timeline): List<Slot.Game> = t.slots.filterIsInstance<Slot.Game>().distinctBy { chipKey(it) }

    /** The films are ALTERNATIVES: at most two. */
    fun films(t: Timeline): List<Slot.Film> = t.slots.filterIsInstance<Slot.Film>().distinctBy { chipKey(it) }.take(2)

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
        nowMs: Long = Long.MIN_VALUE,
    ): String {
        // "On now" also from local time: a game that has started reads so even when the server's flag is old
        val started = g.inProgress || (ms(g.startsAt)?.let { it <= nowMs } ?: false)
        val tail =
            when {
                started -> "On now"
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

    /** An answer younger than this is not asked for again on a return to Home. */
    const val FRESH_MS = 10 * 60_000L

    /** The longest one timer sleeps (it then looks again); no polling, only "until the next change", at most this far. */
    const val MAX_SLEEP_MS = 15 * 60_000L

    /** A game with no stated end is taken to last this long from its start. */
    const val GAME_FALLBACK_MS = 3 * 60 * 60_000L

    fun fresh(
        fetchedAtMs: Long,
        nowMs: Long,
    ): Boolean = nowMs - fetchedAtMs in 0 until FRESH_MS

    /** Epoch millis of an ISO time with offset; null when missing or unreadable (such a time is ignored, never an error). */
    fun ms(iso: String?): Long? = iso?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

    /** When a chip is over: a game = max(endsAtApprox, start + 3 h), a film = endsBy; null when no time is readable. */
    fun endMs(slot: Slot): Long? =
        when (slot) {
            is Slot.Game -> listOfNotNull(ms(slot.endsAtApprox), ms(slot.startsAt)?.plus(GAME_FALLBACK_MS)).maxOrNull()
            is Slot.Film -> ms(slot.endsBy)
        }

    /** The chips still worth showing at [nowMs] (a chip with no readable end stays). */
    fun live(
        t: Timeline,
        nowMs: Long,
    ): Timeline = t.copy(slots = t.slots.filter { s -> endMs(s)?.let { it > nowMs } ?: true })

    /** The whole row is over: every chip has ended (and at least one end is readable). */
    fun rowExpired(
        nowMs: Long,
        t: Timeline,
    ): Boolean {
        val ends = t.slots.mapNotNull { endMs(it) }
        return ends.isNotEmpty() && nowMs > ends.max()
    }

    /** Milliseconds until the next chip ends or a game starts (so "On now" appears); null when nothing is ahead. One timer, not polling. */
    fun nextChangeMs(
        t: Timeline,
        nowMs: Long,
    ): Long? {
        val points =
            t.slots.flatMap { s ->
                listOfNotNull(endMs(s), (s as? Slot.Game)?.let { ms(it.startsAt) })
            }
        val next = points.filter { it > nowMs }.minOrNull() ?: return null
        return (next - nowMs + 1_000L).coerceIn(1_000L, MAX_SLEEP_MS)
    }

    /** Stable key of a chip (not its position: positions shift when an earlier chip expires). */
    fun chipKey(slot: Slot): String =
        when (slot) {
            is Slot.Game -> "g:" + slot.title + "|" + (slot.startsAt ?: "")
            is Slot.Film -> "f:" + slot.itemId
        }

    /** Where focus goes when the focused chip [gone] is about to leave: the nearest chip that stays (the later one on a tie); null = none stays. */
    fun neighbour(
        oldKeys: List<String>,
        gone: String,
        remaining: List<String>,
    ): String? {
        if (remaining.isEmpty()) return null
        val at = oldKeys.indexOf(gone).takeIf { it >= 0 } ?: return remaining.first()
        return remaining.minByOrNull { k ->
            val d = oldKeys.indexOf(k).let { if (it < 0) Int.MAX_VALUE / 2 else it - at }
            // later chip first on a tie: (abs, 0 for later / 1 for earlier)
            kotlin.math.abs(d) * 2 + (if (d < 0) 1 else 0)
        }
    }

    fun stillSamePerson(
        asked: String,
        now: String,
    ): Boolean = asked.isNotEmpty() && asked == now
}
