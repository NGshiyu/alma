package me.yetone.alma.markdown

// A table in a chat was a composable a cell: a box, a text and the dozen
// things a text of a reply remembers, times rows times columns, all in the
// frame the table came on the page in. Most cells are a word or a number.
// Their words are laid out once here, off the main thread when the reply is
// read ahead, and drawn by the table's rows; a cell that holds a link or a
// formula is still a text of its own (postmortem/579).

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.yetone.alma.design.sysFont
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TableCell
import kotlin.math.ceil

/** The words of one cell. Laid out on one line first, which is all that most
 *  cells ever need: their column is as wide as its widest cell. */
internal class CellWords(val text: AnnotatedString, private val style: TextStyle, private val align: TextAlign, private val measurer: TextMeasurer) {
    private var line: TextLayoutResult? = null
    private var laid: TextLayoutResult? = null
    private var width = -1
    /** How far into its column a line laid out without one starts. */
    private var side = 0

    /** On one line, as wide as the words are; again once a font it waited for has come. */
    private fun stale() = line?.multiParagraph?.intrinsics?.hasStaleResolvedFonts != false

    private fun free(): TextLayoutResult = line?.takeIf { !stale() }
        ?: measurer.measure(text, style, skipCache = true).also { line = it; width = -1 }

    /** What a Text of them asks for when nothing limits it. */
    val natural: Int get() = ceil(free().multiParagraph.maxIntrinsicWidth).toInt()

    /** Lays them out in a column [w] wide and says how high they are. */
    fun fit(w: Int): Int {
        laid?.let { if (w == width && !stale()) return it.size.height }
        val l = within(w)
        width = w
        side = side(l, w)
        laid = l
        return l.size.height
    }

    /** The words in a column [w] wide. One line that fits is the one laid out
     *  free, and only has to be moved to its [side] when drawn. */
    fun within(w: Int): TextLayoutResult = free().takeIf { it.lineCount == 1 && natural <= w }
        ?: measurer.measure(text, style.copy(textAlign = align), constraints = Constraints.fixedWidth(w), skipCache = true)

    /** How far into a column [w] wide the words of [l] start. */
    fun side(l: TextLayoutResult, w: Int): Int = if (l === line) side(w, l.multiParagraph.getLineWidth(0).toInt()) else 0

    /** Where the platform would start the line had it aligned it itself: on whole pixels. */
    private fun side(w: Int, line: Int): Int = when (align) {
        TextAlign.End -> w - line
        TextAlign.Center -> (w - (line and 1.inv())) shr 1
        else -> 0
    }

    fun draw(scope: DrawScope, color: Color, x: Int, y: Int) {
        val l = laid ?: return
        with(scope) { drawText(l, color, Offset((x + side).toFloat(), y.toFloat())) }
    }
}

/** One row's plain cells (null where a cell is a text of its own, or missing). */
internal class RowWords(val cells: Array<CellWords?>) {
    /** Read aloud as a row: what each cell says, in order. */
    val spoken = AnnotatedString(cells.mapNotNull { it?.text?.text?.takeIf(String::isNotBlank) }.joinToString(", "))

    private val starts = IntArray(cells.size)

    /** Column [c]'s words start [x] pixels into the row; true when they did not before. */
    fun start(c: Int, x: Int): Boolean = (starts[c] != x).also { starts[c] = x }

    fun draw(scope: DrawScope, color: Color, top: Int) {
        for (c in cells.indices) cells[c]?.draw(scope, color, starts[c], top)
    }
}

/** The words [row] draws, [top] under its upper edge. [moved] counts the times
 *  a column changed places, which a row that keeps its size does not notice. */
@Composable
internal fun RowWordsView(row: RowWords, color: Color, top: Int, moved: IntState) = Spacer(
    Modifier
        .semantics { if (row.spoken.isNotEmpty()) text = row.spoken }
        .drawBehind {
            moved.intValue
            row.draw(this, color, top)
        },
)

/** All of a table's plain cells, in one place on the page at a time. */
internal class TableWords private constructor(val rows: List<RowWords>, private val cols: Int, private val density: Density, private val fonts: FontFamily.Resolver, private val code: Color) {
    private fun suits(density: Density, fonts: FontFamily.Resolver, code: Color) = density == this.density && fonts === this.fonts && code == this.code

    /** Widens [widths] to what the plain cells ask for, [pad] on either side. */
    fun widen(widths: IntArray, pad: Int) {
        for (row in rows) row.cells.forEachIndexed { c, w -> if (w != null) widths[c] = maxOf(widths[c], w.natural + 2 * pad) }
    }

    companion object {
        /** Cells kept for tables that are not on the page: read ahead, or
         *  scrolled away and likely to come back. A cell takes about 4 KB. */
        private const val KEPT = 240

        private val kept = LinkedHashMap<TableBlock, TableWords>()
        private var held = 0

        /** How wide the last table on a page could be: the next one will be there too. */
        @Volatile var room = 0

        val TableWords.size get() = rows.size * cols

        fun take(table: TableBlock, rows: List<List<TableCell>>, cols: Int, density: Density, fonts: FontFamily.Resolver, code: Color): TableWords =
            synchronized(kept) { kept.remove(table)?.also { held -= it.size } }?.takeIf { it.suits(density, fonts, code) }
                ?: make(rows, cols, density, fonts, code)

        fun keep(table: TableBlock, words: TableWords) = synchronized(kept) {
            kept.remove(table)?.let { held -= it.size }
            if (words.size > KEPT) return@synchronized
            kept[table] = words
            held += words.size
            val oldest = kept.entries.iterator()
            while (held > KEPT) {
                held -= oldest.next().value.size
                oldest.remove()
            }
        }

        /** Off the main thread: lays out [table]'s words for the page it will be on. */
        fun ahead(table: TableBlock, density: Density, fonts: FontFamily.Resolver, code: Color) {
            if (synchronized(kept) { kept[table]?.suits(density, fonts, code) == true }) return
            val rows = extractTableRows(table)
            val cols = rows.maxOfOrNull { it.size } ?: return
            if (rows.size * cols > KEPT) return
            val words = make(rows, cols, density, fonts, code)
            with(density) {
                val pad = PAD_X.roundToPx()
                val widths = IntArray(cols) { MIN_COLUMN.roundToPx() }
                words.widen(widths, pad)
                // Where a cell is a text of its own the columns are not known yet.
                if (room > 0 && rows.indices.all { r -> rows[r].indices.all { words.rows[r].cells[it] != null } }) {
                    tableColumns(widths, room, LEAST_WRAPPED.roundToPx())
                    for (row in words.rows) row.cells.forEachIndexed { c, w -> w?.fit(widths[c] - 2 * pad) }
                }
            }
            keep(table, words)
        }

        private fun make(rows: List<List<TableCell>>, cols: Int, density: Density, fonts: FontFamily.Resolver, code: Color): TableWords {
            val measurer = TextMeasurer(fonts, density, LayoutDirection.Ltr, cacheSize = 0)
            return TableWords(rows.mapIndexed { r, row ->
                val style = tableCellStyle(header = r == 0)
                RowWords(Array(cols) { c -> row.getOrNull(c)?.let { cell -> wordsOnly(cell, code)?.let { CellWords(it, style, cell.textAlign, measurer) } } })
            }, cols, density, fonts, code)
        }
    }
}

internal val PAD_X = 12.dp
internal val PAD_Y = 8.dp
internal val MIN_COLUMN = 72.dp
internal val LEAST_WRAPPED = 180.dp

internal val TableCell.textAlign: TextAlign get() = when (alignment) {
    TableCell.Alignment.CENTER -> TextAlign.Center
    TableCell.Alignment.RIGHT -> TextAlign.End
    else -> TextAlign.Start
}

internal fun tableCellStyle(header: Boolean) =
    sysFont(17).copy(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = if (header) FontWeight.SemiBold else FontWeight.Normal)

/** Columns that ask for [widths], in a [room] to fill: narrower where they
 *  need more ([fitTableColumns]), each a share wider where they need less. */
internal fun tableColumns(widths: IntArray, room: Int, least: Int) {
    fitTableColumns(widths, room, least)
    val natural = widths.sum()
    if (natural !in 1 until room) return
    val extra = room - natural
    for (c in widths.indices) widths[c] += extra / widths.size + if (c < extra % widths.size) 1 else 0
}
