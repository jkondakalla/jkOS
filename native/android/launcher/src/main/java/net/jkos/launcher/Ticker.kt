package net.jkos.launcher

import android.content.Context
import androidx.compose.foundation.MarqueeAnimationMode
import androidx.compose.foundation.MarqueeSpacing
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.jkos.launcher.jkos.News
import net.jkos.launcher.jkos.Story

/** What News' own settings say about the headline on Home. Kept apart from [Config]: another screen writes it. */
object Ticker {
    var on by mutableStateOf(true); private set
    var every by mutableIntStateOf(15); private set
    var following by mutableStateOf(false); private set

    private fun sp(c: Context) = c.getSharedPreferences("news", Context.MODE_PRIVATE)

    fun init(c: Context) = sp(c).let { on = it.getBoolean("on", true); every = it.getInt("every", 15); following = it.getBoolean("following", false) }

    fun set(c: Context, on: Boolean = this.on, every: Int = this.every, following: Boolean = this.following) {
        if (following != this.following) News.again()
        this.on = on; this.every = every; this.following = following
        sp(c).edit().putBoolean("on", on).putInt("every", every).putBoolean("following", following).apply()
    }
}

/**
 * The headline running by, in the masthead's right end. It is one line that never sits still for
 * long, so the whole of it gets read in a slot a third its length. Android's "Remove animations"
 * stops it, and then it ends in an ellipsis. A tap opens the article; a hold tells it in full, and goes
 * through the others ([NewsPeek]).
 */
@Composable
internal fun Headline(s: Story, all: List<Story>, peek: NewsPeek, modifier: Modifier, open: () -> Unit, pick: (Story) -> Unit, news: () -> Unit) {
    val ink = LocalInk.current
    Box(
        modifier.fillMaxHeight().newsTouch(s, all, peek, open, pick)
            .semantics {
                contentDescription = "${s.source}: ${s.title}. Opens the article"
                onClick { open(); true }
                val next = all.getOrNull(all.indexOfFirst { it.id == s.id } + 1) ?: all.firstOrNull()
                customActions = listOfNotNull(
                    if (next != null && next.id != s.id) CustomAccessibilityAction("Next headline") { pick(next); true } else null,
                    CustomAccessibilityAction("All the news") { news(); true })
            }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // It comes in and goes out at the slot's ends, not cut mid-letter.
                val e = 14.dp.toPx() / size.width
                drawRect(Brush.horizontalGradient(0f to Color.Transparent, e to Color.Black, 1f - e to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        key(s.id) {
            Row(
                Modifier.basicMarquee(iterations = Int.MAX_VALUE, animationMode = MarqueeAnimationMode.Immediately, repeatDelayMillis = 1_600,
                    initialDelayMillis = 1_600, spacing = MarqueeSpacing(56.dp), velocity = 34.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(14.dp))
                T(s.source, size = 13.sp, weight = FontWeight.SemiBold, color = ink.accent, maxLines = 1)
                Spacer(Modifier.width(8.dp))
                T(s.title, size = 16.sp, weight = FontWeight.Medium, role = Role.Title, maxLines = 1)
            }
        }
    }
}
