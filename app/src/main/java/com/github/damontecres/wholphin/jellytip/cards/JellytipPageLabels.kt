package com.github.damontecres.wholphin.jellytip.cards

import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import java.util.Locale

/**
 * The labels a film or show page may carry (23-Dec: "drop the technical ones"): the picture size, HDR, HDR10+, Dolby
 * Vision, IMAX, Dolby Atmos and any language note. Codecs, every other sound format and "Library" / "IPTV" are not named
 * there; Media information and the player's track menus still say everything. Same rule as the web's lib/techBadges.ts.
 */
object JellytipPageLabels {
    /** One provider token or format name as the page's word; null = not shown on a film page (codecs, "5.1", unknown words). */
    fun word(raw: String): String? =
        when (raw.lowercase(Locale.ROOT).replace("+", "plus").filter { it.isLetterOrDigit() }) {
            "4k", "uhd", "2160p" -> "4K"
            "1080p", "1080", "fhd" -> "1080p"
            "720p", "720", "hd" -> "720p"
            "576p", "480p", "sd" -> "SD"
            "hdr", "hdr10", "hlg" -> "HDR"
            "hdr10plus" -> "HDR10+"
            "dv", "dovi", "dolbyvision" -> "Dolby Vision"
            "imax" -> "IMAX"
            "atmos", "dolbyatmos" -> "Dolby Atmos"
            else -> null
        }

    /** A file's picture size from its height in lines. */
    fun size(height: Int): String =
        when {
            height >= 2000 -> "4K"
            height >= 1000 -> "1080p"
            height >= 700 -> "720p"
            else -> "SD"
        }

    /**
     * The line under each IPTV copy in a library page's "Ways to watch", in [copies]' order: quality, Atmos, language note;
     * "" when nothing is known. Copies that would then look exactly alike (same provider, same line) keep the technical
     * words that tell them apart ("1080p  ·  5.1").
     */
    fun copyLines(copies: List<IptvVodItem>): List<String> {
        val alike = copies.groupBy { it.providerName to line(it, technical = false) }
        return copies.map { c ->
            val twins = alike.getValue(c.providerName to line(c, technical = false))
            line(c, technical = twins.map { line(it, technical = true) }.distinct().size > 1)
        }
    }

    private fun line(
        c: IptvVodItem,
        technical: Boolean,
    ): String {
        val sound = c.audioLabel
        val shown = listOfNotNull(c.quality.firstNotNullOfOrNull(::word), sound?.let(::word))
        val extra = c.quality.filter { it.isNotBlank() && word(it) == null }.map { it.uppercase(Locale.ROOT) } + listOfNotNull(sound?.takeIf { word(it) == null })
        return (shown + (if (technical) extra else emptyList()) + listOfNotNull("Language unknown".takeIf { c.langUnknown })).distinct().joinToString("  ·  ")
    }
}
