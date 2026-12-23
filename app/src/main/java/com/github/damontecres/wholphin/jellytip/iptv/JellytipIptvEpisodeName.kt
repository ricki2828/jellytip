package com.github.damontecres.wholphin.jellytip.iptv

/** BEFORE branch only: a stand-in that returns the old text, so the new tests compile and fail against the old behaviour. */
object IptvEpisodeName {
    fun name(
        title: String?,
        number: Int?,
        vararg shows: String?,
    ): String? = title

    fun line(
        title: String?,
        number: Int,
        vararg shows: String?,
    ): String = "E$number · $title"
}
