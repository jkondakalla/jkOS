package net.jkos.launcher

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Transition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.math.floor

// ── Moving between screens ───────────────────────────────────────────────────
// Three styles (Settings → Transitions):
//   slide  each screen arrives from where its gesture or key lives: Apps rises from the
//          bottom (swipe up), Settings comes in from the left (its key is bottom-left), a
//          settings page pushes sideways, the focus pause settles in.
//   eink   clear then redraw, each in three hard steps, the way a panel repaints in passes.
//   off    instant.
// Every screen carries its own stock (einkPanel) so two screens never show through each other.

const val SLIDE_MS = 280
const val EINK_MS = 320

/** Quantises progress into [n] hard steps: no tween in between, as an e-ink waveform. */
private class Steps(private val n: Int) : Easing {
    override fun transform(fraction: Float) = if (fraction >= 1f) 1f else floor(fraction * n) / n
}

private fun rank(s: Screen): Int = when (s) {
    Screen.Home -> 0
    Screen.Drawer, Screen.AddFavorite -> 1
    is Screen.Settings -> generateSequence(s.page) { settingsParent(it) }.count()
    is Screen.Code -> 8
    is Screen.Pause -> 9
}

fun AnimatedContentTransitionScope<Screen>.screenSpec(style: String): ContentTransform {
    val from = initialState
    val to = targetState
    if (style == "off") return EnterTransition.None togetherWith ExitTransition.None
    if (style == "eink") {
        // Clear, then redraw: the old screen steps out to bare paper, the new one steps in.
        val half = EINK_MS / 2
        return fadeIn(tween(half, delayMillis = half, easing = Steps(3))) togetherWith
            fadeOut(tween(half, easing = Steps(3)))
    }
    val t = tween<androidx.compose.ui.unit.IntOffset>(SLIDE_MS, easing = FastOutSlowInEasing)
    val f = tween<Float>(SLIDE_MS, easing = FastOutSlowInEasing)
    val fShort = tween<Float>(SLIDE_MS / 2)
    // Depth decides who draws on top: the deeper screen, whichever way we are going.
    return when {
        to is Screen.Pause || to is Screen.Code -> (fadeIn(f) + scaleIn(f, initialScale = 0.94f)) togetherWith fadeOut(fShort)
        from is Screen.Pause || from is Screen.Code -> fadeIn(f) togetherWith (fadeOut(f) + scaleOut(f, targetScale = 0.94f))
        // Apps: up from the bottom, back down again, over Home.
        to == Screen.Drawer -> slideInVertically(t) { it } togetherWith (fadeOut(f) + scaleOut(f, targetScale = 0.97f))
        from == Screen.Drawer -> ((fadeIn(f) + scaleIn(f, initialScale = 0.97f)) togetherWith slideOutVertically(t) { it })
        // Settings: in from the left; its pages push sideways.
        from == Screen.Home && to is Screen.Settings -> slideInHorizontally(t) { -it } togetherWith (slideOutHorizontally(t) { it / 4 } + fadeOut(f))
        from is Screen.Settings && to == Screen.Home -> ((slideInHorizontally(t) { it / 4 } + fadeIn(f)) togetherWith slideOutHorizontally(t) { -it })
        rank(to) > rank(from) -> slideInHorizontally(t) { it } togetherWith (slideOutHorizontally(t) { -it / 4 } + fadeOut(f))
        else -> ((slideInHorizontally(t) { -it / 4 } + fadeIn(f)) togetherWith slideOutHorizontally(t) { it })
    }.apply { targetContentZIndex = rank(to).toFloat() }
}

/** Draws [transition]'s screen(s), each on its own paper, moving by [style]. */
@OptIn(ExperimentalAnimationApi::class)
@Composable
fun ScreenHost(transition: Transition<Screen>, style: String, ink: Ink, texture: Int, content: @Composable (Screen) -> Unit) {
    transition.AnimatedContent(transitionSpec = { screenSpec(style) }, contentKey = { it }) { s ->
        Box(Modifier.fillMaxSize().einkPanel(ink, texture)) { content(s) }
    }
}

