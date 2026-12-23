package net.jkos.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The black hole, moving. All of it goes by one clock, the record's turning:
 *
 * The disc turns in space as one lying flat round the hole would: the innermost stripe a quarter faster than
 * the record, each one further out slower (Kepler), so the stripes slide past one another. [LockHole] has followed
 * the light for every pixel, so each knows which gas it sees; streaks with a bright front are carried along
 * that: quick and wide across the front, small round the ends, then up over the top on the bent light.
 *
 * The sky slides behind the hole in a small slow ring, as near stars do from the moving Earth, and near the hole it
 * is dragged round after the disc, as space is by a hole that spins, only much slower, and on the slant the disc has.
 * Its light is bent anew for each frame, by the hole and by the disc's own weight, so what passes close behind
 * swings over the one and out along the other, and is drawn out as it goes.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class LiveHole(w: Int, h: Int, private val ink: Ink, texture: Int, chip: Boolean) : LivePicture(w, h, ink, chip, 66f) {
    private val paper = hard(Wallpaper.paint(w, h, ink, texture))
    private val more = (MORE * u).toInt()
    /** The sky by rings round the hole, every other one on each sheet, so that each can turn at its own speed and nothing is cut where two meet. */
    private val stars = List(2) { odd -> hard(sheet(w + 2 * more, h + 2 * more, Offset(MORE, MORE)) { with(LockSky) { sky(ink, u, bent = false) { ring(orbit(it - LockPlan.disc)) % 2 == odd } } }) }
    /** How far out the orbit is that goes through here: they lie as the disc does. */
    private fun orbit(e: Offset): Float { val l = LockHole.lie; return hypot(e.x * l.x + e.y * l.y, (e.y * l.x - e.x * l.y) / FLAT) }
    private fun ring(r: Float) = (r / RING).toInt().coerceAtMost(RINGS)
    private val half = ((r / u + 4f) * u).toInt()
    private val dark = hard(sheet(2 * half, 2 * half, Offset(half / u - cx / u, half / u - cy / u)) { with(LockHole) { shadow(ink, u) } })
    private val top = (LockHole.top * u).toInt().coerceAtLeast(0)
    private val high = (LockHole.low * u).toInt().coerceAtMost(h) - top
    private val gas: Bitmap; private val orbit: Bitmap; private val across: Bitmap
    init {
        val o = IntArray(w * h); val v = IntArray(w * h); val px = LockHole.disc(w, h, 1f, ink, o, v)
        fun cut(a: IntArray) = hard(Bitmap.createBitmap(w, high, Bitmap.Config.ARGB_8888).also { it.setPixels(a, top * w, w, 0, 0, w, high) })
        gas = cut(px); orbit = cut(o); across = cut(v)
    }

    private val sky = RuntimeShader(SKY).apply {
        stars.forEachIndexed { i, b -> setInputShader(if (i == 0) "even" else "odd", BitmapShader(b, Shader.TileMode.DECAL, Shader.TileMode.DECAL).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }) }
        setFloatUniform("more", more.toFloat())
        setFloatUniform("hole", cx, cy); setFloatUniform("u", u); setFloatUniform("lie", LockHole.lie.x, LockHole.lie.y)
        setFloatUniform("mass", LockSky.HOLE, LockSky.DISC, LockSky.ASIDE); setFloatUniform("size", LockHole.long, LockHole.short)
    }
    private val disc = RuntimeShader(DISC).apply {
        setInputShader("gas", BitmapShader(gas, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_NEAREST })
        setInputBuffer("orbit", BitmapShader(orbit, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_NEAREST })
        setInputBuffer("across", BitmapShader(across, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_NEAREST })
        setFloatUniform("gap", ink.paper.red, ink.paper.green, ink.paper.blue)
        // On paper a line can only be let fade; on black it can also flare.
        if (ink.dark) setFloatUniform("glow", 0.76f, 1f) else setFloatUniform("glow", 0.86f, 1.02f)
        // Fire goes redder as it cools. Print must not, or the lilac would turn brown: it only deepens.
        if (ink.dark) setFloatUniform("cool", 1f, 0.66f, 0.42f) else setFloatUniform("cool", 0.96f, 0.86f, 0.92f)
    }
    private val skyPaint = Paint().apply { shader = sky }
    private val discPaint = Paint().apply { shader = disc }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val round = FloatArray(5)
    /** Turns of the innermost gas for one of the record; and how fast the light beside the disc goes round, for one of the outermost gas. */
    internal var pace = 1.25; internal var drag = 0.28
    private val spin = FloatArray(RINGS + 1)
    /** How much of that each ring of the sky takes: less further out, and the last none. */
    private val pull = FloatArray(RINGS) { val b = (it + 0.5f) * RING; val seen = (b + sqrt(b * b + 4 * (LockSky.HOLE + LockSky.DISC))) / 2; (100f / seen).pow(1.5f) * (1f - it / RINGS.toFloat()) }

    /** Seconds this has been looked at, and the shooting star: when the next one falls, and where. */
    private var seen = 0f
    private val rnd = Random(System.nanoTime())
    private var fall = 6f + rnd.nextFloat() * 14f
    private var from = Offset.Zero; private var along = Offset.Zero

    override fun advance(seconds: Float, degrees: Float) {
        super.advance(seconds, degrees); seen += seconds
        if (seen > fall + FALLS) { fall = seen + 25f + rnd.nextFloat() * 50f; along = Offset.Zero }
        if (seen >= fall && along == Offset.Zero) aim(60f + rnd.nextFloat() * 300f, 40f + rnd.nextFloat() * 420f, (25f + rnd.nextFloat() * 130f), 120f + rnd.nextFloat() * 90f)
    }
    private fun aim(x: Float, y: Float, angle: Float, long: Float) {
        val a = Math.toRadians(angle.toDouble()); from = Offset(x, y); along = Offset(cos(a).toFloat(), sin(a).toFloat()) * long
    }
    /** For a still of it: one falling now, [t] of the way. */
    internal fun shoot(t: Float) { fall = seen - t * FALLS; aim(120f, 330f, 24f, 200f) }

    override fun draw(c: Canvas, angle: Float) {
        c.drawBitmap(paper, 0f, 0f, null)
        val a = way * PI / 180
        // Once round for a dozen turns of the record.
        val d = a / 12
        sky.setFloatUniform("shift", more + (cos(d) * SLIDE * u).toFloat(), more + (sin(d) * SLIDE * 0.6 * u).toFloat())
        sky.setFloatUniform("time", (a * 2.4 % (2000 * PI)).toFloat())
        for (k in 0 until RINGS) spin[k] = ((a * pace * LockHole.speeds.last() * drag * pull[k]) % (2 * PI)).toFloat()
        sky.setFloatUniform("spin", spin)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), skyPaint)
        meteor(c)
        c.drawBitmap(dark, cx - half, cy - half, null)
        record(c, angle)
        for (n in round.indices) round[n] = ((a * pace * LockHole.speeds[n]) % (2 * PI)).toFloat()
        disc.setFloatUniform("gone", round)
        c.save(); c.translate(0f, top.toFloat()); c.drawRect(0f, 0f, w.toFloat(), high.toFloat(), discPaint); c.restore()
    }

    /** A grain of dust burning up: here and gone in under a second, brightest just before its end. */
    private fun meteor(c: Canvas) {
        val t = (seen - fall) / FALLS; if (t !in 0f..1f || along == Offset.Zero) return
        val head = 1f - (1f - t) * (1f - t); val tail = (head - 0.42f).coerceAtLeast(0f); val lit = if (t < 0.7f) t / 0.7f else (1f - t) / 0.3f
        val n = 14
        for (k in 0 until n) {
            val p = from + along * (tail + (head - tail) * k / n); val q = from + along * (tail + (head - tail) * (k + 1) / n); val f = (k + 1f) / n
            line.color = if (ink.dark) 0xFFFFF6E2.toInt() else ink.ink.toArgb()
            line.alpha = (255 * f * f * lit * (if (ink.dark) 0.95f else 0.75f)).toInt().coerceIn(0, 255); line.strokeWidth = (0.4f + 1.1f * f) * u
            c.drawLine(p.x * u, p.y * u, q.x * u, q.y * u, line)
        }
    }

    override fun close() { (stars + listOf(paper, dark, gas, orbit, across)).forEach { it.recycle() }; super.close() }

    private companion object {
        const val MORE = 24f // dp of sky drawn past each edge, to slide in
        const val SLIDE = 11f
        const val RING = 45f // dp along the disc; across it, still wider than any galaxy
        const val FLAT = 0.62f // the orbits of the sky, breadth to length. As flat as the disc they would draw every star out into a line
        const val RINGS = 5 // that turn; as far as there is sky all the way round
        const val FALLS = 0.8f

        /**
         * Each pixel looks back along its bent light to where on the unbent sky it came from, just as [LockSky.source] does.
         * That sky is dragged round by what turns in it, ring by ring, the nearer the faster. A star may reach half a
         * ring's width out of its own: there the other sheet's nearest ring is looked at too.
         */
        const val SKY = """
            uniform shader even; uniform shader odd; uniform float2 hole; uniform float2 shift; uniform float more;
            uniform float3 mass; uniform float2 size; uniform float2 lie; uniform float time; uniform float u; uniform float spin[6];
            // Along the disc and across it, and back.
            float2 on(float2 d) { return float2(dot(d, lie), d.y * lie.x - d.x * lie.y); }
            float2 off(float2 d) { return float2(d.x * lie.x - d.y * lie.y, d.x * lie.y + d.y * lie.x); }
            float2 back(float2 e, float k) {
                float a = 0.0; for (int i = 0; i < 6; i++) if (float(i) == k) a = spin[i];
                return hole + more + off(float2(e.x * cos(a) + e.y * sin(a), (e.y * cos(a) - e.x * sin(a)) * 0.62));
            }
            float2 pulled(float2 d) {
                float2 h = d + float2(mass.z, 0.0); float2 by = h * mass.x / max(dot(h, h), 1.0);
                float2 n = d / size;
                if (dot(n, n) < 1.0) return by + 2.0 * mass.y / (size.x + size.y) * n;
                float p = d.x * d.x - d.y * d.y - (size.x * size.x - size.y * size.y); float m = length(float2(p, 2.0 * d.x * d.y));
                float2 z = d + float2(sqrt(max((m + p) * 0.5, 0.0)) * (d.x < 0.0 ? -1.0 : 1.0), sqrt(max((m - p) * 0.5, 0.0)) * (d.y < 0.0 ? -1.0 : 1.0));
                return by + 2.0 * mass.y * z / dot(z, z);
            }
            half4 main(float2 p) {
                float2 d = on((p - hole) / u);
                float2 s = off(d - pulled(d)) * u + hole;
                float2 e = on(s + shift - hole - more); e.y /= 0.62;
                float r = length(e) / (45.0 * u); float k = min(floor(r), 5.0);
                float by = k == 5.0 ? 4.0 : (k == 0.0 || r - k > 0.5 ? k + 1.0 : k - 1.0);
                bool one = mod(k, 2.0) > 0.5;
                half4 c = even.eval(back(e, one ? by : k)); half4 o = odd.eval(back(e, one ? k : by));
                float2 g = s / u;
                float n = sin(g.x * 0.83 + time) * sin(g.y * 0.71 - time * 0.77) + 0.5 * sin((g.x + g.y) * 0.37 + time * 1.31);
                return min(c + o, half4(1.0)) * half(clamp(0.86 + 0.16 * n, 0.0, 1.0));
            }"""

        /**
         * Along each stripe the gas is hotter here and cooler there, one running softly into the other: that is what
         * shows it going round. Never up to white, and never an edge: that looks like metal.
         * What has an edge are the cuts, thin and pointed, through which the ground shows: they give the eye a shape to follow.
         */
        const val DISC = """
            uniform shader gas; uniform shader orbit; uniform shader across; uniform float3 gap; uniform float gone[5]; uniform float2 glow; uniform float3 cool;
            half4 main(float2 p) {
                half4 c = gas.eval(p); float4 m = floor(float4(orbit.eval(p)) * 255.0 + 0.5);
                if (m.b < 1.0) return c;
                float n = min(floor(m.b / 51.0), 4.0); float fills = clamp((m.b - n * 51.0) / 50.0, 0.0, 1.0);
                // The record goes round clockwise, and the angle here grows the other way.
                float a = -(m.r * 256.0 + m.g) / 65535.0 * 6.2831853; float still = a;
                for (int i = 0; i < 5; i++) if (float(i) == n) a -= gone[i];
                float x = fract((a - n * 2.399) / 6.2831853 * 3.0);
                // Up slowly and down a little sooner, with no edge anywhere.
                float k = smoothstep(0.0, 0.56, x) * (1.0 - smoothstep(0.56, 1.0, x));
                // What comes towards us is brighter, what goes away dimmer.
                float lit = mix(glow.x, glow.y, k) * (1.0 + 0.10 * cos(still));
                // What is cooler is deeper in colour and hardly darker. Going to brown it would look like brass.
                float3 hue = lit * mix(cool, float3(1.0), k);
                float3 col = float3(c.rgb) * mix(float3(1.0), hue, fills);
                // Two cuts in each stripe, where the gas is drawn in: from the outer side at the fine tail to the inner at the head.
                float t = fract((a - n * 1.7) / 6.2831853 * 2.0) / 0.38;
                if (t < 1.0) {
                    float2 v = float2(across.eval(p).rg) * float2(2.0, 1.0) - float2(1.0, 0.0);
                    float wide = 0.34 * smoothstep(0.0, 0.8, t) * sqrt(max(1.0 - smoothstep(0.86, 1.0, t), 0.0));
                    float px = max(v.y, 0.004);
                    float cut = clamp((wide - abs(v.x - mix(0.62, -0.30, t))) / px + 0.5, 0.0, 1.0) * min(2.0 * wide / px, 1.0);
                    col = mix(col, gap * c.a, cut * fills);
                }
                return half4(half3(min(col, float3(c.a))), c.a);
            }"""
    }
}
