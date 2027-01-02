package com.github.damontecres.wholphin.jellytip.household

import org.json.JSONArray
import org.json.JSONObject

/*
 * Who has seen which film, for the people with a profile on this TV (GET /v1/household/seen, admin only). Pure: parsing and
 * the words. The server names people it could not read: they are unknown, never "has not seen it".
 */

/** One person with a profile on this TV; [id] is the Jellyfin id, dashless lower-case hex. */
data class HouseholdPerson(
    val id: String,
    val name: String,
)

data class HouseholdSeen(
    /** Everybody asked for, in the order of the TV's profiles. */
    val people: List<HouseholdPerson>,
    /** Person id -> library film ids (dashless hex). A person who is not here could not be read. */
    val items: Map<String, Set<String>>,
    /** Person id -> TMDB ids (Plex history included). */
    val tmdb: Map<String, Set<Int>>,
) {
    fun known(personId: String): Boolean = personId in items

    /** Whether this person has seen the film; null = not known. */
    fun saw(
        personId: String,
        itemId: String?,
        tmdbId: Int?,
    ): Boolean? {
        if (!known(personId)) return null
        return (itemId != null && Household.hex(itemId) in items.getValue(personId)) || (tmdbId != null && tmdbId in tmdb[personId].orEmpty())
    }

    /** The others who have seen it (not [me]), in profile order. */
    fun others(
        me: String?,
        itemId: String?,
        tmdbId: Int?,
    ): List<String> {
        val mine = me?.let { Household.hex(it) }
        return people.filter { it.id != mine && saw(it.id, itemId, tmdbId) == true }.map { it.name }
    }

    /** True only when every one of [ids] is known and none has seen it. */
    fun unseenByAll(
        ids: Collection<String>,
        itemId: String?,
        tmdbId: Int?,
    ): Boolean = ids.isNotEmpty() && ids.all { saw(it, itemId, tmdbId) == false }
}

/** One kind of reason the server gives for a Movie night pick. */
enum class HouseholdWhyKind(
    val wire: String,
) {
    GENRE("genre"),
    PERSON("person"),
    LIST("list"),
    ;

    companion object {
        fun of(s: String?): HouseholdWhyKind? = entries.firstOrNull { it.wire == s }
    }
}

data class HouseholdWhy(
    val kind: HouseholdWhyKind,
    val name: String,
    /** Person ids (dashless lower-case hex) this reason is true for. */
    val forUsers: Set<String>,
)

data class HouseholdPick(
    /** Library film id (dashless lower-case hex). */
    val id: String,
    val tmdb: Int?,
    /** 0 to 1. */
    val score: Float,
    val fit: Map<String, Float> = emptyMap(),
    val why: List<HouseholdWhy> = emptyList(),
)

data class HouseholdPicks(
    /** The exact set of people (dashless lower-case hex) this answer is for. */
    val users: Set<String>,
    /** Chosen people with too little history: they did not take part in the ranking. */
    val unknown: Set<String>,
    /** Best first, as ranked by the server. */
    val films: List<HouseholdPick>,
    /** Chosen people the server could not read (seen list, Jellyfin data or profile): they did not take part in the ranking. */
    val failed: Set<String> = emptySet(),
) {
    private val byId: Map<String, HouseholdPick> by lazy {
        val m = HashMap<String, HouseholdPick>()
        for (p in films) if (p.id !in m) m[p.id] = p
        m
    }

    private val byTmdb: Map<Int, HouseholdPick> by lazy {
        val m = HashMap<Int, HouseholdPick>()
        for (p in films) {
            val t = p.tmdb?.takeIf { it > 0 } ?: continue
            if (t !in m) m[t] = p
        }
        m
    }

    /** Look up a pick by any of a film's library ids, or by its TMDB id. */
    fun forFilm(
        ids: Collection<String>,
        tmdb: Int?,
    ): HouseholdPick? = ids.firstNotNullOfOrNull { byId[it] } ?: tmdb?.takeIf { it > 0 }?.let { byTmdb[it] }
}

object Household {
    fun hex(id: String): String = id.replace("-", "").lowercase()

    /** What a screen calls a person: the account's name, and for an e-mail address only its first part ("ana.lee@…" is "Ana"). */
    fun shownName(account: String): String {
        val name = account.trim()
        if ('@' !in name) return name
        val first = name.substringBefore('@').split('.', '_', '-', '+').firstOrNull { it.isNotBlank() } ?: return name
        return first.replaceFirstChar { it.uppercase() }
    }

    private fun emailParts(account: String): List<String> {
        val name = account.trim()
        if ('@' !in name) return emptyList()
        return name
            .substringBefore('@')
            .split('.', '_', '-', '+')
            .filter { it.isNotBlank() }
            .map { it.replaceFirstChar { c -> c.uppercase() } }
    }

    /**
     * Household profiles with short, friendly names that tell apart accounts sharing a first name, without ever showing a full
     * e-mail address ("ana.lee@…" and "ana.kim@…" become "Ana L" and "Ana K", then "Ana Lee" and "Ana Lin", else numbered).
     */
    fun people(accounts: List<Pair<String, String>>): List<HouseholdPerson> {
        val parts = accounts.map { (_, raw) -> emailParts(raw) }
        val names = accounts.map { (_, raw) -> shownName(raw) }.toMutableList()
        for (level in 1..3) {
            val dup = names.groupingBy { it.lowercase() }.eachCount().filterValues { it > 1 }.keys
            if (dup.isEmpty()) break
            for (i in names.indices) {
                if (names[i].lowercase() !in dup) continue
                val p = parts[i]
                val next =
                    when (level) {
                        1 -> if (p.size >= 2) "${p[0]} ${p[1].first()}" else null
                        2 -> if (p.size >= 2) "${p[0]} ${p[1]}" else null
                        else -> if (p.size >= 3) p.joinToString(" ") else null
                    }
                if (next != null) names[i] = next
            }
        }
        val reserved = names.map { it.lowercase() }.toMutableSet()
        val used = HashSet<String>()
        for (i in names.indices) {
            val key = names[i].lowercase()
            if (used.add(key)) continue
            var n = 2
            while ("${names[i]} $n".lowercase() in reserved) n++
            val unique = "${names[i]} $n"
            names[i] = unique
            used += unique.lowercase()
            reserved += unique.lowercase()
        }
        return accounts.indices.map { i -> HouseholdPerson(hex(accounts[i].first), names[i]) }
    }

    /** The answer for [asked]; null when it is not one (an older server, an error body). */
    fun parse(
        json: String?,
        asked: List<HouseholdPerson>,
    ): HouseholdSeen? {
        val o = runCatching { JSONObject(json ?: "") }.getOrNull() ?: return null
        val list = o.optJSONArray("people") ?: return null
        val want = asked.map { it.id }.toSet()
        val items = HashMap<String, Set<String>>()
        val tmdb = HashMap<String, Set<Int>>()
        for (i in 0 until list.length()) {
            val p = list.optJSONObject(i) ?: continue
            val id = (p.opt("id") as? String)?.let { hex(it) }?.takeIf { it in want } ?: continue
            val films = p.optJSONArray("items") ?: continue // no list = not known, never "nothing seen"
            items[id] = films.strings().map { hex(it) }.toSet()
            tmdb[id] = p.optJSONArray("tmdb")?.numbers().orEmpty()
        }
        return HouseholdSeen(asked, items, tmdb)
    }

    /** The picks answer for [asked] (GET /v1/household/picks); null when it is not a valid answer for that exact set. */
    fun parsePicks(
        json: String?,
        asked: Collection<String>,
    ): HouseholdPicks? {
        val o = runCatching { JSONObject(json ?: "") }.getOrNull() ?: return null
        val want = asked.map { hex(it) }.filter { it.isNotEmpty() }.toSet()
        if (want.isEmpty()) return null
        val rawUsers = o.optJSONArray("users") ?: return null
        val users = rawUsers.strings().map { hex(it) }.filter { it.isNotEmpty() }.toSet()
        if (users != want) return null
        val rawFilms = o.optJSONArray("films") ?: return null
        val unknown =
            o
                .optJSONArray("unknown")
                ?.strings()
                ?.map { hex(it) }
                ?.filter { it in want }
                ?.toSet()
                .orEmpty()
        val failed =
            o
                .optJSONArray("failed")
                ?.strings()
                ?.map { hex(it) }
                ?.filter { it in want }
                ?.toSet()
                .orEmpty()
        val films = ArrayList<HouseholdPick>()
        for (i in 0 until rawFilms.length()) {
            val f = rawFilms.optJSONObject(i) ?: continue
            val id = (f.opt("id") as? String)?.let { hex(it) }?.takeIf { it.isNotEmpty() } ?: continue
            val score = (f.opt("score") as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: continue
            val tmdb = (f.opt("tmdb") as? Number)?.toInt()
            val fit = HashMap<String, Float>()
            f.optJSONObject("fit")?.let { fo ->
                val keys = fo.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = (fo.opt(k) as? Number)?.toFloat()?.takeIf { it.isFinite() } ?: continue
                    val uid = hex(k)
                    if (uid in want) fit[uid] = v
                }
            }
            val why = ArrayList<HouseholdWhy>()
            f.optJSONArray("why")?.let { wa ->
                for (j in 0 until wa.length()) {
                    val w = wa.optJSONObject(j) ?: continue
                    val kind = HouseholdWhyKind.of(w.opt("kind") as? String) ?: continue
                    val name = (w.opt("name") as? String)?.trim().orEmpty()
                    if (kind != HouseholdWhyKind.LIST && name.isEmpty()) continue
                    val forUsers =
                        w
                            .optJSONArray("for")
                            ?.strings()
                            ?.map { hex(it) }
                            ?.filter { it in want }
                            ?.toSet()
                            .orEmpty()
                    if (forUsers.isEmpty()) continue
                    why += HouseholdWhy(kind, name, forUsers)
                }
            }
            films += HouseholdPick(id, tmdb, score, fit, why)
        }
        return HouseholdPicks(want, unknown, films, failed)
    }

    /**
     * "Seen by Ana and Bo", "Seen by Ana · Unseen for Bo"; null when there is nothing to say. [watched] is this person's own
     * mark; without a name only the others are said.
     */
    fun line(
        others: List<String>,
        me: String?,
        watched: Boolean,
    ): String? {
        val name = me?.takeIf { it.isNotBlank() }
        val by = others + listOfNotNull(name.takeIf { watched })
        val seen =
            when (by.size) {
                0 -> null
                1 -> by[0]
                2 -> "${by[0]} and ${by[1]}"
                3 -> "${by[0]}, ${by[1]} and ${by[2]}"
                else -> "${by[0]}, ${by[1]} and ${by.size - 2} others"
            }?.let { "Seen by $it" }
        return listOfNotNull(seen, name?.takeIf { !watched }?.let { "Unseen for $it" }).joinToString(" · ").takeIf { it.isNotEmpty() }
    }

    private fun JSONArray.strings() = (0 until length()).mapNotNull { opt(it) as? String }

    private fun JSONArray.numbers() = (0 until length()).mapNotNull { (opt(it) as? Number)?.toInt() }.toSet()
}
