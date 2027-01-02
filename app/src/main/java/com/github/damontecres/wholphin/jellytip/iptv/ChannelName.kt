package com.github.damontecres.wholphin.jellytip.iptv

import java.text.Normalizer

/**
 * A provider's channel name as a person reads it. Names come with country marks, dates, decorations and raised letters, in
 * many shapes. Only for showing: rules that look for words in a name get it as sent.
 */
internal object ChannelName {
    /** "|NZ| ", "US| ", "US-P| ", "CA EN: ", "(AU) ", "VIP: ": where the provider keeps the channel, not its name. */
    private val lead = Regex("""^\s*(?:\|+\s*[A-Z]{2,7}\s*\|+|\([A-Z]{2}\)|(?:USA|VIP|[A-Z]{2}(?:-[A-Z]| [A-Z]{2})?)\s*[|:])\s*""")

    /** "(2027-01-02 01:28:00)" */
    private val stamp = Regex("""\(\d{4}-\d{2}-\d{2}[^)]*\)""")

    /** "@ Jan 1 8:00 PM": the provider's own time zone, so it would be read wrong. */
    private val at = Regex("""\s@\s+(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\s+\d{1,2}\s+\d{1,2}:\d{2}\s*[AP]M\b""")
    private val raised = Regex("""\p{Lm}+""")
    private val decoration = Regex("""[\u25C9\u272A\u2726]|#{2,}""")

    /** "Storm v Broncos :ORB  04": the feed stands behind the game. */
    private val feed = Regex("""(?:^|\s):\s*(?=\p{L})""")

    /** "ORB: ORB TV" */
    private val twice = Regex("""^([A-Za-z0-9]+)\s*:\s*(?=\1\b)""")
    private val spaces = Regex("""\s+""")
    private val game = Regex("""\svs?\.?\s""", RegexOption.IGNORE_CASE)
    private const val SEP = " · "

    /** "US| ORB SPORTS HD" -> "ORB SPORTS HD"; the name as sent when nothing would be left. Cleaning twice changes nothing. */
    fun clean(name: String): String {
        var s = raised.replace(name) { Normalizer.normalize(it.value, Normalizer.Form.NFKC) }
        s = s.replace(stamp, " ").replace(at, " ").replace(decoration, " ")
        // "US: |US| …" has two
        repeat(2) { s = s.replace(lead, "") }
        s = s.replace(twice, "").replace(feed, "|")
        val parts = s.split('|').map { it.replace(spaces, " ").trim(' ', '-', '·', ':') }.filter { it.isNotEmpty() }
        return parts.joinToString(SEP).ifEmpty { name.trim() }
    }

    /** On a game's own sheet: the feed without the game's name again. "ORB US 17| Storm vs. Broncos" -> "ORB US 17". */
    fun feedOf(name: String): String {
        val s = clean(name)
        val rest = s.split(SEP).filterNot { game.containsMatchIn(it) }
        return rest.joinToString(SEP).ifEmpty { s }
    }

    /** The marks in front of a name, both when there are two: "VIP: US| ORB" -> "VIP US". */
    private fun country(name: String): String {
        val first = lead.find(name)?.value.orEmpty()
        val second = lead.find(name.removePrefix(first))?.value.orEmpty()
        return listOf(first, second).map { mark -> mark.filter { it in 'A'..'Z' || it == '-' } }.filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** [feedOf] for a list to choose from, in order. Two that read the same get their country when that tells them apart: "ORB HD (US)". */
    fun feeds(names: List<String>): List<String> {
        val same = names.groupBy { feedOf(it) }
        return names.map { n ->
            val s = feedOf(n)
            val c = country(n)
            if (c.isNotEmpty() && same.getValue(s).distinctBy { country(it) }.size > 1) "$s ($c)" else s
        }
    }
}
