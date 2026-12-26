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

object Household {
    fun hex(id: String): String = id.replace("-", "").lowercase()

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

    /** "Ana saw it", "Ana and Cy saw it", "Ana and 2 others saw it"; null when nobody did. */
    fun sawIt(names: List<String>): String? =
        when (names.size) {
            0 -> null
            1 -> "${names[0]} saw it"
            2 -> "${names[0]} and ${names[1]} saw it"
            else -> "${names[0]} and ${names.size - 1} others saw it"
        }

    /** "Ana saw it · Unseen for Bo". [watched] is this person's own mark; without a name only the others are said. */
    fun line(
        others: List<String>,
        me: String?,
        watched: Boolean,
    ): String? =
        listOfNotNull(sawIt(others), me?.takeIf { it.isNotBlank() }?.let { if (watched) "Seen by $it" else "Unseen for $it" })
            .joinToString(" · ")
            .takeIf { it.isNotEmpty() }

    private fun JSONArray.strings() = (0 until length()).mapNotNull { opt(it) as? String }

    private fun JSONArray.numbers() = (0 until length()).mapNotNull { (opt(it) as? Number)?.toInt() }.toSet()
}
