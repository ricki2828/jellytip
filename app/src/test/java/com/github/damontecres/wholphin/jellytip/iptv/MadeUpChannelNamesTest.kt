package com.github.damontecres.wholphin.jellytip.iptv

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * This repo is public: a channel or channel group in a test never carries a real provider's name for it. Every one is built
 * from the made-up words below (same length, tags, quality marks and odd characters as the real thing, so the same rules are
 * tested). This check knows only the made-up words, never the real ones. To add a fixture: swap each brand word for one of
 * [MADE_UP], or add a new invented word here. The website has the same check (web/test/madeUpNames.test.ts).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MadeUpChannelNamesTest {
    private class Found {
        val names = LinkedHashSet<String>()
        val ids = LinkedHashSet<String>()
        val sides = HashSet<String>()
    }

    private fun words(s: String) = Regex("[A-Za-z]+").findAll(s).map { it.value.uppercase() }.toList()

    /** Null = fine; else why the name is refused. [sides] = words of the games in the same file (a team's feed is named after it). */
    private fun realLooking(
        name: String,
        sides: Set<String> = emptySet(),
    ): String? {
        val ws = words(name.replace(Regex("""^\s*\|[A-Z]{2,3}\|+"""), "").replace(COUNTRY, ""))
        val marked = Regex("""^\s*\|[A-Z]{2,4}\|""").containsMatchIn(name)
        if (!marked && ws.isNotEmpty() && ws.all { it in PLAIN }) return null // "Movies", "Live TV": nobody's name
        if (words(name).none { it in MADE_UP }) return "no made-up word in it"
        val odd = ws.count { it !in MADE_UP && it !in PLAIN && it !in sides }
        return if (odd > 0) "not a made-up word: $odd of ${ws.size}" else null
    }

    private fun collect(
        o: Any?,
        out: Found,
    ) {
        when (o) {
            is JSONArray -> {
                for (i in 0 until o.length()) collect(o.opt(i), out)
            }

            is JSONObject -> {
                for (k in o.keys()) {
                    val v = o.opt(k)
                    val name = (v as? JSONObject)?.opt("name") as? String
                    when {
                        k in LISTS && v is JSONArray -> {
                            for (i in 0 until v.length()) ((v.opt(i) as? JSONObject)?.opt("name") as? String)?.let { out.names += it }
                        }

                        k == "channel" && name != null -> {
                            out.names += name
                        }

                        k in NAMES && v is String -> {
                            out.names += v
                        }

                        // "broadcast x = channel '<name>'"
                        k == "inferredBy" && v is String -> {
                            out.names += Regex("'([^']+)'").findAll(v).map { it.groupValues[1] }
                        }

                        k in IDS && v is String -> {
                            out.ids += v
                        }

                        (k == "home" || k == "away") && name != null -> {
                            out.sides += words(name)
                        }

                        k == "title" && v is String -> {
                            out.sides += words(v)
                        }
                    }
                    collect(v, out)
                }
            }
        }
    }

    /** The same for a guide id ("orbsports1.nz"): made-up and plain words run together, at least one of them made-up. */
    private fun realLookingId(id: String): String? {
        val all = (MADE_UP + PLAIN).filter { it.length > 1 }

        fun fits(s: String): Boolean = s.isEmpty() || all.any { s.startsWith(it) && fits(s.removePrefix(it)) }
        val parts = words(id.removePrefix("x:").replace(Regex("""\.[A-Za-z]{2,3}$"""), ""))
        val invented = parts.any { p -> MADE_UP.any { it.length > 2 && it in p } }
        return if (invented && parts.all { fits(it) }) null else "not a made-up guide id"
    }

    private fun parse(text: String): Any? = text.trim().let { if (it.startsWith("[")) JSONArray(it) else JSONObject(it) }

    private fun dir(path: String): File = listOf(File(path), File("app/$path")).first { it.isDirectory }

    private fun tag(
        country: String,
        rest: String,
    ) = "|$country|$rest"

    @Test
    fun `no channel or group in a test fixture carries a real name`() {
        var seen = 0
        dir("src/test/resources").walk().filter { it.extension == "json" }.forEach { f ->
            val found = Found()
            // A parser's own error would print the file's text in the public log
            val json = runCatching { parse(f.readText()) }.getOrNull()
            assertTrue("${f.name} is not readable JSON", json != null)
            collect(json, found)
            found.names.forEachIndexed { i, n ->
                seen++
                // The name itself stays out of the public log
                assertNull("${f.name}: channel name ${i + 1} (${n.length} characters) is not made up", realLooking(n, found.sides))
            }
            found.ids.forEachIndexed { i, id ->
                assertNull("${f.name}: guide id ${i + 1} (${id.length} characters) is not made up", realLookingId(id))
            }
        }
        assertTrue("only $seen names found: did the fixtures' shape change?", seen >= 100)
    }

    @Test
    fun `no country-tagged or quality-marked name in our code or tests is a real one`() {
        val roots = listOf("src/main/java", "src/test/java").map { File(dir(it), "com/github/damontecres/wholphin/jellytip") }
        roots.forEach { root ->
            root.walk().filter { it.extension == "kt" && it.name != "MadeUpChannelNamesTest.kt" }.forEach { f ->
                QUOTED.findAll(f.readText()).map { it.groupValues[1] }.filter { TAGGED.containsMatchIn(it) }.forEach {
                    assertNull("${f.name}: a tagged name of ${it.length} characters is not made up", realLooking(it, CODE_WORDS))
                }
            }
        }
    }

    @Test
    fun `the check itself - made-up names pass, others do not`() {
        val sides = setOf("DENVER", "NUGGETS")
        listOf(
            tag("NZ", " ORB SPORTS 1 ᵁᴴᴰ"),
            tag("AU", "| MAPLE PORTHAVEN"),
            "HPS | DENVER NUGGETS",
            "GRIDF 02: VOLA2",
            tag("QRTV", " VOLA Africa ᵁᴴᴰ"),
            "Movies",
            "Live TV",
            "NZ: Orb Sport 1",
        ).forEach { assertNull(it, realLooking(it, sides)) }
        listOf(
            tag("NZ", " SPORTS 1"),
            tag("NZ", " PLAINBRAND SPORTS 1"),
            tag("NZ", " ORB PLAINBRAND 1"),
            "XYZ | DENVER NUGGETS",
            "HPS | CHICAGO BULLS",
            "NZ: Plainbrand Sport 1",
        ).forEach { assertNotNull(it, realLooking(it, sides)) }
        listOf("orbsports1.nz", "x:vola2.uk").forEach { assertNull(it, realLookingId(it)) }
        listOf("plainbrand1.nz", "sports1.nz", "orbplainbrand.uk").forEach { assertNotNull(it, realLookingId(it)) }
        val found = Found()
        val games = """[{"channel":{"name":"one"},"alternateChannels":[{"name":"two"}],"home":{"name":"Red Side"}}]"""
        collect(parse("""{"a":$games,"category":"three"}"""), found)
        assertEquals(setOf("one", "two", "three"), found.names.toSet())
        val inside = Found()
        collect(parse("""{"m":{"inferredBy":"broadcast x = channel 'Plainbrand 1'; region nz"},"epgId":"plainbrand1.nz"}"""), inside)
        assertEquals(setOf("Plainbrand 1"), inside.names.toSet())
        assertEquals(setOf("plainbrand1.nz"), inside.ids.toSet())
    }

    private companion object {
        val QUOTED = Regex("\"([^\"\\n]*)\"")

        // Starts with a country mark, or carries a small raised quality mark or a star
        val TAGGED = Regex("""^\s*\|[A-Z]{2,4}\|+\s*[^\s|]|[ᴴˢ]ᴰ|✪\s*\S""")
        val COUNTRY = Regex("""^\s*(NZ|AU|UK|US|USA|CA|IE|ZA)\s*[:|]""")
        val LISTS = setOf("channels", "alternateChannels")
        val NAMES = setOf("category", "groupName", "category_name", "channel", "channelName")
        val IDS = setOf("epgId", "epg_id", "tvgId", "tvg_id")
        val MADE_UP =
            (
                "ORB QIX VOLA LUX JUNO BRINE ZUL PLO TRB GLD ELM MAPLE PORTHAVEN PIKE MARLOW PEBBLE HYPERSPORT " +
                    "OAK AYE MOORLAND LANTERN WQQL WQQU LOOP SPORTSLOOP NORTHSHIRE MEADOWBRIDGE HARLOW FEN QRTV HPS " +
                    "GRIDF ICQ ORBIT HQ LX KLO GRAPE ARRIVALS TOTS FABLES INVENTED WOB"
            ).split(" ").toSet()
        val PLAIN =
            (
                "SPORT SPORTS TV PPV HD SD UHD FPS USA US UK MAIN EVENT MIX NETWORK CRICKET FOOTBALL TENNIS NFL " +
                    "NRL ZONE WEST AFRICA AREA ALTERNATE DEPORTES DOLBY ATMOS VISION MOVIES NEW OLD ONE K Q AZ VS V " +
                    "AM PM JAN FEB MAR APR MAY JUN JUL AUG SEP OCT NOV DEC GOLDEN STATE LOS ANGELES KIDS LIVE NEWS " +
                    "GENERAL CHANNEL CATEGORY TWO ALL"
            ).split(" ").toSet()

        /** Words of made-up programmes that tests write behind a channel's name. */
        val CODE_WORDS = setOf("STORM", "BRONCOS", "THE", "NEWS", "AT", "SIX")
    }
}
