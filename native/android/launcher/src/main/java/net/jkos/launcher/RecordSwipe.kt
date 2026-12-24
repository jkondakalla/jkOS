package net.jkos.launcher

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sign

/** A disc's place under a finger that has come [t] of the way to the next one, -0.5 to 0.5: it holds on, then goes all at once. */
internal fun snap(t: Float): Float = sign(t) * 0.5f * (2 * abs(t)).coerceAtMost(1f).pow(HOLD)
internal fun unsnap(at: Float): Float = sign(at) * 0.5f * (2 * abs(at)).coerceAtMost(1f).pow(1 / HOLD)
private const val HOLD = 2.2f

/**
 * The swipe through the favorites. Home hands it every swipe that begins in [zone], the whole
 * corner beside the clock out to the screen's edge, so that a thumb which misses the disc doesn't
 * open Apps or the shade. MastheadPlayer draws it.
 */
@Stable
internal class RecordSwipe {
    /** In Home's own coordinates; null while there is no record. */
    var zone: Rect? = null
    /** The disc's distance from its place, in places: 0 at rest. */
    var at by mutableFloatStateOf(0f); private set
    var held by mutableStateOf(false); private set
    /** A finger's way from one record to the next, in pixels. */
    var travel = 1f
    var many = false
    var step: (Int) -> Unit = {}
    /** Whether there is one that way. The records go round; days have a first and a last. */
    var can: (Int) -> Boolean = { true }
    private var finger = 0f
    private var stepped = false

    fun owns(p: Offset) = zone?.contains(p) == true

    fun begin() { held = true; stepped = false; finger = unsnap(at.coerceIn(-0.5f, 0.5f)) }

    fun drag(dy: Float) {
        finger += dy / travel
        while (many && finger < -0.5f && can(1)) { finger += 1f; go(1) }
        while (many && finger > 0.5f && can(-1)) { finger -= 1f; go(-1) }
        // Nowhere to go: it gives a little. At an end the finger is held close, so that turning round works at once.
        if (!many || !can(if (finger < 0) 1 else -1)) { val far = if (many) 0.15f else 0.5f; finger = finger.coerceIn(-far, far); at = finger * (0.1f / far); return }
        at = snap(finger)
    }

    /** Into the nearest place, and a short swipe is always worth one. */
    suspend fun end() {
        val by = if (finger < 0) 1 else -1
        if (many && !stepped && abs(finger) > 0.1f && can(by)) { at += by; go(by) }
        held = false
        animate(at, 0f, animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow * 1.6f)) { v, _ -> if (!held) at = v }
    }

    private fun go(by: Int) { stepped = true; step(by) }
}
