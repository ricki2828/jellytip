package com.github.damontecres.wholphin.jellytip.iptv

/** Scrubbed copies of real answers (public repo: no provider names, no links). */
internal object SportBoardFixtures {
    fun text(name: String): String = javaClass.classLoader!!.getResourceAsStream("jellytip/sport-board-$name.json")!!.bufferedReader().readText()

    fun board(name: String): SportBoard = SportBoardParse.board(text(name)) ?: error("not a board: $name")
}
