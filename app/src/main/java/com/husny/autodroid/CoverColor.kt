package com.husny.autodroid

import android.graphics.Bitmap
import kotlin.math.roundToInt

// The colours of a song's screen in the car, from its cover.

/** The colour that stands out in [pixels]: the mean of the hue with the most colour in it; null for a cover with hardly any. */
internal fun coverColor(pixels: IntArray): Int? {
    val weight = DoubleArray(12)
    val sum = Array(12) { DoubleArray(3) }
    for (p in pixels) {
        val r = p shr 16 and 255
        val g = p shr 8 and 255
        val b = p and 255
        val max = maxOf(r, g, b)
        val range = max - minOf(r, g, b)
        if (max < 40 || range < max * 0.18) continue // black bars, white, greys
        val hue = when (max) { r -> (g - b).toDouble() / range + 6; g -> (b - r).toDouble() / range + 2; else -> (r - g).toDouble() / range + 4 } % 6
        val i = (hue * 2).toInt().coerceIn(0, 11)
        val w = range / 255.0
        weight[i] += w
        sum[i][0] += r * w; sum[i][1] += g * w; sum[i][2] += b * w
    }
    val i = weight.indices.maxBy { weight[it] }
    if (weight[i] < pixels.size * 0.01) return null
    val (r, g, b) = sum[i].map { (it / weight[i]).roundToInt() }
    return 0xFF shl 24 or (r shl 16) or (g shl 8) or b
}

/** What a song's buttons are drawn in: [light], a pale tone of its cover's colour, and [dark], a deep one that reads on it. */
internal class Accent(color: Int?) {
    val light = tone(color, 0.64, 1.0) ?: 0xFFE8EAED.toInt()
    val dark = tone(color, 0.04, 0.30) ?: 0xFF202124.toInt()

    /** [color]'s hue between [low] and [high] of full light: every cover's comes out equally bright. */
    private fun tone(color: Int?, low: Double, high: Double): Int? {
        val c = listOf(color ?: return null, color shl 8, color shl 16).map { it shr 16 and 255 }
        val min = c.min()
        val range = (c.max() - min).coerceAtLeast(1)
        return c.fold(0xFF) { all, v -> all shl 8 or ((low + (high - low) * (v - min) / range) * 255).roundToInt() }
    }
}

internal val PLAIN = Accent(null)

internal fun accentOf(cover: Bitmap?): Accent = if (cover == null) PLAIN else runCatching {
    Accent(coverColor(IntArray(32 * 32).also { tiny(cover, 32).getPixels(it, 0, 32, 0, 0, 32, 32) }))
}.getOrDefault(PLAIN)

/** Very small: after a few steps down, drawn large again, only its colours are left, a blur that costs nothing. */
internal fun tiny(cover: Bitmap, side: Int): Bitmap =
    Bitmap.createScaledBitmap(cover, side, side, true).let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
