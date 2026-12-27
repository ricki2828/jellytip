package com.github.damontecres.wholphin.jellytip.iptv

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/*
 * IPTV external subtitle auto-match (pause-and-listen) state machine.
 * Pure Kotlin with zero Android imports; tested on virtual time.
 * Enforces the one-connection invariant:
 *   1. The player's stream is stopped and released (and POST v1/iptv/direct/stop {id} sent when Direct)
 *      BEFORE POST v1/iptv/subs/sync.
 *   2. Playback reopens ONLY when canReopen is true AND reopenAfterMs has passed (or at 75 s safety cap).
 *   3. Leaving, Home/screen-off, starting another title, or profile switch cancels on the server and holds
 *      the shared SubSyncReleaseGate until settled.
 */

const val SUBSYNC_POLL_MS = 1_000L
const val SUBSYNC_ERROR_RETRY_MS = 2_000L
const val SUBSYNC_SETTLE_POLL_MIN_MS = 250L
const val SUBSYNC_SAFE_FALLBACK_MS = 1_500L
const val SUBSYNC_GIVE_UP_MS = 75_000L
const val SUBSYNC_MAX_POS_MS = 86_400_000L
const val SUBSYNC_ALREADY_SYNCED_MS = 150L

const val AUTO_MATCH_ROW_TITLE = "Auto-match timing"
const val AUTO_MATCH_ROW_HINT = "Pauses the film for up to a minute"
const val AUTO_MATCH_PANEL_TITLE = "Matching subtitles to the sound..."

const val AUTO_MATCH_UNAVAILABLE_MESSAGE = "Auto-match isn't available on this server right now."
const val AUTO_MATCH_CANCELLED_MESSAGE = "Auto-match was cancelled."
const val AUTO_MATCH_UNSURE_MESSAGE = "Couldn't match these subtitles confidently. Use subtitle timing instead."

enum class AutoMatchPhase {
    IDLE,
    CLOSING,
    STARTING,
    MATCHING,
    CANCELLING,
    SETTLING_REOPEN,
    REOPENING,
}

enum class AutoMatchServerState {
    QUEUED,
    WAITING,
    RUNNING,
    SETTLING,
    DONE,
    FAILED,
    CANCELLED,
    ;

    val isTerminal: Boolean
        get() = this == DONE || this == FAILED || this == CANCELLED

    companion object {
        fun parse(raw: String): AutoMatchServerState? =
            when (raw) {
                "queued" -> QUEUED
                "waiting" -> WAITING
                "running" -> RUNNING
                "settling" -> SETTLING
                "done" -> DONE
                "failed" -> FAILED
                "cancelled" -> CANCELLED
                else -> null
            }
    }
}

data class AutoMatchResult(
    val offsetMs: Long,
    val confidence: Double,
    val alreadySynced: Boolean,
    val label: String,
    val subId: String,
)

data class AutoMatchJobView(
    val jobId: String,
    val state: AutoMatchServerState,
    val progress: Float?,
    val etaSec: Int?,
    val canReopen: Boolean,
    val reopenAfterMs: Long?,
    val ok: Boolean,
    val result: AutoMatchResult?,
    val error: String?,
    val code: String?,
)

data class AutoMatchStartError(
    val unavailable: Boolean,
    val message: String,
    val canReopen: Boolean,
    val reopenAfterMs: Long?,
)

data class AutoMatchSnapshot(
    val phase: AutoMatchPhase = AutoMatchPhase.IDLE,
    val jobId: String? = null,
    val serverState: AutoMatchServerState? = null,
    val progress: Float = 0f,
    val etaSec: Int? = null,
    val unavailable: Boolean = false,
) {
    val active: Boolean get() = phase != AutoMatchPhase.IDLE
    val canCancel: Boolean
        get() = phase == AutoMatchPhase.CLOSING || phase == AutoMatchPhase.STARTING || phase == AutoMatchPhase.MATCHING
    val cancelling: Boolean get() = phase == AutoMatchPhase.CANCELLING
    val etaText: String get() = IptvSubSyncRules.formatEta(etaSec, phase, serverState)
}

enum class AutoMatchOutcomeKind {
    MATCHED,
    UNSURE,
    CANCELLED,
    ERROR,
    UNAVAILABLE,
    TIMEOUT,
}

data class AutoMatchOutcome(
    val kind: AutoMatchOutcomeKind,
    val offsetMs: Long? = null,
    val note: String,
)

data class AutoMatchRequest(
    val target: IptvSubTarget,
    val subId: String,
    val positionMs: Long,
    val direct: Boolean = false,
)

/** Raw HTTP response for [IptvSubSyncTransport]. Status 0 means unreachable or timed out. */
data class IptvSubSyncHttp(
    val status: Int,
    val body: String?,
)

interface IptvSubSyncTransport {
    suspend fun directStop(item: String): IptvSubSyncHttp

    suspend fun start(body: String): IptvSubSyncHttp

    suspend fun status(jobId: String): IptvSubSyncHttp

    suspend fun cancel(jobId: String): IptvSubSyncHttp
}

interface IptvSubSyncAdapter {
    /** Must save watching position and genuinely stop and release the player's stream BEFORE returning. */
    suspend fun closeStream()

    /** Reopens playback at the saved position and state. Called ONLY after canReopen && reopenAfterMs (or 75 s cap). */
    suspend fun reopenStream(outcome: AutoMatchOutcome)

    /** Applies and persists the matched offset (saved like a timing made by hand). */
    fun applyOffset(offsetMs: Long)

    fun onNote(message: String)

    fun onUnavailable() {}
}

/** Session-wide memory that v1/iptv/subs/sync is unavailable on this server (cleared on user switch). */
object IptvSubSyncAvailability {
    @Volatile
    var unavailable: Boolean = false
        private set

    fun markUnavailable() {
        unavailable = true
    }

    fun reset() {
        unavailable = false
    }
}

/**
 * Shared release gate across player closes, Home/screen-off, starting another title, and profile switches.
 * No new stream may open until every held auto-match job reports canReopen && reopenAfterMs (or 75 s cap).
 */
class SubSyncReleaseGate {
    private val lock = Any()
    private val pending = ArrayList<CompletableDeferred<Unit>>()

    fun acquire(): CompletableDeferred<Unit> {
        val token = CompletableDeferred<Unit>()
        synchronized(lock) {
            pending.add(token)
        }
        token.invokeOnCompletion {
            synchronized(lock) {
                pending.remove(token)
            }
        }
        return token
    }

    suspend fun await() {
        while (true) {
            val snapshot = synchronized(lock) { pending.toList() }
            if (snapshot.isEmpty()) return
            for (token in snapshot) {
                token.await()
            }
        }
    }

    val isHeld: Boolean
        get() = synchronized(lock) { pending.any { !it.isCompleted } }
}

/** Pure path, JSON payload, formatting, error-classification, and response-parsing helpers (no Android classes). */
object IptvSubSyncRules {
    private val JOB_ID_RE = Regex("^[0-9a-f]{12}$")
    private val SUB_ID_RE = Regex("^[0-9a-f]{16}$")

    fun isValidJobId(jobId: String?): Boolean = jobId != null && JOB_ID_RE.matches(jobId)

    fun isValidSubId(subId: String?): Boolean = subId != null && SUB_ID_RE.matches(subId)

    fun canOffer(
        target: IptvSubTarget?,
        subActive: Boolean,
        subId: String?,
        subsUnavailable: Boolean = false,
        syncUnavailable: Boolean = false,
    ): Boolean {
        if (subsUnavailable || syncUnavailable) return false
        if (!subActive || !isValidSubId(subId)) return false
        return target != null
    }

    /** Request body for POST v1/iptv/direct/stop: server requires {"id": "<pid>:[me]:<sid>"}. */
    fun directStopBody(item: String): String =
        buildJsonObject {
            put("id", item)
        }.toString()

    /** Request body for POST v1/iptv/subs/sync: {item, series?, subId, positionMs}. */
    fun startBody(
        target: IptvSubTarget,
        subId: String,
        positionMs: Long,
    ): String {
        val pos = positionMs.coerceIn(0L, SUBSYNC_MAX_POS_MS)
        return buildJsonObject {
            put("item", target.item)
            target.series?.takeIf { it.isNotBlank() }?.let { put("series", it) }
            put("subId", subId)
            put("positionMs", pos)
        }.toString()
    }

    fun statusPath(jobId: String): String? = if (JOB_ID_RE.matches(jobId)) "v1/iptv/subs/sync/$jobId" else null

    fun cancelPath(jobId: String): String? = if (JOB_ID_RE.matches(jobId)) "v1/iptv/subs/sync/$jobId/cancel" else null

    fun formatResultNote(
        offsetMs: Long,
        alreadySynced: Boolean = false,
    ): String {
        val off = offsetMs.coerceIn(IPTV_SUB_OFFSET_MIN_MS, IPTV_SUB_OFFSET_MAX_MS)
        if (alreadySynced || abs(off) < SUBSYNC_ALREADY_SYNCED_MS) {
            return "Already in sync"
        }
        val sec = String.format(Locale.US, "%.1f", abs(off) / 1000.0)
        return if (off > 0L) "Subtitles moved $sec s later" else "Subtitles moved $sec s earlier"
    }

    fun formatEta(
        etaSec: Int?,
        phase: AutoMatchPhase,
        serverState: AutoMatchServerState? = null,
    ): String =
        when {
            phase == AutoMatchPhase.CANCELLING -> "Cancelling..."
            phase == AutoMatchPhase.CLOSING || phase == AutoMatchPhase.STARTING -> "Starting..."
            phase == AutoMatchPhase.SETTLING_REOPEN || phase == AutoMatchPhase.REOPENING -> "Resuming playback..."
            serverState == AutoMatchServerState.SETTLING -> "Finishing up..."
            etaSec != null && etaSec > 0 -> if (etaSec == 1) "About 1 second left" else "About $etaSec seconds left"
            else -> "Up to a minute"
        }

    private fun parseJsonObject(body: String?): JsonObject? {
        if (body.isNullOrBlank()) return null
        return try {
            Json.parseToJsonElement(body) as? JsonObject
        } catch (_: Exception) {
            null
        }
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim().orEmpty()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun JsonObject.doubleNum(key: String): Double? =
        (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

    /**
     * Classify a non-200 answer from POST v1/iptv/subs/sync:
     * - 404 without code or 501 -> unavailable for this session, always plain sentence (never raw "not found")
     * - 503 with code "unavailable" -> unavailable for this session
     * - 404 with code "not_available" -> stays available (title-specific stream missing)
     * - status 0 -> network unreachable, wait safe fallback before reopening
     * - other errors -> single plain sentence
     */
    fun classifyStartError(
        status: Int,
        body: String?,
    ): AutoMatchStartError {
        val o = parseJsonObject(body)
        val code = o?.str("code").orEmpty()
        val err = o?.str("error").orEmpty()
        val canReopen = o?.bool("canReopen") ?: (status != 0)
        val reopenAfterMs = o?.doubleNum("reopenAfterMs")?.takeIf { it >= 0.0 }?.roundToLong()

        if ((status == 404 && code.isEmpty()) || status == 501) {
            return AutoMatchStartError(
                unavailable = true,
                message = AUTO_MATCH_UNAVAILABLE_MESSAGE,
                canReopen = canReopen,
                reopenAfterMs = reopenAfterMs ?: 0L,
            )
        }
        if (status == 503 && code == "unavailable") {
            return AutoMatchStartError(
                unavailable = true,
                message = err.ifEmpty { AUTO_MATCH_UNAVAILABLE_MESSAGE },
                canReopen = canReopen,
                reopenAfterMs = reopenAfterMs ?: 0L,
            )
        }
        if (status == 0) {
            return AutoMatchStartError(
                unavailable = false,
                message = "Couldn't reach the server for auto-match. Resuming playback.",
                canReopen = true,
                reopenAfterMs = reopenAfterMs ?: SUBSYNC_SAFE_FALLBACK_MS,
            )
        }
        if (status == 404 && code == "not_available") {
            return AutoMatchStartError(
                unavailable = false,
                message = err.ifEmpty { "Stream not available for this title." },
                canReopen = canReopen,
                reopenAfterMs = reopenAfterMs ?: 0L,
            )
        }
        if (code == "not_found" || code == "bad_request") {
            return AutoMatchStartError(
                unavailable = false,
                message = "Couldn't auto-match these subtitles right now.",
                canReopen = canReopen,
                reopenAfterMs = reopenAfterMs ?: 0L,
            )
        }
        val fallback =
            when (status) {
                409 -> "Another stream is active on this account right now."
                429 -> "Auto-match is busy right now. Try again in a minute."
                else -> "Couldn't auto-match these subtitles right now."
            }
        val defaultWait = if (status >= 500) SUBSYNC_SAFE_FALLBACK_MS else 0L
        return AutoMatchStartError(
            unavailable = false,
            message = err.ifEmpty { fallback },
            canReopen = canReopen,
            reopenAfterMs = reopenAfterMs ?: defaultWait,
        )
    }

    /** Parse 200 status/start/cancel job snapshots. Unknown/missing canReopen is treated as false (wait). */
    fun parseJobView(
        status: Int,
        body: String?,
    ): AutoMatchJobView? {
        if (status != 200) return null
        val o = parseJsonObject(body) ?: return null
        val state = AutoMatchServerState.parse(o.str("state")) ?: return null
        val jobId = o.str("jobId")
        val progress = o.doubleNum("progress")?.coerceIn(0.0, 1.0)?.toFloat()
        val etaSec = o.doubleNum("etaSec")?.takeIf { it >= 0.0 }?.roundToInt()
        val canReopen = o.bool("canReopen") == true
        val reopenAfterMs = o.doubleNum("reopenAfterMs")?.takeIf { it >= 0.0 }?.roundToLong()
        val ok = o.bool("ok") == true
        val error = o.str("error").ifEmpty { null }
        val code = o.str("code").ifEmpty { null }

        var result: AutoMatchResult? = null
        if (state == AutoMatchServerState.DONE && ok) {
            val r = o["result"] as? JsonObject
            val off = r?.doubleNum("offsetMs")?.roundToLong()
            if (r?.bool("ok") == true && off != null) {
                val clamped = off.coerceIn(IPTV_SUB_OFFSET_MIN_MS, IPTV_SUB_OFFSET_MAX_MS)
                result =
                    AutoMatchResult(
                        offsetMs = clamped,
                        confidence = r.doubleNum("confidence") ?: 0.0,
                        alreadySynced = r.bool("alreadySynced") == true || abs(clamped) < SUBSYNC_ALREADY_SYNCED_MS,
                        label = r.str("label"),
                        subId = r.str("subId"),
                    )
            }
        }
        return AutoMatchJobView(
            jobId = jobId,
            state = state,
            progress = progress,
            etaSec = etaSec,
            canReopen = canReopen,
            reopenAfterMs = reopenAfterMs,
            ok = ok,
            result = result,
            error = error,
            code = code,
        )
    }
}

/**
 * Single-owner state machine for IPTV subtitle auto-match.
 * Runs on [scope] (caller-supplied, tested on virtual time with [nowMs]).
 */
class IptvSubSyncController(
    private val transport: IptvSubSyncTransport,
    private val adapter: IptvSubSyncAdapter,
    private val scope: CoroutineScope,
    private val gate: SubSyncReleaseGate = SubSyncReleaseGate(),
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    initialUnavailable: Boolean = false,
    private val pollMs: Long = SUBSYNC_POLL_MS,
    private val errorRetryMs: Long = SUBSYNC_ERROR_RETRY_MS,
    private val giveUpMs: Long = SUBSYNC_GIVE_UP_MS,
) {
    private val _state = MutableStateFlow(AutoMatchSnapshot(unavailable = initialUnavailable))
    val state: StateFlow<AutoMatchSnapshot> = _state

    private var runId = 0L
    private var startedAtMs = 0L
    private var cancelRequested = false
    private var abandoned = false
    private var activeJob: Job? = null
    private var activeJobToken = 0L
    private var watchdogJob: Job? = null
    private val gateLock = Any()
    private var releaseToken: CompletableDeferred<Unit>? = null

    private fun update(transform: (AutoMatchSnapshot) -> AutoMatchSnapshot) {
        _state.value = transform(_state.value)
    }

    private fun remainingMs(): Long = (giveUpMs - (nowMs() - startedAtMs)).coerceAtLeast(0L)

    private fun hasGateToken(): Boolean = synchronized(gateLock) { releaseToken != null }

    private fun releaseGateToken() {
        val token =
            synchronized(gateLock) {
                val t = releaseToken
                releaseToken = null
                t
            }
        token?.complete(Unit)
    }

    private fun cancelWatchdogIfNotCurrent(currentJob: Job?) {
        val wd = watchdogJob
        watchdogJob = null
        if (wd != null && wd !== currentJob) {
            wd.cancel()
        }
    }

    private fun finishCancelledOrAborted(
        myRun: Long,
        currentJob: Job? = null,
    ) {
        if (myRun != runId) return
        ++activeJobToken
        activeJob = null
        _state.value = AutoMatchSnapshot(phase = AutoMatchPhase.IDLE, unavailable = _state.value.unavailable)
        releaseGateToken()
        cancelWatchdogIfNotCurrent(currentJob)
    }

    private fun launchRunJob(
        myRun: Long,
        block: suspend () -> Unit,
    ) {
        val prev = activeJob
        val token = ++activeJobToken
        activeJob = null
        val launched = scope.launch { block() }
        if (myRun == runId && activeJobToken == token && launched.isActive) {
            activeJob = launched
        }
        launched.invokeOnCompletion {
            if (myRun == runId && activeJobToken == token && (_state.value.phase != AutoMatchPhase.IDLE || hasGateToken())) {
                finishCancelledOrAborted(myRun)
            }
        }
        prev?.cancel()
    }

    private fun markUnavailable() {
        if (!_state.value.unavailable) {
            update { it.copy(unavailable = true) }
            adapter.onUnavailable()
        }
    }

    private fun armWatchdog(myRun: Long) {
        watchdogJob?.cancel()
        lateinit var wd: Job
        wd =
            scope.launch {
                delay(giveUpMs)
                if (myRun != runId) return@launch
                val phase = _state.value.phase
                if (phase == AutoMatchPhase.IDLE || phase == AutoMatchPhase.REOPENING) return@launch
                val prev = activeJob
                activeJob = null
                ++activeJobToken
                prev?.cancel()
                handleGiveUp(myRun)
            }
        watchdogJob = wd
        wd.invokeOnCompletion {
            if (myRun == runId && activeJob == null && (_state.value.phase != AutoMatchPhase.IDLE || hasGateToken())) {
                finishCancelledOrAborted(myRun, currentJob = wd)
            }
        }
    }

    private suspend fun safeHttp(block: suspend () -> IptvSubSyncHttp): IptvSubSyncHttp =
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            IptvSubSyncHttp(0, null)
        }

    /** Start an auto-match run. Always closes stream (and direct/stop when direct) BEFORE POST /v1/iptv/subs/sync. */
    fun start(req: AutoMatchRequest) {
        if (_state.value.phase != AutoMatchPhase.IDLE || _state.value.unavailable) return
        if (!IptvSubSyncRules.isValidSubId(req.subId)) return

        val myRun = ++runId
        ++activeJobToken
        activeJob?.cancel()
        activeJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        cancelRequested = false
        abandoned = false
        startedAtMs = nowMs()
        synchronized(gateLock) {
            releaseToken = gate.acquire()
        }

        _state.value =
            AutoMatchSnapshot(
                phase = AutoMatchPhase.CLOSING,
                unavailable = _state.value.unavailable,
            )
        armWatchdog(myRun)

        launchRunJob(myRun) {
            // Yield once so the menu dismisses and the calm panel paints before closing ExoPlayer on Main.
            yield()
            if (myRun != runId) return@launchRunJob
            if (abandoned) {
                finishAbandoned(myRun)
                return@launchRunJob
            }
            if (cancelRequested) {
                finishBeforeCloseCancelled(myRun)
                return@launchRunJob
            }

            try {
                adapter.closeStream()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (myRun != runId) return@launchRunJob
                finishCloseFailed(myRun)
                return@launchRunJob
            }
            if (myRun != runId) return@launchRunJob

            if (req.direct) {
                safeHttp { transport.directStop(req.target.item) }
            }
            if (myRun != runId) return@launchRunJob

            if (abandoned) {
                finishAbandoned(myRun)
                return@launchRunJob
            }
            if (cancelRequested) {
                enterSettlingReopen(myRun, 0L, AutoMatchOutcome(AutoMatchOutcomeKind.CANCELLED, note = AUTO_MATCH_CANCELLED_MESSAGE))
                return@launchRunJob
            }

            update { it.copy(phase = AutoMatchPhase.STARTING) }
            val res = safeHttp { transport.start(IptvSubSyncRules.startBody(req.target, req.subId, req.positionMs)) }
            if (myRun != runId) return@launchRunJob

            val view = IptvSubSyncRules.parseJobView(res.status, res.body)
            if (res.status == 200 && view != null && IptvSubSyncRules.isValidJobId(view.jobId)) {
                update {
                    it.copy(
                        jobId = view.jobId,
                        serverState = view.state,
                        progress = view.progress ?: it.progress,
                        etaSec = view.etaSec ?: it.etaSec,
                    )
                }
                if (abandoned || cancelRequested) {
                    runCancelLoop(myRun, view.jobId)
                    return@launchRunJob
                }
                if (view.state.isTerminal) {
                    if (view.canReopen) {
                        handleTerminal(myRun, view)
                    } else {
                        val waitMs = maxOf(SUBSYNC_SETTLE_POLL_MIN_MS, view.reopenAfterMs ?: pollMs)
                        update { it.copy(phase = AutoMatchPhase.MATCHING) }
                        runPollLoop(myRun, view.jobId, initialDelayMs = waitMs)
                    }
                    return@launchRunJob
                }
                update { it.copy(phase = AutoMatchPhase.MATCHING) }
                runPollLoop(myRun, view.jobId, initialDelayMs = pollMs)
                return@launchRunJob
            }

            // Start failed (400/403/404/409/429/501/503/5xx/network): no jobId started.
            val err = IptvSubSyncRules.classifyStartError(res.status, res.body)
            if (err.unavailable) {
                markUnavailable()
            }
            val baseWait = (err.reopenAfterMs ?: 0L).coerceAtLeast(0L)
            val waitMs = if (!err.canReopen) maxOf(baseWait, SUBSYNC_SAFE_FALLBACK_MS) else baseWait
            if (abandoned) {
                waitAndFinishAbandoned(myRun, waitMs)
                return@launchRunJob
            }
            val kind = if (err.unavailable) AutoMatchOutcomeKind.UNAVAILABLE else AutoMatchOutcomeKind.ERROR
            enterSettlingReopen(myRun, waitMs, AutoMatchOutcome(kind, note = err.message))
        }
    }

    /** User pressed Cancel or Back once on the calm panel: cancels on server and resumes once settled. */
    fun cancel() {
        val phase = _state.value.phase
        if (phase == AutoMatchPhase.IDLE || phase == AutoMatchPhase.SETTLING_REOPEN || phase == AutoMatchPhase.REOPENING) return
        if (cancelRequested) return
        cancelRequested = true
        val myRun = runId
        val jid = _state.value.jobId
        update { it.copy(phase = AutoMatchPhase.CANCELLING) }
        if (phase == AutoMatchPhase.MATCHING && jid != null) {
            launchRunJob(myRun) { runCancelLoop(myRun, jid) }
        }
    }

    /**
     * Leaving page, Home/screen-off, starting another title, or profile switch: cancels on server,
     * never reopens old player, and holds [gate] until canReopen && reopenAfterMs (or 75 s cap).
     */
    fun abandon() {
        val phase = _state.value.phase
        if (phase == AutoMatchPhase.IDLE) return
        if (abandoned) return
        abandoned = true
        cancelRequested = true
        val myRun = runId
        val jid = _state.value.jobId
        when (phase) {
            AutoMatchPhase.CLOSING, AutoMatchPhase.STARTING -> {
                update { it.copy(phase = AutoMatchPhase.CANCELLING) }
            }

            AutoMatchPhase.MATCHING -> {
                update { it.copy(phase = AutoMatchPhase.CANCELLING) }
                if (jid != null) {
                    launchRunJob(myRun) { runCancelLoop(myRun, jid) }
                }
            }

            AutoMatchPhase.CANCELLING, AutoMatchPhase.SETTLING_REOPEN, AutoMatchPhase.REOPENING -> {}
            AutoMatchPhase.IDLE -> {}
        }
    }

    private suspend fun runCancelLoop(
        myRun: Long,
        jobId: String,
    ) {
        update { it.copy(phase = AutoMatchPhase.CANCELLING) }
        while (myRun == runId) {
            if (remainingMs() <= 0L) {
                handleGiveUp(myRun)
                return
            }
            val res = safeHttp { transport.cancel(jobId) }
            if (myRun != runId) return

            if (res.status == 404) {
                onJobMissing(myRun, wasCancel = true)
                return
            }

            val view = IptvSubSyncRules.parseJobView(res.status, res.body)
            if (view != null) {
                update { it.copy(serverState = view.state) }
                if (view.canReopen) {
                    val waitMs = (view.reopenAfterMs ?: 0L).coerceAtLeast(0L)
                    if (abandoned) {
                        waitAndFinishAbandoned(myRun, waitMs)
                    } else {
                        enterSettlingReopen(
                            myRun,
                            waitMs,
                            AutoMatchOutcome(AutoMatchOutcomeKind.CANCELLED, note = view.error ?: AUTO_MATCH_CANCELLED_MESSAGE),
                        )
                    }
                    return
                }
                // Server says canReopen: false (still settling): wait reopenAfterMs and poll status until canReopen: true.
                val waitMs = maxOf(SUBSYNC_SETTLE_POLL_MIN_MS, view.reopenAfterMs ?: pollMs)
                runPollLoop(myRun, jobId, initialDelayMs = waitMs)
                return
            }

            // Cancel request failed (network/5xx): wait safely and retry cancel until canReopen or 75 s cap.
            val wait = minOf(errorRetryMs, remainingMs())
            if (wait <= 0L) {
                handleGiveUp(myRun)
                return
            }
            delay(wait)
        }
    }

    private suspend fun runPollLoop(
        myRun: Long,
        jobId: String,
        initialDelayMs: Long,
    ) {
        var nextDelay = initialDelayMs
        while (myRun == runId) {
            val rem = remainingMs()
            if (rem <= 0L) {
                handleGiveUp(myRun)
                return
            }
            delay(minOf(nextDelay, rem))
            if (myRun != runId) return
            if (remainingMs() <= 0L) {
                handleGiveUp(myRun)
                return
            }

            val res = safeHttp { transport.status(jobId) }
            if (myRun != runId) return

            if (res.status == 404) {
                onJobMissing(myRun, wasCancel = cancelRequested)
                return
            }

            val view = IptvSubSyncRules.parseJobView(res.status, res.body)
            if (view == null) {
                nextDelay = errorRetryMs
                continue
            }

            update {
                it.copy(
                    serverState = view.state,
                    progress = view.progress ?: it.progress,
                    etaSec = view.etaSec ?: it.etaSec,
                )
            }

            if (view.state.isTerminal) {
                if (view.canReopen) {
                    handleTerminal(myRun, view)
                    return
                }
                nextDelay = maxOf(SUBSYNC_SETTLE_POLL_MIN_MS, view.reopenAfterMs ?: pollMs)
                continue
            }

            if (cancelRequested && _state.value.phase != AutoMatchPhase.CANCELLING) {
                runCancelLoop(myRun, jobId)
                return
            }
            nextDelay = pollMs
        }
    }

    private suspend fun handleTerminal(
        myRun: Long,
        view: AutoMatchJobView,
    ) {
        if (myRun != runId) return
        val waitMs = (view.reopenAfterMs ?: 0L).coerceAtLeast(0L)
        if (abandoned) {
            waitAndFinishAbandoned(myRun, waitMs)
            return
        }
        if (cancelRequested || view.state == AutoMatchServerState.CANCELLED) {
            enterSettlingReopen(
                myRun,
                waitMs,
                AutoMatchOutcome(AutoMatchOutcomeKind.CANCELLED, note = view.error ?: AUTO_MATCH_CANCELLED_MESSAGE),
            )
            return
        }
        if (view.state == AutoMatchServerState.DONE && view.ok && view.result != null) {
            update { it.copy(progress = 1f, etaSec = 0) }
            val note = IptvSubSyncRules.formatResultNote(view.result.offsetMs, view.result.alreadySynced)
            enterSettlingReopen(
                myRun,
                waitMs,
                AutoMatchOutcome(AutoMatchOutcomeKind.MATCHED, offsetMs = view.result.offsetMs, note = note),
            )
            return
        }
        enterSettlingReopen(
            myRun,
            waitMs,
            AutoMatchOutcome(AutoMatchOutcomeKind.UNSURE, note = view.error ?: AUTO_MATCH_UNSURE_MESSAGE),
        )
    }

    private suspend fun onJobMissing(
        myRun: Long,
        wasCancel: Boolean,
    ) {
        if (myRun != runId) return
        if (abandoned) {
            waitAndFinishAbandoned(myRun, SUBSYNC_SAFE_FALLBACK_MS)
            return
        }
        val outcome =
            if (wasCancel) {
                AutoMatchOutcome(AutoMatchOutcomeKind.CANCELLED, note = AUTO_MATCH_CANCELLED_MESSAGE)
            } else {
                AutoMatchOutcome(AutoMatchOutcomeKind.ERROR, note = "Auto-match was lost. Resuming playback.")
            }
        enterSettlingReopen(myRun, SUBSYNC_SAFE_FALLBACK_MS, outcome)
    }

    private suspend fun handleGiveUp(myRun: Long) {
        if (myRun != runId) return
        if (abandoned) {
            finishAbandoned(myRun)
            return
        }
        finishReopen(
            myRun,
            AutoMatchOutcome(AutoMatchOutcomeKind.TIMEOUT, note = "Auto-match timed out. Resuming playback."),
        )
    }

    private suspend fun waitAndFinishAbandoned(
        myRun: Long,
        waitMs: Long,
    ) {
        if (myRun != runId) return
        if (waitMs > 0L) {
            update { it.copy(phase = AutoMatchPhase.SETTLING_REOPEN) }
            val rem = remainingMs()
            val bounded = if (rem > 0L) minOf(waitMs, rem) else 0L
            if (bounded > 0L) delay(bounded)
        }
        finishAbandoned(myRun)
    }

    private suspend fun finishBeforeCloseCancelled(myRun: Long) {
        if (myRun != runId) return
        ++activeJobToken
        activeJob = null
        _state.value = AutoMatchSnapshot(phase = AutoMatchPhase.IDLE, unavailable = _state.value.unavailable)
        releaseGateToken()
        cancelWatchdogIfNotCurrent(coroutineContext[Job])
        adapter.onNote(AUTO_MATCH_CANCELLED_MESSAGE)
    }

    private suspend fun finishCloseFailed(myRun: Long) {
        if (myRun != runId) return
        ++activeJobToken
        activeJob = null
        _state.value = AutoMatchSnapshot(phase = AutoMatchPhase.IDLE, unavailable = _state.value.unavailable)
        releaseGateToken()
        cancelWatchdogIfNotCurrent(coroutineContext[Job])
        if (!abandoned) {
            adapter.onNote("Couldn't pause the stream for auto-match.")
        }
    }

    private suspend fun finishAbandoned(myRun: Long) {
        if (myRun != runId) return
        ++activeJobToken
        activeJob = null
        _state.value = AutoMatchSnapshot(phase = AutoMatchPhase.IDLE, unavailable = _state.value.unavailable)
        releaseGateToken()
        cancelWatchdogIfNotCurrent(coroutineContext[Job])
    }

    private suspend fun enterSettlingReopen(
        myRun: Long,
        waitMs: Long,
        outcome: AutoMatchOutcome,
    ) {
        if (myRun != runId) return
        update { it.copy(phase = AutoMatchPhase.SETTLING_REOPEN) }
        if (waitMs > 0L) {
            val rem = remainingMs()
            val bounded = if (rem > 0L) minOf(waitMs, rem) else 0L
            if (bounded > 0L) delay(bounded)
        }
        if (myRun != runId) return
        if (abandoned) {
            finishAbandoned(myRun)
            return
        }
        finishReopen(myRun, outcome)
    }

    private suspend fun finishReopen(
        myRun: Long,
        outcome: AutoMatchOutcome,
    ) {
        if (myRun != runId) return
        if (abandoned) {
            finishAbandoned(myRun)
            return
        }
        cancelWatchdogIfNotCurrent(coroutineContext[Job])
        update { it.copy(phase = AutoMatchPhase.REOPENING) }
        // Release the shared gate before reopening so adapter.reopenStream can pass through it without deadlocking.
        releaseGateToken()

        if (outcome.kind == AutoMatchOutcomeKind.MATCHED && outcome.offsetMs != null) {
            adapter.applyOffset(outcome.offsetMs)
        }
        if (outcome.note.isNotEmpty()) {
            adapter.onNote(outcome.note)
        }
        try {
            adapter.reopenStream(outcome)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        if (myRun != runId) return
        ++activeJobToken
        activeJob = null
        _state.value = AutoMatchSnapshot(phase = AutoMatchPhase.IDLE, unavailable = _state.value.unavailable)
    }
}
