package com.github.damontecres.wholphin.jellytip.iptv

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the player saw of an IPTV stream, 5 seconds at a time: speed, film in reserve, waiting, dropped frames, Wi-Fi and the delay to
 * the router. Sent to the person's own companion server while it plays, so a freeze can be traced to one leg (also for providers that
 * play straight to the TV, which the server never sees). Pure: no Android, no network. Numbers only: never an address or a network name.
 */
class StreamMeter(
    val id: String,
    val live: Boolean,
    startMs: Long,
    startBytes: Long,
) {
    /** One look at the player (about once a second). [bytes] only grows; [dropped] starts again at 0 with each decoder. */
    data class Look(
        val nowMs: Long,
        val bytes: Long,
        val reserveMs: Long,
        val loading: Boolean,
        val state: State,
        val dropped: Int,
    )

    enum class State(
        val key: String,
    ) { PLAYING("play"), WAITING("wait"), PAUSED("pause") }

    /** The home network of the TV. [routerMs]: null = not measured, -1 = no answer within a second. */
    data class Net(
        val kind: String = "-",
        val rssi: Int? = null,
        val linkMbps: Int? = null,
        val mhz: Int? = null,
        val routerMs: Int? = null,
    )

    data class Sample(
        val atMs: Long,
        val secs: Double,
        val kbps: Int,
        val reserveS: Double,
        val reserveMinS: Double,
        val loadingS: Double,
        /** The player asked for data and nothing came. */
        val emptyS: Double,
        val waitS: Double,
        val pauseS: Double,
        val dropped: Int,
        val opens: Int,
        val openMs: Int?,
        val net: Net,
    )

    private val kept = ArrayDeque<Sample>()
    private var from = startMs
    private var fromBytes = startBytes
    private var last = startMs
    private var lastBytes = startBytes
    private var lastDropped: Int? = null
    private var minReserve = Long.MAX_VALUE
    private var loading = 0L
    private var empty = 0L
    private var wait = 0L
    private var pause = 0L
    private var dropped = 0
    private var opens = 0
    private var openMs: Int? = null

    val size get() = kept.size

    /** A request of the player was answered after [ms]. */
    fun opened(ms: Int) {
        opens++
        openMs = maxOf(openMs ?: 0, ms.coerceAtLeast(0))
    }

    /** True when a sample was closed. */
    fun look(
        l: Look,
        net: Net,
    ): Boolean {
        val dt = (l.nowMs - last).coerceAtLeast(0L)
        val moved = l.bytes > lastBytes
        if (l.loading || moved) loading += dt
        if (l.loading && !moved) empty += dt
        when (l.state) {
            State.WAITING -> wait += dt
            State.PAUSED -> pause += dt
            State.PLAYING -> {}
        }
        val before = lastDropped
        if (before != null) dropped += if (l.dropped >= before) l.dropped - before else l.dropped
        lastDropped = l.dropped
        minReserve = minOf(minReserve, l.reserveMs)
        last = l.nowMs
        lastBytes = l.bytes
        if (l.nowMs - from < WINDOW_MS) return false
        val ms = l.nowMs - from
        kept +=
            Sample(
                atMs = l.nowMs,
                secs = ms / 1000.0,
                kbps = ((l.bytes - fromBytes).coerceAtLeast(0L) * 8 / ms).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                reserveS = l.reserveMs / 1000.0,
                reserveMinS = minReserve / 1000.0,
                loadingS = loading / 1000.0,
                emptyS = empty / 1000.0,
                waitS = wait / 1000.0,
                pauseS = pause / 1000.0,
                dropped = dropped,
                opens = opens,
                openMs = openMs,
                net = net,
            )
        while (kept.size > KEEP) kept.removeFirst()
        from = l.nowMs
        fromBytes = l.bytes
        minReserve = Long.MAX_VALUE
        loading = 0
        empty = 0
        wait = 0
        pause = 0
        dropped = 0
        opens = 0
        openMs = null
        return true
    }

    /** The oldest samples not yet delivered, at most [BATCH]; they stay until [delivered]. */
    fun pending(): List<Sample> = kept.take(BATCH)

    fun delivered(sent: List<Sample>) {
        kept.removeAll(sent.toSet())
    }

    companion object {
        const val WINDOW_MS = 5_000L

        /** Ten minutes: a freeze can cut the way to the server too; what was measured then is sent afterwards. */
        const val KEEP = 120
        const val BATCH = 40

        private fun r1(v: Double) = Math.round(v * 10) / 10.0

        /** The request body. Ages, not times: the TV's clock may be wrong. */
        fun body(
            id: String,
            live: Boolean,
            direct: Boolean,
            samples: List<Sample>,
            nowMs: Long,
        ): String {
            val a = JSONArray()
            for (s in samples) {
                a.put(
                    JSONObject()
                        .put("ago", r1((nowMs - s.atMs).coerceAtLeast(0L) / 1000.0))
                        .put("secs", r1(s.secs))
                        .put("kbps", s.kbps)
                        .put("reserve", r1(s.reserveS))
                        .put("reserveMin", r1(s.reserveMinS))
                        .put("loading", r1(s.loadingS))
                        .put("empty", r1(s.emptyS))
                        .put("wait", r1(s.waitS))
                        .put("pause", r1(s.pauseS))
                        .put("dropped", s.dropped)
                        .put("opens", s.opens)
                        .put("openMs", s.openMs)
                        .put("net", s.net.kind)
                        .put("rssi", s.net.rssi)
                        .put("link", s.net.linkMbps)
                        .put("mhz", s.net.mhz)
                        .put("router", s.net.routerMs),
                )
            }
            return JSONObject()
                .put("id", id)
                .put("live", live)
                .put("direct", direct)
                .put("samples", a)
                .toString()
        }
    }
}
