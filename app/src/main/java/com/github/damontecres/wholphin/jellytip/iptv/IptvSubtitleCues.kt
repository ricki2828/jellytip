@file:OptIn(markerClass = [UnstableApi::class])

package com.github.damontecres.wholphin.jellytip.iptv

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi

/** Italic text range inside a [TimedCue.text] string (start inclusive, end exclusive). */
data class ItalicSpan(
    val start: Int,
    val end: Int,
)

/** One parsed WebVTT cue in pure Kotlin (no Android types, testable in plain JUnit). */
data class TimedCue(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val italics: List<ItalicSpan> = emptyList(),
)

/**
 * Linear-time WebVTT parser for the clean UTF-8 VTT served by `/v1/iptv/subs/file/<subId>?fmt=vtt`.
 * Supports `HH:MM:SS.mmm` and `MM:SS.mmm` (`.` or `,` decimals, 1-3 digits), cue settings, `NOTE`/`STYLE`/`REGION`
 * blocks, `<i>...</i>` italic spans, and HTML entities (`&lt;`, `&gt;`, `&amp;`, `&nbsp;`, `&quot;`, `&#39;`, etc.).
 * Tags are scanned before entity decoding so escaped `&lt;i&gt;` renders literally as `<i>`.
 */
object IptvVttParser {
    const val MAX_CUES = 10_000

    fun parse(raw: String): List<TimedCue> {
        if (raw.isEmpty()) return emptyList()
        val normalized = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val out = ArrayList<TimedCue>()
        var i = 0
        val n = lines.size

        // Skip WEBVTT header block if present
        while (i < n && lines[i].isBlank()) i++
        if (i < n && lines[i].startsWith("WEBVTT")) {
            i++
            while (i < n && lines[i].isNotBlank()) i++
        }

        while (i < n && out.size < MAX_CUES) {
            while (i < n && lines[i].isBlank()) i++
            if (i >= n) break

            val first = lines[i].trim()
            if (isMetaBlock(first)) {
                i++
                while (i < n && lines[i].isNotBlank()) i++
                continue
            }

            var timing = parseTimingLine(lines[i])
            if (timing == null) {
                // Optional cue identifier line before the timestamp line
                if (i + 1 < n) {
                    val nextTiming = parseTimingLine(lines[i + 1])
                    if (nextTiming != null) {
                        i++
                        timing = nextTiming
                    }
                }
            }
            if (timing == null) {
                i++
                continue
            }

            i++
            val bodyLines = ArrayList<String>(2)
            while (i < n && lines[i].isNotBlank()) {
                // Guard against cues missing a blank separator line between them
                if (bodyLines.isNotEmpty() && parseTimingLine(lines[i]) != null) break
                bodyLines.add(lines[i])
                i++
            }

            if (timing.second > timing.first && bodyLines.isNotEmpty()) {
                val (plain, spans) = parseCueText(bodyLines.joinToString("\n"))
                if (plain.isNotBlank()) {
                    out.add(TimedCue(timing.first, timing.second, plain, spans))
                }
            }
        }

        if (out.size <= 1) return out
        return out.sortedBy { it.startMs }
    }

    private fun isMetaBlock(trimmed: String): Boolean =
        trimmed == "NOTE" ||
            trimmed.startsWith("NOTE ") ||
            trimmed.startsWith("NOTE\t") ||
            trimmed == "STYLE" ||
            trimmed.startsWith("STYLE ") ||
            trimmed == "REGION" ||
            trimmed.startsWith("REGION ")

    /** Parses `start --> end [settings]`, returning `(startMs, endMs)` or null. */
    internal fun parseTimingLine(line: String): Pair<Long, Long>? {
        val arrow = line.indexOf("-->")
        if (arrow < 0) return null
        val left = line.substring(0, arrow).trim()
        val rightRest = line.substring(arrow + 3).trimStart()
        if (left.isEmpty() || rightRest.isEmpty()) return null
        var endEnd = 0
        while (endEnd < rightRest.length && !rightRest[endEnd].isWhitespace()) endEnd++
        val right = rightRest.substring(0, endEnd)
        val startMs = parseTimestampMs(left) ?: return null
        val endMs = parseTimestampMs(right) ?: return null
        return startMs to endMs
    }

    /** Parses `HH:MM:SS.mmm` or `MM:SS.mmm` (`.` or `,`, 1-3 fractional digits) into milliseconds. */
    internal fun parseTimestampMs(token: String): Long? {
        if (token.isEmpty()) return null
        var dot = token.indexOf('.')
        if (dot < 0) dot = token.indexOf(',')
        val hms = if (dot >= 0) token.substring(0, dot) else token
        val fracStr = if (dot >= 0) token.substring(dot + 1) else ""

        val ms: Long =
            if (fracStr.isEmpty()) {
                0L
            } else {
                if (fracStr.length > 3) return null
                var v = 0L
                for (ch in fracStr) {
                    if (ch !in '0'..'9') return null
                    v = v * 10L + (ch - '0')
                }
                when (fracStr.length) {
                    1 -> v * 100L
                    2 -> v * 10L
                    else -> v
                }
            }

        val parts = hms.split(':')
        if (parts.size != 2 && parts.size != 3) return null
        val nums = LongArray(parts.size)
        for (idx in parts.indices) {
            val p = parts[idx]
            if (p.isEmpty() || p.length > 4) return null
            var v = 0L
            for (ch in p) {
                if (ch !in '0'..'9') return null
                v = v * 10L + (ch - '0')
            }
            nums[idx] = v
        }

        val hours: Long
        val mins: Long
        val secs: Long
        if (parts.size == 3) {
            hours = nums[0]
            mins = nums[1]
            secs = nums[2]
        } else {
            hours = 0L
            mins = nums[0]
            secs = nums[1]
        }
        if (mins > 59L || secs > 59L) return null
        return ((hours * 3600L + mins * 60L + secs) * 1000L) + ms
    }

    /** Linear scan for `<i>...</i>` spans and other VTT tags, decoding entities only on text outside tags. */
    internal fun parseCueText(raw: String): Pair<String, List<ItalicSpan>> {
        val sb = StringBuilder(raw.length)
        val spans = ArrayList<ItalicSpan>()
        var italicDepth = 0
        var italicStart = -1
        var pos = 0
        val len = raw.length

        while (pos < len) {
            val lt = raw.indexOf('<', pos)
            if (lt < 0) {
                appendDecoded(raw, pos, len, sb)
                break
            }
            if (lt > pos) {
                appendDecoded(raw, pos, lt, sb)
            }
            val gt = raw.indexOf('>', lt + 1)
            if (gt < 0) {
                appendDecoded(raw, lt, len, sb)
                break
            }
            val inner = raw.substring(lt + 1, gt).trim()
            if (isKnownVttTag(inner)) {
                val lower = inner.lowercase()
                when {
                    lower == "i" || lower.startsWith("i.") || lower.startsWith("i ") -> {
                        if (italicDepth == 0) italicStart = sb.length
                        italicDepth++
                    }

                    lower == "/i" -> {
                        if (italicDepth > 0) {
                            italicDepth--
                            if (italicDepth == 0 && italicStart >= 0 && sb.length > italicStart) {
                                spans.add(ItalicSpan(italicStart, sb.length))
                                italicStart = -1
                            }
                        }
                    }
                }
                pos = gt + 1
            } else {
                // Not a real tag (e.g. raw "< 5 >"): keep literal '<' and keep scanning
                sb.append('<')
                pos = lt + 1
            }
        }

        if (italicDepth > 0 && italicStart >= 0 && sb.length > italicStart) {
            spans.add(ItalicSpan(italicStart, sb.length))
        }
        val untrimmed = sb.toString()
        return untrimmed.trim() to trimSpans(untrimmed, spans)
    }

    private fun trimSpans(
        untrimmed: String,
        spans: List<ItalicSpan>,
    ): List<ItalicSpan> {
        if (spans.isEmpty()) return emptyList()
        var lead = 0
        while (lead < untrimmed.length && untrimmed[lead].isWhitespace()) lead++
        var trail = untrimmed.length
        while (trail > lead && untrimmed[trail - 1].isWhitespace()) trail--
        val trimmedLen = trail - lead
        if (trimmedLen <= 0) return emptyList()
        return spans.mapNotNull { sp ->
            val s = (sp.start - lead).coerceIn(0, trimmedLen)
            val e = (sp.end - lead).coerceIn(s, trimmedLen)
            if (e > s) ItalicSpan(s, e) else null
        }
    }

    private fun isKnownVttTag(inner: String): Boolean {
        if (inner.isEmpty()) return false
        val c0 = inner[0]
        if (c0 == '/') {
            if (inner.length < 2) return false
            return inner[1].isLetter()
        }
        // Standard VTT cue tags (`i`, `b`, `u`, `c`, `v`, `lang`, `ruby`, `rt`) or timestamp tags `<00:01:02.000>`
        if (c0.isLetter()) {
            // Reject things like `a < b` where inner has spaces before any valid tag name; allow `v Name` / `c.cls` / `i`
            val tagEnd = inner.indexOfFirst { it == ' ' || it == '\t' || it == '.' }.let { if (it < 0) inner.length else it }
            val name = inner.substring(0, tagEnd).lowercase()
            return name in VTT_TAG_NAMES
        }
        if (c0 in '0'..'9' && inner.contains(':')) {
            return parseTimestampMs(inner) != null
        }
        return false
    }

    private val VTT_TAG_NAMES = setOf("i", "b", "u", "c", "v", "lang", "ruby", "rt", "font", "br")

    private fun appendDecoded(
        s: String,
        from: Int,
        to: Int,
        out: StringBuilder,
    ) {
        var p = from
        while (p < to) {
            val amp = s.indexOf('&', p)
            if (amp < 0 || amp >= to) {
                out.append(s, p, to)
                break
            }
            if (amp > p) out.append(s, p, amp)
            val semi = s.indexOf(';', amp + 1)
            if (semi in (amp + 2) until to && semi - amp <= 10) {
                val decoded = decodeEntity(s.substring(amp + 1, semi))
                if (decoded != null) {
                    out.append(decoded)
                    p = semi + 1
                    continue
                }
            }
            out.append('&')
            p = amp + 1
        }
    }

    private fun decodeEntity(name: String): String? =
        when (name) {
            "lt" -> "<"
            "gt" -> ">"
            "amp" -> "&"
            "nbsp" -> " "
            "quot" -> "\""
            "apos" -> "'"
            else ->
                if (name.startsWith("#")) {
                    val code =
                        if (name.length > 2 && (name[1] == 'x' || name[1] == 'X')) {
                            name.substring(2).toIntOrNull(16)
                        } else {
                            name.substring(1).toIntOrNull(10)
                        }
                    if (code != null && code in 0x20..0x10FFFF) {
                        String(Character.toChars(code))
                    } else {
                        null
                    }
                } else {
                    null
                }
        }
}

/** Result of evaluating a subtitle cue track at a playback position and timing shift. */
data class CueEvaluation(
    val active: List<TimedCue>,
    /** Milliseconds of media time until the active set next changes (cue start or end); null when past all cues. */
    val nextChangeInMs: Long?,
)

/**
 * Sorted index of [TimedCue] with prefix-max end times for fast O(log N) lookup of active cues (including overlapping
 * cues) and exact next-change timing so the player never polls fast.
 */
class IptvCueIndex(
    cues: List<TimedCue>,
) {
    val cues: List<TimedCue> = cues.sortedBy { it.startMs }
    private val prefixMaxEnd: LongArray =
        LongArray(this.cues.size).also { arr ->
            var maxEnd = Long.MIN_VALUE
            for (i in this.cues.indices) {
                val e = this.cues[i].endMs
                if (e > maxEnd) maxEnd = e
                arr[i] = maxEnd
            }
        }

    val isEmpty: Boolean get() = cues.isEmpty()
    val size: Int get() = cues.size

    /**
     * Timeline clock inside the cue file:
     * `itemPositionMs = playerPositionMs + startOffsetMs` (already combined when using `playback.positionMs()`),
     * and positive [offsetMs] ("subtitles later") shifts cues forward in film time, so `cueTimeMs = itemPositionMs - offsetMs`.
     */
    fun cueTimeMs(
        playerPositionMs: Long,
        offsetMs: Long,
        startOffsetMs: Long = 0L,
    ): Long = playerPositionMs + startOffsetMs - offsetMs

    fun evaluate(
        playerPositionMs: Long,
        offsetMs: Long,
        startOffsetMs: Long = 0L,
    ): CueEvaluation {
        if (cues.isEmpty()) return CueEvaluation(emptyList(), null)
        val t = cueTimeMs(playerPositionMs, offsetMs, startOffsetMs)

        // Binary search for the first cue with startMs > t
        var lo = 0
        var hi = cues.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (cues[mid].startMs <= t) lo = mid + 1 else hi = mid
        }
        val upper = lo

        val activeReversed = ArrayList<TimedCue>(2)
        var i = upper - 1
        while (i >= 0 && prefixMaxEnd[i] > t) {
            val c = cues[i]
            if (c.endMs > t) activeReversed.add(c)
            i--
        }
        val active = if (activeReversed.size <= 1) activeReversed else activeReversed.asReversed()

        var nextBoundary: Long? = if (upper < cues.size) cues[upper].startMs else null
        for (c in active) {
            if (nextBoundary == null || c.endMs < nextBoundary) {
                nextBoundary = c.endMs
            }
        }
        val nextInMs = nextBoundary?.let { (it - t).coerceAtLeast(1L) }
        return CueEvaluation(active, nextInMs)
    }
}

/** Converts a media-time delta until the next cue change into a coroutine sleep duration (never polls fast). */
object IptvCueSchedule {
    const val MIN_SLEEP_MS = 16L
    const val MAX_SLEEP_MS = 5_000L

    fun delayMs(
        nextChangeInMs: Long?,
        playbackSpeed: Float = 1f,
    ): Long? {
        if (nextChangeInMs == null) return null
        val safeSpeed = if (playbackSpeed > 0f && playbackSpeed.isFinite()) playbackSpeed else 1f
        val scaled = (nextChangeInMs / safeSpeed).toLong()
        return scaled.coerceIn(MIN_SLEEP_MS, MAX_SLEEP_MS)
    }
}

/** Converts a parsed [TimedCue] into a Media3 [Cue] for [androidx.media3.ui.SubtitleView], keeping italic spans. */
fun TimedCue.toMedia3Cue(): Cue {
    val cs: CharSequence =
        if (italics.isEmpty()) {
            text
        } else {
            SpannableString(text).apply {
                for (sp in italics) {
                    val s = sp.start.coerceIn(0, length)
                    val e = sp.end.coerceIn(s, length)
                    if (e > s) setSpan(StyleSpan(Typeface.ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
    return Cue.Builder().setText(cs).build()
}
