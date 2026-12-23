package net.jkos.launcher

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * One layer below the glass, on the dark faces: the panel sits a little deeper than the phone's
 * frame, which shades its edges, and the glass over it holds a trace of light. It is only depth:
 * no outline, and nothing done to the marks themselves. Goes once over everything, so it stays
 * still while screens move under it.
 */
fun Modifier.glass(ink: Ink, on: Boolean): Modifier = if (!on || !ink.dark) this else drawWithCache {
    val w = size.width; val h = size.height
    // Eased, so the shade has no line where it ends.
    fun shade(a: Float) = arrayOf(0f to a, 0.25f to a * 0.56f, 0.5f to a * 0.25f, 0.75f to a * 0.06f, 1f to 0f)
        .map { (x, v) -> x to Color.Black.copy(alpha = v) }.toTypedArray()
    fun edge(a: Float, from: Offset, to: Offset) = Brush.linearGradient(*shade(a), start = from, end = to)
    fun px(d: Dp) = d.toPx()
    val edges = listOf(
        edge(0.42f, Offset.Zero, Offset(0f, px(44.dp))),
        edge(0.24f, Offset(0f, h), Offset(0f, h - px(28.dp))),
        edge(0.26f, Offset.Zero, Offset(px(18.dp), 0f)),
        edge(0.26f, Offset(w, 0f), Offset(w - px(18.dp), 0f)),
    )
    val light = Brush.linearGradient(
        0f to Color.White.copy(alpha = 0.035f), 0.5f to Color.White.copy(alpha = 0.012f), 1f to Color.Transparent,
        start = Offset(w, 0f), end = Offset(w * 0.25f, h * 0.55f),
    )
    onDrawWithContent {
        drawContent()
        edges.forEach { drawRect(it) }
        drawRect(light)
    }
}
