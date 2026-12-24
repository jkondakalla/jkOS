package net.jkos.launcher

import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * A story's photo as a print on its page. It lies behind the headline, so two things must hold for any
 * photo there is: the words stay readable on every part of it, and it makes no patch of its own light.
 * Both come from how it is toned, not from how the photo happens to look.
 */

/** The least contrast the words keep against a photo behind them: WCAG's for small text, and a little. */
internal const val READABLE = 4.7f

internal fun contrast(a: Color, b: Color): Float { val x = a.luminance(); val y = b.luminance(); return (max(x, y) + 0.05f) / (minOf(x, y) + 0.05f) }

/** What a photo's black, its average and its white become on [page]: the average is the page itself. */
internal class Tones(val black: Color, val page: Color, val white: Color) {
    companion object {
        fun of(page: Color, ink: Color): Tones {
            // Toward the ink only as far as the ink can still be read on it; away from it there is no such limit.
            var t = 0.5f
            while (t > 0f && contrast(lerp(page, ink, t), ink) < READABLE) t -= 0.01f
            val near = lerp(page, ink, max(t, 0f))
            return if (ink.luminance() > page.luminance()) Tones(lerp(page, Color.Black, 0.6f), page, near) else Tones(near, page, lerp(page, Color.White, 0.55f))
        }
    }
}

/** Where to cut [w] columns' worth of detail down to [n]: the piece with the most going on, a little for the middle's sake. PURE. */
internal fun cut(detail: FloatArray, n: Int): Int {
    if (n >= detail.size) return 0
    val all = detail.sum().coerceAtLeast(1e-6f)
    fun worth(at: Int): Float {
        var sum = 0f
        for (i in 0 until n) sum += detail[at + i] / all * (1f - 0.5f * abs((i + 0.5f) / n - 0.55f) * 2)
        return sum - 0.12f * abs((at + n / 2f) / detail.size - 0.5f) * 2
    }
    return (0..detail.size - n).maxBy(::worth)
}

/**
 * [px], [w] wide, toned and faded out to nothing at every edge. Light that covers a wide part of the photo
 * is taken off, so what is left is its shapes, as bright on average as the page they lie on. PURE.
 */
internal fun press(px: IntArray, w: Int, h: Int, tones: Tones): IntArray {
    val lum = FloatArray(px.size) { i -> val p = px[i]; ((p shr 16 and 255) * 0.3f + (p shr 8 and 255) * 0.59f + (p and 255) * 0.11f) / 255f }
    // Sums from the corner, for the mean of any square at once.
    val sums = DoubleArray((w + 1) * (h + 1))
    for (y in 0 until h) { var row = 0.0; for (x in 0 until w) { row += lum[y * w + x]; sums[(y + 1) * (w + 1) + x + 1] = sums[y * (w + 1) + x + 1] + row } }
    val r = w / 7
    fun around(x: Int, y: Int): Float {
        val x0 = max(0, x - r); val x1 = minOf(w, x + r + 1); val y0 = max(0, y - r); val y1 = minOf(h, y + r + 1)
        return ((sums[y1 * (w + 1) + x1] - sums[y0 * (w + 1) + x1] - sums[y1 * (w + 1) + x0] + sums[y0 * (w + 1) + x0]) / ((x1 - x0) * (y1 - y0))).toFloat()
    }
    val mean = (sums.last() / px.size).toFloat()
    val v = FloatArray(px.size) { i -> lum[i] - mean - EVEN * (around(i % w, i / w) - mean) }
    val spread = sqrt(v.sumOf { (it * it).toDouble() } / v.size).toFloat()
    val gain = 0.5f / (2f * spread.coerceAtLeast(0.06f))

    val lo = tones.black.toArgb(); val mid = tones.page.toArgb(); val hi = tones.white.toArgb()
    val out = IntArray(px.size)
    for (y in 0 until h) for (x in 0 until w) {
        val i = y * w + x; val p = px[i]
        val a = smooth((1f - hypot((x + 0.5f) / w - 0.56f, ((y + 0.5f) / h - 0.47f)) / 0.5f) / 0.62f) * smooth((w - x) / (w * 0.1f)) * smooth(y / (h * 0.12f)) * smooth((h - y) / (h * 0.12f))
        if (a <= 0f) continue
        var c = 0
        for (s in intArrayOf(16, 8, 0)) {
            // Each channel keeps between its own three tones, so no colour in a photo leaves them either.
            val t = (0.5f + v[i] * gain + ((p shr s and 255) / 255f - lum[i]) * COLOUR).coerceIn(0f, 1f)
            val m = mid shr s and 255
            val e = if (t < 0.5f) lo shr s and 255 else hi shr s and 255
            c = c or ((m + (e - m) * abs(t - 0.5f) * 2).roundToInt() shl s)
        }
        out[i] = ((a * 255).roundToInt() shl 24) or c
    }
    return out
}
/** How much of the photo's broad light and shade is taken off, and how much of its colour stays. */
private const val EVEN = 0.7f
private const val COLOUR = 0.45f
private fun smooth(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

/** [photo] printed for a place of [w] by [h] pixels. Heavy: not on the main thread. */
internal fun printed(photo: Bitmap, w: Int, h: Int, tones: Tones): ImageBitmap {
    // Sharper than this it is not: it lies behind words, and is made anew whenever the look changes.
    val k = minOf(1f, 560f / w); val ow = (w * k).roundToInt().coerceAtLeast(8); val oh = (h * k).roundToInt().coerceAtLeast(8)
    val scale = max(ow / photo.width.toFloat(), oh / photo.height.toFloat())
    val cw = (ow / scale).roundToInt().coerceIn(1, photo.width); val ch = (oh / scale).roundToInt().coerceIn(1, photo.height)
    val sw = 96; val sh = 54
    val small = IntArray(sw * sh).also { Bitmap.createScaledBitmap(photo, sw, sh, true).getPixels(it, 0, sw, 0, 0, sw, sh) }
    fun g(x: Int, y: Int) = small[y * sw + x] shr 8 and 255
    val detail = FloatArray(sw) { x -> if (x == 0) 0f else (1 until sh).sumOf { y -> abs(g(x, y) - g(x - 1, y)) + abs(g(x, y) - g(x, y - 1)) }.toFloat() }
    val left = (cut(detail, (cw * sw / photo.width).coerceIn(1, sw)) * photo.width / sw).coerceIn(0, photo.width - cw)
    val top = ((photo.height - ch) * 0.3f).roundToInt()   // what it is of is seldom at the foot
    val piece = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
    android.graphics.Canvas(piece).drawBitmap(photo, Rect(left, top, left + cw, top + ch), Rect(0, 0, ow, oh), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    val px = IntArray(ow * oh); piece.getPixels(px, 0, ow, 0, 0, ow, oh)
    return Bitmap.createBitmap(press(px, ow, oh, tones), ow, oh, Bitmap.Config.ARGB_8888).asImageBitmap()
}
