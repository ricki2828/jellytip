package com.github.damontecres.wholphin.jellytip.askchat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Chat search transport (web ChatSender): one in-flight turn at a time. Sending a newer request supersedes the previous one: its
 * caller gets [Sent.Aborted] and must ignore it. A request that does not answer within the timeout (12 s) ends as Error(0)
 * (unreachable + Retry), so a hung connection can never leave the screen waiting: every send resolves to Ok, Error or Aborted
 * (Aborted only when superseded). A 200 for another rev than the body that was sent is an Error too (never a silent drop that
 * would leave the turn pending). Phase 1b adds two-phase polling ([poll] / [cancelPoll]) against GET /v1/ask/chat/poll with a
 * 400 -> 800 ms cadence, 5 s slow callback, and 9 s cap (spec-1b §4.2 & §8.3). Nothing here touches Android: HTTP is injected.
 */

const val CHAT_SEND_TIMEOUT_MS = 12_000L
const val CHAT_WARM_TIMEOUT_MS = 5_000L
const val CHAT_POLL_INITIAL_MS = 400L
const val CHAT_POLL_MAX_INTERVAL_MS = 800L
const val CHAT_POLL_SLOW_MS = 5_000L
/** Binding §8.3: LLM deadline alone is 6 s, so cap poll at ~9 s (status flips to slow at 5 s). */
const val CHAT_POLL_CAP_MS = 9_000L
const val CHAT_POLL_CALL_TIMEOUT_MS = 3_000L

/** POST [body] to a companion path with a call timeout -> (http code, body), or null when unreachable (JellytipApi.postJson). */
fun interface ChatPost {
    suspend fun post(
        path: String,
        body: String,
        timeoutMs: Long,
    ): Pair<Int, String>?
}

/** GET a companion path with a call timeout -> (http code, body), or null when unreachable (JellytipApi.userCall). */
fun interface ChatGet {
    suspend fun get(
        path: String,
        timeoutMs: Long,
    ): Pair<Int, String>?
}

sealed interface Sent {
    data class Ok(
        val resp: ChatResponse,
    ) : Sent

    data class Error(
        val status: Int,
    ) : Sent

    /** Superseded by a newer request: ignore. */
    data object Aborted : Sent
}

/** Outcome of Phase-2 polling against GET /v1/ask/chat/poll. */
sealed interface PollResult {
    data class Final(
        val resp: ChatResponse,
    ) : PollResult

    /** 404 poll_expired, HTTP/network failure, malformed body, or 9 s cap: degrade silently to Phase-1 cards. */
    data object Degraded : PollResult

    /** Cancelled / superseded by a newer send, chip tap, start over, or screen exit: ignore silently. */
    data object Cancelled : PollResult
}

class ChatSender(
    private val poster: ChatPost,
    private val timeoutMs: Long = CHAT_SEND_TIMEOUT_MS,
    private val getter: ChatGet? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val slowMs: Long = CHAT_POLL_SLOW_MS,
    private val pollCapMs: Long = CHAT_POLL_CAP_MS,
) {
    private val lock = Any()
    private var current: Flight? = null
    private var currentPoll: Flight? = null

    private class Flight {
        @Volatile
        var superseded = false
    }

    /** Send one turn. A previous in-flight send or Phase-2 poll (if any) is superseded: its caller gets [Sent.Aborted] / [PollResult.Cancelled]. */
    suspend fun send(body: ChatBody): Sent {
        val me = Flight()
        synchronized(lock) {
            current?.superseded = true
            current = me
            currentPoll?.superseded = true
            currentPoll = null
        }
        val out: Sent =
            try {
                // the call carries its own call timeout; this outer one is the guarantee that a send always ends
                val r = withTimeoutOrNull(timeoutMs + OUTER_SLACK_MS) { poster.post("/v1/ask/chat", body.toJson(), timeoutMs) }
                if (r == null) {
                    Sent.Error(0) // unreachable, or past the deadline
                } else if (r.first == 200) {
                    val resp = AskChat.parseResponse(r.second)
                    if (resp != null && resp.rev == body.rev) Sent.Ok(resp) else Sent.Error(500)
                } else {
                    Sent.Error(r.first)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Sent.Error(0)
            } finally {
                synchronized(lock) { if (current === me) current = null }
            }
        return if (me.superseded) Sent.Aborted else out
    }

    /**
     * Poll GET /v1/ask/chat/poll?rev=[rev]&token=[token] until final, degraded (404 poll_expired / error / ~9 s cap), or cancelled.
     * Fires [onSlow] once when [slowMs] (5 s) elapses while still running. Never throws.
     */
    suspend fun poll(
        rev: Int,
        token: String,
        initialDelayMs: Long = CHAT_POLL_INITIAL_MS,
        onSlow: () -> Unit = {},
    ): PollResult {
        val get = getter ?: return PollResult.Degraded
        val me = Flight()
        synchronized(lock) {
            currentPoll?.superseded = true
            currentPoll = me
        }
        val started = clockMs()
        var slowNotified = false
        var nextDelay = initialDelayMs.coerceIn(100L, CHAT_POLL_MAX_INTERVAL_MS)
        val path = "/v1/ask/chat/poll?rev=$rev&token=$token"
        return try {
            while (true) {
                if (me.superseded) return PollResult.Cancelled
                val elapsed = (clockMs() - started).coerceAtLeast(0L)
                if (!slowNotified && elapsed >= slowMs) {
                    slowNotified = true
                    onSlow()
                }
                if (elapsed >= pollCapMs) return PollResult.Degraded

                val waitMs = minOf(nextDelay, pollCapMs - elapsed)
                if (!slowNotified && elapsed + waitMs >= slowMs) {
                    val toSlow = (slowMs - elapsed).coerceAtLeast(0L)
                    if (toSlow > 0L) delay(toSlow)
                    if (me.superseded) return PollResult.Cancelled
                    slowNotified = true
                    onSlow()
                    val rest = waitMs - toSlow
                    if (rest > 0L) delay(rest)
                } else if (waitMs > 0L) {
                    delay(waitMs)
                }

                if (me.superseded) return PollResult.Cancelled
                val elapsedAfter = (clockMs() - started).coerceAtLeast(0L)
                if (!slowNotified && elapsedAfter >= slowMs) {
                    slowNotified = true
                    onSlow()
                }
                if (elapsedAfter >= pollCapMs) return PollResult.Degraded

                val callTimeout = minOf(CHAT_POLL_CALL_TIMEOUT_MS, (pollCapMs - elapsedAfter + OUTER_SLACK_MS).coerceAtLeast(500L))
                val r = withTimeoutOrNull(callTimeout + OUTER_SLACK_MS) { get.get(path, callTimeout) }
                if (me.superseded) return PollResult.Cancelled
                if (r == null || r.first != 200) {
                    return PollResult.Degraded
                }
                when (val payload = AskChat.parsePoll(r.second)) {
                    is PollPayload.Pending -> {
                        if (payload.rev != rev) return PollResult.Degraded
                        nextDelay = minOf(CHAT_POLL_MAX_INTERVAL_MS, maxOf(payload.retryAfterMs.toLong(), nextDelay * 2))
                    }

                    is PollPayload.Final -> {
                        return if (payload.resp.rev == rev && payload.resp.phase == "final") {
                            PollResult.Final(payload.resp)
                        } else {
                            PollResult.Degraded
                        }
                    }

                    null -> return PollResult.Degraded
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (me.superseded) PollResult.Cancelled else PollResult.Degraded
        } finally {
            synchronized(lock) { if (currentPoll === me) currentPoll = null }
        }
    }

    /** Cancel any active Phase-2 poll (called on new text, chip tap, start over, Back, user switch). */
    fun cancelPoll() {
        synchronized(lock) {
            currentPoll?.superseded = true
            currentPoll = null
        }
    }

    /** Leaving the screen: whatever is in flight (send or poll) is no longer wanted. */
    fun cancelAll() {
        synchronized(lock) {
            current?.superseded = true
            current = null
            currentPoll?.superseded = true
            currentPoll = null
        }
    }

    /** Fire and forget: tells the server a chat is starting so it can warm up. Never throws. */
    fun warm(scope: CoroutineScope) {
        scope.launch {
            try {
                withTimeoutOrNull(CHAT_WARM_TIMEOUT_MS + OUTER_SLACK_MS) { poster.post("/v1/ask/chat/warm", "{}", CHAT_WARM_TIMEOUT_MS) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // a warm-up is a nicety
            }
        }
    }

    private companion object {
        const val OUTER_SLACK_MS = 500L
    }
}
