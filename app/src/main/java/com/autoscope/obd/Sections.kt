package com.autoscope.obd

import android.content.Context
import android.content.res.Configuration
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible

/** One row of a card: a label with its value on the right and a smaller note below. With only a label it's a sentence. */
data class Line(
    val label: String, val value: String = "", val note: String = "", val alert: Boolean = false, val onClick: (() -> Unit)? = null
)

data class Section(val title: String, val lines: List<Line>) {
    constructor(title: String, text: String) : this(title, listOf(Line(text)))
}

/** Shows sections as titled cards. Rows are kept while only their text changes, so live readings don't flicker. */
class SectionList(private val container: LinearLayout) {
    private class Row(val root: View, val label: TextView, val value: TextView, val note: TextView)

    private val context: Context = container.context
    private var shape: List<Int>? = null
    private val titles = mutableListOf<TextView>()
    private val rows = mutableListOf<Row>()

    fun show(sections: List<Section>) {
        val newShape = sections.map { it.lines.size }
        if (newShape != shape) build(newShape)
        shape = newShape
        for ((view, section) in titles.zip(sections)) view.text = section.title
        for ((row, line) in rows.zip(sections.flatMap { it.lines })) fill(row, line)
    }

    private fun fill(row: Row, line: Line) {
        row.label.text = line.label
        row.value.text = line.value
        row.value.isVisible = line.value.isNotEmpty()
        row.value.setTextColor(if (line.alert) Palette.critical else Palette.text)
        row.note.text = line.note
        row.note.isVisible = line.note.isNotEmpty()
        row.root.setOnClickListener { line.onClick?.invoke() }
        row.root.isClickable = line.onClick != null
    }

    private fun build(sizes: List<Int>) {
        container.removeAllViews()
        titles.clear()
        rows.clear()
        // A label and its value end up too far apart across the whole width of a landscape screen.
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val columns = List(if (landscape && sizes.size > 1) 2 else 1) { vertical() }
        container.orientation = LinearLayout.HORIZONTAL
        for ((i, column) in columns.withIndex()) {
            container.addView(column, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(12) })
        }
        val filled = IntArray(columns.size)
        for (size in sizes) {
            val shortest = filled.indices.minByOrNull { filled[it] }!!
            filled[shortest] += size + 1
            addCard(columns[shortest], size)
        }
    }

    private fun addCard(column: LinearLayout, size: Int) {
        titles += text(R.style.CardTitle).also {
            column.addView(it, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { setMargins(dp(2), dp(6), 0, dp(6)) })
        }
        val card = vertical().apply {
            setBackgroundResource(R.drawable.card)
            setPadding(0, dp(4), 0, dp(4))
        }
        repeat(size) { i ->
            if (i > 0) card.addView(
                View(context).apply { setBackgroundColor(Palette.surfaceHigh) },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(1)).apply { marginStart = dp(14); marginEnd = dp(14) }
            )
            card.addView(row().also { rows += it }.root)
        }
        column.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })
    }

    private fun row(): Row {
        val label = text(R.style.RowLabel)
        val note = text(R.style.CardNote)
        val value = text(R.style.RowValue).apply { gravity = Gravity.END }
        val root = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            val ripple = TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)
            setBackgroundResource(ripple.resourceId)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            addView(vertical().apply { addView(label); addView(note) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(value, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(12) })
        }
        return Row(root, label, value, note)
    }

    private fun vertical() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun text(style: Int) = TextView(context, null, 0, style)
    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).toInt()
}
