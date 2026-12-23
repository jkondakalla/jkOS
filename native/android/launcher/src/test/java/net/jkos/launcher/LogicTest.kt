package net.jkos.launcher

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import net.jkos.launcher.plex.*
import net.jkos.launcher.tonearm.*
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The launcher's rules (Logic.kt) on the JVM: `pnpm android:build -- :launcher:testDebugUnitTest`. */
class LogicTest {
    @Test fun `accents, digits and symbols file under one heading each`() {
        val sorted = listOf("zz Notes", "~ Tilde", "Écran", "1 First", "Files", "Drive").sortedWith(byLabel)
        assertEquals(listOf("1 First", "~ Tilde", "Drive", "Écran", "Files", "zz Notes"), sorted)
        // The drawer keys its rows by heading, so a heading met twice would crash the list.
        val runs = sorted.map(::sectionOf).fold(emptyList<Char>()) { a, c -> if (a.lastOrNull() == c) a else a + c }
        assertEquals(runs.distinct(), runs)
        assertEquals(listOf('#', 'D', 'E', 'F', 'Z'), runs)
    }

    @Test fun `search ranks the start, then words, then initials, then anywhere`() {
        val apps = listOf("Gmail", "Google Maps", "Maps", "Bitmap", "My Maps")
        assertEquals(listOf("Maps", "Google Maps", "My Maps", "Bitmap"), searchApps(apps, "map") { it })
        assertEquals(listOf("Gmail", "Google Maps"), searchApps(apps, "gm") { it })
        assertEquals(listOf("Écran"), searchApps(listOf("Écran"), "ecr") { it })
        assertNull(searchRank("Maps", "xyz"))
    }

    @Test fun `finished rows give way, and the day keeps its order`() {
        val rows = listOf("a" to true, "b" to true, "c" to false, "d" to false, "e" to true, "f" to false)
        assertEquals(listOf("a", "c", "d", "f"), pickDay(rows, 4) { it.second }.map { it.first })
        assertEquals(rows, pickDay(rows, 6) { it.second })
    }

    @Test fun `an all-day event shows on its own date in every zone`() {
        fun ms(s: String) = Instant.parse(s).toEpochMilli()
        val eve = ms("2026-12-24T00:00:00Z") to ms("2026-12-25T00:00:00Z")
        for (id in listOf("America/Chicago", "UTC", "Asia/Tokyo", "Pacific/Kiritimati")) {
            val shown = (22..26).filter { fallsOn(LocalDate.of(2026, 12, it), ZoneId.of(id), eve.first, eve.second, true) }
            assertEquals(id, listOf(24), shown)
        }
        val trip = (22..27).filter { fallsOn(LocalDate.of(2026, 12, it), ZoneId.of("America/Chicago"), eve.first, ms("2026-12-26T00:00:00Z"), true) }
        assertEquals(listOf(24, 25), trip)
        // Timed events go by the phone's own day: one ending at midnight is over, one starting then is tomorrow's.
        val chicago = ZoneId.of("America/Chicago")
        fun days(b: String, e: String) = (22..25).filter { fallsOn(LocalDate.of(2026, 12, it), chicago, ms(b), ms(e), false) }
        assertEquals(listOf(23), days("2026-12-24T03:00:00Z", "2026-12-24T06:00:00Z"))
        assertEquals(listOf(24), days("2026-12-24T06:00:00Z", "2026-12-24T07:00:00Z"))
        assertEquals(listOf(23, 24), days("2026-12-24T05:00:00Z", "2026-12-24T07:00:00Z"))
        assertEquals(listOf(24), days("2026-12-24T06:00:00Z", "2026-12-24T06:00:00Z"))
    }

    @Test fun `the black hole's sky is bent by its disc too, and seen where it is bent to`() {
        for (r in listOf(30f, 80f, 160f, 300f)) for (k in 0 until 24) {
            val s = Offset(kotlin.math.cos(k * 0.2618f + 0.1f), kotlin.math.sin(k * 0.2618f + 0.1f)) * r
            assertEquals("$s is lost", 0f, (LockSky.source(LockSky.shown(s)) - s).getDistance(), 0.5f)
        }
        // As far out, light is bent another amount over the disc's flat side than off its end: no circle.
        val l = LockHole.lie; val far = 200f
        fun by(d: Offset) = (d - LockSky.source(d)).getDistance()
        assertEquals(true, by(l * far) > by(Offset(-l.y, l.x) * far) * 1.15f)
    }

    @Test fun `a cached forecast loses the days that have gone`() {
        val days = listOf("2026-12-20", "2026-12-21", "2026-12-22").map { Day(it, 0, 1, 0) }
        assertEquals(listOf("2026-12-21", "2026-12-22"), daysFrom(days, LocalDate.of(2026, 12, 21)).map { it.date })
    }

    @Test fun `the world clock knows its day`() {
        val now = Instant.parse("2026-12-21T20:00:00Z").toEpochMilli()
        val chicago = ZoneId.of("America/Chicago")
        assertEquals(1, dayOffset(now, chicago, ZoneId.of("Asia/Tokyo")))
        assertEquals(0, dayOffset(now, chicago, ZoneId.of("Europe/London")))
        assertEquals(-1, dayOffset(now, ZoneId.of("Asia/Tokyo"), chicago))
    }

    @Test fun `pins follow a moved activity, drop what is gone and keep what is only away`() {
        val installed = listOf("com.a/New@0", "com.b/Main@0", "com.a/New@10")
        assertEquals(listOf("com.a/New@0", "com.b/Main@0", "com.d/Main@0"),
            reconcilePins(listOf("com.a/Old@0", "com.b/Main@0", "com.c/Main@0", "com.d/Main@0"), installed) { it.startsWith("com.c/") })
        // Before the package manager has answered, nothing is lost.
        assertEquals(listOf("com.c/Main@0"), reconcilePins(listOf("com.c/Main@0"), emptyList()) { true })
    }

    @Test fun `blocks survive being saved, and nonsense is dropped`() {
        val all = Block.BUILT_IN.map { Block(it) } + Block("widget", 42, half = true, height = Block.TALL, colors = Block.INK)
        assertEquals(all, all.map { Block.parse(it.encode()) })
        // "clock" too: the masthead is fixed, so no saved list can hold it.
        listOf("", "nope", "clock", "widget", "widget:x:half:204:ink", "widget:1:half").forEach { assertNull(it, Block.parse(it)) }
        assertEquals(Block("widget", 1, false, 600, Block.MATCH), Block.parse("widget:1:full:99999:purple"))
    }

    @Test fun `half widgets pair up, and the day shares a card, two at most`() {
        fun w(id: Int, half: Boolean) = Block("widget", id, half)
        val kinds = blockRows(listOf(Block("stats"), Block("weather"), Block("today"), w(1, true), w(2, true), w(3, true), w(4, false)))
            .map { r -> r.map { if (it.isWidget) "${it.id}" else it.kind } }
        assertEquals(listOf(listOf("stats"), listOf("weather", "today"), listOf("1", "2"), listOf("3"), listOf("4")), kinds)
    }

    @Test fun `a face chosen before stylings keeps its light or dark`() {
        assertEquals(listOf("journal" to "", "journal" to "dark", "journal" to "light", "deck" to "light", "journal" to ""),
            listOf(null, "night", "kraft", "moss", "jkos").map(::fromFace))
    }

    @Test fun `an icon is traced off its pale plate, with a line round it`() {
        val w = 0xFFFFFFFF.toInt(); val r = 0xFFE53935.toInt()
        val onPlate = IntArray(36) { val x = it % 6; val y = it / 6; if (x in 2..3 && y in 1..4) r else w }
        offPlate(onPlate, 6)
        val (rows, main) = trace(onPlate, 6)
        assertEquals(Pigment.Red, main)
        assertEquals(listOf("........", "...##...", "..#rr#..", "..#rr#..", "..#rr#..", "..#rr#..", "...##...", "........"), rows)
        // Nothing but plate: it stays, or there would be no icon.
        assertEquals(true, trace(IntArray(36) { w }.also { offPlate(it, 6) }, 6).first.any { 'w' in it })
    }

    @Test fun `Claude's brief carries this face and its opposite, day and night`() {
        for (face in listOf("kraft", "tube", "moss", "oled")) {
            val ink = Looks.ink(face, "ice-coral")
            val brief = claudeBrief("the tides", WidgetSize.Small, Config(), ink)
            val card = "#%06X".format(ink.card.argbInt() and 0xFFFFFF)
            assertEquals(true, "the tides" in brief && "$card ${if (ink.dark) "night" else "day"}" in brief)
            // The widget check refuses a ground that is bright at night.
            val night = Regex("Ground, flat: .* day, #(..)").find(brief.replace(Regex("day, #(..)"), "day, #$1"))!!.groupValues[1].toInt(16)
            assertEquals(true, night < 0x60)
        }
    }

    @Test fun `the keypad has every digit once, and the code four different ones, new each time`() {
        val locks = List(200) { newLock() }
        locks.forEach { l ->
            assertEquals((0..9).toList(), l.pad.sorted())
            assertEquals(4, l.code.toSet().size)
            assertEquals(4, l.code.length)
        }
        assertEquals(true, locks.map { it.pad }.toSet().size > 190 && locks.map { it.code }.toSet().size > 150)
    }

    private val l = Lines(1f)
    private val day = listOf(Block("today"), Block("weather"))

    @Test fun `home is always exactly full, and nothing is squeezed below its least`() {
        val w = Block("widget", 1, half = true)
        listOf(day, listOf(Block("stats")) + day, listOf(Block("stats")) + day + w + w.copy(id = 2), day + w.copy(half = false)).forEach { blocks ->
            val parts = blockRows(blocks).map { partOf(it, l) }
            for (room in 420..900 step 7) {
                val h = shareOut(room.toFloat(), parts)
                h.forEachIndexed { i, x -> assertEquals(true, x >= parts[i].min - 0.01f) }
                if (h.size == parts.size) assertEquals(room.toFloat(), h.sum() + GAP * (h.size - 1), 0.1f)
            }
        }
    }

    @Test fun `what can't fit is left out from the end, never cut`() {
        val parts = List(4) { Part(100f, 200f, 270f) }
        assertEquals(2, shareOut(250f, parts).size)
        assertEquals(0, shareOut(50f, parts).size)
        // Widgets alone stop at a third over their size: they aren't blown up to fill a page.
        assertEquals(270f, shareOut(2000f, parts)[0], 0.01f)
    }

    @Test fun `the day's lines never pass their room`() {
        for (room in 80..700 step 5) for (events in 0..14) {
            val e = eventsIn(room.toFloat(), l, events)
            assertEquals("$room $events", true, e == 1 || e * l.event <= room)
            assertEquals(true, e <= maxOf(events, 1))
        }
        // Beside Today the weather is one line, whatever the room: the rest is the list's.
        assertEquals(l.rule + l.day, partOf(day, l).min - partOf(listOf(Block("today")), l).min, 0.01f)
    }

    private val z = java.time.ZoneId.of("America/Chicago")
    private val d23 = LocalDate.of(2026, 12, 23)
    private fun ms(h: Int, m: Int = 0, d: LocalDate = d23) = d.atTime(h, m).atZone(z).toInstant().toEpochMilli()
    private val hourly = (0 until 72).map { Hour(ms(0) + it * 3_600_000L, 40, 3, 0) }
    private fun span(day: LocalDate, now: Long) = hoursOf(hourly, day.toString(), now, z).let { shortHour(it.first().at, z) to shortHour(it.last().at, z) to it.size }

    @Test fun `a hold shows the rest of today, on to morning in the evening, and another day whole`() {
        assertEquals("2p" to "12a" to 11, span(d23, ms(14, 58)))
        assertEquals("5p" to "12a" to 8, span(d23, ms(17, 59)))
        assertEquals("6p" to "6a" to 13, span(d23, ms(18)))
        assertEquals("11p" to "6a" to 8, span(d23, ms(23, 30)))
        assertEquals("6a" to "12a" to 19, span(d23.plusDays(1), ms(14, 58)))
        assertEquals(emptyList<Hour>(), hoursOf(emptyList(), d23.toString(), ms(9), z))
    }

    @Test fun `an hour lights what is on in it`() {
        fun lit(h: Int, from: Long?, to: Long?) = during(from, to, ms(h))
        assertEquals(listOf(false, true, false), listOf(14, 15, 16).map { lit(it, ms(15, 30), ms(16)) })
        assertEquals(listOf(false, true, true, false), listOf(18, 19, 20, 21).map { lit(it, ms(19), ms(20, 30)) })
        assertEquals("no end", listOf(false, true, false), listOf(16, 17, 18).map { lit(it, ms(17, 30), null) })
        assertEquals("no time", false, lit(9, null, null))
    }

    @Test fun `hours come in as moments, by the reply's own offset, without the gaps`() {
        val j = org.json.JSONObject("""{"utc_offset_seconds":-21600,"hourly":{"time":["2026-12-23T15:00","2026-12-23T16:00","2026-12-23T17:00"],
            "temperature_2m":[47.6,null,44.2],"weather_code":[3,3,61],"precipitation_probability":[0,10,null]}}""")
        assertEquals(listOf(Hour(ms(15), 48, 3, 0), Hour(ms(17), 44, 61, 0)), parseHours(j))
        assertEquals(emptyList<Hour>(), parseHours(org.json.JSONObject("{}")))
    }

    @Test fun `days stop at the first and the last, records go round`() {
        val s = RecordSwipe(); var at = 0
        s.travel = 100f; s.many = true; s.step = { at += it }; s.can = { at + it in 0..2 }
        s.begin(); s.drag(300f); assertEquals(0, at)
        s.begin(); s.drag(-900f); assertEquals(2, at)
        assertEquals(true, kotlin.math.abs(s.at) <= 0.11f)
        s.can = { true }; s.begin(); s.drag(-100f); assertEquals(3, at)
    }

    @Test fun `today and weather part when only one fits`() {
        val f = fitRows(listOf(Block("stats")) + day, 230f, l)
        assertEquals(listOf("weather"), f.over.map { it.kind })
        assertEquals(listOf("stats", "today"), f.rows.map { it.first.single().kind })
        assertEquals(1, fitRows(day, 400f, l).rows.size)
    }

    @Test fun `home says when it is full`() {
        val room = HomeRoom(620f, l)
        val base = listOf(Block("stats")) + day
        assertEquals(true, room.fits(base, 5, 4))
        assertEquals(false, room.fits(base + Block("widget", 1) + Block("widget", 2) + Block("widget", 3), 5, 4))
        assertEquals(false, room.fits(emptyList(), 40, 4))
    }

    @Test fun `the watch's steps stand in for today only`() {
        val z = java.time.ZoneId.of("America/Chicago"); val d = java.time.LocalDate.of(2026, 12, 21)
        fun at(day: java.time.LocalDate, h: Int) = day.atTime(h, 0).atZone(z).toInstant().toEpochMilli()
        fun said(ms: Long) = org.json.JSONObject().put("steps", 6412).put("updated_at_ms", ms)
        assertEquals(6412, net.jkos.launcher.tonearm.watchDay(said(at(d, 9)), d, z)?.steps)
        assertEquals(null, net.jkos.launcher.tonearm.watchDay(said(at(d, 9)), d, z)?.kcal)
        assertEquals(null, net.jkos.launcher.tonearm.watchDay(said(at(d.minusDays(1), 23)), d, z))
        assertEquals(null, net.jkos.launcher.tonearm.watchDay(null, d, z))
    }

    @Test fun `only Tonearm's paths are taken from the watch, and only plain ones sent`() {
        assertEquals("health" to "today", net.jkos.launcher.tonearm.Watch.split("/tonearm/health/today"))
        assertEquals(null, net.jkos.launcher.tonearm.Watch.split("/other/health/today"))
        assertEquals(true, net.jkos.launcher.tonearm.Watch.isRelative("lesson/queue"))
        listOf("lesson", "/lesson/queue", "lesson/../x", "Lesson/queue", "").forEach { assertEquals(it, false, net.jkos.launcher.tonearm.Watch.isRelative(it)) }
    }

    @Test fun `the picture keeps the record's time, and crawls on when it rests`() {
        val r = Spin(); val rest = r.step(1f, false)
        assertEquals(0f, r.angle); assertEquals(Spin.FULL * Spin.CRAWL, rest, 0.001f)
        repeat(60) { r.step(1 / 30f, true) }
        val a = r.angle; val went = r.step(0.1f, true)
        assertEquals(went, r.angle - a, 0.001f); assertEquals(Spin.FULL * 0.1f, went, 0.001f)
        repeat(60) { r.step(1 / 30f, false) }
        val b = r.angle; assertEquals(rest, r.step(1f, false), 0.001f); assertEquals(b, r.angle)
    }

    @Test fun `every pass of the rake crosses the screen in one line, and keeps off the stones and the record`() {
        val half = Rake.WIDE / 2
        fun out(p: androidx.compose.ui.geometry.Offset) = p.x < -half || p.y < -half || p.x > LockPlan.WIDE + half || p.y > 952f + half
        var round = 0
        for (seed in 0 until 60) {
            val ways = Ways(kotlin.random.Random(seed)); assertEquals("$seed", true, ways.stones.size in 3..5)
            repeat(25) { i ->
                val p = ways.next()
                // All four sides of the record, as far out as the ring round it.
                val sides = mutableSetOf<Int>()
                assertEquals("$seed/$i starts", true, out(p.at(0f).first)); assertEquals("$seed/$i ends", true, out(p.at(p.long).first))
                var s = 0f; var last = p.at(0f).first; var way = p.at(0f).second
                while (s < p.long) {
                    val at = p.at(s).first; assertEquals("$seed/$i jumps at $at", true, (at - last).getDistance() < 2.1f); last = at
                    // A bend closer than the rake is wide pinches its inner furrows into a corner.
                    val h = p.at(s).second; assertEquals("$seed/$i turns too sharply at $at", true, abs(h - way) < 2f / Ways.CELL * 57.3f * 1.02f); way = h; s += 2f
                    ways.stones.forEach { assertEquals("$seed/$i at $at over the stone at ${it.at}", true, (at - it.at).getDistance() - half > it.ring) }
                    val d = at - LockPlan.disc; if (d.getDistance() < 2 * Ways.CELL + 1f) sides += (if (abs(d.x) < 8f) (if (d.y < 0) 0 else 1) else if (abs(d.y) < 8f) (if (d.x < 0) 2 else 3) else 4)
                    assertEquals("$seed/$i at $at under the record", true, (at - LockPlan.disc).getDistance() - half > 86f)
                }
                if (sides.containsAll(listOf(0, 1, 2, 3))) round++
            }
        }
        assertEquals("most go round the record, not all: $round of 1500", true, round in 900..1350)
    }

    // ── Plex, and the favorites ─────────────────────────────────────────────────
    @Test fun aPlexTokenGoesOnlyToPlex() {
        for (ok in listOf("https://plex.tv/api/v2/pins", "https://192-168-1-9.abc123.plex.direct:32400/library")) assertTrue(ok, plexHost(ok))
        for (no in listOf("http://plex.tv/api", "https://plex.tv.example.com/", "https://evilplex.tv/", "https://plex.direct.example.com/", "https://xplex.direct/", "https://plex.tv@example.com/",
            "https://me@plex.tv/", "https://192.168.1.9:32400/", "https://app.plex.tv/", "nonsense", "")) assertFalse(no, plexHost(no))
    }

    @Test fun plexServersKeepOnlyAddressesPlexVouchesFor() {
        fun server(id: String, owned: Boolean, provides: String, vararg uris: String) = """{"clientIdentifier":"$id","accessToken":"t$id","owned":$owned,"provides":"$provides","connections":[${uris.joinToString { """{"uri":"$it","local":${"192" in it},"relay":${"relay" in it}}""" }}]}"""
        val got = parseServers("[" + listOf(
            server("friend", false, "server", "https://1-2-3-4.f.plex.direct:32400"), server("mine", true, "server,player", "https://192-168-1-9.m.plex.direct:32400", "https://relay.m.plex.direct:443", "http://192.168.1.9:32400"),
            server("phone", true, "player", "https://192-1.p.plex.direct:1"), server("bare", true, "server", "http://10.0.0.1:32400")).joinToString() + "]")
        assertEquals(listOf("mine", "friend"), got.map { it.id })
        assertEquals(listOf(0, 2), got[0].uris.map { it.kind })
        assertEquals(got[0], PlexServer.of(got[0].json()))
    }

    @Test fun plexItemsReadAndKept() {
        val l = parseItems("""{"MediaContainer":{"Metadata":[{"ratingKey":"7","type":"album","title":"Harvest","parentTitle":"Neil Young","thumb":"/t/7","lastViewedAt":5},
            {"ratingKey":"8","type":"playlist","playlistType":"audio","title":"Kitchen","composite":"/c/8","leafCount":12},{"ratingKey":"9","type":"movie","title":"Moon"},{"type":"album","title":"No key"}]}}""")
        assertEquals(listOf(PlexItem("7", "album", "Harvest", "Neil Young", "/t/7", 5), PlexItem("8", "playlist", "Kitchen", "", "/c/8", 0, 12)), l)
        assertEquals(l, parseItems(itemsJson(l)))
        assertEquals(emptyList<PlexItem>(), parseItems("""{"MediaContainer":{"size":0}}"""))
    }

    @Test fun plexSearchFindsByTheStartOfWords() {
        val all = listOf(PlexItem("1", "album", "Harvest Moon", "Neil Young"), PlexItem("2", "album", "Harvest", "Neil Young"), PlexItem("3", "artist", "Neil Young"),
            PlexItem("4", "album", "Moonlit", "Björk"), PlexItem("5", "album", "What's Going On", "Marvin Gaye", seen = 9), PlexItem("6", "album", "!!!", "!!!"))
        fun find(q: String) = findItems(all, q).map { it.key }
        assertEquals(listOf("2", "1"), find("harvest"))
        assertEquals(listOf("2", "1"), find("neil har"))
        assertEquals("3", find("neil young").first())
        assertEquals(listOf("4"), find("bjork"))
        assertEquals(listOf("5"), find("whats going"))
        assertEquals(listOf("6"), find("!!!"))
        assertEquals(emptyList<String>(), find("oon"))
        assertEquals(emptyList<String>(), find("  "))
    }

    @Test fun aFavoriteIsOnOnlyWhenItsOwnMusicIs() {
        val album = Fav("album", "What's Going On", "Marvin Gaye", "5", "s")
        val now = Heard("Mercy Mercy Me", "What’s Going On", "Marvin Gaye", "", true)
        assertTrue(isPlaying(album, now, null))
        assertFalse(isPlaying(album, now.copy(playing = false), null))
        assertFalse(isPlaying(album, now.copy(album = "Let's Get It On"), null))
        assertTrue(isPlaying(Fav("artist", "Marvin Gaye"), now, null))
        assertTrue(isPlaying(Fav("artist", "Marvin Gaye"), now.copy(artist = "Marvin Gaye & Tammi Terrell"), null))
        assertFalse(isPlaying(Fav("artist", "Marvin"), now.copy(artist = "Marvins"), null))
        val list = Fav("playlist", "Kitchen")
        assertFalse(isPlaying(list, now, now))
        assertTrue(isPlaying(list, now.copy(title = "Inner City Blues"), now))
    }

    private val book = Fav.book
    private val water = Fav("album", "Slow Water", "Slow Tide", "2", "s"); private val soul = Fav("playlist", "Sunday soul", "", "1", "s"); private val moons = Fav("artist", "The Moons", "", "4", "s")
    private fun plays(album: String, artist: String = "Slow Tide", pkg: String = Sessions.PLEXAMP, queue: String = "") = Playing("A song", artist, "", pkg, true, null, album, queue)

    @Test fun whatIsOnIsKnownWhereverItWasStarted() {
        val all = listOf(book, soul, water, moons)
        assertEquals("a favorite album, started in Plexamp", water.id, onNow(all, null, plays("Slow water")))
        assertEquals(null, onNow(all, water.id, plays("Another")))
        assertEquals("a playlist can't be told by its songs", soul.id, onNow(all, soul.id, plays("Slow water")))
        assertEquals(Fav.BOOK, onNow(all, soul.id, plays("", pkg = Sessions.AUDIBLE)))
        assertEquals(null, onNow(all, book.id, plays("Another")))
        assertEquals("two of one name, neither by this artist", null, onNow(listOf(water, water.copy(key = "9", by = "X")), null, plays("Slow water", "Y")))
    }

    @Test fun theSongHasAPlaceInTheRing() {
        val d = listOf(book, soul, water).map { Disc(it, null) }
        fun ring(on: Fav?, starting: Fav? = null) = Shelf(d, on?.id, starting?.id).ring().let { (r, i) -> r.map { it?.fav?.kind ?: "song" } to i }
        assertEquals(listOf("song", "book", "playlist", "album") to 0, ring(null))
        assertEquals(listOf("book", "playlist", "song", "album") to 2, ring(soul))
        assertEquals(listOf("book", "playlist", "album") to 1, ring(soul, soul))
        assertEquals(listOf("book", "playlist", "album") to 2, ring(water))
        assertEquals(listOf("song") to 0, Shelf().ring().let { (r, i) -> r.map { "song" } to i })
    }

    @Test fun anAlbumOrPlaylistIsOfferedNeverASong() {
        val names = Names(listOf(PlexItem("2", "album", "Slow Water", "Slow Tide", "/t/2", count = 9), PlexItem("3", "album", "One Song", "Slow Tide", count = 1),
            PlexItem("4", "playlist", "Kitchen", count = 40), PlexItem("5", "album", "Hits", "A", count = 9), PlexItem("6", "album", "Hits", "B", count = 9)))
        fun offer(p: Playing, has: List<Fav> = emptyList(), n: Names? = names) = offerOf(p, has, n, "s")?.let { "${it.kind} ${it.title} ${it.fav?.key}" }
        assertEquals("album Slow Water 2", offer(plays("slow water")))
        assertEquals("playlist Kitchen 4", offer(plays("Slow Water", queue = "Kitchen")))
        assertEquals("a single", null, offer(plays("One Song")))
        assertEquals("not on the server", null, offer(plays("Nowhere")))
        assertEquals("no album", null, offer(plays("")))
        assertEquals("album Hits 6", offer(plays("Hits", "B"))); assertEquals("whose?", null, offer(plays("Hits", "C")))
        assertEquals("in already", null, offer(plays("Slow Water"), listOf(water)))
        assertEquals("the titles aren't here yet", "album Slow Water null", offer(plays("Slow Water"), n = null))
        assertEquals(book, offerOf(plays("", pkg = Sessions.AUDIBLE), emptyList(), names, "s")?.fav)
        assertEquals(null, offer(plays("", pkg = Sessions.AUDIBLE), listOf(book)))
    }

    @Test fun aWayThatWorkedComesFirstAndOneThatFailedNotAgain() {
        val ids = listOf("a", "b", "c")
        assertEquals(ids, Starter.order(null, emptySet(), ids))
        assertEquals(listOf("c", "b"), Starter.order("c", setOf("a"), ids))
        assertEquals(listOf("b", "c"), Starter.order(null, setOf("a"), ids))
        assertEquals("all failed: from the start", ids, Starter.order(null, ids.toSet(), ids))
    }

    @Test fun aRecordHoldsThenSnaps() {
        assertEquals(0f, snap(0f)); assertEquals(0.5f, snap(0.5f)); assertEquals(-0.5f, snap(-0.5f))
        assertTrue("a third of the way barely moves it", snap(0.17f) < 0.06f)
        for (t in listOf(-0.4f, -0.1f, 0.2f, 0.45f)) assertEquals(t, unsnap(snap(t)), 0.001f)
    }

    @Test fun favoritesMove() {
        assertEquals(listOf(2, 3, 1), moved(listOf(1, 2, 3), 0, 2)); assertEquals(listOf(3, 1, 2), moved(listOf(1, 2, 3), 2, 0))
        assertEquals(listOf(1, 2), moved(listOf(1, 2), 0, 5))
        val f = Fav("album", "A \"b\"", "C", "7", "s"); assertEquals(f, Fav.of(org.json.JSONObject(f.json().toString())))
    }
}
