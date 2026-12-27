@file:OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.content.SharedPreferences
import android.hardware.display.DisplayManager
import android.os.Handler
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.video.VideoFrameMetadataListener
import com.github.damontecres.wholphin.MainActivity
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.services.DisplayMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Frames per second, measured from the times of the frames themselves: a live transport stream mostly does not say its rate.
 * Keeps measuring, and answers only when the rate is new (a zap from a 50 to a 60 frames channel uses the same player) and two
 * measurements in a row agree: each change blanks the screen for a moment, so one bad second must not cause one.
 */
class FrameRateMeter {
    private val gaps = ArrayDeque<Long>()
    private var last: Long? = null
    private var before: Float? = null
    private var told: Float? = null

    fun add(timeUs: Long): Float? {
        val gap = last?.let { timeUs - it }
        if (gap == 0L) return null // the same moment twice (two fields of one picture)
        last = timeUs
        if (gap == null) return null
        // A jump (a zap, a reconnect): start again. A dropped frame or two is only a longer gap, and the median ignores it
        if (gap !in MIN_GAP_US..MAX_GAP_US) {
            gaps.clear()
            before = null
            return null
        }
        gaps.addLast(gap)
        if (gaps.size < WINDOW) return null
        val fps = 1_000_000f / gaps.sorted()[WINDOW / 2]
        gaps.clear()
        val agrees = before?.let { abs(it - fps) < SAME } == true
        before = fps
        if (!agrees || told?.let { abs(it - fps) < SAME } == true) return null
        told = fps
        return fps
    }

    companion object {
        /** Gaps in one measurement: 1.2 s of a 50 frames channel. */
        const val WINDOW = 60
        private const val MIN_GAP_US = 5_000L
        private const val MAX_GAP_US = 200_000L
        private const val SAME = 0.5f
    }
}

/**
 * Per-channel remembered frame-rate kind ([LiveScreenRate.Kind]), kept on the device (at most [maxEntries] channels,
 * least recently used evicted first). Reads never block on disk: [LiveScreenRate.warmUp] / [LiveScreenRate.awaitMemory]
 * load SharedPreferences on Dispatchers.IO, and until loaded [get] reads only what is in RAM.
 */
class ChannelRateMemory(
    private val maxEntries: Int = MAX_ENTRIES,
    private val readBacking: (() -> String?)? = null,
    private val writeBacking: ((String) -> Unit)? = null,
) {
    private val lock = Any()

    // accessOrder = true: iteration is least-recently-used first, most-recently-used last
    private val entries = LinkedHashMap<String, LiveScreenRate.Kind>(16, 0.75f, true)
    private var lastWritten: String? = null

    @Volatile
    var loaded: Boolean = readBacking == null
        private set

    val size: Int
        get() = synchronized(lock) { entries.size }

    fun get(channelId: String): LiveScreenRate.Kind? {
        if (channelId.isBlank()) return null
        return synchronized(lock) { entries[channelId] }
    }

    fun put(
        channelId: String,
        kind: LiveScreenRate.Kind,
    ) {
        if (channelId.isBlank() || '\n' in channelId || '\r' in channelId) return
        val encoded =
            synchronized(lock) {
                entries[channelId] = kind
                trimLocked()
                if (loaded) encodeLocked().takeIf { it != lastWritten }?.also { lastWritten = it } else null
            }
        if (encoded != null) writeBacking?.invoke(encoded)
    }

    /** Loads from [readBacking] off the main thread; any entries already recorded in RAM win over disk. */
    fun loadFromBacking() {
        val loader = readBacking ?: return
        if (loaded) return
        val raw = runCatching { loader() }.getOrNull()
        val fromDisk = decode(raw)
        val toWrite =
            synchronized(lock) {
                if (loaded) return
                val inSession = ArrayList<Pair<String, LiveScreenRate.Kind>>(entries.size)
                entries.forEach { (k, v) -> inSession += k to v }
                entries.clear()
                fromDisk.forEach { (k, v) -> entries[k] = v }
                inSession.forEach { (k, v) -> entries[k] = v }
                trimLocked()
                loaded = true
                val encoded = encodeLocked()
                if (inSession.isNotEmpty() && encoded != raw) {
                    lastWritten = encoded
                    encoded
                } else {
                    lastWritten = raw ?: encoded
                    null
                }
            }
        if (toWrite != null) writeBacking?.invoke(toWrite)
    }

    private fun trimLocked() {
        val it = entries.entries.iterator()
        while (entries.size > maxEntries && it.hasNext()) {
            it.next()
            it.remove()
        }
    }

    private fun encodeLocked(): String =
        buildString {
            var first = true
            entries.forEach { (id, kind) ->
                if (!first) append('\n')
                first = false
                append(if (kind == LiveScreenRate.Kind.FIFTY) TAG_FIFTY else TAG_OTHER)
                append('\t')
                append(id)
            }
        }

    companion object {
        const val MAX_ENTRIES = 400
        private const val TAG_FIFTY = "50"
        private const val TAG_OTHER = "o"

        fun decode(raw: String?): List<Pair<String, LiveScreenRate.Kind>> {
            if (raw.isNullOrEmpty()) return emptyList()
            val out = ArrayList<Pair<String, LiveScreenRate.Kind>>()
            raw.lineSequence().forEach { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab >= line.lastIndex) return@forEach
                val kind =
                    when (line.substring(0, tab)) {
                        TAG_FIFTY -> LiveScreenRate.Kind.FIFTY
                        TAG_OTHER -> LiveScreenRate.Kind.OTHER
                        else -> return@forEach
                    }
                val id = line.substring(tab + 1)
                if (id.isNotBlank()) out += id to kind
            }
            return out
        }
    }
}

/**
 * The TV's screen rate while a live channel is full screen. A 50 frames channel on a 59.94 Hz screen shows one frame in five
 * twice: about ten small jerks a second (26-Dec). So the screen goes to 50 Hz for 50 (and 25) frames channels, at the
 * resolution it has, and back when the channel has another usual rate or the page goes. A rate no channel has is a struggling
 * picture: nothing changes and nothing is stored. Remembered per channel id so the switch happens before the first picture.
 */
class LiveScreenRate(
    /** The mode the screen is in, and all it can do. */
    private val screen: () -> Pair<DisplayMode, List<DisplayMode>>?,
    /** Asks for a mode by id; 0 = the screen's own choice. */
    private val ask: (Int) -> Unit,
    /** Remembered per-channel frame-rate kinds; defaults to an in-memory 400-channel LRU. */
    private val memory: ChannelRateMemory = ChannelRateMemory(),
) {
    enum class Kind {
        /** 50 or 25 frames/s: asks the screen for 50 Hz. */
        FIFTY,

        /** Another usual rate (24, 30, 60 frames/s): keeps / returns to the screen's own choice. */
        OTHER,
    }

    private var owner: Any? = null
    private var channelId: String? = null
    private var rememberChannel: Boolean = true
    private var askedMode: Int? = null

    fun enter(
        by: Any,
        channelId: String? = null,
        remember: Boolean = true,
    ) {
        if (owner == null) askedMode = null
        owner = by
        this.channelId = null
        this.rememberChannel = remember
        if (channelId != null) channel(by, channelId, remember)
    }

    /** Opens or switches to [channelId] on this page: asks at once when a rate is remembered. */
    fun channel(
        by: Any,
        channelId: String?,
        remember: Boolean = true,
    ) {
        if (owner != by) return
        this.channelId = channelId
        this.rememberChannel = remember
        val remembered = channelId?.let { memory.get(it) } ?: return
        apply(remembered)
    }

    fun measured(
        by: Any,
        fps: Float,
    ) {
        if (owner != by) return
        val kind = kindOf(fps) ?: return
        if (rememberChannel) channelId?.let { memory.put(it, kind) }
        apply(kind)
    }

    /** The page went. A page that took over (another game swapped in) keeps the rate. */
    fun leave(by: Any) {
        if (owner != by) return
        owner = null
        channelId = null
        rememberChannel = true
        askedMode = null
        ask(0)
    }

    private fun apply(kind: Kind) {
        val target =
            when (kind) {
                Kind.OTHER -> 0
                Kind.FIFTY -> {
                    val (now, all) = screen() ?: return
                    // Asked for even when the screen is at 50 Hz on a fresh page: it may be on its way back from the page before
                    val fifty =
                        now.takeIf { isFiftyHz(it) }
                            ?: all.firstOrNull { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight && isFiftyHz(it) }
                            ?: return
                    fifty.modeId
                }
            }
        if (askedMode == target) return
        askedMode = target
        ask(target)
    }

    private fun kindOf(fps: Float): Kind? =
        when {
            isFifty(fps) -> Kind.FIFTY
            OTHERS.any { abs(fps - it) < 0.5f } -> Kind.OTHER
            else -> null
        }

    private fun isFifty(fps: Float) = abs(fps - 50f) < 0.5f || abs(fps - 25f) < 0.25f

    private fun isFiftyHz(m: DisplayMode) = abs(m.refreshRate - 50f) < 0.1f

    companion object {
        private val OTHERS = listOf(24f, 30f, 60f)
        private const val PREFS = "jellytip_live_screen_rate"
        private const val KEY_RATES = "rates"

        @Volatile
        private var prefs: SharedPreferences? = null

        private val tvMemory =
            ChannelRateMemory(
                readBacking = { prefs?.getString(KEY_RATES, null) },
                writeBacking = { encoded -> prefs?.edit()?.putString(KEY_RATES, encoded)?.apply() },
            )

        private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val loadLock = Any()

        @Volatile
        private var loadJob: Job? = null

        /** Loads the per-channel rate memory on IO (safe to call repeatedly; never blocks the main thread). */
        fun warmUp(context: Context) {
            if (tvMemory.loaded) return
            val app = context.applicationContext
            synchronized(loadLock) {
                if (tvMemory.loaded || loadJob != null) return
                loadJob =
                    ioScope.launch {
                        prefs = runCatching { app.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }.getOrNull()
                        tvMemory.loadFromBacking()
                    }
            }
        }

        internal fun isMemoryReady(): Boolean = tvMemory.loaded

        internal suspend fun awaitMemory(context: Context) {
            if (tvMemory.loaded) return
            warmUp(context)
            loadJob?.join()
        }

        val ofTheTv =
            LiveScreenRate(
                screen = {
                    val dm = MainActivity.instance.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
                    dm.getDisplay(Display.DEFAULT_DISPLAY)?.let { d -> DisplayMode(d.mode) to d.supportedModes.map { DisplayMode(it) } }
                },
                ask = {
                    JellytipTrace.player("iptv", "screen mode asked: $it")
                    MainActivity.instance.changeDisplayMode(it)
                },
                memory = tvMemory,
            )
    }
}

/** Matches the screen to the live picture of [player] while this is on the page. */
@Composable
fun LiveScreenRateEffect(
    owner: String,
    player: ExoPlayer?,
    channelId: String? = null,
    remember: Boolean = true,
    measuring: Boolean = true,
) {
    val context = LocalContext.current
    DisposableEffect(owner) {
        LiveScreenRate.ofTheTv.enter(owner)
        onDispose { LiveScreenRate.ofTheTv.leave(owner) }
    }
    DisposableEffect(owner, channelId, remember) {
        if (channelId != null) {
            LiveScreenRate.warmUp(context)
            LiveScreenRate.ofTheTv.channel(owner, channelId, remember)
        }
        onDispose {}
    }
    LaunchedEffect(owner, channelId, remember) {
        if (channelId != null && !LiveScreenRate.isMemoryReady()) {
            LiveScreenRate.awaitMemory(context)
            LiveScreenRate.ofTheTv.channel(owner, channelId, remember)
        }
    }
    DisposableEffect(owner, player, channelId, measuring) {
        val p = player?.takeIf { measuring } ?: return@DisposableEffect onDispose {}
        val meter = FrameRateMeter()
        val main = Handler(p.applicationLooper)
        var active = true
        // Called on the player's own thread for every frame
        val listener =
            VideoFrameMetadataListener { timeUs, _, _, _ ->
                meter.add(timeUs)?.let { fps ->
                    main.post {
                        if (!active) return@post
                        JellytipTrace.player("iptv", "live picture: $fps frames/s")
                        LiveScreenRate.ofTheTv.measured(owner, fps)
                    }
                }
            }
        p.setVideoFrameMetadataListener(listener)
        onDispose {
            active = false
            p.clearVideoFrameMetadataListener(listener)
        }
    }
}
