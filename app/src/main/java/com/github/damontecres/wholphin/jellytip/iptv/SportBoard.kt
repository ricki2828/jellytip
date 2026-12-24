package com.github.damontecres.wholphin.jellytip.iptv

import org.json.JSONArray
import org.json.JSONObject

/*
 * The sport board (~/ai/plans/jellytip-sport-board.md): one list of games made by the server, `GET v1/iptv/sport/board`,
 * shown as Home's Sport row and the Sport page. Models and parser only; the words and rules are in SportBoardRules.
 */

enum class BoardSectionId(
    val key: String,
) {
    Live("live"),
    Later("later"),
    Week("week"),
    Replays("replays"),
}

data class BoardTeam(
    val name: String,
    val short: String?,
    val logo: String?,
    /** '#rrggbb', else null. */
    val color: String?,
    /** Only when a fixture gives it (team reminders). */
    val teamId: String?,
)

data class BoardGame(
    /** Opaque; the same between polls and when the game goes from later to live. */
    val key: String,
    val title: String,
    val home: BoardTeam?,
    val away: BoardTeam?,
    val league: String?,
    val leagueKey: String?,
    val sport: String?,
    /** The name "Not interested" is saved under. */
    val sportName: String?,
    /** "Third Test, day 1". */
    val stage: String?,
    /** Epoch s. */
    val start: Long,
    val stop: Long,
    /** live | soon | later | replay */
    val state: String,
    /** False = only the guide says so: never "Live now". */
    val sure: Boolean,
    /** Starred team or followed league. */
    val yours: Boolean,
    /** A starred team plays. */
    val star: Boolean,
    /** Best first; empty = no channel yet. */
    val channels: List<IptvChannel>,
    /** Channel id -> epoch s of its newest failed play. */
    val fails: Map<String, Long>,
    val fid: String?,
    val matchId: String?,
    /** What a reminder is filed under. */
    val eventKey: String?,
    val reminderId: String?,
    val recordingId: String?,
    val recordable: Boolean,
    /** "Full game" | "Highlights" | "Replay", replays only. */
    val note: String?,
    /** The guide programme on the first channel (Record finds it by its exact start); null = none. */
    val slotStart: Long?,
    val slotStop: Long?,
    /** That programme is on now and the channel can play it from the start. */
    val startOver: Boolean,
    /** Set here, never by the server: it left the list while its place is held under the focus. */
    val gone: Boolean = false,
    /** A photo that shows the sport, absolute; null = none, or an older server. */
    val art: String? = null,
) {
    val replay get() = state == "replay"

    /** A finished game: played back from its start on the first channel. No channels = only its score can be shown. */
    val full get() = replay && note == "Full game"
}

/** A league folded into one line; [count] is ALL its games in the section. */
data class BoardGroup(
    val key: String,
    val label: String,
    val count: Int,
)

/** The key of the line for replays past the few the board sends, of leagues without a line of their own (as the web). */
const val BOARD_REST = "*"

data class BoardSection(
    val total: Int,
    val items: List<BoardGame>,
    val groups: List<BoardGroup>,
)

data class SportBoard(
    /** Server clock when it answered. */
    val now: Long,
    val updatedAt: Long,
    val partial: Boolean,
    val row: List<BoardGame>,
    /** Games on now, folded ones included; null = this answer did not say. */
    val liveTotal: Int?,
    /** Null = a Home answer (`view=home`), which has the row only. */
    val sections: Map<BoardSectionId, BoardSection>?,
) {
    fun section(id: BoardSectionId): BoardSection = sections?.get(id) ?: BoardSection(0, emptyList(), emptyList())

    /** Every game sent, by key (the row and the sections hold the same objects' data). */
    val byKey: Map<String, BoardGame> by lazy {
        val out = LinkedHashMap<String, BoardGame>()
        sections?.values?.forEach { s -> s.items.forEach { out[it.key] = it } }
        row.forEach { out[it.key] = it }
        out
    }
}

object SportBoardParse {
    private val STATES = setOf("live", "soon", "later", "replay")

    private fun JSONObject.s(k: String): String? = if (isNull(k)) null else opt(k)?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun JSONObject.l(k: String): Long? = (opt(k) as? Number)?.toLong()

    private fun JSONObject.b(k: String): Boolean = opt(k) == true

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun team(
        o: JSONObject?,
        img: (String) -> String?,
    ): BoardTeam? {
        o ?: return null
        val name = o.s("name") ?: o.s("short") ?: return null
        val hex = o.s("color")?.let { if (it.startsWith("#")) it else "#$it" }
        return BoardTeam(name, o.s("short"), o.s("logo")?.let(img), SportFixtures.hexColour(hex), o.s("teamId"))
    }

    /** Items without a key, title, times or a known state are dropped, and so are repeats of a key (a lazy list needs unique keys). */
    fun games(
        a: JSONArray?,
        img: (String) -> String?,
    ): List<BoardGame> {
        val seen = HashSet<String>()
        return a.objects().mapNotNull { o ->
            val key = o.s("key") ?: return@mapNotNull null
            val title = o.s("title") ?: return@mapNotNull null
            val start = o.l("start") ?: return@mapNotNull null
            val stop = o.l("stop") ?: return@mapNotNull null
            val state = o.s("state")?.takeIf { it in STATES } ?: return@mapNotNull null
            if (!seen.add(key)) return@mapNotNull null
            val fails = HashMap<String, Long>()
            val channels =
                o
                    .optJSONArray("channels")
                    .objects()
                    .mapNotNull { c ->
                        val ch = runCatching { IptvParse.channel(c, img) }.getOrNull() ?: return@mapNotNull null
                        c.optJSONObject("lastFail")?.l("at")?.takeIf { it > 0 }?.let { fails[ch.id] = it }
                        ch
                    }.distinctBy { it.id }
            BoardGame(
                key = key,
                title = title,
                home = team(o.optJSONObject("home"), img),
                away = team(o.optJSONObject("away"), img),
                league = o.s("league"),
                leagueKey = o.s("leagueKey"),
                sport = o.s("sport"),
                sportName = o.s("sportName"),
                stage = o.s("stage"),
                start = start,
                stop = stop,
                state = state,
                sure = o.b("sure"),
                yours = o.b("yours"),
                star = o.b("star"),
                channels = channels,
                fails = fails,
                fid = o.s("fid"),
                matchId = o.s("matchId"),
                eventKey = o.s("eventKey"),
                reminderId = o.s("reminderId"),
                recordingId = o.s("recordingId"),
                recordable = o.b("recordable"),
                note = o.s("note"),
                slotStart = o.l("slotStart"),
                slotStop = o.l("slotStop"),
                startOver = o.b("startOver"),
                art = o.s("art")?.let(img),
            )
        }
    }

    private fun section(
        id: BoardSectionId,
        o: JSONObject?,
        img: (String) -> String?,
    ): BoardSection? {
        val items = games(o?.optJSONArray("items") ?: return null, img)
        val groups =
            o
                .optJSONArray("groups")
                .objects()
                .mapNotNull { g ->
                    val key = g.s("key") ?: return@mapNotNull null
                    val count = g.l("count")?.toInt()?.takeIf { it > 0 } ?: return@mapNotNull null
                    BoardGroup(key, g.s("label") ?: key.uppercase(), count)
                }.distinctBy { it.key }
        val total = o.l("total")?.toInt() ?: items.size
        val folded = groups.map { it.key }.toSet()
        val rest = if (id == BoardSectionId.Replays) total - groups.sumOf { it.count } - items.count { it.leagueKey !in folded } else 0
        return BoardSection(total, items, if (rest > 0) groups + BoardGroup(BOARD_REST, "Replays", rest) else groups)
    }

    /** Null = not a board: a 200 that is something else is a failed answer, never "no games". */
    fun board(
        body: String,
        img: (String) -> String? = { it },
    ): SportBoard? {
        val o = JSONObject(body)
        val now = o.l("now") ?: return null
        val row = o.optJSONArray("row") ?: return null
        val sections = BoardSectionId.entries.mapNotNull { id -> section(id, o.optJSONObject(id.key), img)?.let { id to it } }.toMap()
        return SportBoard(
            now = now,
            updatedAt = o.l("updatedAt") ?: now,
            partial = o.b("partial"),
            row = games(row, img),
            liveTotal = o.optJSONObject("live")?.l("total")?.toInt(),
            sections = sections.takeIf { it.size == BoardSectionId.entries.size },
        )
    }

    /** `?section=…[&group=…]`: `{items: […]}`. */
    fun list(
        body: String,
        img: (String) -> String? = { it },
    ): List<BoardGame>? = JSONObject(body).optJSONArray("items")?.let { games(it, img) }
}
