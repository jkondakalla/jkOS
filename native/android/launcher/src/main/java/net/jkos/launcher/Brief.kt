package net.jkos.launcher

import androidx.compose.ui.graphics.Color

/** The room a widget is asked to look best in, in Claude's own names for its sizes. */
enum class WidgetSize(val label: String, val words: String) {
    Small("Small", "small, about 179 × 204 dp"), Wide("Wide", "wide, about 370 × 204 dp"),
    Tall("Tall", "tall, about 179 × 312 dp"), Large("Large", "large, about 370 × 312 dp"),
}

/**
 * jkOS Launcher's look, written down for Claude's Android widget maker: what to build, then the
 * face in words and hex. Claude lets the look a person names win over its own taste, and its
 * widgets take a day and a night colour, so the brief gives both: this face, and its opposite
 * number for when the face changes. It says nothing about the person or what's on their Home.
 */
fun claudeBrief(want: String, size: WidgetSize, c: Config, ink: Ink): String {
    val day = if (ink.dark) Looks.ink(Looks.face(ink.deck, false), c.scheme) else ink
    val night = if (ink.dark) ink else Looks.ink(Looks.face(ink.deck, true), c.scheme)
    fun hex(x: Color) = "#%06X".format(x.argbInt() and 0xFFFFFF)
    fun pair(what: String, f: (Ink) -> Color) = "- $what: ${hex(f(day))} day, ${hex(f(night))} night"
    val type = if (c.worn().type == "jkos") "Serif, semi-bold, for names and headings; Monospace for every time, number and figure"
    else "Monospace for everything"
    return """
Make me an Android Home screen widget: ${want.trim().ifEmpty { "(say what it should show)" }}

It goes on my home screen, jkOS Launcher, which looks like ${if (ink.deck) "a small device's screen, moss green by day and true black by night" else "ink on cardstock"}. Make it look like a part of that, in exactly these colors. This is the look I want, so please keep to it over your usual style.

Colors, each a day and night pair:
${pair("Ground, flat") { it.card }}
${pair("Second tone, for a box or an empty track") { it.paper2 }}
${pair("Ink, for text and lines") { it.ink }}
${pair("Soft ink, for labels and past things") { it.muted }}
${pair("Accent, only on what matters now") { it.accent }}
${pair("Second accent, sparingly") { it.secondary }}
${pair("Late or wrong") { it.danger }}

Style:
- Type: $type.
- The label at the top is small spaced capitals in soft ink. The main figure is large and in ink or the accent.
- Flat, like print: no gradients, shadows, glows, transparency or photos.
- Corners of 8 dp or less. Buttons are rectangles with a 2 dp ink outline, filled with ink when they are the main one. No pills or discs.
- Dotted 2 dp lines between rows, not boxes.
- Any symbol is pixel art on a 16 × 16 grid of square cells, one hue in two tones with an ink outline.
- Bars and progress are rows of square blocks.
- No border round the widget: my launcher draws the frame.

It should look its best ${size.words}, and still work at the other sizes.
""".trim()
}
