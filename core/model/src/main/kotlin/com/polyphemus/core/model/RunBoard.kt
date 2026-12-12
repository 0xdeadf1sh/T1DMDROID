package com.polyphemus.core.model

const val RUN_BOARD_ROWS = 10
const val RUN_NAME_LENGTH = 3
const val RUN_NAME_DEFAULT = "AAA"

/** The leaderboard beyond this phone. */
fun interface RunBoard {
    /** Best first; null while no server offers one. */
    suspend fun top(): List<RunScore>?
}

/** Three letters A to Z, as an arcade cabinet takes them; else [RUN_NAME_DEFAULT]. */
fun runName(raw: String?): String {
    val name = raw.orEmpty().uppercase()
    return if (name.length == RUN_NAME_LENGTH && name.all { it in 'A'..'Z' }) name else RUN_NAME_DEFAULT
}

/** The board with [run] on it: a row of its [RunScore.atMs] is replaced, the best ten stay. */
fun List<RunScore>.withRun(run: RunScore): List<RunScore> =
    (filter { it.atMs != run.atMs } + run)
        .filter { it.score > 0 }
        .sortedWith(compareByDescending<RunScore> { it.score }.thenBy { it.atMs })
        .take(RUN_BOARD_ROWS)

/** One `name score atMs` line per row. */
fun encodeRunScores(scores: List<RunScore>): String =
    scores.joinToString("\n") { "${it.name} ${it.score} ${it.atMs}" }

/** Rows that do not parse are dropped; the rest come back best first. */
fun decodeRunScores(raw: String?): List<RunScore> =
    raw.orEmpty().lineSequence().mapNotNull { line ->
        val f = line.trim().split(' ')
        val score = f.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        val atMs = f.getOrNull(2)?.toLongOrNull() ?: return@mapNotNull null
        RunScore(runName(f[0]), score, atMs)
    }.fold(emptyList<RunScore>()) { board, run -> board.withRun(run) }
