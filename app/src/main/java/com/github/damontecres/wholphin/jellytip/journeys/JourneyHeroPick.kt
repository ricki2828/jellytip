package com.github.damontecres.wholphin.jellytip.journeys

/*
 * Which of his journeys is Home's hero slide (web lib/journeysV1 heroJourneyIds / heroJourneyAt / heroJourneyKeep, owner 4-Dec:
 * the slide was always the same journey and the same film). Pure; the service keeps the pin and the counter.
 */
object JourneyHeroPick {
    /**
     * Every active journey with something to play now, in the server's "yours" order (the server's `active` first when "yours"
     * lacks it), each once. Was only `active`, so the slide never changed.
     */
    fun ids(h: JvHome?): List<String> {
        if (h == null) return emptyList()
        val all = if (h.active != null && h.active !in h.yours) listOf(h.active) + h.yours else h.yours
        return all.distinct().filter { id -> h.journeys[id]?.let { it.status == "active" && it.nowIndex != null } == true }
    }

    /** The journey for this app start: one each start, in turn. Null = none. */
    fun at(
        ids: List<String>,
        turn: Int,
    ): String? = if (ids.isEmpty()) null else ids[Math.floorMod(turn, ids.size)]

    /** The pick for the rest of the process: the one already picked while still offered, else the turn's pick. */
    fun keep(
        ids: List<String>,
        picked: String?,
        turn: Int,
    ): String? = if (picked != null && picked in ids) picked else at(ids, turn)

    /** A stored counter that is not a sane number starts from the first. */
    fun turnOf(raw: Int?): Int = raw?.takeIf { it >= 0 } ?: 0

    fun nextTurn(turn: Int): Int = (turn + 1) % 1_000_000

    /**
     * The pin for one process: the turn is read and stored once per person (then incremented for the next start), the pick
     * stays while it is still offered. [read] / [write] are the per-user counter (SharedPreferences in the app).
     */
    class Pin(
        private val read: (String) -> Int?,
        private val write: (String, Int) -> Unit,
    ) {
        private class Mine(
            val turn: Int,
            var picked: String? = null,
        )

        // Per person for the whole process: A -> B -> A neither spends A's counter again nor drops A's pin
        private val mine = HashMap<String, Mine>()

        /** The pick for [user] from [h]. Null home = nothing known yet: no pick, and the pin is kept. */
        @Synchronized
        fun pick(
            user: String,
            h: JvHome?,
        ): String? {
            if (h == null || user.isBlank()) return null
            val m =
                mine.getOrPut(user) {
                    val t = turnOf(runCatching { read(user) }.getOrNull())
                    runCatching { write(user, nextTurn(t)) }
                    Mine(t)
                }
            val id = keep(ids(h), m.picked, m.turn)
            if (id != null) m.picked = id
            return id
        }
    }
}
