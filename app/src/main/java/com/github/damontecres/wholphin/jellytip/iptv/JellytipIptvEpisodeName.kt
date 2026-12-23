package com.github.damontecres.wholphin.jellytip.iptv

import java.text.Normalizer
import java.util.Locale

/**
 * The name of an IPTV episode on its tile. Providers title episodes "Show Name (2026) - S01E03", "Show Name - S01E03 - Real
 * Title" or "Show Name S01E03 Real Title", so every tile of a row started with the same words. Display only: the title that is
 * played, stored or sent stays as the provider wrote it. Pure (tested).
 */
object IptvEpisodeName {
    /** "S01E03", "s1 e3", "S01.E03", a double episode "S01E03E04" / "S01E03-04"; never the start of a longer word. */
    private val SEASON_CODE = Regex("^s\\d{1,4}[\\s._-]*e\\d{1,4}(?:[\\s._-]*e\\d{1,4}|-\\d{1,4})*(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

    /** "1x03": two digits after the x, so "4x4" stays a word. */
    private val CROSS_CODE = Regex("^\\d{1,2}x(\\d{2,3})(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)

    /** "Episode 3", "Ep. 3" followed by a separator or the end. */
    private val WORD_CODE = Regex("^(?:episode|ep\\.?)\\s*(\\d{1,4})(?=\\s*(?:[-–—|·•:]|$))", RegexOption.IGNORE_CASE)

    /** What stands between the parts of a provider title; not the dots of "...And Goodnight". */
    private val LEAD_SEP = Regex("^(?:[\\s\\-–—|·•:_]|\\.(?!\\.))+")
    private val YEAR = Regex("^\\s*[(\\[](?:19|20)\\d{2}[)\\]]")
    private val YEAR_END = Regex("\\s*[(\\[](?:19|20)\\d{2}[)\\]]\\s*$")

    /** A dash with a space in front, or a bar / dot: what a provider puts after the show's name. A colon belongs to a title. */
    private val PART_SEP = Regex("^(?:\\s+[-–—]\\s|\\s*[|·•])")
    private val WORD = Regex("&|[\\p{L}\\p{M}\\p{N}]+(?:['’`][\\p{L}\\p{M}\\p{N}]+)*")
    private val MARKS = Regex("[\\p{M}'’`]")

    /**
     * What is left of [title] without the show's name and the season / episode code at its start, or null when nothing real is
     * left. [shows] are the names the show goes by (the provider's and the library's); a year in brackets, case and punctuation
     * do not matter. A title that only contains, or merely begins with, the show's name is not touched.
     */
    fun name(
        title: String?,
        number: Int?,
        vararg shows: String?,
    ): String? {
        val whole = title?.trim().orEmpty()
        var t = stripShow(whole, number, shows)
        t = stripCode(t, number)
        // "S01E03 - Show Name - Real Title"
        if (t != whole) t = stripCode(stripShow(t, number, shows), number)
        return t.takeIf { it.isNotEmpty() && !IptvTitleBlock.onlyNumber(it, number) }
    }

    /** The tile's line: "E3 · Real Title", or "Episode 3" once when the provider gave no name. */
    fun line(
        title: String?,
        number: Int,
        vararg shows: String?,
    ): String = name(title, number, *shows)?.let { "E$number · $it" } ?: "Episode $number"

    private fun norm(word: String): String =
        if (word == "&") "and" else Normalizer.normalize(word, Normalizer.Form.NFD).replace(MARKS, "").lowercase(Locale.ROOT)

    private fun stripShow(
        title: String,
        number: Int?,
        shows: Array<out String?>,
    ): String {
        for (show in shows) {
            val want = WORD.findAll(show.orEmpty().replace(YEAR_END, "")).joinToString("") { norm(it.value) }
            if (want.isEmpty()) continue
            val end = endOf(title, want) ?: continue
            // Punctuation that is part of the show's name ("Who Was There?")
            val rest = title.substring(end).trimStart('!', '?', '.', '…', '"', '”', '\'', '’')
            val year = YEAR.find(rest)
            val after = if (year != null) rest.substring(year.range.last + 1) else rest
            val bare = after.replace(LEAD_SEP, "")
            if (bare.isEmpty() || year != null || PART_SEP.containsMatchIn(after) || codeEnd(bare, number) != null) return bare.trim()
        }
        return title
    }

    /** Index after the leading words of [title] that spell [want], or null. Whole words only. */
    private fun endOf(
        title: String,
        want: String,
    ): Int? {
        var got = ""
        for (w in WORD.findAll(title)) {
            got += norm(w.value)
            if (got == want) return w.range.last + 1
            if (!want.startsWith(got)) return null
        }
        return null
    }

    private fun codeEnd(
        t: String,
        number: Int?,
    ): Int? {
        SEASON_CODE.find(t)?.let { return it.range.last + 1 }
        val m = CROSS_CODE.find(t) ?: WORD_CODE.find(t) ?: return null
        return if (number == null || m.groupValues[1].toIntOrNull() == number) m.range.last + 1 else null
    }

    private fun stripCode(
        t: String,
        number: Int?,
    ): String {
        val end = codeEnd(t, number) ?: return t
        return t.substring(end).replace(LEAD_SEP, "").trim()
    }
}
