package net.jkos.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex

/*
 * The top of every screen but Home. It has a real edge, and what scrolls goes under it: a folder's
 * front, hanging lower under the title, in every look. Its shoulder is round in a Journal and cut
 * straight on a Deck. Nothing fades.
 */

/** How far a flap's title part hangs over what's below. */
private val HANG = 14.dp

/** The clear room a scrolling part leaves at its top, so nothing starts out under the edge. */
fun underHeader(): Dp = HANG + 14.dp

/** The same at its foot: lists run on to the end of the screen, behind the gesture bar. */
@Composable
fun aboveFoot(): Dp = 28.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

/** The title goes back when pressed, as the Back gesture does; [back] says where to. [side] sits to its right. */
@Composable
fun PageHeader(title: String, back: String, onBack: () -> Unit, side: @Composable RowScope.() -> Unit = {}) {
    val ink = LocalInk.current
    // A tall status bar leaves empty stock under its icons: the title moves up into it, to sit in the middle.
    val rise = (WindowInsets.statusBars.asPaddingValues().calculateTopPadding() - 40.dp).coerceIn(0.dp, 10.dp)
    var tab by remember { mutableFloatStateOf(0f) }
    Row(
        Modifier.zIndex(1f).fillMaxWidth()
            .layout { m, c ->
                val p = m.measure(c)
                val up = rise.roundToPx()
                layout(p.width, p.height - up - HANG.roundToPx()) { p.place(0, -up) }
            }
            .drawBehind {
                // Kept to its own page, or its ends would show while the page slides.
                clipRect(0f, -400.dp.toPx(), size.width, size.height + 40.dp.toPx()) {
                    folder(ink, flap(tab, size.height - HANG.toPx(), size.height, sharp = ink.deck))
                }
            },
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier.onSizeChanged { tab = it.width.toFloat() }.tap(label = "$title. $back", onClick = onBack)
                .heightIn(min = 64.dp).padding(start = 26.dp, end = 26.dp, bottom = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            T(title, Modifier.semantics { heading() }, size = 28.sp, family = headingFace(), weight = FontWeight.SemiBold, maxLines = 1, fx = Fx.Press)
        }
        Row(
            Modifier.weight(1f).heightIn(min = 50.dp).padding(start = 22.dp, end = 20.dp, top = 5.dp, bottom = 5.dp),
            Arrangement.End, Alignment.CenterVertically, side,
        )
    }
}

/** The folder's lower edge: down round the title, then a shoulder up to the rest. Closed far above the screen. */
private fun DrawScope.flap(tab: Float, high: Float, low: Float, sharp: Boolean) = Path().apply {
    val r = 9.dp.toPx(); val slope = 12.dp.toPx(); val line = 1.dp.toPx()
    val far = 400.dp.toPx(); val out = 40.dp.toPx()
    moveTo(-out, -far); lineTo(-out, low - line)
    if (sharp) {
        lineTo(tab, low - line)
        lineTo(tab + low - high, high - line)
    } else {
        lineTo(tab - r, low - line)
        quadraticTo(tab, low - line, tab + r * 0.6f, low - line - r * 0.7f)
        lineTo(tab + slope - r * 0.2f, high + r * 0.5f - line)
        quadraticTo(tab + slope + r * 0.5f, high - line, tab + slope + r * 1.6f, high - line)
    }
    lineTo(size.width + out, high - line); lineTo(size.width + out, -far); close()
}

/** A sheet of stock: its shadow on what's under it, its face, the cut edge catching light, the inked line. */
private fun DrawScope.folder(ink: Ink, shape: Path) {
    val shade = if (ink.dark) Color.Black else ink.ink
    for (i in 1..7) translate(i * 0.3f.dp.toPx(), i * 1.1f.dp.toPx()) { drawPath(shape, shade.copy(alpha = 0.045f)) }
    drawPath(shape, ink.paper2)
    translate(0f, -2.2f.dp.toPx()) { drawPath(shape, Color.White.copy(alpha = if (ink.dark) 0.08f else if (ink.deck) 0.3f else 0.5f), style = Stroke(1.4f.dp.toPx())) }
    drawPath(shape, ink.ink.copy(alpha = 0.82f), style = Stroke(2.dp.toPx()))
}
