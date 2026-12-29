package com.github.damontecres.wholphin.jellytip.askchat

import com.github.damontecres.wholphin.jellytip.ask.AskChip
import com.github.damontecres.wholphin.jellytip.ask.AskItem
import com.github.damontecres.wholphin.jellytip.ask.AskParse
import com.github.damontecres.wholphin.jellytip.ask.ChipData
import com.github.damontecres.wholphin.jellytip.cards.JellytipTech
import com.github.damontecres.wholphin.jellytip.discover.DiscoverTitle
import com.github.damontecres.wholphin.jellytip.iptv.IptvSource
import com.github.damontecres.wholphin.jellytip.iptv.IptvVodParse
import com.github.damontecres.wholphin.jellytip.search.RelaxedYears
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/*
 * Chat search (TV): the turn-state machine, a port of web/src/lib/askChat.ts (jellytip-web-askchat-iptv f3db77c2, reviewed CLEAR x4).
 * Pure Kotlin + org.json, no Android UI: the page only renders it. Plan: ~/ai/plans/jellytip-chat-search.md sections 3, 3a, 6, 7.
 *
 * The server (POST /v1/ask/chat on the companion) turns each turn into chips and picks the titles; the client never ranks cards.
 * Rules, as on the web:
 *  - a response is applied only when its rev is the latest issued, and only while a request is pending;
 *  - while a turn is pending the previous cards are HIDDEN (skeleton) and the chips are the dimmed local reading; every control is
 *    disabled, and submitText / tapChip REFUSE (null) so the rule holds even if the UI wiring misses it;
 *  - errors: 404 = chat is off (classic Ask), 401 / 403 = signed out, 400 / 413 = trim the oldest turns and re-send once, then a
 *    plain message, anything else (0, 5xx, 429...) = unreachable + Retry of the same body. Unreachable and too-long clear the cards,
 *    notes and matched count (the superseded reading's cards never reappear).
 */

const val CHAT_MAX_TURNS = 6
const val CHAT_MAX_TEXT = 300
const val CHAT_MAX_REMOVED = 40
const val CHAT_NOTICE_TEXT = "What you type is sent to Claude (Anthropic) to understand it."
const val CHAT_TOO_LONG_TEXT = "Couldn't send that — try a shorter message"

/** The `t` values of the native ChipData the client can build a chip for (the server's own types are opaque to it). */
val CHAT_NATIVE_T = setOf("genre", "notGenre", "kind", "maxRuntime", "minRuntime", "years", "unplayed", "played", "kids", "minRating", "maxSeasons", "person")

// ---------- wire ----------

/**
 * A chip as the server returns it. [raw] is the exact object received: it is echoed back verbatim, a server chip (mood / like /
 * source / noscary) round-trips byte-identical. [native] is the parsed t5k chip for native types (null for server chips).
 */
data class ChatChip(
    val id: String,
    val label: String,
    val server: Boolean,
    /** `data.t` */
    val type: String,
    val removable: Boolean,
    val isProtected: Boolean,
    /** false = shown dimmed ("not applied"); null = no statement. */
    val applied: Boolean?,
    val raw: JSONObject,
    val native: AskChip?,
)

sealed interface ChatOp {
    data class Add(
        val data: ChipData,
    ) : ChatOp

    data class Remove(
        val id: String,
    ) : ChatOp
}

data class ChatTurn(
    val user: String,
    val reply: String,
)

sealed interface ChatTitle {
    val kind: String

    /** A library title: fetched from Jellyfin by [id]. */
    data class Library(
        override val kind: String,
        val id: String,
        val title: String?,
        val year: Int?,
        val certification: String?,
        val runtime: Int?,
        /** Where else this title can be played (`sources`, library first); the IPTV copy of a library title feeds the library menu's "Play from IPTV". */
        val sources: List<IptvSource> = emptyList(),
        /** Phase 1b: "list" | "llm_pick" when returned under a titleset chip; null otherwise. */
        val provenance: String? = null,
    ) : ChatTitle

    /** A TV (IPTV) title: drawn straight from these fields, never fetched from Jellyfin. */
    data class Iptv(
        override val kind: String,
        val iptvId: String,
        val title: String?,
        val year: Int?,
        val tmdbId: Int?,
        val rating: Double?,
        val poster: String?,
        val backdrop: String?,
        val quality: List<String>,
        val tech: List<String>,
        val catalog: Boolean,
        val certification: String?,
        val runtime: Int?,
        val audio: String?,
        /** Every place the title can be played from (`sources`, library first; a library entry is present only when the caller can open a library copy). */
        val sources: List<IptvSource> = emptyList(),
        /** The library copy's id (the library entry of [sources]); null = none. OK then opens the library page. */
        val libraryId: String? = null,
        /** Phase 1b: ISO 639-1 lowercase language code (e.g. "de") for non-English IPTV copies; null otherwise. */
        val lang: String? = null,
        /** Phase 1b: optional flag when [lang] matches TMDB original_language. */
        val originalLang: Boolean? = null,
        /** Phase 1b: "list" | "llm_pick" when returned under a titleset chip; null otherwise. */
        val provenance: String? = null,
    ) : ChatTitle

    /** Phase 1b (admin-only, non-kids): a TMDB Discover title missing from library/IPTV. OK opens Destination.JellytipDiscover, never one-tap request. */
    data class Discover(
        override val kind: String,
        val tmdbId: Int,
        val title: String,
        val year: Int? = null,
        val posterUrl: String? = null,
        val rating: Double? = null,
        /** "requested" | "downloading" | "in_library" | null */
        val requested: String? = null,
        val match: String? = null,
        /** "list" | "llm_pick" | null */
        val provenance: String? = null,
    ) : ChatTitle {
        fun toDiscoverTitle(): DiscoverTitle =
            DiscoverTitle(
                tmdbId = tmdbId,
                mediaType = if (kind == "series") "tv" else "movie",
                title = title,
                year = year,
                rating = rating,
                posterUrl = posterUrl,
            )
    }
}

data class ReplyCounts(
    val library: Int = 0,
    val iptv: Int = 0,
    val discover: Int = 0,
)

data class NoteAction(
    val label: String,
    val op: ChatOp,
)

data class ChatNote(
    val text: String,
    val code: String,
    val actions: List<NoteAction> = emptyList(),
)

data class ChatBody(
    val rev: Int,
    val text: String? = null,
    val op: ChatOp? = null,
    val turns: List<ChatTurn> = emptyList(),
    val chips: List<ChatChip> = emptyList(),
    val removed: List<String> = emptyList(),
    /** Phase 1b: ask the server for two-phase responses (older servers ignore unknown fields). */
    val phases: Boolean = true,
) {
    fun toJson(): String {
        val o = JSONObject()
        o.put("v", 1)
        o.put("rev", rev)
        text?.let { o.put("text", it) }
        op?.let { o.put("op", AskChat.opToJson(it)) }
        o.put("turns", JSONArray(turns.map { JSONObject().put("user", it.user).put("reply", it.reply) }))
        o.put("chips", JSONArray(chips.map { JSONObject(it.raw.toString()) }))
        o.put("removed", JSONArray(removed))
        o.put("phases", phases)
        return o.toString()
    }
}

data class ChatResponse(
    val rev: Int,
    /** "llm" | "fallback" */
    val mode: String,
    val reply: String,
    val chips: List<ChatChip>,
    val cards: List<ChatTitle>,
    val notes: List<ChatNote>,
    /** The sources actually searched this turn (strings): ["library"], ["library","iptv"], ["iptv"], optionally "discover". */
    val sources: List<String>,
    val matched: Int,
    val partial: Boolean,
    /** 23-Nov (additive): true only when a typed turn got the plain reading because the AI was unavailable; null = an older server. */
    val basic: Boolean? = null,
    /** Phase 1b: "preliminary" | "final" (legacy servers omit -> defaults to "final"). */
    val phase: String = "final",
    /** Phase 1b: 0 for preliminary, 1 for final (legacy servers omit -> defaults to 1). */
    val subRev: Int = 1,
    /** Phase 1b: 16-hex token while phase == "preliminary"; null on final. */
    val refineToken: String? = null,
    /** Phase 1b: initial poll delay in ms (server default 400). */
    val refineAfterMs: Int = 400,
    /** Phase 1b: counts of shown cards[] by source (optional). */
    val replyCounts: ReplyCounts? = null,
    /** True when the server explicitly emitted a `phase` field (false on legacy servers). */
    val hasPhases: Boolean = false,
    /** Search fix 3: the AI was busy; `cards` is empty on purpose (never the unfiltered catalogue). Retry after [retryAfterMs]. */
    val busy: Boolean = false,
    val retryAfterMs: Int? = null,
    /** Search fix 3: the server widened the years asked for (also surfaced as a note). */
    val relaxedYears: RelaxedYears? = null,
)

/** Parsed GET /v1/ask/chat/poll 200 body: either still running ("pending") or a full final [ChatResponse]. */
sealed interface PollPayload {
    data class Pending(
        val rev: Int,
        val retryAfterMs: Int,
    ) : PollPayload

    data class Final(
        val resp: ChatResponse,
    ) : PollPayload
}

// ---------- state ----------

enum class ChatError { Off, SignedOut, Unreachable, TooLong, Busy }

data class ChatPending(
    val body: ChatBody,
    /** already re-sent once with fewer turns (400 / 413) */
    val trimmed: Boolean = false,
)

/** Phase-2 refinement poll in flight: Phase-1 cards/chips/input remain interactive while refining. */
data class ChatRefining(
    val rev: Int,
    val token: String,
    val startedAtMs: Long,
    val slow: Boolean = false,
    val refineAfterMs: Int = 400,
)

/** Single badge slot priority on ChatCard (spec-1b §4.3): Get it / Requested > language (DE) > IPTV > quality (4K). */
enum class ChatBadgeKind { REQUEST, LANG, IPTV, QUALITY }

data class ChatCardBadge(
    val text: String,
    val kind: ChatBadgeKind,
)

enum class ChatStatusKind { MATCHES, REFINING, REFINED, SLOW, NONE }

data class ChatStatusLine(
    val kind: ChatStatusKind,
    val text: String,
    val showBar: Boolean = false,
)

data class ChatState(
    val turns: List<ChatTurn> = emptyList(),
    /** The server's chips, exactly as received (echoed back verbatim). */
    val chips: List<ChatChip> = emptyList(),
    val removed: List<String> = emptyList(),
    /** The latest revision issued; only a response with this rev is applied. */
    val rev: Int = 0,
    val pending: ChatPending? = null,
    /** The server's one-line reading of the current state. */
    val reply: String = "",
    val cards: List<ChatTitle> = emptyList(),
    val notes: List<ChatNote> = emptyList(),
    val mode: String? = null,
    /** Show "basic mode" under the latest turn (AskChat.basicLabel). */
    val basic: Boolean = false,
    val sources: List<String> = emptyList(),
    val matched: Int = 0,
    val error: ChatError? = null,
    /** The body that could not be delivered (error Unreachable): Retry re-sends it. */
    val failed: ChatBody? = null,
    /** Phase-2 poll in flight; UI stays focusable and interactive while non-null. */
    val refining: ChatRefining? = null,
    /** Latest subRev applied for [rev] (0 = preliminary, 1 = final). */
    val subRev: Int = 1,
    /** True once Phase-2 (or LLM) final refinement has landed. */
    val refinedByChat: Boolean = false,
    /** True when Phase-2 timed out, hit 5 s slow, or degraded on poll error/404: keeps Phase-1 cards visible. */
    val refineSlow: Boolean = false,
    /** Cards appended to the tail during an append-only Phase-2 commit while grid had focus. */
    val appendedCount: Int = 0,
    /** True when append-only Phase-2 commit kept Phase-1 cards so the shown card set differs from server `r.cards`. */
    val appendOnlyCommit: Boolean = false,
    /** Counts of shown cards by source when provided by the server (or recomputed under append-only). */
    val replyCounts: ReplyCounts? = null,
    /** Last submitted user query (for status line state 1). */
    val lastQuery: String = "",
)

/** A request to send, and the state it leaves behind (pending). */
data class Issued(
    val state: ChatState,
    val body: ChatBody,
)

data class ErrorResult(
    val state: ChatState,
    /** Non-null: send this body again (400 / 413 with the oldest turns trimmed). */
    val resend: ChatBody?,
)

/** A chip shown while a turn is pending: the local reading, dimmed. */
data class ShownChip(
    val chip: ChatChip,
    val provisional: Boolean,
)

object AskChat {
    // ---------- turns ----------

    private val WS = Regex("\\s+")

    private fun bodyFor(
        s: ChatState,
        rev: Int,
        text: String? = null,
        op: ChatOp? = null,
    ) = ChatBody(
        rev = rev,
        text = text,
        op = op,
        turns = s.turns.takeLast(CHAT_MAX_TURNS).map { ChatTurn(it.user.take(CHAT_MAX_TEXT), it.reply) },
        chips = s.chips, // verbatim
        removed = s.removed.takeLast(CHAT_MAX_REMOVED),
    )

    /**
     * A typed or spoken turn. null for empty text, and null while another turn's blocking HTTP POST is pending.
     * Allowed while Phase-2 [ChatState.refining] is active: bumps rev, clears refining (caller cancels the poll).
     */
    fun submitText(
        s: ChatState,
        text: String,
    ): Issued? {
        if (s.pending != null) return null
        val t = text.replace(WS, " ").trim().take(CHAT_MAX_TEXT)
        if (t.isEmpty()) return null
        val body = bodyFor(s, s.rev + 1, text = t)
        return Issued(
            s.copy(
                rev = body.rev,
                pending = ChatPending(body),
                refining = null,
                refinedByChat = false,
                refineSlow = false,
                appendedCount = 0,
                appendOnlyCommit = false,
                lastQuery = t,
                error = null,
                failed = null,
            ),
            body,
        )
    }

    /**
     * A chip tap: add (a refine chip) or remove (a chip's x, a note action). null while a blocking POST is pending,
     * or for an add that is not a known native chip. Allowed while [ChatState.refining] is active: bumps rev and clears refining.
     */
    fun tapChip(
        s: ChatState,
        op: ChatOp,
    ): Issued? {
        if (s.pending != null) return null
        if (op is ChatOp.Add && safeChipFor(op.data) == null) return null
        val body = bodyFor(s, s.rev + 1, op = op)
        return Issued(
            s.copy(
                rev = body.rev,
                pending = ChatPending(body),
                refining = null,
                refinedByChat = false,
                refineSlow = false,
                appendedCount = 0,
                appendOnlyCommit = false,
                error = null,
                failed = null,
            ),
            body,
        )
    }

    /**
     * True when Phase 2 added a narrowing safety chip (kids / noscary / notGenre such as Horror) or reported a policy/safety
     * failure. Per spec-1b §8.1 (binding), safety beats focus: excluded Phase-1 cards are removed even while focus is in the grid.
     */
    fun isSafetyNarrowing(
        prevChips: List<ChatChip>,
        nextChips: List<ChatChip>,
        nextNotes: List<ChatNote>,
    ): Boolean {
        val prevIds = prevChips.map { it.id }.toSet()
        val addedSafety =
            nextChips.any { c ->
                c.id !in prevIds &&
                    c.applied != false &&
                    (
                        c.id == "kids" ||
                            c.type == "kids" ||
                            c.id == "noscary" ||
                            c.type == "noscary" ||
                            c.id.equals("notgenre:Horror", ignoreCase = true) ||
                            c.type == "notGenre"
                    )
            }
        val safetyNote = nextNotes.any { it.code == "policy_check_failed" || it.code == "kids_blocks_genre" }
        return addedSafety || safetyNote
    }

    /**
     * When a focused card disappears (e.g. removed for safety by Phase 2), pick the nearest surviving card's key:
     * walk outward from the old position (right neighbour first, then left); fall back to the first surviving card, or null if empty.
     */
    fun focusFallbackKey(
        prevCards: List<ChatTitle>,
        nextCards: List<ChatTitle>,
        focusedKey: String?,
    ): String? {
        if (focusedKey == null || nextCards.isEmpty()) return null
        val nextKeys = nextCards.map { cardKey(it) }
        if (focusedKey in nextKeys) return focusedKey
        val prevKeys = prevCards.map { cardKey(it) }
        val oldIdx = prevKeys.indexOf(focusedKey)
        if (oldIdx < 0) return nextKeys.first()
        for (d in 1 until prevKeys.size) {
            val right = oldIdx + d
            if (right < prevKeys.size && prevKeys[right] in nextKeys) return prevKeys[right]
            val left = oldIdx - d
            if (left >= 0 && prevKeys[left] in nextKeys) return prevKeys[left]
        }
        return nextKeys.first()
    }

    /**
     * The server's answer:
     * - Applied only when `r.rev == s.rev` and either `s.pending != null` (Phase 1 or direct final) or `s.refining != null` (Phase 2 final with `subRev` 0 -> 1).
     * - Legacy servers omitting `phase`/`subRev` default to `phase="final", subRev=1` and behave identically to before.
     * - On Phase 2 (`s.refining != null`): if [gridFocused] and Phase 1 had cards, commit is APPEND-ONLY (preserving Phase-1 order and focused key),
     *   EXCEPT when [isSafetyNarrowing] is true — safety beats focus and removes any Phase-1 card absent from Phase 2.
     */
    fun applyResponse(
        s: ChatState,
        r: ChatResponse,
        gridFocused: Boolean = false,
        nowMs: Long = 0L,
    ): ChatState {
        if (r.rev != s.rev) return s
        val p = s.pending
        if (p != null) {
            val b = p.body
            var turns = s.turns
            if (b.text != null) {
                turns = (turns + ChatTurn(b.text, r.reply)).takeLast(CHAT_MAX_TURNS)
            } else if (turns.isNotEmpty()) {
                turns = turns.dropLast(1) + turns.last().copy(reply = r.reply) // an op restates the current reading
            }
            var removed = s.removed
            val op = b.op
            if (op is ChatOp.Remove && op.id !in removed) removed = removed + op.id
            if (op is ChatOp.Add) {
                val id = safeChipFor(op.data)?.id
                removed = removed.filter { it != id }
            }
            val have = r.chips.map { it.id }.toSet()
            removed = removed.filter { it !in have } // a chip the server holds is not "removed"
            val isPreliminary = r.phase == "preliminary" && !r.refineToken.isNullOrBlank()
            val query = b.text ?: s.lastQuery
            return ChatState(
                turns = turns,
                chips = r.chips,
                removed = removed,
                rev = s.rev,
                pending = null,
                reply = r.reply,
                cards = r.cards,
                notes = r.notes,
                mode = r.mode,
                basic = if (isPreliminary) false else basicLabel(r, b),
                sources = r.sources,
                matched = r.matched,
                error = null,
                failed = null,
                refining =
                    if (isPreliminary) {
                        ChatRefining(rev = s.rev, token = r.refineToken!!, startedAtMs = nowMs, slow = false, refineAfterMs = r.refineAfterMs)
                    } else {
                        null
                    },
                subRev = if (isPreliminary) r.subRev.coerceAtMost(0) else r.subRev,
                refinedByChat = !isPreliminary && r.hasPhases && r.mode == "llm" && r.reply.isNotBlank(),
                refineSlow = false,
                appendedCount = 0,
                appendOnlyCommit = false,
                replyCounts = r.replyCounts,
                lastQuery = query,
            )
        }
        val ref = s.refining ?: return s
        if (ref.rev != s.rev || r.phase != "final" || r.subRev <= s.subRev) return s
        val have = r.chips.map { it.id }.toSet()
        val removed = s.removed.filter { it !in have }
        val safetyNarrowed = isSafetyNarrowing(s.chips, r.chips, r.notes)
        val (finalCards, appended) =
            if (gridFocused && s.cards.isNotEmpty()) {
                val nextByKey = r.cards.associateBy { cardKey(it) }
                val prevKeys = s.cards.map { cardKey(it) }.toSet()
                val kept =
                    if (safetyNarrowed) {
                        // Safety beats focus (§8.1): drop any Phase-1 card excluded by Phase 2, keeping surviving order stable
                        s.cards.mapNotNull { nextByKey[cardKey(it)] }
                    } else {
                        // Append-only under grid focus (§4.2 / G2): never move or remove Phase-1 cards
                        s.cards.map { nextByKey[cardKey(it)] ?: it }
                    }
                val keptKeys = kept.map { cardKey(it) }.toSet()
                val extra = r.cards.filter { cardKey(it) !in keptKeys }
                (kept + extra) to extra.count { cardKey(it) !in prevKeys }
            } else {
                r.cards to 0
            }
        val appendOnlyDisagrees =
            gridFocused &&
                s.cards.isNotEmpty() &&
                !safetyNarrowed &&
                finalCards.map { cardKey(it) }.toSet() != r.cards.map { cardKey(it) }.toSet()
        val effectiveReply = if (appendOnlyDisagrees) formatAppendOnlyReply(finalCards) else r.reply
        val turns =
            if (s.turns.isNotEmpty()) {
                s.turns.dropLast(1) + s.turns.last().copy(reply = effectiveReply)
            } else {
                s.turns
            }
        val effectiveCounts =
            if (appendOnlyDisagrees) {
                ReplyCounts(
                    library = finalCards.count { it is ChatTitle.Library },
                    iptv = finalCards.count { it is ChatTitle.Iptv },
                    discover = finalCards.count { it is ChatTitle.Discover },
                )
            } else {
                r.replyCounts
            }
        val basic = r.basic ?: (r.mode == "fallback" && s.lastQuery.isNotBlank())
        return ChatState(
            turns = turns,
            chips = r.chips,
            removed = removed,
            rev = s.rev,
            pending = null,
            reply = effectiveReply,
            cards = finalCards,
            notes = r.notes,
            mode = r.mode,
            basic = basic,
            sources = r.sources,
            matched = if (appendOnlyDisagrees) maxOf(r.matched, finalCards.size) else r.matched,
            error = null,
            failed = null,
            refining = null,
            subRev = r.subRev,
            refinedByChat = r.mode == "llm" || effectiveReply != s.reply || finalCards != s.cards,
            refineSlow = false,
            appendedCount = appended,
            appendOnlyCommit = appendOnlyDisagrees,
            replyCounts = effectiveCounts,
            lastQuery = s.lastQuery,
        )
    }

    /** Mark an active Phase-2 poll as slow (after 5 s): status line switches to state 4 while poll may still finish up to cap. */
    fun markRefineSlow(
        s: ChatState,
        rev: Int,
    ): ChatState {
        val ref = s.refining ?: return s
        if (ref.rev != rev || s.rev != rev) return s
        return s.copy(refining = ref.copy(slow = true), refineSlow = true)
    }

    /**
     * Poll expired (404), errored, or hit the ~9 s cap: degrade silently to the Phase-1 cards and set the "Chat is slow" status.
     * Per spec-1b §8.3, poll failures NEVER go through [applyError] and NEVER hide Phase-1 cards.
     */
    fun finishRefineSlow(
        s: ChatState,
        rev: Int,
    ): ChatState {
        val ref = s.refining ?: return s
        if (ref.rev != rev || s.rev != rev) return s
        return s.copy(refining = null, refineSlow = true)
    }

    /** Fixed-height status line states (spec-1b §4.2, design-review G1, B5). */
    fun statusLine(s: ChatState): ChatStatusLine =
        when {
            s.refineSlow || s.refining?.slow == true ->
                if (s.cards.isEmpty()) {
                    ChatStatusLine(ChatStatusKind.SLOW, "Chat is slow. Try again or refine your search.", showBar = false)
                } else {
                    ChatStatusLine(ChatStatusKind.SLOW, "Chat is slow. These matches are from search.", showBar = false)
                }

            s.pending != null || s.refining != null ->
                if (s.cards.isEmpty()) {
                    ChatStatusLine(ChatStatusKind.REFINING, "Looking…", showBar = true)
                } else {
                    ChatStatusLine(ChatStatusKind.REFINING, "Showing matches · asking Chat to refine…", showBar = true)
                }

            s.refinedByChat && (s.appendOnlyCommit || s.reply.isNotBlank()) ->
                if (s.appendOnlyCommit && s.appendedCount > 0) {
                    ChatStatusLine(ChatStatusKind.REFINED, "Refined by Chat · +${s.appendedCount} added", showBar = false)
                } else {
                    ChatStatusLine(ChatStatusKind.REFINED, "Refined by Chat", showBar = false)
                }

            s.turns.isNotEmpty() || s.cards.isNotEmpty() -> {
                val q = s.lastQuery.ifBlank { s.turns.lastOrNull()?.user.orEmpty() }
                if (q.isNotBlank()) {
                    ChatStatusLine(ChatStatusKind.MATCHES, "Showing matches for \"$q\"", showBar = false)
                } else if (s.reply.isNotBlank()) {
                    ChatStatusLine(ChatStatusKind.MATCHES, s.reply, showBar = false)
                } else {
                    ChatStatusLine(ChatStatusKind.NONE, "", showBar = false)
                }
            }

            else -> ChatStatusLine(ChatStatusKind.NONE, "", showBar = false)
        }

    /** Recompute reply counts strictly from the cards on screen after an append-only Phase-2 commit (B5). */
    private fun formatAppendOnlyReply(cards: List<ChatTitle>): String {
        val total = cards.size
        val lib = cards.count { it is ChatTitle.Library }
        val iptv = cards.count { it is ChatTitle.Iptv }
        val disc = cards.count { it is ChatTitle.Discover }
        val parts =
            listOfNotNull(
                "$total ${if (total == 1) "pick" else "picks"}",
                if (lib > 0) "$lib in library" else null,
                if (iptv > 0) "$iptv on IPTV" else null,
                if (disc > 0) "$disc to request" else null,
            )
        return parts.joinToString(" · ")
    }

    /**
     * Single badge slot per card (spec-1b §4.3): priority `Get it`/`Requested` > language (`DE`) > `IPTV` > quality (`4K`).
     * Always returns at most ONE badge.
     */
    fun cardBadge(
        card: ChatTitle,
        tech: Set<String> = emptySet(),
    ): ChatCardBadge? =
        when (card) {
            is ChatTitle.Discover ->
                when (card.requested) {
                    "requested" -> ChatCardBadge("Requested", ChatBadgeKind.REQUEST)
                    "downloading" -> ChatCardBadge("Downloading", ChatBadgeKind.REQUEST)
                    "in_library" -> ChatCardBadge("In library", ChatBadgeKind.REQUEST)
                    else -> ChatCardBadge("Get it", ChatBadgeKind.REQUEST)
                }

            is ChatTitle.Iptv -> {
                val lang = card.lang?.trim()?.takeIf { it.isNotEmpty() }
                when {
                    lang != null -> ChatCardBadge(lang.uppercase(Locale.ROOT), ChatBadgeKind.LANG)
                    else -> ChatCardBadge("IPTV", ChatBadgeKind.IPTV)
                }
            }

            is ChatTitle.Library -> {
                val is4k =
                    JellytipTech.UHD in tech ||
                        tech.any { it.equals("4k", ignoreCase = true) || it.equals("uhd", ignoreCase = true) || it.equals("2160p", ignoreCase = true) }
                if (is4k) ChatCardBadge("4K", ChatBadgeKind.QUALITY) else null
            }
        }

    /** Human-readable English display name for an ISO 639-1 language code ("de" -> "German"). */
    fun languageDisplayName(code: String): String {
        val c = code.trim().lowercase(Locale.ROOT)
        return if (c.length == 2) Locale(c).getDisplayLanguage(Locale.ENGLISH).ifBlank { c.uppercase(Locale.ROOT) } else c.uppercase(Locale.ROOT)
    }

    /** Focused-card detail strip text (56 dp bar; spec-1b §4.3): provenance ("Chat pick" or list title) + metadata, no subtitle claims. */
    fun detailStripText(
        card: ChatTitle,
        chips: List<ChatChip> = emptyList(),
        itemTitle: String? = null,
        itemYear: Int? = null,
        itemGenres: List<String> = emptyList(),
    ): String {
        val provenance =
            when (card) {
                is ChatTitle.Library -> card.provenance
                is ChatTitle.Iptv -> card.provenance
                is ChatTitle.Discover -> card.provenance
            }
        val provLabel =
            when (provenance) {
                "llm_pick" -> "Chat pick"
                "list" -> chips.firstOrNull { it.type == "titleset" }?.label?.takeIf { it.isNotBlank() } ?: "Chat pick"
                else -> null
            }
        val title =
            when (card) {
                is ChatTitle.Library -> itemTitle ?: card.title
                is ChatTitle.Iptv -> card.title
                is ChatTitle.Discover -> card.title
            }
        val year =
            when (card) {
                is ChatTitle.Library -> itemYear ?: card.year
                is ChatTitle.Iptv -> card.year
                is ChatTitle.Discover -> card.year
            }
        val sourceLabel =
            when (card) {
                is ChatTitle.Library -> "In your library"
                is ChatTitle.Iptv -> {
                    val lang = card.lang?.trim()?.takeIf { it.isNotEmpty() }?.let { languageDisplayName(it) }
                    when {
                        lang != null && card.originalLang == true -> "On IPTV · $lang original"
                        lang != null -> "On IPTV · $lang"
                        else -> "On IPTV"
                    }
                }
                is ChatTitle.Discover ->
                    when (card.requested) {
                        "requested" -> "Requested"
                        "downloading" -> "Downloading"
                        "in_library" -> "In your library"
                        else -> "Not in your library · Get it"
                    }
            }
        val runtime =
            when (card) {
                is ChatTitle.Library -> card.runtime
                is ChatTitle.Iptv -> card.runtime
                is ChatTitle.Discover -> null
            }?.takeIf { it > 0 }?.let { min -> com.github.damontecres.wholphin.jellytip.stage.JellytipStageRules.runtime(min.toInt()) }
        val rating =
            when (card) {
                is ChatTitle.Iptv -> card.rating
                is ChatTitle.Discover -> card.rating
                is ChatTitle.Library -> null
            }?.takeIf { it > 0.0 }?.let { String.format(Locale.US, "★ %.1f", it) }
        val genres = itemGenres.take(2).joinToString(", ").takeIf { it.isNotEmpty() }
        return listOfNotNull(provLabel, title, year?.toString(), genres, runtime, rating, sourceLabel).joinToString(" · ")
    }

    /**
     * "basic mode" under the turn (Ricki 23-Nov: "why is chat in basic mode?"): only when the AI was unavailable for a typed turn. The
     * server says so in `basic`; an older server only has `mode`, so: fallback AND the turn was typed (a chip tap never asks the AI).
     */
    fun basicLabel(
        r: ChatResponse,
        b: ChatBody,
    ): Boolean = r.basic ?: (r.mode == "fallback" && b.text != null)

    /**
     * A failed request for revision [rev] (ignored when a newer one has been issued).
     * 404 = the feature is off (classic Ask); 401 / 403 = signed out; 400 / 413 = too big: the oldest turns are trimmed and the
     * request is re-sent once ([ErrorResult.resend]), then a plain "shorter message"; anything else (0, 5xx, 429...) = unreachable:
     * Retry re-sends the same body, and the cards of the superseded reading stay hidden until a newer response is applied.
     */
    fun applyError(
        s: ChatState,
        rev: Int,
        status: Int,
    ): ErrorResult {
        val p = s.pending
        if (p == null || rev != s.rev) return ErrorResult(s, null)
        return when (status) {
            404 -> ErrorResult(s.copy(pending = null, error = ChatError.Off), null)

            401, 403 -> ErrorResult(s.copy(pending = null, error = ChatError.SignedOut), null)

            400, 413 -> {
                val b = p.body
                if (!p.trimmed && b.turns.isNotEmpty()) {
                    val body = b.copy(turns = b.turns.takeLast(b.turns.size / 2))
                    ErrorResult(s.copy(pending = ChatPending(body, trimmed = true)), body)
                } else {
                    ErrorResult(s.copy(pending = null, error = ChatError.TooLong, cards = emptyList(), notes = emptyList(), matched = 0), null)
                }
            }

            else ->
                ErrorResult(
                    s.copy(pending = null, error = ChatError.Unreachable, failed = p.body, cards = emptyList(), notes = emptyList(), matched = 0),
                    null,
                )
        }
    }

    /**
     * "Start over": clears turns, chips, removed, cards, notes and the error. The rev is bumped past anything issued, so a response (or
     * error) still in flight for the old conversation finds no pending turn / a stale rev and is dropped. Allowed while pending (the
     * one exception to the pending rule). No server call: the next text starts a fresh conversation (the body carries no history).
     */
    fun startOver(s: ChatState): ChatState = ChatState(rev = s.rev + 1)

    /**
     * Search fix 3: the AI stayed busy through every automatic retry. Same shape as unreachable (Retry sends [failed] again), but the
     * page says "Chat is busy, try again." and shows no cards.
     */
    fun applyBusy(
        s: ChatState,
        rev: Int,
    ): ErrorResult {
        val p = s.pending
        if (p == null || rev != s.rev) return ErrorResult(s, null)
        return ErrorResult(s.copy(pending = null, error = ChatError.Busy, failed = p.body, cards = emptyList(), notes = emptyList(), matched = 0), null)
    }

    /** Retry after "unreachable" or "busy": the same body again (same rev: nothing newer was issued). */
    fun retry(s: ChatState): Issued? {
        val f = s.failed ?: return null
        if (s.error != ChatError.Unreachable && s.error != ChatError.Busy) return null
        return Issued(s.copy(pending = ChatPending(f), error = null, failed = null), f)
    }

    /** The chips to draw: the server's, and while a turn is pending the local reading on top (provisional: dimmed, "reading..."). */
    fun displayChips(
        s: ChatState,
        year: Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR),
    ): List<ShownChip> {
        val cur = s.chips.map { ShownChip(it, false) }
        val b = s.pending?.body ?: return cur
        if (b.text != null) {
            val read = AskParse.parse(b.text, year).chips.filter { r -> s.chips.none { it.id == r.id } }
            return cur + read.map { ShownChip(localChip(it), true) }
        }
        val op = b.op
        if (op is ChatOp.Add) {
            val c = safeChipFor(op.data) ?: return cur
            return if (s.chips.any { it.id == c.id }) cur else cur + ShownChip(localChip(c), true)
        }
        if (op is ChatOp.Remove) return cur.filter { it.chip.id != op.id }
        return cur
    }

    private fun localChip(c: AskChip) =
        ChatChip(c.id, c.label, false, c.data.typeName(), removable = false, isProtected = false, applied = null, raw = JSONObject(), native = c)

    // ---------- chips ----------

    /** chipFor that never throws: null for anything that is not a known native ChipData. */
    fun safeChipFor(d: ChipData?): AskChip? =
        try {
            if (d == null) null else AskParse.chipFor(d)
        } catch (e: Exception) {
            null
        }

    /** A wire chip object -> ChatChip, or null when it lacks an id / label / data.t. */
    fun parseChip(o: JSONObject): ChatChip? {
        val id = o.optString("id", "").ifEmpty { return null }
        val label = o.optString("label", "").ifEmpty { return null }
        val data = o.optJSONObject("data") ?: return null
        val t = data.optString("t", "").ifEmpty { return null }
        val server = o.optBoolean("server", false)
        val native = if (!server && t in CHAT_NATIVE_T) parseChipData(data)?.let { safeChipFor(it) } else null
        return ChatChip(
            id = id,
            label = label,
            server = server,
            type = t,
            removable = o.optBoolean("removable", true),
            isProtected = o.optBoolean("protected", false),
            applied = if (o.has("applied") && !o.isNull("applied")) o.optBoolean("applied") else null,
            raw = JSONObject(o.toString()),
            native = native,
        )
    }

    /** `data` -> native ChipData (validated: ranges and shapes), or null. */
    fun parseChipData(o: JSONObject): ChipData? {
        fun strings(k: String): List<String>? {
            val a = o.optJSONArray(k) ?: return null
            val out = (0 until a.length()).map { a.opt(it) as? String ?: return null }
            return out
        }
        fun int(k: String): Int? = if (o.has(k) && o.get(k) is Number) (o.get(k) as Number).let { n -> if (n.toDouble() == n.toInt().toDouble()) n.toInt() else null } else null
        return when (o.optString("t")) {
            "genre" -> strings("genres")?.takeIf { it.isNotEmpty() }?.let { ChipData.Genre(it) }
            "notGenre" -> strings("genres")?.takeIf { it.isNotEmpty() }?.let { ChipData.NotGenre(it) }
            "kind" -> o.optString("kind").takeIf { it == "Movie" || it == "Series" }?.let { ChipData.Kind(it) }
            "maxRuntime" -> int("min")?.takeIf { it in 1..1000 }?.let { ChipData.MaxRuntime(it) }
            "minRuntime" -> int("min")?.takeIf { it in 1..1000 }?.let { ChipData.MinRuntime(it) }
            "years" -> {
                val f = int("from")
                val t = int("to")
                if (f != null && t != null && f in 1800..2200 && t in 1800..2200 && f <= t) ChipData.Years(f, t) else null
            }
            "unplayed" -> ChipData.Unplayed
            "played" -> ChipData.Played
            "kids" -> ChipData.Kids(strings("ratings") ?: AskParse.KIDS_RATINGS, strings("genres") ?: AskParse.KIDS_GENRES)
            "minRating" -> (o.opt("value") as? Number)?.toDouble()?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let { ChipData.MinRating(it) }
            "maxSeasons" -> int("n")?.takeIf { it in 1..100 }?.let { ChipData.MaxSeasons(it) }
            "person" -> {
                val id = o.optString("id")
                val name = o.optString("name")
                val role = o.optString("role")
                if (id.isNotEmpty() && name.isNotEmpty() && (role == "Director" || role == "Actor")) ChipData.Person(id, name, role) else null
            }
            else -> null
        }
    }

    fun chipDataToJson(d: ChipData): JSONObject =
        when (d) {
            is ChipData.Genre -> JSONObject().put("t", "genre").put("genres", JSONArray(d.genres))
            is ChipData.NotGenre -> JSONObject().put("t", "notGenre").put("genres", JSONArray(d.genres))
            is ChipData.Kind -> JSONObject().put("t", "kind").put("kind", d.kind)
            is ChipData.MaxRuntime -> JSONObject().put("t", "maxRuntime").put("min", d.min)
            is ChipData.MinRuntime -> JSONObject().put("t", "minRuntime").put("min", d.min)
            is ChipData.Years -> JSONObject().put("t", "years").put("from", d.from).put("to", d.to)
            ChipData.Unplayed -> JSONObject().put("t", "unplayed")
            ChipData.Played -> JSONObject().put("t", "played")
            is ChipData.Kids -> JSONObject().put("t", "kids").put("ratings", JSONArray(d.ratings)).put("genres", JSONArray(d.genres))
            is ChipData.MinRating -> JSONObject().put("t", "minRating").put("value", d.value)
            is ChipData.MaxSeasons -> JSONObject().put("t", "maxSeasons").put("n", d.n)
            is ChipData.Person -> JSONObject().put("t", "person").put("id", d.id).put("name", d.name).put("role", d.role)
        }

    fun opToJson(op: ChatOp): JSONObject =
        when (op) {
            is ChatOp.Add -> JSONObject().put("add", chipDataToJson(op.data))
            is ChatOp.Remove -> JSONObject().put("remove", op.id)
        }

    private fun parseOp(o: JSONObject?): ChatOp? {
        if (o == null) return null
        val rem = o.optString("remove", "")
        if (rem.isNotEmpty()) return ChatOp.Remove(rem)
        val add = o.optJSONObject("add") ?: return null
        val d = parseChipData(add) ?: return null
        return if (safeChipFor(d) != null) ChatOp.Add(d) else null
    }

    // ---------- response parsing ----------

    private fun optStr(
        o: JSONObject,
        k: String,
    ): String? = if (o.has(k) && !o.isNull(k)) o.optString(k).takeIf { it.isNotEmpty() } else null

    private fun optInt(
        o: JSONObject,
        k: String,
    ): Int? = if (o.has(k) && !o.isNull(k) && o.get(k) is Number) (o.get(k) as Number).toInt() else null

    private fun optDouble(
        o: JSONObject,
        k: String,
    ): Double? = if (o.has(k) && !o.isNull(k) && o.get(k) is Number) (o.get(k) as Number).toDouble() else null

    private fun strList(a: JSONArray?): List<String> = a?.let { (0 until it.length()).mapNotNull { i -> it.opt(i) as? String } } ?: emptyList()

    private fun parseCard(o: JSONObject): ChatTitle? {
        val kind = o.optString("kind")
        if (kind != "film" && kind != "series") return null
        return when (o.optString("source")) {
            "library" -> {
                val id = o.optString("id", "").ifEmpty { return null }
                ChatTitle.Library(
                    kind = kind,
                    id = id,
                    title = optStr(o, "title"),
                    year = optInt(o, "year"),
                    certification = optStr(o, "certification"),
                    runtime = optInt(o, "runtime"),
                    sources = IptvVodParse.sources(o.optJSONArray("sources")),
                    provenance = optStr(o, "provenance"),
                )
            }

            "iptv" -> {
                val id = o.optString("iptvId", "").ifEmpty { return null }
                val sources = IptvVodParse.sources(o.optJSONArray("sources"))
                ChatTitle.Iptv(
                    kind = kind,
                    iptvId = id,
                    title = optStr(o, "title"),
                    year = optInt(o, "year"),
                    tmdbId = optInt(o, "tmdbId"),
                    rating = optDouble(o, "rating"),
                    poster = optStr(o, "poster"),
                    backdrop = optStr(o, "backdrop"),
                    quality = strList(o.optJSONArray("quality")),
                    tech = strList(o.optJSONArray("tech")),
                    catalog = o.optBoolean("catalog", false),
                    certification = optStr(o, "certification"),
                    runtime = optInt(o, "runtime"),
                    audio = optStr(o, "audio"),
                    sources = sources,
                    libraryId = sources.firstOrNull { it.type == "library" }?.id,
                    lang = optStr(o, "lang"),
                    originalLang = o.opt("originalLang") as? Boolean,
                    provenance = optStr(o, "provenance"),
                )
            }

            "discover" -> {
                val tmdbId = optInt(o, "tmdbId")?.takeIf { it > 0 } ?: return null
                val title = optStr(o, "title") ?: return null
                ChatTitle.Discover(
                    kind = kind,
                    tmdbId = tmdbId,
                    title = title,
                    year = optInt(o, "year"),
                    posterUrl = optStr(o, "posterUrl"),
                    rating = optDouble(o, "rating"),
                    requested = optStr(o, "requested"),
                    match = optStr(o, "match"),
                    provenance = optStr(o, "provenance"),
                )
            }

            else -> null
        }
    }

    /** Parse a GET /v1/ask/chat/poll 200 body: either still running ("pending") or a full final [ChatResponse]. */
    fun parsePoll(text: String?): PollPayload? {
        val d =
            try {
                JSONObject(text ?: return null)
            } catch (e: Exception) {
                return null
            }
        if (d.optInt("v", -1) != 1 || !d.has("rev") || d.get("rev") !is Number) return null
        if (optStr(d, "phase") == "pending") {
            val rev = (d.get("rev") as Number).toInt()
            val retryAfterMs = optInt(d, "retryAfterMs")?.coerceIn(100, 5_000) ?: 400
            return PollPayload.Pending(rev = rev, retryAfterMs = retryAfterMs)
        }
        return parseResponse(text)?.let { PollPayload.Final(it) }
    }

    /** Wire JSON -> [ChatResponse], or null when it is not a chat answer. Malformed chips / cards / notes are dropped, not fatal. */
    fun parseResponse(text: String?): ChatResponse? {
        val d =
            try {
                JSONObject(text ?: return null)
            } catch (e: Exception) {
                return null
            }
        if (d.optInt("v", -1) != 1 || !d.has("rev") || d.get("rev") !is Number) return null
        val mode = d.optString("mode")
        if (mode != "llm" && mode != "fallback") return null
        if (!d.has("reply") || d.get("reply") !is String) return null
        val chips = d.optJSONArray("chips")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> parseChip(o) } } } ?: emptyList()
        val cards = d.optJSONArray("cards")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { o -> parseCard(o) } } } ?: emptyList()
        val notes =
            d.optJSONArray("notes")?.let { a ->
                (0 until a.length()).mapNotNull { i ->
                    val n = a.optJSONObject(i) ?: return@mapNotNull null
                    if (n.opt("text") !is String || n.opt("code") !is String) return@mapNotNull null
                    val actions =
                        n.optJSONArray("actions")?.let { aa ->
                            (0 until aa.length()).mapNotNull { j ->
                                val ao = aa.optJSONObject(j) ?: return@mapNotNull null
                                val label = ao.opt("label") as? String ?: return@mapNotNull null
                                val op = parseOp(ao.optJSONObject("op")) ?: return@mapNotNull null
                                NoteAction(label, op)
                            }.take(3)
                        } ?: emptyList()
                    ChatNote(n.getString("text"), n.getString("code"), actions)
                }
            } ?: emptyList()
        val noteCodes = d.optJSONArray("note_codes")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val busy = d.optBoolean("busy", false) || ("llm_busy" in noteCodes && cards.isEmpty())
        val relaxed = RelaxedYears.parse(d)
        // The years are always on screen: the server's own relaxed_years note stays; without one the structured field makes it
        val allNotes = if (relaxed != null && notes.none { it.code == RelaxedYears.NOTE_CODE }) notes + ChatNote(relaxed.text, RelaxedYears.NOTE_CODE, emptyList()) else notes
        val phase = optStr(d, "phase")?.takeIf { it == "preliminary" || it == "final" || it == "pending" } ?: "final"
        val subRev = optInt(d, "subRev") ?: if (phase == "preliminary") 0 else 1
        val refineToken = optStr(d, "refineToken")
        val refineAfterMs = optInt(d, "refineAfterMs")?.coerceIn(100, 5_000) ?: 400
        val replyCounts =
            d.optJSONObject("replyCounts")?.let { rc ->
                ReplyCounts(
                    library = optInt(rc, "library") ?: 0,
                    iptv = optInt(rc, "iptv") ?: 0,
                    discover = optInt(rc, "discover") ?: 0,
                )
            }
        return ChatResponse(
            rev = (d.get("rev") as Number).toInt(),
            mode = mode,
            reply = d.getString("reply"),
            chips = chips,
            cards = cards,
            notes = allNotes,
            sources = strList(d.optJSONArray("sources")),
            matched = optInt(d, "matched") ?: cards.size,
            partial = d.optBoolean("partial", false),
            basic = d.opt("basic") as? Boolean,
            phase = phase,
            subRev = subRev,
            refineToken = refineToken,
            refineAfterMs = refineAfterMs,
            replyCounts = replyCounts,
            hasPhases = d.has("phase"),
            busy = busy,
            retryAfterMs = optInt(d, "retryAfterMs"),
            relaxedYears = relaxed,
        )
    }

    // ---------- cards ----------

    fun normId(id: String) = id.lowercase().replace("-", "")

    fun cardKey(c: ChatTitle): String =
        when (c) {
            is ChatTitle.Iptv -> "iptv:${c.iptvId}"
            is ChatTitle.Library -> c.id
            is ChatTitle.Discover -> "discover:${c.kind}:${c.tmdbId}"
        }

    /** Library ids only: those are the ones fetched from Jellyfin. */
    fun libraryIds(cards: List<ChatTitle>): List<String> = cards.filterIsInstance<ChatTitle.Library>().map { it.id }

    /** A card in the server's order with its fetched item (library) or none (TV / Discover). */
    data class Placed<T>(
        val card: ChatTitle,
        val item: T?,
    )

    /**
     * The server's cards in the server's order. A library card carries its fetched item; an id the fetch dropped is a gap (no
     * tile), never a substitute. TV and Discover cards have no Jellyfin item: they are drawn from their own fields and are never dropped by the fetch.
     */
    fun <T> alignCards(
        cards: List<ChatTitle>,
        items: List<T>,
        idOf: (T) -> String,
    ): List<Placed<T>> {
        val by = items.associateBy { normId(idOf(it)) }
        val out = mutableListOf<Placed<T>>()
        for (c in cards) {
            when (c) {
                is ChatTitle.Iptv -> out.add(Placed(c, null))
                is ChatTitle.Discover -> out.add(Placed(c, null))
                is ChatTitle.Library -> by[normId(c.id)]?.let { out.add(Placed(c, it)) }
            }
        }
        return out
    }

    /** The scope hint under the reading: "Library", "Library + TV" or "TV", from the sources the server actually searched. */
    fun scopeHint(sources: List<String>): String {
        val lib = "library" in sources
        val tv = "iptv" in sources
        return if (lib && tv) "Library + TV" else if (tv) "TV" else if (lib) "Library" else ""
    }

    /** "Narrow it down": t5k's refine chips over the fetched titles and their people. Native chips only. */
    fun <T> refineChat(
        items: List<T>,
        people: List<T>,
        chips: List<ChatChip>,
        view: (T) -> AskItem,
    ): List<AskChip> = AskParse.refineOptions(items, people, chips.mapNotNull { it.native }, view)

    // ---------- the Claude notice (once per device) ----------

    fun noticeSeen(store: NoticeStore): Boolean =
        try {
            store.get() == true
        } catch (e: Exception) {
            false
        }

    fun dismissNotice(store: NoticeStore) {
        try {
            store.set(true)
        } catch (e: Exception) {
            // storage blocked: the notice shows again next time
        }
    }
}

/** Where "the notice was seen" lives (SharedPreferences in the app, a map in tests). */
interface NoticeStore {
    fun get(): Boolean?

    fun set(v: Boolean)
}

private fun ChipData.typeName(): String =
    when (this) {
        is ChipData.Genre -> "genre"
        is ChipData.NotGenre -> "notGenre"
        is ChipData.Kind -> "kind"
        is ChipData.MaxRuntime -> "maxRuntime"
        is ChipData.MinRuntime -> "minRuntime"
        is ChipData.Years -> "years"
        ChipData.Unplayed -> "unplayed"
        ChipData.Played -> "played"
        is ChipData.Kids -> "kids"
        is ChipData.MinRating -> "minRating"
        is ChipData.MaxSeasons -> "maxSeasons"
        is ChipData.Person -> "person"
    }
