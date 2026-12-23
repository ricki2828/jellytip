package com.github.damontecres.wholphin.jellytip.discover

/**
 * Why a title can't be added, in plain words (pure; tested in RequestWordsTest). The server's `reason` is free text with no code
 * (companion request.py); one it doesn't know is shown as sent. Same words as the web's lib/getItText.ts.
 */
object RequestWords {
    private val mine = Regex("""^you have used your (\d+) requests""", RegexOption.IGNORE_CASE)
    private val everyone = Regex("""^daily request limit reached \((\d+)""", RegexOption.IGNORE_CASE)
    private val space = Regex("""(\d+) GB would leave (-?\d+) GB free.*minimum (\d+) GB""", RegexOption.IGNORE_CASE)

    fun refusal(
        code: Int,
        reason: String,
    ): String {
        when (code) {
            0 -> return "Can't reach the server. Check your connection and try again."
            401 -> return "You're signed out. Sign in again to add titles."
            403 -> return "This profile can't add titles."
        }
        val why = reason.trim()
        mine.find(why)?.let { return "You've added ${it.groupValues[1]} titles today, which is the most for one person. Try again tomorrow." }
        everyone.find(why)?.let { return "${it.groupValues[1]} titles have been added today, which is the most for everyone together. Try again tomorrow." }
        space.find(why)?.let { return "There isn't enough space for this. It needs about ${it.groupValues[1]} GB, and ${it.groupValues[3]} GB must stay free." }
        return when {
            why.contains("could not read free space", ignoreCase = true) -> "The server can't check how much space is left. Try again later."
            why.startsWith("already requested or in the library", ignoreCase = true) -> "Already in the library or on its way."
            code == 404 -> "The server doesn't know this title."
            code >= 500 || why.isEmpty() || why.startsWith("HTTP ") -> "The server couldn't add it. Try again later."
            else -> why.replaceFirstChar { it.uppercase() }.trimEnd('.') + "."
        }
    }
}
