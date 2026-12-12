package com.polyphemus.data.export

import java.io.BufferedWriter
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Writer
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs

/** One exported value. [Text] is user-typed and gets the CSV formula guard; [Str] is ours. */
sealed interface Cell {
    data class Num(val v: Double) : Cell
    data class Whole(val v: Long) : Cell
    data class Str(val v: String) : Cell
    data class Text(val v: String) : Cell
    data class Bool(val v: Boolean) : Cell
    data object Empty : Cell

    companion object {
        fun num(v: Double?): Cell = if (v == null || !v.isFinite()) Empty else Num(v)
        fun whole(v: Long?): Cell = if (v == null) Empty else Whole(v)
        fun str(v: String?): Cell = if (v == null) Empty else Str(v)
        fun text(v: String?): Cell = if (v.isNullOrEmpty()) Empty else Text(v)
        fun time(ms: Long?, tzOffsetMin: Int): Cell = if (ms == null) Empty else Str(isoTime(ms, tzOffsetMin))
    }
}

/** Tables in sequence: [begin], any number of [row]s, [end]; then [finish] once. */
interface TableSink {
    fun begin(name: String, columns: List<String>)
    fun row(cells: List<Cell>)
    fun end()

    /** Flushes; never closes the stream, which the caller owns. */
    fun finish()
}

private val ISO_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx", Locale.ROOT)

private const val MAX_OFFSET_MIN = 18 * 60

/** ISO-8601 at the row's own UTC offset; an offset outside +-18 h prints the instant in UTC. */
fun isoTime(ms: Long, tzOffsetMin: Int): String {
    val offset = if (abs(tzOffsetMin) <= MAX_OFFSET_MIN) ZoneOffset.ofTotalSeconds(tzOffsetMin * 60) else ZoneOffset.UTC
    return ISO_TIME.format(Instant.ofEpochMilli(ms).atOffset(offset))
}

fun isoDate(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).toString()

/** Shortest round-trip digits, never an exponent or a locale's decimal comma. */
fun plainNumber(v: Double): String = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

private val FORMULA_LEAD = charArrayOf('=', '+', '-', '@', '\t', '\r')

/** A spreadsheet runs a cell opening with one of [FORMULA_LEAD] as a formula. */
fun guardFormula(s: String): String = if (s.isNotEmpty() && s[0] in FORMULA_LEAD) "'$s" else s

/** RFC 4180: quoted only when it holds a comma, a quote or a line break. */
fun csvField(s: String): String =
    if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

fun csvCell(c: Cell): String = when (c) {
    is Cell.Num -> plainNumber(c.v)
    is Cell.Whole -> c.v.toString()
    is Cell.Str -> csvField(c.v)
    is Cell.Text -> csvField(guardFormula(c.v))
    is Cell.Bool -> if (c.v) "true" else "false"
    Cell.Empty -> ""
}

/** UTF-8, CRLF. [zipped]: each table is `<name>.csv` in one zip; otherwise one table only. */
class CsvSink(out: OutputStream, private val zipped: Boolean) : TableSink {
    private val zip = if (zipped) ZipOutputStream(out) else null
    private val w: Writer = BufferedWriter(OutputStreamWriter(zip ?: out, Charsets.UTF_8), BUF)
    private var tables = 0

    override fun begin(name: String, columns: List<String>) {
        check(zipped || tables == 0) { "one table per plain CSV" }
        tables++
        zip?.putNextEntry(ZipEntry("$name.csv"))
        line(columns.map(::csvField))
    }

    override fun row(cells: List<Cell>) = line(cells.map(::csvCell))

    override fun end() {
        w.flush()
        zip?.closeEntry()
    }

    override fun finish() {
        w.flush()
        zip?.finish()
    }

    private fun line(fields: List<String>) {
        fields.forEachIndexed { i, f ->
            if (i > 0) w.write(",")
            w.write(f)
        }
        w.write("\r\n")
    }

    private companion object {
        const val BUF = 1 shl 16
    }
}

/** One object: the range, then one array per table, each row an object keyed by column. */
class JsonSink(out: OutputStream, fromDay: Long, toDay: Long) : TableSink {
    private val w: Writer = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8), 1 shl 16)
    private var columns: List<String> = emptyList()
    private var rows = 0

    init {
        w.write("{\"from\":")
        string(isoDate(fromDay))
        w.write(",\"to\":")
        string(isoDate(toDay))
    }

    override fun begin(name: String, columns: List<String>) {
        this.columns = columns
        rows = 0
        w.write(",")
        string(name)
        w.write(":[")
    }

    override fun row(cells: List<Cell>) {
        if (rows++ > 0) w.write(",")
        w.write("{")
        columns.forEachIndexed { i, k ->
            if (i > 0) w.write(",")
            string(k)
            w.write(":")
            value(cells.getOrElse(i) { Cell.Empty })
        }
        w.write("}")
    }

    override fun end() = w.write("]")

    override fun finish() {
        w.write("}\n")
        w.flush()
    }

    private fun value(c: Cell) = when (c) {
        is Cell.Num -> w.write(plainNumber(c.v))
        is Cell.Whole -> w.write(c.v.toString())
        is Cell.Str -> string(c.v)
        is Cell.Text -> string(c.v)
        is Cell.Bool -> w.write(if (c.v) "true" else "false")
        Cell.Empty -> w.write("null")
    }

    private fun string(s: String) {
        w.write("\"")
        for (ch in s) {
            when {
                ch == '"' -> w.write("\\\"")
                ch == '\\' -> w.write("\\\\")
                ch == '\n' -> w.write("\\n")
                ch == '\r' -> w.write("\\r")
                ch == '\t' -> w.write("\\t")
                ch < ' ' -> w.write("\\u%04x".format(Locale.ROOT, ch.code))
                else -> w.write(ch.code)
            }
        }
        w.write("\"")
    }
}
