package com.husny.autodroid

import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import kotlin.math.roundToInt

// The colour of a song's or video's cover, as the background of the car's lyrics and the phone's player.

/** YouTube's own black, where there is no colour. */
private const val BLACK = 0xFF0F0F0F.toInt()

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
    return rgb(r, g, b)
}

/** [color]'s hue with its strongest part at [value] (0..1), softened so no cover shouts: white text reads on it. */
internal fun shade(color: Int, value: Double): Int {
    val c = listOf(color shr 16 and 255, color shr 8 and 255, color and 255)
    val max = c.max().coerceAtLeast(1)
    val low = 0.24 // the weakest part keeps this much of the strongest
    val min = c.min().toDouble() / max
    val (r, g, b) = c.map { v ->
        val f = v.toDouble() / max
        val soft = if (min >= low) f else low + (f - min) * (1 - low) / (1 - min)
        (soft * value * 255).roundToInt()
    }
    return rgb(r, g, b)
}

private fun rgb(r: Int, g: Int, b: Int) = 0xFF shl 24 or (r shl 16) or (g shl 8) or b

/** A cover's colour from light to dark; black without one. */
internal class Wash(color: Int?) {
    val top = of(color, 0.345)
    val mid = of(color, 0.25)
    val low = of(color, 0.13)
    val deep = of(color, 0.08)

    private fun of(color: Int?, value: Double) = if (color == null) BLACK else shade(color, value)

    fun gradient(o: GradientDrawable.Orientation) = GradientDrawable(o, intArrayOf(top, mid, low))
}

internal val PLAIN_WASH = Wash(null)

internal fun washOf(cover: Bitmap?): Wash = if (cover == null) PLAIN_WASH else runCatching {
    val small = Bitmap.createScaledBitmap(cover, 32, 32, true).let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
    Wash(coverColor(IntArray(32 * 32).also { small.getPixels(it, 0, 32, 0, 0, 32, 32) }))
}.getOrDefault(PLAIN_WASH)
