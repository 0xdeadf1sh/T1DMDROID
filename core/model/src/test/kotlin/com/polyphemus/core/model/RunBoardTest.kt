package com.polyphemus.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class RunBoardTest {
    @Test
    fun `the board keeps the best ten, best first, older first on a tie`() {
        val board = (1..14).fold(emptyList<RunScore>()) { b, i -> b.withRun(RunScore("AAA", i * 10, i.toLong())) }
        assertEquals(RUN_BOARD_ROWS, board.size)
        assertEquals((14 downTo 5).map { it * 10 }, board.map { it.score })
        val tied = board.withRun(RunScore("BBB", 140, 99))
        assertEquals(listOf("AAA", "BBB"), tied.take(2).map { it.name })
    }

    @Test
    fun `a run renamed replaces its own row and a scoreless run stays off`() {
        val board = listOf(RunScore("AAA", 50, 1)).withRun(RunScore("AAA", 70, 2))
        val renamed = board.withRun(RunScore("OMR", 70, 2))
        assertEquals(listOf(RunScore("OMR", 70, 2), RunScore("AAA", 50, 1)), renamed)
        assertEquals(renamed, renamed.withRun(RunScore("ZZZ", 0, 3)))
    }

    @Test
    fun `the board survives its encoding and drops what does not parse`() {
        val board = listOf(RunScore("OMR", 900, 5), RunScore("AAA", 40, 2))
        assertEquals(board, decodeRunScores(encodeRunScores(board)))
        assertEquals(board, decodeRunScores("AAA 40 2\nrubbish\nOMR 900 5\nBAD x 1\n"))
        assertEquals(emptyList<RunScore>(), decodeRunScores(null))
    }

    @Test
    fun `a name is three capitals or the default`() {
        assertEquals("OMR", runName("omr"))
        for (bad in listOf(null, "", "AB", "ABCD", "A1C", "A C")) assertEquals(RUN_NAME_DEFAULT, runName(bad))
    }
}
