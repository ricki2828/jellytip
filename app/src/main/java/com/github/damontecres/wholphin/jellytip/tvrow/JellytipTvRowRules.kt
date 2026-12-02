package com.github.damontecres.wholphin.jellytip.tvrow

import com.github.damontecres.wholphin.jellytip.kids.KidsRules

/**
 * What the Android TV home screen rows (Watch Next, Recently added, Tonight) may show. The launcher is visible to everyone at
 * the TV and outside the profile picker, so everything is gated on the signed-in profile being a known adult. Pure rules,
 * unit tested. Publishing makes no provider request and no card ever starts a stream.
 */
object JellytipTvRowRules {
    enum class Gate {
        /** An adult is signed in: publish. */
        Publish,

        /** Nobody, or a kids profile: delete every row now. */
        Clear,

        /** Rules not known yet: publish nothing, delete nothing (a transient failure must not wipe the rows). */
        Hold,
    }

    fun gate(
        rules: KidsRules,
        userId: String?,
        /** The "Show on the TV home screen" switch ([enabled]). */
        enabled: Boolean = true,
    ): Gate =
        when {
            userId.isNullOrBlank() || !enabled -> Gate.Clear
            rules == KidsRules.Unknown -> Gate.Hold
            rules == KidsRules.Kids -> Gate.Clear
            else -> Gate.Publish
        }

    /** At the end of a run (any exit): rows this run wrote must go if writing is no longer allowed (a clear / switch / kid happened meanwhile). */
    fun mustClear(
        wrote: Boolean,
        canWrite: Boolean,
    ): Boolean = wrote && !canWrite

    /**
     * Re-checked immediately before EVERY write of a worker run: the gate still says publish, the signed-in profile is still the
     * one the run is for, and no clear ran since the run started ([generationNow] == [generationAtStart]).
     */
    fun mayWrite(
        gateNow: Gate,
        currentUser: String?,
        workerUser: String,
        generationAtStart: Long,
        generationNow: Long,
    ): Boolean = gateNow == Gate.Publish && currentUser == workerUser && generationAtStart == generationNow

    /**
     * The Settings switch "Show on the TV home screen": what the person chose, else ON only while this TV has no known kids
     * profile (an adult-only title on a launcher that children use cannot be filtered offline, so the default is cautious).
     */
    fun enabled(
        setting: Boolean?,
        kidsKnown: Boolean,
    ): Boolean = setting ?: !kidsKnown

    /** Films and episodes of the library only: home videos and photos (Video / Photo kinds) and anything else never publish. */
    fun allowedKind(serialName: String?): Boolean = serialName.equals("Movie", true) || serialName.equals("Episode", true)

    /** A resume position worth a "continue" card (2 min or more); null = a plain "next" card. */
    fun resumeMs(positionMs: Long?): Long? = positionMs?.takeIf { it >= 2 * 60_000L }

    /** A tapped card opens only for the adult it was published for, who is signed in now (never a bypass of the picker / PIN). */
    fun mayOpenCard(
        rules: KidsRules,
        cardUser: String?,
        currentUser: String?,
    ): Boolean = rules == KidsRules.Adult && !cardUser.isNullOrBlank() && cardUser == currentUser

    // ---- tonight's game ----

    data class Game(
        val fid: String,
        val title: String,
        val league: String?,
        val kickoffS: Long,
        /** pre | in | post */
        val status: String,
        val favourite: Boolean,
        val significance: Double,
    )

    /** A game is "on" for this long after kick-off (cards for it expire after). */
    const val GAME_LEN_S = 3 * 3600L

    private fun day(
        epochS: Long,
        offsetS: Int,
    ) = Math.floorDiv(epochS + offsetS, 86_400L)

    /** At most one game: today (device zone), not finished, not past its window; a favourite first, then the most significant, then the earliest. */
    fun tonight(
        games: List<Game>,
        nowS: Long,
        zoneOffsetS: Int,
    ): Game? =
        games
            .filter { it.status != "post" && day(it.kickoffS, zoneOffsetS) == day(nowS, zoneOffsetS) && it.kickoffS + GAME_LEN_S > nowS }
            .sortedWith(compareByDescending<Game> { it.favourite }.thenByDescending { it.significance }.thenBy { it.kickoffS })
            .firstOrNull()

    fun cardId(g: Game) = "tonight:${g.fid}:${g.kickoffS}"

    fun cardKickoff(id: String?): Long? = id?.takeIf { it.startsWith("tonight:") }?.substringAfterLast(':')?.toLongOrNull()

    fun expired(
        id: String?,
        nowS: Long,
    ): Boolean = cardKickoff(id)?.let { nowS > it + GAME_LEN_S } ?: true

    sealed interface Plan {
        data object Keep : Plan

        data object Remove : Plan

        data class Replace(
            val game: Game,
        ) : Plan
    }

    /**
     * What to do with the one Tonight card. No list at all ([fixturesKnown] false) never removes a live card (only expiry does);
     * a known list with no game tonight removes it; a new game replaces the old card; the same game keeps it.
     */
    fun plan(
        existingId: String?,
        game: Game?,
        nowS: Long,
        /** Fixtures were known (a fresh cached list), even if none is a game tonight; false = nothing known (no list). */
        fixturesKnown: Boolean = true,
    ): Plan =
        when {
            game != null -> if (existingId == cardId(game)) Plan.Keep else Plan.Replace(game)
            existingId == null -> Plan.Keep
            // Fixtures known and no game tonight (finished, none today): the card goes at once
            fixturesKnown -> Plan.Remove
            // Nothing known: only the end of the window removes it
            expired(existingId, nowS) -> Plan.Remove
            else -> Plan.Keep
        }
}
