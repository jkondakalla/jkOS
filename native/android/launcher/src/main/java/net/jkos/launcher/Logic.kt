package net.jkos.launcher

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

// The launcher's rules that need no Android and no Compose, so LogicTest can hold them.

private val MARKS = Regex("\\p{Mn}+")

/** Lower case with the accents off: "Écran" files and searches as "ecran". */
fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase().trim()

/** The heading an app files under: its letter, or '#' for digits and symbols. */
fun sectionOf(label: String): Char = fold(label).firstOrNull()?.takeIf { it.isLetter() }?.uppercaseChar() ?: '#'

/** Alphabetical, '#' first. Grouping by [sectionOf] over this order gives each heading once. */
val byLabel: Comparator<String> = compareBy<String>({ sectionOf(it) != '#' }, { fold(it) }, { it })

/** Whether a calendar instance belongs to [day]. All-day ones are stored as UTC dates, so tomorrow's already
 *  overlaps this evening west of Greenwich. The end is not part of the event. */
fun fallsOn(day: LocalDate, zone: ZoneId, begin: Long, end: Long, allDay: Boolean): Boolean {
    val z = if (allDay) ZoneId.of("UTC") else zone
    val from = day.atStartOfDay(z).toInstant().toEpochMilli()
    val to = day.plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
    return begin < to && (end > from || begin >= from)
}

/** Best match first: the name's start, a later word's start, initials ("gm" → Google Maps), anywhere. */
fun searchRank(label: String, query: String): Int? {
    val n = fold(query)
    val l = fold(label)
    val words = l.split(' ', '-', '.', '_').filter { it.isNotEmpty() }
    return when {
        n.isEmpty() || l.startsWith(n) -> 0
        words.any { it.startsWith(n) } -> 1
        n.length > 1 && words.joinToString("") { it.take(1) }.startsWith(n) -> 2
        l.contains(n) -> 3
        else -> null
    }
}

fun <T> searchApps(items: List<T>, query: String, label: (T) -> String): List<T> =
    items.mapNotNull { i -> searchRank(label(i), query)?.let { it to i } }.sortedBy { it.first }.map { it.second }

/** Which [max] rows of the day to show, in their own order: finished ones give way first. */
fun <T> pickDay(rows: List<T>, max: Int, done: (T) -> Boolean): List<T> {
    if (rows.size <= max) return rows
    val keep = rows.indices.sortedBy { done(rows[it]) }.take(max).toSet()
    return rows.filterIndexed { i, _ -> i in keep }
}

/** How many calendar days [there] is ahead of [here] at [now]: -1, 0 or 1. */
fun dayOffset(now: Long, here: ZoneId, there: ZoneId): Int {
    val t = Instant.ofEpochMilli(now)
    return ChronoUnit.DAYS.between(t.atZone(here).toLocalDate(), t.atZone(there).toLocalDate()).toInt()
}

/** A cached forecast without the days that have gone by. */
fun daysFrom(days: List<Day>, today: LocalDate): List<Day> = days.filter { it.date >= today.toString() }

/**
 * Pins after the installed apps changed. An app that moved its launcher activity keeps its place
 * under the new key; one that is [gone] loses it; one that is only unavailable for now stays.
 */
fun reconcilePins(pinned: List<String>, installed: List<String>, gone: (String) -> Boolean): List<String> {
    if (installed.isEmpty()) return pinned
    fun app(k: String) = k.substringBefore('/') to k.substringAfterLast('@')
    return pinned.mapNotNull { k ->
        when {
            k in installed -> k
            else -> installed.firstOrNull { app(it) == app(k) && it !in pinned } ?: k.takeUnless(gone)
        }
    }.distinct()
}

// ── Home's blocks ────────────────────────────────────────────────────────────

/**
 * One block of Home below the masthead, in the order the person put it: a built-in ("stats",
 * "today", "weather") or a "widget", any Android app's, by the [id] the system gave it.
 */
data class Block(val kind: String, val id: Int = 0, val half: Boolean = false, val height: Int = MEDIUM, val colors: String = MATCH) {
    val isWidget get() = kind == "widget"
    fun encode() = if (isWidget) "$kind:$id:${if (half) "half" else "full"}:$height:$colors" else kind

    companion object {
        // Heights in dp. Claude's widget sizes: under 160 is its flat row, 204 its usual cell, 280 and up its tall one.
        const val SHORT = 112; const val MEDIUM = 204; const val TALL = 312
        /** The app's own colours; the face's light/dark and theme colours; everything re-inked. */
        const val OWN = "own"; const val MATCH = "match"; const val INK = "ink"
        val BUILT_IN = listOf("stats", "today", "weather")

        fun parse(s: String): Block? {
            val p = s.split(':')
            if (p[0] in BUILT_IN) return Block(p[0])
            if (p[0] != "widget" || p.size != 5) return null
            return Block("widget", p[1].toIntOrNull() ?: return null, p[2] == "half",
                p[3].toIntOrNull()?.coerceIn(80, 600) ?: MEDIUM, p[4].takeIf { it in listOf(OWN, MATCH, INK) } ?: MATCH)
        }
    }
}

/** Blocks that share a row or a card: two half widgets side by side, Today with Weather. */
fun blockRows(blocks: List<Block>): List<List<Block>> {
    val day = setOf("today", "weather")
    val out = ArrayList<List<Block>>()
    for (b in blocks) {
        val last = out.lastOrNull()?.singleOrNull()
        if (last != null && ((last.half && b.half) || (last.kind in day && b.kind in day))) out[out.lastIndex] = listOf(last, b)
        else out += listOf(b)
    }
    return out
}

// ── One page ─────────────────────────────────────────────────────────────────
// Home is a single page that never scrolls. Its rows share the room between the clock and the
// apps: each has the least it can be read at, what it would like, and how far it may grow.

/** Heights in dp of the parts whose lines are counted, at a text scale of [fs]. Home draws to them. */
data class Lines(val fs: Float) {
    val event = 12 + 21 * fs
    val day = 14 + 22 * maxOf(1f, fs)
    val eventsHead = 10 + 16 * fs
    val daysHead = 6 + 16 * fs
    val stats = 27 + 45 * fs
    /** A frame, its padding, both sides. */
    val card = 32f
    /** The dotted rule between two parts of a card, and its room. */
    val rule = 28f
    fun app(columns: Int) = 22 + (if (columns >= 5) 40 else 46) + 17 * fs
}

const val GAP = 14f

data class Part(val min: Float, val want: Float, val max: Float)

/** [roomy] is the bar for adding something new; without it, for keeping what is already there. */
fun partOf(row: List<Block>, l: Lines, roomy: Boolean = false): Part = when (row[0].kind) {
    "stats" -> Part(l.stats, l.stats, l.stats)
    "widget" -> row.maxOf { it.height }.toFloat().let { Part(minOf(it, Block.SHORT.toFloat()), it, it * 1.35f) }
    else -> {
        val today = row.any { it.kind == "today" }; val weather = row.any { it.kind == "weather" }
        fun tall(events: Int, days: Int) = l.card + (if (today) l.eventsHead + events * l.event else 0f) +
            (if (today && weather) l.rule + l.day else if (weather) l.daysHead + days * l.day else 0f)
        Part(if (roomy) tall(2, 2) else tall(1, 1), tall(4, 3), Float.MAX_VALUE)
    }
}

/**
 * The height of each part in [room], in order. Fewer heights than parts means the last ones don't
 * fit even at their least. The day grows without limit, so with it on Home the page is full.
 */
fun shareOut(room: Float, parts: List<Part>): List<Float> {
    var n = parts.size
    fun least(k: Int) = parts.take(k).sumOf { it.min.toDouble() }.toFloat() + GAP * (k - 1)
    while (n > 0 && least(n) > room + 0.5f) n--
    if (n == 0) return emptyList()
    val on = parts.take(n)
    var left = (room - least(n)).coerceAtLeast(0f)
    val h = on.map { it.min }.toFloatArray()
    fun give(upTo: (Part) -> Float) {
        val lack = on.indices.map { (upTo(on[it]) - h[it]).coerceAtLeast(0f) }
        val sum = lack.sum()
        if (sum <= 0f) return
        val share = minOf(1f, left / sum)
        lack.forEachIndexed { i, x -> h[i] += x * share }
        left -= sum * share
    }
    give { it.want }
    val endless = on.indices.filter { on[it].max == Float.MAX_VALUE }
    if (endless.isEmpty()) give { it.max } else endless.forEach { h[it] += left / endless.size }
    return h.toList()
}

/** What of [blocks] fits in [room], each row with its height, and what doesn't. */
data class Fit(val rows: List<Pair<List<Block>, Float>>, val over: List<Block>)

/** Today and Weather share a card while there is room for both, and part when only one would fit. */
fun fitRows(blocks: List<Block>, room: Float, l: Lines): Fit {
    fun fit(rows: List<List<Block>>): Fit {
        val h = shareOut(room, rows.map { partOf(it, l) })
        return Fit(rows.zip(h), rows.drop(h.size).flatten())
    }
    val together = fit(blockRows(blocks))
    if (together.over.isEmpty()) return together
    val apart = fit(blockRows(blocks).flatMap { r -> if (r[0].isWidget) listOf(r) else r.map { listOf(it) } })
    return if (apart.over.size < together.over.size) apart else together
}

/** How many of [events] go in [room] dp of lines; one line is always there, for "Nothing else today". */
fun eventsIn(room: Float, l: Lines, events: Int): Int = (room / l.event).toInt().coerceIn(1, maxOf(events, 1))

/** What a card keeps clear at each side. */
const val CARD_PAD = 16f

// ── The hours behind the weather line ────────────────────────────────────────

private const val HOUR = 3_600_000L

/**
 * The hours a hold shows for [day]: the rest of today, up to midnight, and from six in the evening
 * on to six in the morning, or there would be next to nothing. Another day runs from six to midnight.
 */
fun hoursOf(all: List<Hour>, day: String, now: Long, z: ZoneId): List<Hour> {
    val d = LocalDate.parse(day)
    fun at(d: LocalDate, h: Int) = d.atTime(h, 0).atZone(z).toInstant().toEpochMilli()
    val t = java.time.Instant.ofEpochMilli(now).atZone(z)
    val (from, to) = if (t.toLocalDate() != d) at(d, 6) to at(d.plusDays(1), 0)
        else now - HOUR + 1 to at(d.plusDays(1), if (t.hour >= 18) 6 else 0)
    return all.filter { it.at in from..to }
}

/** Whether something that starts at [from] is on in the hour that starts at [hour]. No end counts as an hour's half. */
fun during(from: Long?, to: Long?, hour: Long): Boolean =
    from != null && from < hour + HOUR && maxOf(to ?: 0L, from + HOUR / 2) > hour

/** How high a curve whose control points stand halfway has come at [x], 0 to 1. */
fun eased(x: Float): Float {
    var lo = 0f; var hi = 1f
    repeat(16) { val t = (lo + hi) / 2; if (1.5f * t * (1 - t) + t * t * t < x) lo = t else hi = t }
    return ((lo + hi) / 2).let { it * it * (3 - 2 * it) }
}

/** "3 PM", for the hour under the finger, and "3p" for the scale. */
fun hourName(ms: Long, z: ZoneId): String = java.time.Instant.ofEpochMilli(ms).atZone(z).hour.let { "${(it + 11) % 12 + 1} ${if (it < 12) "AM" else "PM"}" }
fun shortHour(ms: Long, z: ZoneId): String = java.time.Instant.ofEpochMilli(ms).atZone(z).hour.let { "${(it + 11) % 12 + 1}${if (it < 12) "a" else "p"}" }

fun appRows(count: Int, columns: Int) = if (count == 0) 1 else (count + columns - 1) / columns

/** Home as it was last drawn upright: the room for blocks and apps together, below the clock. */
data class HomeRoom(val dp: Float, val lines: Lines) {
    /** Apps may take up to this many rows, so the blocks keep the larger part. */
    fun maxAppRows(columns: Int) = ((dp * 0.5f) / lines.app(columns)).toInt().coerceAtLeast(1)

    fun fits(blocks: List<Block>, apps: Int, columns: Int): Boolean {
        val rows = appRows(apps, columns)
        if (rows > maxAppRows(columns)) return false
        val parts = blockRows(blocks).map { partOf(it, lines, roomy = true) }
        return shareOut(dp - rows * lines.app(columns), parts).size == parts.size
    }
}

// ── The code on the Apps list ────────────────────────────────────────────────

/** A code to copy and the ten digits in the order the keypad shows them, both new every time. */
data class Lock(val code: String, val pad: List<Int>)

/** Four different digits, so each one has to be looked for. It slows a hand down; it isn't a secret. */
fun newLock(r: kotlin.random.Random = kotlin.random.Random.Default) = Lock((0..9).shuffled(r).take(4).joinToString(""), (0..9).shuffled(r))
