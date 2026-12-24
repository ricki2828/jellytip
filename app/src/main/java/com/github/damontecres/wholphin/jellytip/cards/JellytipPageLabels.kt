package com.github.damontecres.wholphin.jellytip.cards

import com.github.damontecres.wholphin.jellytip.iptv.IptvVodItem
import java.util.Locale

/**
 * The labels a film or show page may carry (23-Dec: "drop the technical ones"): the picture size, 3D (such a copy looks wrong
 * on a flat screen), HDR, HDR10+, Dolby Vision, IMAX, Dolby Atmos and any language note. Codecs, every other sound format and
 * "Library" / "IPTV" are not named there; Media information and the player's track menus still say everything. Same rule as
 * the web's lib/techBadges.ts.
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
            "3d" -> "3D"
            "atmos", "dolbyatmos" -> "Dolby Atmos"
            else -> null
        }

    /** Every word a page may show, in its order; the four sizes come first and a title shows only the best one. */
    private val SIZES = listOf("4K", "1080p", "720p", "SD")
    private val ORDER = SIZES + listOf("3D", "Dolby Vision", "HDR10+", "HDR", "IMAX", "Dolby Atmos")

    /** Formats a page leaves out; they only tell two otherwise equal copies apart. */
    private val TECHNICAL =
        mapOf(
            JellytipTech.HDR to "HDR",
            JellytipTech.DTSX to "DTS:X",
            JellytipTech.TRUEHD to "TrueHD",
            JellytipTech.DTSHDMA to "DTS-HD MA",
            JellytipTech.LOSSLESS to "Lossless audio",
        )

    /** A title's words from its provider tokens ([quality]) and premium formats ([tech]): one size, 3D, picture formats, Atmos. */
    fun words(
        quality: List<String>,
        tech: List<String>,
    ): List<String> {
        val all = quality.mapNotNull(::word).toSet() + JellytipTech.fullNames(tech.flatMap(JellytipTech::normalize).toSet())
        val size = SIZES.firstOrNull { it in all }
        // As JellytipTech.fullNames: plain HDR is not said next to the better kinds
        val betterHdr = "Dolby Vision" in all || "HDR10+" in all
        return ORDER.filter { it in all && (it !in SIZES || it == size) && !(it == "HDR" && betterHdr) }
    }

    /** True for a picture size ("4K", "1080p", "720p", "SD"). */
    fun isSize(label: String) = label in SIZES

    /**
     * A file's picture size, by width as on the web: a wide film is cropped in height, 3840x1600 is 4K and 1920x800 is 1080p.
     * The height can only raise it, for the narrow 4:3 picture (1440x1080 is 1080p). Null when unknown.
     */
    fun size(
        width: Int?,
        height: Int?,
    ): String? {
        val w = width ?: 0
        val h = height ?: 0
        return when {
            w <= 0 && h <= 0 -> null
            w >= 3200 || h >= 2000 -> "4K"
            w >= 1800 || h >= 1000 -> "1080p"
            w >= 1200 || h >= 700 -> "720p"
            else -> "SD"
        }
    }

    /**
     * The line under each IPTV copy in a library page's "Ways to watch", in [copies]' order: picture words, Atmos, language
     * note; "" when nothing is known. Copies that would then look exactly alike (same provider, same line) keep the technical
     * words that tell them apart ("1080p  ·  5.1", "4K  ·  DTS:X").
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
        val shown = words(c.quality + listOfNotNull(c.audioLabel), c.tech)
        val extra =
            if (technical) {
                val tokens = c.quality.filter { it.isNotBlank() }.map { word(it) ?: it.uppercase(Locale.ROOT) }
                val formats = c.tech.flatMap(JellytipTech::normalize).mapNotNull(TECHNICAL::get)
                (tokens + formats + listOfNotNull(c.audioLabel?.takeIf { word(it) == null })).filterNot { it in shown || isSize(it) }
            } else {
                emptyList()
            }
        return (shown + extra + listOfNotNull("Language unknown".takeIf { c.langUnknown })).distinct().joinToString("  ·  ")
    }
}
