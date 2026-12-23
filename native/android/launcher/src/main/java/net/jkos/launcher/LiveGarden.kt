package net.jkos.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import java.util.PriorityQueue
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * The rake: how many teeth, how far apart, and how wide a furrow each leaves, in dp. It is just as wide as the grid
 * of [Ways], so two lanes side by side leave nothing between them, and every furrow is one GAP from the next one.
 */
internal object Rake { const val TEETH = 6; const val GAP = 12f; const val LINE = 6.2f; const val WIDE = TEETH * GAP }

/** One pass of the rake: straights and round bends, in dp, from off the screen to off the screen. */
internal class Pass(private var x: Float, private var y: Float, /** Degrees from east, clockwise. */ private var heading: Float, build: Pass.() -> Unit) {
    private class Leg(val at: Offset, val heading: Float, val long: Float, val r: Float, val sweep: Float)
    private val legs = mutableListOf<Leg>()
    /** Where the pass is about to cross itself: up to there it must be lying in the sand first. */
    val cuts = mutableListOf<Float>()
    var long = 0f; private set
    init { build(); cuts += long }

    fun go(d: Float) { if (d < 0.01f) return; add(Leg(Offset(x, y), heading, d, 0f, 0f)); x += dx(heading) * d; y += dy(heading) * d }
    /** Round to the right, or to the left if [sweep] is negative. */
    fun bend(r: Float, sweep: Float) {
        val side = if (sweep > 0) 1f else -1f; val c = Offset(x - dy(heading) * r * side, y + dx(heading) * r * side)
        add(Leg(c, heading, (r * abs(sweep) * PI / 180).toFloat(), r, sweep)); heading += sweep
        x = c.x + dy(heading) * r * side; y = c.y - dx(heading) * r * side
    }
    fun cut() { cuts += long }
    private fun add(l: Leg) { legs += l; long += l.long }

    /** The line a tooth [o] to the right of the middle leaves between two places along the pass. */
    fun trace(from: Float, to: Float, o: Float, u: Float, into: Path = Path()): Path {
        into.rewind(); var s = 0f; var first = true
        for (l in legs) {
            val a = ((from - s) / l.long).coerceIn(0f, 1f); val b = ((to - s) / l.long).coerceIn(0f, 1f); s += l.long
            if (b <= a) continue
            if (l.r == 0f) {
                val p = l.at + Offset(-dy(l.heading), dx(l.heading)) * o; val d = Offset(dx(l.heading), dy(l.heading)) * l.long
                if (first) into.moveTo((p.x + d.x * a) * u, (p.y + d.y * a) * u)
                into.lineTo((p.x + d.x * b) * u, (p.y + d.y * b) * u)
            } else {
                val side = if (l.sweep > 0) 1f else -1f; val r = (l.r - o * side) * u
                into.arcTo(RectF(l.at.x * u - r, l.at.y * u - r, l.at.x * u + r, l.at.y * u + r), l.heading - 90f * side + l.sweep * a, l.sweep * (b - a), first)
            }
            first = false
        }
        return into
    }
    /** Where the rake is after [d], and which way it goes. */
    fun at(d: Float): Pair<Offset, Float> {
        var s = 0f
        for (l in legs) {
            if (d <= s + l.long || l === legs.last()) {
                val t = ((d - s) / l.long).coerceIn(0f, 1f); if (l.r == 0f) return l.at + Offset(dx(l.heading), dy(l.heading)) * (l.long * t) to l.heading
                val side = if (l.sweep > 0) 1f else -1f; val h = l.heading + l.sweep * t
                return l.at + Offset(dy(h), -dx(h)) * (l.r * side) to h
            }
            s += l.long
        }
        error("no legs")
    }

    companion object {
        private fun dx(a: Float) = cos(a * PI / 180).toFloat()
        private fun dy(a: Float) = sin(a * PI / 180).toFloat()
    }
}

/**
 * Where the rake goes. A grid lies over the screen with the record at one of its crossings, and three to five small
 * stones on others. For each pass two places on the edge are drawn, and the way between them is the cheapest one:
 * every crossing costs a little more or less by chance, so that it wanders; turning costs; and where an earlier pass left a
 * curve it costs a good deal, so the rake goes round that, or straight over it, but never turns in it. Where the way
 * runs past a stone it may go once right round before it goes on. Two passes in three are drawn to the record, and go
 * round that once or twice.
 */
internal class Ways(private val rnd: Random, stones: Random = rnd) {
    /** [kind] is a shape of [LockGarden.rock]'s. */
    class Stone(val x: Int, val y: Int, val kind: Int, val size: Float) { val at get() = place(x, y); /** One gap inside the innermost furrow of a pass going round. */ val ring get() = CELL - Rake.WIDE / 2 - Rake.GAP / 2 }
    private class Node(val x: Int, val y: Int, val way: Int, val cost: Float, val total: Float, val from: Node?)

    val stones: List<Stone>
    /** Crossings where one of the last passes turned, and how many passes ago. */
    private val curves = mutableMapOf<Pair<Int, Int>, Int>()

    init {
        // Whole on the screen, and outside the ring the rake draws round the record.
        val room = (1 - ACROSS..ACROSS - 1).flatMap { x -> (UP..DOWN).map { x to it } }.filter { (x, y) -> clear(x, y) && (place(x, y) - LockPlan.disc).getDistance() > 2 * CELL + 64f && LockPlan.free(place(x, y), 28f) }.shuffled(stones)
        val laid = mutableListOf<Stone>(); val many = stones.nextInt(3, 6)
        for ((x, y) in room) {
            if (laid.size == many) break
            // Room for the rake between any two, and no two on one level: they would look like eyes.
            if (laid.any { it.y == y || maxOf(abs(it.x - x), abs(it.y - y)) < 2 }) continue
            laid += Stone(x, y, laid.size % 3, 0.55f + stones.nextFloat() * 0.18f)
        }
        this.stones = laid
    }

    /** Whether the rake can pass over a crossing: off the record and the phone's button. */
    private fun clear(x: Int, y: Int) = place(x, y).let { (it - LockPlan.disc).getDistance() > 2 * CELL - 1f && (it - LockPlan.wallet).getDistance() > 78f }
    private fun open(x: Int, y: Int) = clear(x, y) && stones.none { it.x == x && it.y == y }

    fun next(): Pass {
        val drawn = rnd.nextFloat() < 0.68f
        repeat(80) { way(edge(), edge(), drawn)?.let { return it } }
        // Hemmed in, which these stones never are: straight across the top.
        return Pass(-34f, place(0, UP).y, 0f) { go(500f) }
    }

    /** A crossing on the edge, and the way in from there: 0 right, 1 down, 2 left, 3 up. The long sides come up more often. */
    private fun edge(): Triple<Int, Int, Int> {
        while (true) {
            val side = rnd.nextInt(6)
            val (x, y, w) = when { side < 2 -> Triple(-ACROSS, rnd.nextInt(UP, DOWN + 1), 0); side < 4 -> Triple(ACROSS, rnd.nextInt(UP, DOWN + 1), 2); side == 4 -> Triple(rnd.nextInt(-ACROSS, ACROSS + 1), UP, 1); else -> Triple(rnd.nextInt(-ACROSS, ACROSS + 1), DOWN, 3) }
            if (open(x, y)) return Triple(x, y, w)
        }
    }

    private fun way(a: Triple<Int, Int, Int>, b: Triple<Int, Int, Int>, drawn: Boolean): Pass? {
        if (abs(a.first - b.first) + abs(a.second - b.second) < 3) return null
        val out = (b.third + 2) % 4
        val ends = { way: Int, turned: Boolean -> way == out || (!turned && (way + 2) % 4 != out) }
        if (drawn) {
            // By the record on one of its four sides, going past it, so that it can swing round.
            val q = rnd.nextInt(4); val by = Triple(2 * DX[q], 2 * DY[q], (q + (if (rnd.nextBoolean()) 1 else 3)) % 4)
            val to = search(a, by.first, by.second, emptySet()) { way, _ -> way == by.third } ?: return null
            val on = search(by, b.first, b.second, to.map { it.x to it.y }.toSet(), ends) ?: return null
            if (on.size > 1 && on[1].way != by.third) return null
            return pass(to + on.drop(1), out)
        }
        return search(a, b.first, b.second, emptySet(), ends)?.let { pass(it, out) }
    }

    /** The cheapest way from [a] to a crossing, over none of [not], if it gets there going a way that [ends] will have. */
    private fun search(a: Triple<Int, Int, Int>, tx: Int, ty: Int, not: Set<Pair<Int, Int>>, ends: (Int, Boolean) -> Boolean): List<Node>? {
        val chance = HashMap<Pair<Int, Int>, Float>(); val best = HashMap<Pair<Triple<Int, Int, Int>, Boolean>, Float>()
        val next = PriorityQueue<Node>(compareBy { it.total })
        fun far(x: Int, y: Int) = (abs(x - tx) + abs(y - ty)) * 0.5f
        next += Node(a.first, a.second, a.third, 0f, far(a.first, a.second), null)
        while (true) {
            val n = next.poll() ?: return null
            val turned = n.from != null && n.from.way != n.way
            if (n.x == tx && n.y == ty) { if (ends(n.way, turned)) return generateSequence(n) { it.from }.toList().asReversed() else continue }
            val here = Triple(n.x, n.y, n.way) to turned
            if ((best[here] ?: Float.MAX_VALUE) <= n.cost) continue
            best[here] = n.cost
            for (w in 0..3) {
                // A bend is a whole cell wide, so there can't be one at each of two crossings in a row: the rake is too wide to turn closer.
                if ((w + 2) % 4 == n.way || (turned && w != n.way)) continue
                val x = n.x + DX[w]; val y = n.y + DY[w]
                if (abs(x) > ACROSS || y !in UP..DOWN || !open(x, y) || (x to y) in not) continue
                var cost = n.cost + 0.5f + chance.getOrPut(x to y) { rnd.nextFloat().let { it * it * 3.2f } }
                if (w != n.way) cost += 0.7f + (if ((n.x to n.y) in curves) 4f else 0f)
                if ((x to y) in curves) cost += 1.6f
                // Never over its own way: a line can't be raked under itself.
                if (generateSequence(n) { it.from }.any { it.x == x && it.y == y }) continue
                next += Node(x, y, w, cost, cost + far(x, y), n)
            }
        }
    }

    /** The way as one stroke: every bend a cell wide, and now and then once round. */
    private fun pass(nodes: List<Node>, out: Int): Pass {
        val n = nodes.size; fun way(i: Int) = if (i < n - 1) nodes[i + 1].way else out
        val turns = (0 until n).map { i -> val before = if (i == 0) nodes[0].way else nodes[i].way; ((way(i) - before + 5) % 4 - 1) } // -1 left, 1 right
        var loops = 0
        val rounds = turns.mapIndexed { i, t -> if (t != 0) null else round(nodes[i].x, nodes[i].y, way(i), loops < 2)?.also { loops++ } }
        val r = turns.map { if (it == 0) 0f else CELL }
        curves.entries.removeAll { it.value >= KEPT }; curves.keys.toList().forEach { curves[it] = curves[it]!! + 1 }
        turns.forEachIndexed { i, t -> if (t != 0) curves[nodes[i].x to nodes[i].y] = 0 }
        val first = place(nodes[0].x, nodes[0].y); val w0 = nodes[0].way
        return Pass(first.x - DX[w0] * OFF, first.y - DY[w0] * OFF, w0 * 90f) {
            var left = OFF
            for (i in 0 until n) {
                go(left - r[i]); if (r[i] > 0) bend(r[i], 90f * turns[i])
                else rounds[i]?.let { (at, side, times) -> cut(); repeat(2 * times) { bend(at, 180f * side); cut() } }
                left = (if (i == n - 1) OFF else CELL) - r[i]
            }
            go(left)
        }
    }

    /** Something to go right round from here, going [w]: how wide, on which side, and how many times. */
    private fun round(x: Int, y: Int, w: Int, more: Boolean): Triple<Float, Float, Int>? {
        for (side in listOf(1, -1)) {
            val q = (w + side + 4) % 4
            val s = stones.firstOrNull { it.x == x + DX[q] && it.y == y + DY[q] }
            if (more && s != null && rnd.nextFloat() < 0.6f && (-1..1).all { a -> (-1..1).all { b -> (a == 0 && b == 0) || clear(s.x + a, s.y + b) } }) return Triple(CELL, side.toFloat(), 1)
            if (x + 2 * DX[q] == 0 && y + 2 * DY[q] == 0 && rnd.nextFloat() < 0.92f) return Triple(2 * CELL, side.toFloat(), if (rnd.nextInt(3) == 0) 2 else 1)
        }
        return null
    }

    companion object {
        const val CELL = Rake.WIDE
        private const val ACROSS = 3; private const val UP = -9; private const val DOWN = 3
        private const val KEPT = 5
        private const val OFF = 2 * CELL
        private val DX = intArrayOf(1, 0, -1, 0); private val DY = intArrayOf(0, 1, 0, -1)
        fun place(x: Int, y: Int) = LockPlan.disc + Offset(x * CELL, y * CELL)
    }
}

/**
 * The garden, being raked. No rake is seen, only what it does: the sand it pushes heaps up before the teeth and spills
 * over at the sides; behind them lie clean furrows, and what was raked there before is gone under. It goes at the
 * speed of the record's edge, as if the record drew it along, and when one pass leaves the screen the next one comes in.
 *
 * The stones lie where they do for a day. Where the rake goes is [Ways]' to say.
 *
 * The passes that are done are a picture; only the one being raked is drawn, and is laid into the picture when it's whole.
 */
internal class LiveGarden(w: Int, h: Int, ink: Ink, texture: Int, chip: Boolean, day: Long = System.currentTimeMillis() / 86_400_000L) : LivePicture(w, h, ink, chip, 86f) {
    private val t = LockGarden.tones(ink)
    /** Black sand: a heap of it would be a hole, so it is drawn in the ridges' color. */
    private val night = ink.deck && ink.dark
    private class Piece(val pass: Pass, val from: Float, val to: Float)
    /** Shown on the graphics chip; worked on in memory. */
    private val sand: Bitmap = Wallpaper.paint(w, h, ink.copy(paper = t.sand), texture)
    private val work = Tools(sand)
    private val ways = Ways(Random(System.nanoTime()), Random(day))
    /** Raked level, the record's furrows round it, and a few passes over that. */
    private val ground: Bitmap = sand.copy(Bitmap.Config.ARGB_8888, true).also { b ->
        val c = Canvas(b); work.line.strokeWidth = Rake.LINE * 0.62f * u
        var y = LockPlan.disc.y - 62.5f * Rake.GAP; while (y < 1010f) { c.drawLine(0f, y * u, w.toFloat(), y * u, work.line); y += Rake.GAP }
        work.line.strokeWidth = Rake.LINE * u
        repeat(6) { val p = ways.next(); var a = 0f; for (z in p.cuts) { work.rake(c, Piece(p, a, z), false); a = z } }
    }
    private val sandUp = copy(sand); private var up = copy(ground)
    private val live = Tools(sandUp)
    private var pass = ways.next(); private var cut = 0; private var s = 0f
    /** Whole, but not in the picture yet. */
    private val whole = mutableListOf<Piece>()
    private val hand = if (chip) Executors.newSingleThreadExecutor() else null
    private val main = if (chip) Handler(Looper.getMainLooper()) else null
    private var shut = false

    /** What the rake goes round is laid on again over it. */
    private class Patch(val b: Bitmap, val x: Float, val y: Float)
    private val stones: List<Patch> = listOf(patch(LockPlan.disc, 112f) {
        // The furrows round the record, one gap inside those of a pass going round it.
        it.drawCircle(cx, cy, 110.4f * u, work.body(true)); work.line.strokeWidth = Rake.LINE * u
        for (k in 0..3) it.drawCircle(cx, cy, (66f + k * Rake.GAP) * u, work.line)
    }) + (ways.stones.map { Triple(it.at, it.ring, it) } + Triple(LockPlan.wallet, 36f, null)).map { (c, r, stone) ->
        patch(c, r + 8f) {
            it.drawCircle(c.x * u, c.y * u, (r + 0.7f * Rake.GAP) * u, work.body(true)); work.line.strokeWidth = Rake.LINE * u; it.drawCircle(c.x * u, c.y * u, r * u, work.line)
            if (stone != null) compose(it) { with(LockGarden) { rock(stone.kind, c, stone.size, ink, u) } }
        }
    }
    private val bed = patch(LockPlan.disc, 68f) { compose(it) { with(LockGarden) { bed(ink, u) } } }
    private fun patch(c: Offset, r: Float, on: (Canvas) -> Unit): Patch {
        val x = ((c.x - r) * u).toInt().toFloat(); val y = ((c.y - r) * u).toInt().toFloat(); val n = (2 * r * u).toInt() + 1
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); on(Canvas(b).apply { translate(-x, -y) }); return Patch(hard(b), x, y)
    }

    override fun advance(seconds: Float, degrees: Float) {
        super.advance(seconds, degrees)
        s += (degrees * PI / 180).toFloat() * r / u
        while (s >= pass.cuts[cut]) {
            lay(Piece(pass, if (cut == 0) 0f else pass.cuts[cut - 1], pass.cuts[cut]))
            if (++cut == pass.cuts.size) { s -= pass.long; cut = 0; pass = ways.next() }
        }
    }
    private fun lay(p: Piece) {
        if (hand == null) { work.rake(Canvas(ground), p, false); return }
        whole += p
        hand.execute {
            work.rake(Canvas(ground), p, false); val new = copy(ground)
            main!!.post { if (shut) new.recycle() else { val old = up; up = new; whole -= p; old.recycle() } }
        }
    }

    /** The paints for one set of bitmaps: the ones in memory and the ones on the chip can't be mixed. */
    private inner class Tools(sand: Bitmap) {
        // Round joins: where two bends meet, a hair of rounding between them makes a mitred corner as wide as the rake.
        private val clean = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeJoin = Paint.Join.ROUND; shader = BitmapShader(sand, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.shade.toArgb(); strokeJoin = Paint.Join.ROUND }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = t.line.toArgb(); style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
        private val path = Path()
        fun body(fill: Boolean) = clean.apply { style = if (fill) Paint.Style.FILL else Paint.Style.STROKE }

        fun rake(c: Canvas, p: Piece, going: Boolean) {
            val wide = Rake.WIDE * u; val dx = 2.4f * u; val dy = 2.9f * u // less than a furrow's margin: beside a lane it may not reach the next furrow
            shade.style = Paint.Style.STROKE
            p.pass.trace(p.from, p.to, 0f, u, path)
            shade.strokeWidth = wide; c.save(); c.translate(dx, dy); c.drawPath(path, shade); c.restore()
            val (at, heading) = p.pass.at(p.to)
            if (going) {
                shade.style = Paint.Style.FILL; line.style = Paint.Style.FILL
                heap(at, heading) { x, y, r -> c.drawCircle(x + dx, y + dy, r, shade) }
                heap(at, heading) { x, y, r -> c.drawCircle(x, y, r + 1.6f * u, if (night) body(true) else line) }
                line.style = Paint.Style.STROKE
            }
            // From a little before, so that it runs on from the last piece with no join.
            val from = (p.from - 14f).coerceAtLeast(0f)
            p.pass.trace(from, p.to, 0f, u, path); c.drawPath(path, body(false).apply { strokeWidth = wide })
            // The furrows from a little before that again, or the soft edge of the clean strip would show across them.
            line.strokeWidth = Rake.LINE * u
            for (n in 0 until Rake.TEETH) { p.pass.trace((from - 3f).coerceAtLeast(0f), p.to, (n - (Rake.TEETH - 1) / 2f) * Rake.GAP, u, path); c.drawPath(path, line) }
            if (going) { line.style = Paint.Style.FILL; heap(at, heading) { x, y, r -> c.drawCircle(x, y, r, if (night) line else body(true)) }; line.style = Paint.Style.STROKE }
        }
        /** The sand before the teeth: a lump between each two, and one spilling off at either end. */
        private fun heap(at: Offset, heading: Float, lump: (Float, Float, Float) -> Unit) {
            val a = heading * PI / 180; val fx = cos(a).toFloat(); val fy = sin(a).toFloat(); val n = Rake.TEETH
            for (i in 0..n) {
                val o = (i - n / 2f) * Rake.GAP; val e = abs(i - n / 2f) / (n / 2f); val f = 6f - 4f * e * e
                lump((at.x + fx * f - fy * o) * u, (at.y + fy * f + fx * o) * u, (0.78f - 0.1f * e) * Rake.GAP * u)
            }
        }
    }

    override fun draw(c: Canvas, angle: Float) {
        c.drawBitmap(if (main == null) ground else up, 0f, 0f, null)
        for (p in whole) live.rake(c, p, false)
        val from = if (cut == 0) 0f else pass.cuts[cut - 1]
        if (s > from) live.rake(c, Piece(pass, from, s), true)
        for (p in stones) c.drawBitmap(p.b, p.x, p.y, null)
        if (!pressed) c.drawBitmap(bed.b, bed.x, bed.y, null)
        else c.drawCircle(cx + 3f * u, cy + 4.5f * u, r, under)
        record(c, angle)
    }
    private val under = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(if (ink.dark) 110 else 52, 0, 0, 0) }

    override fun close() {
        shut = true; up.recycle(); if (chip) sandUp.recycle(); stones.forEach { it.b.recycle() }; bed.b.recycle(); super.close()
        // A pass may still be on its way into the picture.
        hand?.run { execute { ground.recycle(); sand.recycle() }; shutdown() }
    }
}
