package com.github.damontecres.wholphin.jellytip.recap

import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

/*
 * "Your month on Jellytip" (server contract ~/ai/state/jellytip-recap-server-report.md): which month, when the Home card shows,
 * what each answer means, and every line of text. Pure; tested in JellytipRecapRulesTest. Title and name strings in the answer
 * come from the person's own library and are drawn as plain text.
 */
object JellytipRecapRules {
    /** The first month the server answers for. */
    val EARLIEST: YearMonth = YearMonth.of(2020, 1)

    /** The Home card shows in the first this-many days of a month. */
    const val CARD_DAYS = 7

    const val NOT_ENOUGH = "Not enough watched this month to make a recap yet."
    const val PARTIAL = "So far this month"
    const val LATER_REWATCHES = "Titles you have rewatched since may be missing."
    const val CAPPED = "This is a busy month: showing the most recent titles."
    const val LOAD_FAILED = "Couldn't load your month. Try again."
    const val NOT_ON_SERVER = "Your month isn't available on this server yet."
    const val MENU_ENTRY = "Your month"

    /** The last COMPLETE month: the one before the month [today] is in. */
    fun lastCompleteMonth(today: LocalDate): YearMonth = YearMonth.from(today).minusMonths(1)

    /** YYYY-MM for the `month` query parameter. */
    fun monthParam(m: YearMonth): String = m.toString()

    /** "November", or "November 2025" when it is not this year. */
    fun monthLabel(
        m: YearMonth,
        today: LocalDate,
    ): String {
        val name = m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        return if (m.year == today.year) name else "$name ${m.year}"
    }

    fun cardTitle(
        m: YearMonth,
        today: LocalDate,
    ) = "Your ${monthLabel(m, today)} on Jellytip"

    /** Earlier / later month for the page's buttons; null at the ends (the server answers 2020-01 up to the current month). */
    fun earlier(
        m: YearMonth,
        today: LocalDate,
    ): YearMonth? = m.minusMonths(1).takeIf { it >= EARLIEST && it <= YearMonth.from(today) }

    fun later(
        m: YearMonth,
        today: LocalDate,
    ): YearMonth? = m.plusMonths(1).takeIf { it <= YearMonth.from(today) && it >= EARLIEST }

    data class Show(
        val title: String,
        val episodes: Int,
        val itemId: String?,
        val tmdbId: Int?,
    )

    data class Favourite(
        /** movie | series */
        val media: String,
        val title: String,
        val year: Int?,
        val tmdbId: Int?,
        val itemId: String?,
        val reason: String?,
    )

    data class Recap(
        val month: String,
        val partial: Boolean,
        val capped: Boolean,
        val enough: Boolean,
        val films: Int,
        val episodes: Int,
        val hoursText: String?,
        val laterRewatchesMissing: Boolean,
        val topShow: Show?,
        val topDirector: Pair<String, Int>?,
        val topGenre: String?,
        val thumbsUp: Int,
        val thumbsDown: Int,
        val journeysFinished: Int,
        val favourite: Favourite?,
    )

    sealed interface Load {
        data class Ok(
            val recap: Recap,
        ) : Load

        /** 404: this server has no recap. No card, no menu entry, no error. */
        data object NotFound : Load

        /** 503 / anything else: "Couldn't load your month. Try again." Never cached, never "missing". */
        data object Error : Load
    }

    fun parse(
        status: Int?,
        body: String?,
    ): Load {
        if (status == 404) return Load.NotFound
        if (status != 200 || body == null) return Load.Error
        val o = runCatching { JSONObject(body) }.getOrNull() ?: return Load.Error
        val month = o.optString("month").takeIf { it.isNotBlank() } ?: return Load.Error
        val enough = o.optBoolean("enough", false)
        fun str(
            j: JSONObject,
            k: String,
        ): String? = if (j.isNull(k)) null else j.optString(k).takeIf { it.isNotBlank() }

        fun int(
            j: JSONObject,
            k: String,
        ): Int? = if (j.isNull(k)) null else j.optInt(k, 0).takeIf { it > 0 }
        val ts = o.optJSONObject("topShow")?.let { s -> str(s, "title")?.let { Show(it, s.optInt("episodes", 0), str(s, "itemId"), int(s, "tmdbId")) } }
        val td = o.optJSONObject("topDirector")?.let { d -> str(d, "name")?.let { it to d.optInt("films", 0) } }
        val tg = o.optJSONObject("topGenre")?.let { str(it, "name") }
        val th = o.optJSONObject("thumbs")
        val fav =
            o.optJSONObject("favourite")?.let { f ->
                str(f, "title")?.let {
                    Favourite(if (f.optString("media") == "series") "series" else "movie", it, int(f, "year"), int(f, "tmdbId"), str(f, "itemId"), str(f, "reason"))
                }
            }
        return Load.Ok(
            Recap(
                month = month,
                partial = o.optBoolean("partial", false),
                capped = o.optBoolean("capped", false),
                enough = enough,
                films = o.optInt("films", 0),
                episodes = o.optInt("episodes", 0),
                hoursText = str(o, "hoursText"),
                laterRewatchesMissing = o.optBoolean("laterRewatchesMissing", false),
                topShow = ts,
                topDirector = td,
                topGenre = tg,
                thumbsUp = th?.optInt("up", 0) ?: 0,
                thumbsDown = th?.optInt("down", 0) ?: 0,
                journeysFinished = o.optInt("journeysFinished", 0),
                favourite = fav,
            ),
        )
    }

    /**
     * The Home card: in the first [CARD_DAYS] days of a month, for the last complete month, when there was enough watched
     * (and never for a partial answer). Anything else: no card.
     */
    fun homeCardVisible(
        today: LocalDate,
        recap: Recap?,
    ): Boolean =
        recap != null &&
            today.dayOfMonth <= CARD_DAYS &&
            recap.enough &&
            !recap.partial &&
            recap.month == monthParam(lastCompleteMonth(today))

    /** True when the Home card is worth asking for at all today (no request outside the window). */
    fun mayAskForCard(today: LocalDate): Boolean = today.dayOfMonth <= CARD_DAYS

    /** "19 films · 19 episodes · about 57 hours" (the quiet line of the Home card). */
    fun cardLine(r: Recap): String =
        listOfNotNull(
            plural(r.films, "film", "films"),
            plural(r.episodes, "episode", "episodes"),
            r.hoursText,
        ).joinToString(" · ")

    /** "1 film", "2 films", "0 films". */
    fun count(
        n: Int,
        one: String,
        many: String,
    ): String = "$n ${if (n == 1) one else many}"

    private fun plural(
        n: Int,
        one: String,
        many: String,
    ): String? = if (n <= 0) null else "$n ${if (n == 1) one else many}"

    /** What a fact row can open: a library item by id, or a title by TMDB id (IPTV-only). */
    data class OpenRef(
        val media: String,
        val itemId: String?,
        val tmdbId: Int?,
        val title: String,
        val year: Int?,
    )

    data class Fact(
        val label: String,
        val value: String,
        val open: OpenRef? = null,
    )

    /** The page's facts in order; missing ones are left out (the hours are always "about"). */
    fun facts(r: Recap): List<Fact> =
        buildList {
            plural(r.films, "film", "films")?.let { add(Fact("Watched", it)) }
            plural(r.episodes, "episode", "episodes")?.let { add(Fact("Watched", it)) }
            r.hoursText?.let { add(Fact("Time", it.replaceFirstChar { c -> c.uppercase() })) }
            r.topShow?.let {
                add(Fact("Most-watched show", "${it.title} (${count(it.episodes, "episode", "episodes")})", it.itemId?.let { id -> OpenRef("series", id, it.tmdbId, it.title, null) }))
            }
            r.topGenre?.let { add(Fact("Top genre", it)) }
            r.topDirector?.let { add(Fact("Most-watched director", "${it.first} (${count(it.second, "film", "films")})")) }
            if (r.thumbsUp > 0 || r.thumbsDown > 0) add(Fact("Your thumbs", "${r.thumbsUp} up, ${r.thumbsDown} down"))
            if (r.journeysFinished > 0) add(Fact("Journeys finished", r.journeysFinished.toString()))
            r.favourite?.let {
                add(Fact("A favourite of the month", titleYear(it.title, it.year), OpenRef(it.media, it.itemId, it.tmdbId, it.title, it.year)))
            }
        }

    fun titleYear(
        title: String,
        year: Int?,
    ) = if (year != null && year > 0) "$title ($year)" else title

    /** The notes under the facts, in order. */
    fun notes(r: Recap): List<String> =
        listOfNotNull(
            if (r.laterRewatchesMissing) LATER_REWATCHES else null,
            if (r.capped) CAPPED else null,
        )

    /** The page's kicker: "So far this month" for a partial month, else the month. */
    fun kicker(
        r: Recap,
        m: YearMonth,
        today: LocalDate,
    ): String = if (r.partial) PARTIAL else monthLabel(m, today)

    fun stillSamePerson(
        asked: String,
        now: String,
    ): Boolean = asked.isNotEmpty() && asked == now
}
