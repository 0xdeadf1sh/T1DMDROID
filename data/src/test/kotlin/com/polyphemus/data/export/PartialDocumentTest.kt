package com.polyphemus.data.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.OutputStream

class PartialDocumentTest {

    /** Accepts [limit] bytes, then fails as a full or revoked document would. */
    private class FailingStream(private val limit: Int) : OutputStream() {
        var written = 0
        var closed = false
        override fun write(b: Int) {
            if (written >= limit) throw IOException("no space")
            written++
        }
        override fun close() { closed = true }
    }

    @Test
    fun `a finished write keeps the document`() {
        var discarded = 0
        val n = fillOrDiscard({ discarded++ }) { 3 }
        assertEquals(3, n)
        assertEquals(0, discarded)
    }

    @Test
    fun `a write failing midway discards the document and reports the failure`() {
        var discarded = 0
        val stream = FailingStream(limit = 10)
        val err = runCatching {
            fillOrDiscard({ discarded++ }) {
                stream.use { out ->
                    val sink = CsvSink(out, zipped = false)
                    sink.begin("glucose", ExportTables.GLUCOSE)
                    repeat(10_000) { sink.row(listOf(Cell.time(0L, 0), Cell.Whole(100), Cell.Str("measured"), Cell.Bool(false))) }
                    sink.end()
                    sink.finish()
                }
            }
        }.exceptionOrNull()
        assertTrue(err is IOException)
        assertEquals(1, discarded)
        assertTrue(stream.closed)
    }

    @Test
    fun `a failing discard does not hide the original failure`() {
        val cause = IllegalStateException("could not open")
        val err = runCatching { fillOrDiscard({ throw SecurityException("gone") }) { throw cause } }.exceptionOrNull()
        assertSame(cause, err)
    }
}
