package com.github.damontecres.wholphin.jellytip.setup

import java.util.Locale

/** Pure helpers for the who's-watching screen. */
object JellytipProfileNames {
    /** Name shown under an avatar: never an email address; if the only name is one, the part before the @, capitalised. */
    fun display(name: String?): String {
        val n = name?.trim().orEmpty()
        if (n.isEmpty()) return "?"
        if ('@' !in n) return n
        val local = n.substringBefore('@').trim()
        if (local.isEmpty()) return "?"
        return local.replaceFirstChar { it.titlecase(Locale.ROOT) }
    }

    /** The initial for the avatar: first letter of [display], upper case. */
    fun initial(name: String?): String = display(name).first().uppercase(Locale.ROOT)

    /** Index of the profile that takes focus first: the current user when listed, else the first. */
    fun initialIndex(
        ids: List<String>,
        currentId: String?,
    ): Int = ids.indexOf(currentId).takeIf { it >= 0 } ?: 0
}
