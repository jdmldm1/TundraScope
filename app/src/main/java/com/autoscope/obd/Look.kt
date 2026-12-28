package com.autoscope.obd

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow

/** The colours from colors.xml, for anything drawn or coloured in code. */
object Palette {
    var background = 0; private set
    var surface = 0; private set
    var surfaceHigh = 0; private set
    var outline = 0; private set
    var text = 0; private set
    var textDim = 0; private set
    var textFaint = 0; private set
    var brand = 0; private set
    var good = 0; private set
    var advisory = 0; private set
    var critical = 0; private set
    var speedLine = 0; private set
    var night = 0; private set

    /** Gauge arcs and readouts. Chosen on the settings page. */
    val accent = MutableStateFlow(0)

    fun load(context: Context) {
        fun color(id: Int) = ContextCompat.getColor(context, id)
        background = color(R.color.background)
        surface = color(R.color.surface)
        surfaceHigh = color(R.color.surface_high)
        outline = color(R.color.outline)
        text = color(R.color.text)
        textDim = color(R.color.text_dim)
        textFaint = color(R.color.text_faint)
        brand = color(R.color.brand)
        good = color(R.color.good)
        advisory = color(R.color.advisory)
        critical = color(R.color.critical)
        speedLine = color(R.color.accent_blue)
        night = color(R.color.night)
        accent.value = color(R.color.accent_white)
    }

    fun of(alert: Alert?): Int? = when (alert?.severity) {
        null -> null
        Severity.ADVISORY -> advisory
        else -> critical
    }
}

object Fonts {
    val digits: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    val label: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

/** A small, dim label above a figure, for one text view. */
fun figure(label: String, value: String): CharSequence = SpannableStringBuilder("$label\n$value").apply {
    dim(0, label.length)
    setSpan(RelativeSizeSpan(0.52f), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

private val HEADING = Regex("(?m)^[A-Z][A-Z0-9 ,&/]+$")

/** Sets lines written entirely in capitals apart as headings. */
fun withHeadings(text: String): CharSequence = SpannableStringBuilder(text).apply {
    for (heading in HEADING.findAll(text)) {
        dim(heading.range.first, heading.range.last + 1)
        setSpan(RelativeSizeSpan(0.82f), heading.range.first, heading.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

private fun SpannableStringBuilder.dim(from: Int, to: Int) {
    setSpan(ForegroundColorSpan(Palette.textDim), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    setSpan(TypefaceSpan("sans-serif-medium"), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}
