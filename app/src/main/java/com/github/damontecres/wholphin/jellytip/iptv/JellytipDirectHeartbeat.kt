package com.github.damontecres.wholphin.jellytip.iptv

/** How the server wants a Direct hold kept alive (the `hold.renew` of its /play answer). */
enum class HoldRenew {
    /** Live and catch-up: POST /v1/iptv/direct/ping every [DirectHeartbeatRules.PING_MS]. */
    PING,

    /** Films and episodes: the player's own POST /v1/iptv/progress renews it. */
    PROGRESS,
    ;

    companion object {
        fun of(
            wire: String?,
            target: IptvTarget,
        ): HoldRenew =
            when (wire) {
                "ping" -> PING
                "progress" -> PROGRESS
                // No `hold` in the answer (live placeholder off on the server): channel streams still ping, films still use /progress
                else -> if (target.recordingId == null && target.vodId == null && target.episodeId == null) PING else PROGRESS
            }
    }
}

/** One Direct hold: [id] is what the server keyed it by (the channel, film or episode id sent to /play). */
data class DirectHold(
    val id: String,
    val renew: HoldRenew,
)

sealed interface HeartbeatAction {
    val id: String

    data class Ping(
        override val id: String,
    ) : HeartbeatAction

    data class Stop(
        override val id: String,
    ) : HeartbeatAction
}

object DirectHeartbeatRules {
    const val PING_MS = 30_000L

    /** The id /direct/ping and /direct/stop take; null = never a Direct hold (a server recording). */
    fun holdId(t: IptvTarget): String? =
        when {
            t.recordingId != null -> null
            t.episodeId != null -> t.episodeId
            t.vodId != null -> t.vodId
            else -> t.channelId
        }
}

/**
 * When to ping and when to stop a Direct hold. Pure: it only says what to send; the player sends it best-effort.
 * One hold at a time (one connection). Nothing here ever retries: a failed call is just the next tick's call.
 */
class DirectHeartbeat {
    private var hold: DirectHold? = null

    /** Stops handed out and not yet answered, by hold id. The server's stop frees every hold of that item, new ones too. */
    private val pending = mutableMapOf<String, Int>()

    val current: DirectHold? get() = hold

    private fun stop(id: String): HeartbeatAction {
        pending[id] = (pending[id] ?: 0) + 1
        return HeartbeatAction.Stop(id)
    }

    /** A Stop for [id] finished (answered, failed or timed out). */
    fun stopDone(id: String) {
        val n = (pending[id] ?: return) - 1
        if (n <= 0) pending.remove(id) else pending[id] = n
    }

    /** A /play for [id] must wait for the Stop still in flight for the same id (A -> B -> A); another id never waits. */
    fun mustWaitFor(id: String?): Boolean = id != null && (pending[id] ?: 0) > 0

    /** A new open starts for [id] (null = not holdable). The previous hold is stopped unless it is the same item (a reopen). */
    fun opening(id: String?): List<HeartbeatAction> {
        val h = hold ?: return emptyList()
        if (h.id == id) return emptyList()
        hold = null
        return listOf(stop(h.id))
    }

    /** The server answered Direct: [next] is held now. Pings at once when it needs pings. */
    fun begun(next: DirectHold): List<HeartbeatAction> {
        val out = opening(next.id).toMutableList()
        hold = next
        if (next.renew == HoldRenew.PING) out += HeartbeatAction.Ping(next.id)
        return out
    }

    /** The 30 s tick: a ping for a PING hold, paused or not; nothing for anything else. */
    fun tick(): List<HeartbeatAction> {
        val h = hold ?: return emptyList()
        return if (h.renew == HoldRenew.PING) listOf(HeartbeatAction.Ping(h.id)) else emptyList()
    }

    /**
     * The play ended (any way: Back, error, switch, sleep, background, dispose) or the answer was not Direct: stop once.
     * [keep]: the same item is about to be opened again (recovery, remux reopen): the hold stays and nothing is sent.
     */
    fun ended(keep: Boolean = false): List<HeartbeatAction> {
        val h = hold ?: return emptyList()
        if (keep) return emptyList()
        hold = null
        return listOf(stop(h.id))
    }
}
