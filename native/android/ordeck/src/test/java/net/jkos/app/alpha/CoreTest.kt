package net.jkos.app.alpha

import net.jkos.app.alpha.auth.AccountModels
import net.jkos.app.alpha.auth.AuthModels
import net.jkos.app.alpha.auth.Look
import net.jkos.app.alpha.auth.ThemeMode
import net.jkos.app.alpha.auth.Claims
import net.jkos.app.alpha.auth.Pkce
import net.jkos.app.alpha.auth.TokenGrant
import net.jkos.app.alpha.auth.User
import net.jkos.app.alpha.auth.authorizeUrl
import net.jkos.app.alpha.auth.constantTimeEquals
import net.jkos.app.alpha.auth.parseRedirect
import net.jkos.app.alpha.kouros.Album
import net.jkos.app.alpha.kouros.HomeModels
import net.jkos.app.alpha.kouros.PlayPolicy
import net.jkos.app.alpha.kouros.Recovery
import net.jkos.app.alpha.kouros.BookInfo
import net.jkos.app.alpha.kouros.BookNav
import net.jkos.app.alpha.kouros.Shuffles
import net.jkos.app.alpha.kouros.Listen
import net.jkos.app.alpha.kouros.ListenLedger
import net.jkos.app.alpha.kouros.Models
import net.jkos.app.alpha.kouros.PlayContext
import net.jkos.app.alpha.kouros.Playlist
import net.jkos.app.alpha.kouros.BookFile
import net.jkos.app.alpha.kouros.BookLayout
import net.jkos.app.alpha.kouros.BookModels
import net.jkos.app.alpha.kouros.Chapter
import net.jkos.app.alpha.kouros.MediaRef
import net.jkos.app.alpha.kouros.Rates
import net.jkos.app.alpha.kouros.SleepState
import net.jkos.app.alpha.kouros.SleepTimer
import net.jkos.app.alpha.kouros.ModeFacts
import net.jkos.app.alpha.kouros.SessionCore
import net.jkos.app.alpha.kouros.SessionWire
import net.jkos.app.alpha.kouros.SseParser
import java.util.Base64

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The pure half of jkOS Alpha — everything here runs on the JVM, no device. */
class PkceTest {
    @Test fun rfc7636AppendixBVector() {
        // RFC 7636 Appendix B: the published verifier → challenge pair.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun freshAttemptsAreWellFormedAndDistinct() {
        val a = Pkce.create()
        val b = Pkce.create()
        assertTrue(Regex("^[A-Za-z0-9_-]{43}$").matches(a.verifier)) // 32 bytes, base64url, no padding
        assertTrue(Regex("^[A-Za-z0-9_-]{43}$").matches(a.challenge))
        assertTrue(Regex("^[A-Za-z0-9_-]{22}$").matches(a.state))
        assertEquals(Pkce.challengeOf(a.verifier), a.challenge)
        assertNotEquals(a.verifier, b.verifier)
        assertNotEquals(a.state, b.state)
        assertEquals(a.challenge, Pkce.restore(a.verifier, a.state).challenge)
    }

    @Test fun authorizeUrlCarriesS256AndEveryParameter() {
        val p = Pkce.restore("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "abcdefgh12345678")
        val url = authorizeUrl("https://staging.jkos.net", "net.jkos.app.alpha.staging", "net.jkos.app.alpha.staging:/oauth2redirect", p)
        assertEquals(
            "https://staging.jkos.net/auth/native/authorize?response_type=code&client_id=net.jkos.app.alpha.staging" +
                "&redirect_uri=net.jkos.app.alpha.staging%3A%2Foauth2redirect&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM" +
                "&code_challenge_method=S256&state=abcdefgh12345678",
            url,
        )
    }

    @Test fun onlyTheRegisteredRedirectParses() {
        val r = "net.jkos.app.alpha.staging:/oauth2redirect"
        assertEquals(mapOf("code" to "c0de", "state" to "s+t/a"), parseRedirect("$r?code=c0de&state=s%2Bt%2Fa", r))
        assertEquals(mapOf("error" to "access_denied", "state" to "x"), parseRedirect("$r?error=access_denied&state=x", r))
        assertNull(parseRedirect("net.jkos.app.alpha.staging:/elsewhere?code=c&state=s", r)) // the filter matched the scheme only
        assertNull(parseRedirect("net.jkos.app.alpha:/oauth2redirect?code=c&state=s", r)) // the other environment's app
        assertNull(parseRedirect("$r#code=c", r))
        assertNull(parseRedirect(r, r)) // no query at all
        assertNull(parseRedirect("$r?code=a&code=b&state=s", r)) // ambiguous: refused, not guessed
    }

    @Test fun stateComparison() {
        assertTrue(constantTimeEquals("abc", "abc"))
        assertFalse(constantTimeEquals("abc", "abd"))
        assertFalse(constantTimeEquals("abc", "abcd"))
    }
}

/** Held to native/play-context-cases.json — the same vectors test/native.mjs runs through
 *  JavaScript's encodeURIComponent and the server's own parser. */
class PlayContextTest {
    private val doc = JSONObject(File(System.getProperty("jkos.playContextCases") ?: error("jkos.playContextCases not set")).readText())

    private fun JSONObject.expect(): String? = if (isNull("expect")) null else getString("expect")

    @Test fun maxLenMatchesTheServer() = assertEquals(doc.getInt("maxLen"), PlayContext.MAX_LEN)

    @Test fun everyCase() {
        val cases: JSONArray = doc.getJSONArray("cases")
        assertTrue("too few cases to mean anything", cases.length() >= 20)
        val wrong = mutableListOf<String>()
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val got = when (c.getString("kind")) {
                "encode" -> PlayContext.encodeComponent(c.getString("input"))
                "album" -> PlayContext.album(c.getString("artist"), c.getString("album"))
                "artist" -> PlayContext.artist(c.getString("artist"))
                "station" -> PlayContext.station(c.getLong("id"))
                "playlist" -> PlayContext.playlist(c.getLong("id"))
                "book" -> PlayContext.book(c.getLong("id"))
                else -> error("unknown kind ${c.getString("kind")}")
            }
            if (got != c.expect()) wrong += "#$i ${c.getString("kind")}: expected ${c.expect()}, got $got"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }
}

class ListenLedgerTest {
    private var now = 1_700_000_000_000L
    private val ledger = ListenLedger { now }

    @Test fun aStretchUnderOneSecondIsNotAListen() {
        ledger.start(7, "album/a/b")
        now += 999
        assertNull(ledger.close(10_000, 200_000))
        assertFalse(ledger.isOpen)
    }

    @Test fun aStretchIsOneRowWithItsStartAndContext() {
        ledger.start(7, "album/a/b")
        val started = ListenLedger.iso(now)
        now += 42_000
        assertEquals(Listen(7, started, 42_000, false, "album/a/b"), ledger.close(42_000, 200_000))
    }

    @Test fun completedNearTheEndOrWhenThePlayerMovedOn() {
        ledger.start(1, null); now += 5_000
        assertTrue(ledger.close(199_500, 200_000)!!.completed)
        ledger.start(1, null); now += 5_000
        assertTrue(ledger.close(0, 200_000, forcedCompleted = true)!!.completed)
        ledger.start(1, null); now += 5_000
        assertFalse(ledger.close(150_000, 200_000)!!.completed)
        ledger.start(1, null); now += 5_000
        assertFalse(ledger.close(0, 0)!!.completed) // unknown duration: never guessed complete
    }

    @Test fun startingTheSameItemAgainKeepsTheStretch() {
        ledger.start(3, null)
        val started = ListenLedger.iso(now)
        now += 2_000
        ledger.start(3, null)
        now += 2_000
        assertEquals(started, ledger.close(0, 0)!!.startedAt)
    }

    @Test fun closingWithNothingOpenIsNothing() = assertNull(ledger.close(0, 0))

    @Test fun aBookIsItsOwnListenApartFromATrackWithItsId() {
        ledger.start(7, "album/a/b")
        now += 5_000
        ledger.start(7, null, book = true)      // book 7 is not track 7: the track's stretch is replaced
        assertTrue(ledger.isOpenFor(7, book = true)); assertFalse(ledger.isOpenFor(7, book = false))
        now += 2_000
        val row = ledger.close(60_000, 3_600_000)!!
        assertTrue(row.book); assertNull(row.context); assertEquals(2_000, row.msPlayed); assertFalse(row.completed)
    }

    @Test fun timestampsAreJavaScriptsToISOString() {
        assertEquals("1970-01-01T00:00:00.000Z", ListenLedger.iso(0))
        assertEquals("2023-11-14T22:13:20.007Z", ListenLedger.iso(1_700_000_000_007L))
    }
}

class ModelsTest {
    @Test fun albumsTolerateNulls() {
        val a = Models.albums("""[{"album":"Kid A","artist":"Radiohead","year":null,"tracks":10,"duration":2997,"added":"x","anchor_id":5,"cover_id":null}]""")
        assertEquals(Album("Kid A", "Radiohead", null, 10, 2997, 5, null), a.single())
    }

    @Test fun tracksFromAnAlbumAndFromARadio() {
        val t = Models.albumTracks("""[{"id":9,"title":"Idioteque","artist":"Radiohead","album":"Kid A","albumartist":null,"track_no":8,"disc_no":1,"year":2000,"genres":[],"duration":309.4,"cover_path":"/data/c/9.jpg"}]""").single()
        assertEquals(9, t.id); assertEquals(8, t.trackNo); assertNull(t.albumArtist); assertTrue(t.hasCover); assertEquals(309.4, t.durationSec, 0.0)
        val r = Models.radio("""{"basis":"mesh","results":[{"id":11,"title":"X","artist":null,"album":null,"year":null,"duration":1,"has_cover":false}]}""").single()
        assertEquals(11, r.id); assertFalse(r.hasCover); assertNull(r.artist)
        assertTrue(Models.radio("""{"basis":"none"}""").isEmpty())
    }

    @Test fun tokenGrant() {
        val g = AuthModels.tokenGrant("""{"access_token":"a.b.c","token_type":"Bearer","expires_in":900,"refresh_token":"ff","user":{"id":1,"email":"e@x","name":null,"avatar_url":null,"role":"admin"}}""")
        assertEquals(TokenGrant("a.b.c", 900, "ff", User(1, "e@x", null, "admin"), familyId = null), g)
    }

    @Test fun aListenWithoutContextOmitsIt() {
        val with = JSONObject(Models.listenBody(Listen(4, "2026-01-01T00:00:00.000Z", 1500, true, "station/4")))
        assertEquals("station/4", with.getString("context")); assertEquals(4L, with.getLong("item_ref")); assertTrue(with.getBoolean("completed"))
        assertFalse(JSONObject(Models.listenBody(Listen(4, "2026-01-01T00:00:00.000Z", 1500, false, null))).has("context"))
    }

    @Test fun aPlaylistReadsItsRefsWhateverTheyWereWrittenAs() {
        // The web writes numbers; a numeric string reads as its number; anything else is dropped.
        val p = Models.playlists("""[{"id":3,"name":"Run","description":null,"track_refs":[12,"7",1.5,"x",null,-2],"updated_at":"t"}]""").single()
        assertEquals(Playlist(3, "Run", null, listOf(12L, 7L)), p)
        assertEquals(emptyList<Long>(), Models.playlist("""{"id":4,"name":"Empty","track_refs":null}""").trackRefs)
    }

    @Test fun thePlaylistBodiesCarryOnlyWhatChanges() {
        assertEquals("""{"name":"Run"}""", Models.playlistBody(name = "Run"))
        assertEquals("""{"track_refs":[3,1,2]}""", Models.playlistBody(trackRefs = listOf(3L, 1L, 2L)))
        val both = JSONObject(Models.playlistBody("New", emptyList()))   // org.json's key order is a HashMap's
        assertEquals(2, both.length()); assertEquals("New", both.getString("name")); assertEquals(0, both.getJSONArray("track_refs").length())
    }

    @Test fun rowsReadByIdComeBackInTheIdsOrder() {
        // The dataset answers in catalog order; the playlist's order is the ids'. A vanished id is skipped.
        val rows = Models.tracks("""[{"id":1,"title":"A"},{"id":2,"title":"B"},{"id":3,"title":"C"}]""")
        assertEquals(listOf(3L, 1L, 3L), Models.inOrder(listOf(3L, 9L, 1L, 3L), rows).map { it.id })
    }
}

/** The arithmetic under drag-to-reorder: the queue and a playlist both use it. */
class ReorderTest {
    @Test fun theDropIsTheNearestWholeRowInsideTheList() {
        assertEquals(2, Reorder.target(2, 20f, 56f, 5))    // under half a row: stays
        assertEquals(3, Reorder.target(2, 30f, 56f, 5))    // over half: one down
        assertEquals(0, Reorder.target(2, -500f, 56f, 5))  // past the top: first
        assertEquals(4, Reorder.target(2, 500f, 56f, 5))   // past the bottom: last
        assertEquals(1, Reorder.target(1, 80f, 0f, 3))     // rows not measured yet: nowhere
    }

    @Test fun theRowsBetweenSlideAsideTowardTheGap() {
        // Row 1 held over row 3: rows 2 and 3 move up one; 0 and 4 stay.
        assertEquals(listOf(0, 0, -1, -1, 0), (0..4).map { Reorder.shift(it, 1, 3) })
        // Row 3 held over row 1: rows 1 and 2 move down one.
        assertEquals(listOf(0, 1, 1, 0, 0), (0..4).map { Reorder.shift(it, 3, 1) })
    }

    @Test fun aMoveIsRemoveThenInsertAsMedia3Does() {
        assertEquals(listOf("b", "c", "a", "d"), Reorder.move(listOf("a", "b", "c", "d"), 0, 2))
        assertEquals(listOf("d", "a", "b", "c"), Reorder.move(listOf("a", "b", "c", "d"), 3, 0))
        assertEquals(listOf("a", "b"), Reorder.move(listOf("a", "b"), 1, 5))
    }
}

/** The audience claim, and the tabs it allows. */
class AudienceTest {
    private fun token(payload: String) =
        "eyJhbGciOiJSUzI1NiJ9." + Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray()) + ".sig"

    private val apiApps = listOf("beigeboard", "kouros")

    @Test fun audIsReadFromTheTokensPayload() {
        assertEquals(setOf("auth", "ordeck", "kouros"), Claims.audOf(token("""{"sub":"7","aud":["auth","ordeck","kouros"]}""")))
        assertEquals(setOf("auth"), Claims.audOf(token("""{"aud":"auth"}""")))
    }

    @Test fun anythingThatIsNotATokenHasNoAudience() {
        assertEquals(emptySet<String>(), Claims.audOf(""))
        assertEquals(emptySet<String>(), Claims.audOf("not.a.token"))
        assertEquals(emptySet<String>(), Claims.audOf("only.two"))
        assertEquals(emptySet<String>(), Claims.audOf(token("""{"sub":"7"}""")))
        assertEquals(emptySet<String>(), Claims.audOf(token("""{"aud":7}""")))
        assertEquals(setOf("auth"), Claims.audOf(token("""{"aud":["auth",7,null]}"""))) // only strings count
    }

    @Test fun aUserGetsEveryTabInOrder() {
        val aud = setOf("auth", "beigeboard", "ordeck", "jkdeploy", "kouros")
        assertEquals(listOf(Tab.Home, Tab.App("beigeboard"), Tab.App("kouros"), Tab.Account), Tabs.forAud(aud, apiApps))
    }

    @Test fun aTabExistsOnlyForAnAppInTheAudience() {
        // A guest's token: jkAuth and BeigeBoard, neither ORDECK nor KourOS.
        assertEquals(listOf(Tab.App("beigeboard"), Tab.Account), Tabs.forAud(setOf("auth", "beigeboard"), apiApps))
        assertEquals(listOf(Tab.Home, Tab.Account), Tabs.forAud(setOf("auth", "ordeck"), apiApps))
        assertEquals(emptyList<Tab>(), Tabs.forAud(emptySet(), apiApps))
    }

    @Test fun anAppTheBuildHasNoBaseForGetsNoTab() {
        // jkDeploy is in a user's aud but this build has no API base for it.
        assertEquals(listOf(Tab.Home, Tab.Account), Tabs.forAud(setOf("auth", "ordeck", "jkdeploy"), emptyList()))
    }
}

/** jkAuth's account shapes: the profile, the devices list, and the bodies the app sends. */
class AccountTest {
    @Test fun theProfileCarriesTheModeAndTheVersion() {
        val p = AccountModels.profile("""{"user":{"id":3,"email":"a@b.c","name":"Ann","role":"user"},"preferences":{"theme":{"mode":"dark","primary":"#ffb000","secondary":"#4ecdc4"}},"prefs_version":7}""")
        assertEquals("Ann", p.user.name)
        assertEquals(ThemeMode.Dark, p.themeMode)
        assertEquals(7, p.prefsVersion)
    }

    @Test fun theLookIsTheThemeAndTheEffects() {
        val p = AccountModels.profile("""{"user":{"id":3,"email":"a@b.c","name":"Ann","role":"user"},"preferences":{"theme":{"mode":"light","primary":"#5CD66A","secondary":"#c08aff"},"effects":{"halation":false,"scanLines":true,"scanStrength":0.6}}}""")
        assertEquals(Look(ThemeMode.Light, "#5cd66a", "#c08aff", halation = false, scanLines = true, scanStrength = 0.6), p.look)
        // Kept across restarts as written, and read back the same.
        assertEquals(p.look, Look.fromJson(p.look.toJson()))
        assertEquals(Look(), Look.fromJson(null)); assertEquals(Look(), Look.fromJson("not json"))
    }

    @Test fun aLookFallsBackToTheSuitesDefaults() {
        // Nothing stored: the house pair, halation on, scan lines off (auth-client's defaults).
        val bare = AccountModels.profile("""{"user":{"id":3,"email":"a@b.c","name":null,"role":"user"},"preferences":{}}""").look
        assertEquals(Look(), bare); assertEquals("#ffb000", bare.primary); assertTrue(bare.halation); assertFalse(bare.scanLines)
        // The legacy nested theme kept its pair under `dark`.
        val legacy = AccountModels.profile("""{"user":{"id":3,"email":"a@b.c","name":null,"role":"user"},"preferences":{"theme":{"mode":"dark","dark":{"primary":"#a8d8ff","secondary":"#ff6b5a"}}}}""").look
        assertEquals("#a8d8ff", legacy.primary); assertEquals("#ff6b5a", legacy.secondary)
        // A stored colour is drawn, so anything but a hex is refused.
        val odd = AccountModels.profile("""{"user":{"id":3,"email":"a@b.c","name":null,"role":"user"},"preferences":{"theme":{"primary":"red; background:url(x)","secondary":"#12"},"effects":{"scanStrength":9}}}""").look
        assertEquals("#ffb000", odd.primary); assertEquals("#4ecdc4", odd.secondary); assertEquals(1.0, odd.scanStrength, 0.0)
    }

    @Test fun aMissingOrUnknownModeIsSystem() {
        val bare = """{"user":{"id":3,"email":"a@b.c","name":null,"role":"user"},"preferences":{}}"""
        assertEquals(ThemeMode.System, AccountModels.profile(bare).themeMode)
        assertEquals(0, AccountModels.profile(bare).prefsVersion)
        assertEquals(ThemeMode.System, ThemeMode.of("sepia"))
        assertEquals(ThemeMode.Light, ThemeMode.of("light"))
        // The legacy nested theme keeps `mode` at its top too.
        val legacy = """{"user":{"id":3,"email":"a@b.c","name":null,"role":"user"},"preferences":{"theme":{"mode":"light","dark":{"primary":"#fff"}}}}"""
        assertEquals(ThemeMode.Light, AccountModels.profile(legacy).themeMode)
    }

    @Test fun darkIsTheChoiceOrTheDevice() {
        assertTrue(ThemeMode.Dark.isDark(systemDark = false))
        assertFalse(ThemeMode.Light.isDark(systemDark = true))
        assertTrue(ThemeMode.System.isDark(systemDark = true))
        assertFalse(ThemeMode.System.isDark(systemDark = false))
    }

    private val sessions = """{"sessions":[
        {"family_id":"f-browser","created_at":"2026-11-10T08:00:00.000Z","last_used_at":"2026-11-16T09:00:00.000Z","remember_me":true,"revoked":false,"revoked_reason":null,"client_id":null,"rotations":4,"current":false},
        {"family_id":"f-old","created_at":"2026-10-01T08:00:00.000Z","last_used_at":"2026-10-02T09:00:00.000Z","remember_me":false,"revoked":true,"revoked_reason":"logout","client_id":null,"rotations":1,"current":false},
        {"family_id":"f-me","created_at":"2026-11-16T07:00:00.000Z","last_used_at":"2026-11-16T08:00:00.000Z","remember_me":true,"revoked":false,"revoked_reason":null,"client_id":"net.jkos.app.alpha.staging","rotations":2,"current":false}
    ]}"""

    @Test fun thisDeviceIsTheFamilyTheTokenEndpointNamed() {
        val d = AccountModels.devices(sessions, "f-me")
        assertEquals(listOf("f-me", "f-browser", "f-old"), d.map { it.familyId }) // mine, the live ones, the signed-out ones
        assertEquals(listOf(true, false, false), d.map { it.isThisDevice })
        assertEquals("net.jkos.app.alpha.staging", d[0].clientId)
        assertNull(d[1].clientId)
        assertTrue(d[2].revoked)
        assertEquals("logout", d[2].revokedReason)
    }

    @Test fun withNoFamilyNamedNothingIsMarked() {
        val d = AccountModels.devices(sessions, null)
        assertTrue(d.none { it.isThisDevice })
        assertEquals(listOf("f-browser", "f-me", "f-old"), d.map { it.familyId }) // the server's order, signed-out last
        assertEquals(emptyList<Any>(), AccountModels.devices("{}", "f-me"))
    }

    @Test fun theBodiesTheAppSends() {
        assertEquals("""{"name":"Ann B"}""", AccountModels.nameBody("Ann B"))
        val theme = JSONObject(AccountModels.themeBody(ThemeMode.Light, 7))
        assertEquals(7, theme.getInt("prefs_version"))
        // Only the mode: the server deep-merges, so the accent pair and every other slice stay.
        assertEquals("""{"theme":{"mode":"light"}}""", theme.getJSONObject("preferences").toString())
        assertEquals("""{"family_id":"f-browser"}""", AccountModels.revokeBody("f-browser"))
    }

    @Test fun aGrantNamesTheSessionWhenTheServerDoes() {
        val user = """{"id":1,"email":"a@b.c","name":null,"role":"admin"}"""
        assertEquals("fam-1", AuthModels.tokenGrant("""{"access_token":"a","expires_in":900,"refresh_token":"r","family_id":"fam-1","user":$user}""").familyId)
        assertNull(AuthModels.tokenGrant("""{"access_token":"a","expires_in":900,"refresh_token":"r","user":$user}""").familyId)
    }
}

/** Audiobooks: the shapes, a book's files and chapters, and the bodies the app sends. */
class BooksTest {
    private val layout = BookLayout(
        listOf(BookFile(1, 600.0), BookFile(0, 1200.0)),   // out of order on purpose: play order is by index
        listOf(Chapter(0.0, 900.0, "One"), Chapter(900.0, 1500.0, "Two"), Chapter(1500.0, 1800.0, "Three")),
    )

    @Test fun aPositionInTheBookIsAFileAndAnOffset() {
        assertEquals(1_800_000L, layout.totalMs)
        assertEquals(0 to 0L, layout.locate(0))
        assertEquals(0 to 1_199_000L, layout.locate(1_199_000))
        assertEquals(1 to 0L, layout.locate(1_200_000))          // on a boundary: the later file
        assertEquals(1 to 600_000L, layout.locate(9_999_999))    // past the end: the end
        assertEquals(0 to 0L, layout.locate(-5))
        assertEquals(1_200_000L, layout.startOf(1))
        assertEquals(1, layout.files[1].index)
    }

    @Test fun chaptersAcrossTheFiles() {
        assertEquals(0, layout.chapterAt(899_999)); assertEquals(1, layout.chapterAt(900_000)); assertEquals(-1, layout.chapterAt(1_800_000))
        assertEquals(1_500_000L, layout.nextChapterStart(1_000_000)); assertNull(layout.nextChapterStart(1_600_000))
        // Back: this chapter's start, or the one before within its first three seconds.
        assertEquals(900_000L, layout.previousChapterStart(1_000_000))
        assertEquals(0L, layout.previousChapterStart(901_000))
        assertEquals(0L, layout.previousChapterStart(1_000))
    }

    @Test fun aQueueEntryIsATrackOrABooksFile() {
        assertEquals(MediaRef.TrackRef(12), MediaRef.parse("12"))
        assertEquals(MediaRef.BookFileRef(7, 2), MediaRef.parse(MediaRef.of(7, 2)))
        for (junk in listOf("-1", "book:7", "book:x:0", "book:7:-1", "track:7:0", "book:7:0:1", "")) assertNull(junk, MediaRef.parse(junk))
    }

    @Test fun bookRefsArriveAsTextAndAreCoercedAtOneDoor() {
        val p = BookModels.progress("""[{"id":1,"book_ref":"13","position":61.5,"duration":3600,"finished":false,"last_played":"t"},{"id":2,"book_ref":"x","position":1}]""")
        assertEquals(1, p.size); assertEquals(13L, p[0].bookId); assertEquals(1L, p[0].id); assertEquals(61.5, p[0].positionSec, 0.0)
        val b = BookModels.bookmarks("""[{"id":4,"book_ref":13,"position":90,"title":null,"note":null}]""").single()
        assertEquals(13L, b.bookId); assertNull(b.title)
    }

    @Test fun aBooksDetailCarriesItsFilesAndChapters() {
        val d = BookModels.detail("""{"id":3,"title":"Dune","author":"Frank Herbert","narrator":null,"series":null,"series_seq":null,"year":1965,"duration":75000,"cover_path":"covers/3.jpg","description":"<p>Arrakis &amp; spice</p>","files":[{"index":0,"duration":75000,"codec":"aac","compat_ready":false}],"chapters":[{"start":0,"end":600,"title":""}]}""")
        assertEquals("Dune", d.book.title); assertTrue(d.book.hasCover); assertEquals(1965, d.book.year)
        assertEquals(listOf(BookFile(0, 75000.0)), d.files)
        assertEquals("Chapter 1", d.chapters.single().title)                // a blank title gets a name
        assertEquals("Arrakis & spice", BookModels.plain(d.description))    // HTML flattened, never rendered
        assertEquals("Frank Herbert", BookModels.byline(d.book))
    }

    @Test fun theBodiesTheBookHalfSends() {
        val p = JSONObject(BookModels.progressBody(13, 61_500, 3_600_000, false, "2026-11-17T00:00:00.000Z"))
        assertEquals(13L, p.getLong("book_ref")); assertEquals(61.5, p.getDouble("position"), 0.0); assertEquals(3600.0, p.getDouble("duration"), 0.0)
        assertFalse(p.getBoolean("finished")); assertEquals("2026-11-17T00:00:00.000Z", p.getString("last_played"))
        assertFalse(JSONObject(BookModels.bookmarkBody(13, 1_000, "  ")).has("title"))
        val l = JSONObject(BookModels.bookListenBody(net.jkos.app.alpha.kouros.Listen(13, "t", 5_000, true, "album/x/y", book = true)))
        assertFalse(l.has("context")); assertEquals(13L, l.getLong("item_ref"))
    }

    @Test fun ratesCycleThroughTheEnginesPresets() {
        assertEquals(listOf(0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f), Rates.PRESETS)
        assertEquals(1.25f, Rates.next(1f)); assertEquals(0.75f, Rates.next(2.5f))
        assertEquals(listOf("0.75×", "1×", "1.5×", "2.5×"), listOf(0.75f, 1f, 1.5f, 2.5f).map(Rates::label))
    }

    @Test fun theSleepTimer() {
        val t = SleepTimer.plan("15", nowMs = 1_000, chapterEndMs = null)
        assertEquals(1_000 + 15 * 60_000L, t.deadlineMs); assertFalse(t.due(900_000, 0)); assertTrue(t.due(901_000, 0))
        val c = SleepTimer.plan(SleepState.CHAPTER, 0, chapterEndMs = 900_000)
        assertFalse(c.due(0, 899_000)); assertTrue(c.due(0, 899_750))     // a quarter second early
        assertFalse(SleepTimer.plan(SleepState.CHAPTER, 0, null).on)       // no chapter to end: off
        assertFalse(SleepTimer.plan("90", 0, null).on)                     // not a mode: off
    }
}

/** The listening session's pure half, held to the two case files the web and the server pass too. */
class SessionTest {
    private fun cases(prop: String) = JSONObject(File(System.getProperty(prop) ?: error("$prop not set")).readText())

    private fun JSONObject.strOrNull(k: String) = if (!has(k) || isNull(k)) null else getString(k)

    /** JSON as plain values, numbers as doubles, so two bodies compare by content, not key order. */
    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().associateWith { canon(v.opt(it)) }.toSortedMap()
        is JSONArray -> (0 until v.length()).map { canon(v.opt(it)) }
        is Number -> v.toDouble()
        JSONObject.NULL -> null
        else -> v
    }

    @Test fun theRoleIsRouteTsModeOf() {
        val doc = cases("jkos.sessionModeCases").getJSONArray("cases")
        val wrong = (0 until doc.length()).mapNotNull { i ->
            val c = doc.getJSONObject(i)
            val f = c.getJSONObject("facts")
            val got = SessionCore.modeOf(
                ModeFacts(f.getBoolean("available"), f.strOrNull("active"), f.getString("me"), f.getBoolean("activeOnline"), f.getBoolean("holdsLock"), f.getBoolean("lockElsewhere")),
            ).wire
            if (got == c.getString("expect")) null else "#$i $f: expected ${c.getString("expect")}, got $got"
        }
        assertTrue(wrong.joinToString("\n"), doc.length() >= 8 && wrong.isEmpty())
    }

    @Test fun everyReportIsTheBodyTheServerAccepts() {
        val doc = cases("jkos.sessionStateCases")
        val all = doc.getJSONArray("cases")
        val wrong = (0 until all.length()).mapNotNull { i ->
            val c = all.getJSONObject(i)
            val p = c.getJSONObject("player")
            val ids = p.getJSONArray("mediaIds")
            val sl = p.getJSONObject("sleep")
            val sleep = SleepState(
                sl.getString("mode"),
                if (sl.has("deadlineMs")) sl.getLong("deadlineMs") else null,
                if (sl.has("chapterEndMs")) sl.getLong("chapterEndMs") else null,
            )
            val got = SessionCore.reportBody(
                doc.getString("deviceId"),
                SessionCore.PlayerState(
                    (0 until ids.length()).map { ids.getString(it) }, p.getInt("current"), p.getLong("positionMs"), p.getBoolean("playing"),
                    p.getDouble("rate").toFloat(), p.getString("repeat"), p.strOrNull("context"), p.getDouble("volume").toFloat(),
                    p.getBoolean("muted"), sleep, p.getLong("nowMs"),
                    p.optJSONArray("shuffleOrder")?.let { a -> (0 until a.length()).map { a.getInt(it) } },
                ),
            )
            if (canon(got) == canon(c.getJSONObject("expect"))) null else "${c.getString("name")}:\n  expected ${c.getJSONObject("expect")}\n  got      $got"
        }
        assertTrue(wrong.joinToString("\n"), all.length() >= 6 && wrong.isEmpty())
    }

    @Test fun everyCommandIsTheArgsTheServerReads() {
        val doc = cases("jkos.sessionCommandCases")
        val all = doc.getJSONArray("cases")
        val wrong = (0 until all.length()).mapNotNull { i ->
            val c = all.getJSONObject(i)
            val b = c.getJSONObject("build")
            fun items() = b.getJSONArray("items").let { a -> (0 until a.length()).map { a.getString(it) } }
            val got = when (b.getString("kind")) {
                "simple" -> SessionCore.Commands.simple()
                "load" -> SessionCore.Commands.load(items(), b.getInt("start"), if (b.has("positionMs")) b.getLong("positionMs") else null, b.strOrNull("context"))
                "enqueue" -> SessionCore.Commands.enqueue(items(), b.getBoolean("next"))
                "seek" -> SessionCore.Commands.seek(b.getLong("ms"))
                "skip" -> SessionCore.Commands.skip(b.getLong("deltaMs"))
                "segment" -> SessionCore.Commands.segment(b.getBoolean("next"))
                "volume" -> SessionCore.Commands.volume(b.getString("device"), b.getDouble("level").toFloat())
                "jump" -> SessionCore.Commands.jump(b.getInt("index"))
                "remove" -> SessionCore.Commands.remove(b.getInt("index"))
                "reorder" -> SessionCore.Commands.reorder(b.getInt("from"), b.getInt("to"))
                "shuffle" -> SessionCore.Commands.shuffle(b.getBoolean("on"))
                "repeat" -> SessionCore.Commands.repeat(b.getString("mode"))
                "sleep" -> SessionCore.Commands.sleep(b.getString("mode"))
                else -> error("unknown kind")
            }
            if (canon(got) == canon(c.getJSONObject("args"))) null else "${c.getString("name")}: expected ${c.getJSONObject("args")}, got $got"
        }
        assertTrue(wrong.joinToString("\n"), all.length() >= 10 && wrong.isEmpty())
        val body = SessionCore.commandBody("pause", SessionCore.Commands.simple(), doc.getString("from"), "k-1")
        assertEquals(setOf("op", "args", "from", "idempotency_key"), body.keys().asSequence().toSet())
    }

    @Test fun aPlayContextReadsBackAsThePlaceItNames() {
        val doc = JSONObject(java.io.File(System.getProperty("jkos.playContextCases")!!).readText())
        val all = doc.getJSONArray("cases")
        val wrong = (0 until all.length()).mapNotNull { i ->
            val c = all.getJSONObject(i)
            if (c.isNull("expect")) return@mapNotNull null   // a context the encoder refuses: nothing to read back
            val want = when (c.getString("kind")) {
                "album" -> PlayContext.Place.Album(c.getString("artist"), c.getString("album"))
                "artist" -> PlayContext.Place.Artist(c.getString("artist"))
                "playlist" -> PlayContext.Place.Playlist(c.getLong("id"))
                "book" -> PlayContext.Place.Book(c.getLong("id"))
                "station" -> PlayContext.Place.Station(c.getLong("id"))
                else -> return@mapNotNull null
            }
            val got = PlayContext.parse(c.getString("expect"))
            if (got == want) null else "${c.getString("expect")}: expected $want, got $got"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
        // What the server's parsePlayContext refuses, this refuses too.
        for (bad in listOf("", "album/A", "album/%E0%A4%A/x", "album/a/b/c", "station/x", "station/1234567890123", "radio/1", "artist/%"))
            assertNull(bad, PlayContext.parse(bad))
        assertEquals("AC/DC", PlayContext.decodeComponent("AC%2FDC")); assertEquals("Sigur Rós", PlayContext.decodeComponent("Sigur%20R%C3%B3s"))
        assertNull(PlayContext.decodeComponent("%C3%28"))   // not UTF-8
    }

    @Test fun theHomeReadsTheWidgetsOwnFixture() {
        val fixture = JSONObject(java.io.File(System.getProperty("jkos.homeFixture")!!).readText()).getJSONObject("ready").getJSONObject("home")
        val h = HomeModels.home(fixture.toString())
        assertEquals(fixture.getJSONObject("stats").getInt("tracks"), h.tracks)
        assertEquals(fixture.getString("library_label"), h.libraryLabel)
        assertEquals(fixture.getJSONArray("continue_books").length(), h.continueBooks.size)
        assertEquals(fixture.getJSONArray("recent").length(), h.recent.size)
        assertEquals(fixture.getJSONArray("deep_in").length(), h.deepIn.size)
        assertEquals(fixture.getJSONArray("fresh_albums").length(), h.freshAlbums.size)
        assertEquals(fixture.getJSONObject("time_of_day").getJSONArray("results").length(), h.timeOfDay.size)
        assertTrue(h.runs.isNotEmpty() && h.runs.all { it.tracks.isNotEmpty() })
        // Every recent row opens somewhere: its route is a play context.
        assertTrue(h.recent.map { it.route }.toString(), h.recent.all { PlayContext.parse(it.route) != null })
        assertTrue(h.continueBooks.all { it.positionSec in 0.0..it.durationSec })
        assertEquals("Good evening", h.copy(slot = "evening").greeting); assertEquals("Still up", h.copy(slot = "late").greeting); assertEquals("Home", h.copy(slot = null).greeting)
    }

    @Test fun shuffleStartsAtTheCurrentEntryAndCoversEveryOther() {
        for (seed in 1L..40L) {
            val o = Shuffles.currentFirst(9, 4, kotlin.random.Random(seed)).toList()
            assertEquals(4, o.first())
            assertTrue(Shuffles.isPermutation(o, 9))
        }
        assertEquals(Shuffles.currentFirst(9, 4, kotlin.random.Random(7)).toList(), Shuffles.currentFirst(9, 4, kotlin.random.Random(7)).toList())
        assertTrue(Shuffles.isPermutation(Shuffles.currentFirst(5, -1, kotlin.random.Random(3)).toList(), 5))   // nothing current: a plain shuffle
        assertEquals(emptyList<Int>(), Shuffles.currentFirst(0, 0, kotlin.random.Random(1)).toList())
        assertFalse(Shuffles.isPermutation(listOf(0, 0, 1), 3)); assertFalse(Shuffles.isPermutation(listOf(0, 1), 3)); assertFalse(Shuffles.isPermutation(listOf(0, 1, 3), 3))
    }

    @Test fun aBooksNextAndPreviousAreChapters() {
        val ch = listOf(Chapter(0.0, 600.0, "One"), Chapter(600.0, 1500.0, "Two"), Chapter(1500.0, 3000.0, "Three"))
        val b = BookInfo(7, 0, 3_000_000, ch)
        assertEquals(600_000L, BookNav.step(b, 30_000, next = true))        // in One → Two
        assertEquals(1_500_000L, BookNav.step(b, 700_000, next = true))     // in Two → Three
        assertNull(BookNav.step(b, 2_000_000, next = true))                 // in the last: nowhere on
        assertEquals(600_000L, BookNav.step(b, 700_000, next = false))      // well into Two → its start
        assertEquals(0L, BookNav.step(b, 601_000, next = false))            // just into Two → One
        assertEquals(0L, BookNav.step(b, 1_000, next = false))              // the first: its start
        assertEquals(0L, BookNav.step(BookInfo(8, 0, 90_000, emptyList()), 50_000, next = false))   // no chapters: back to the start
        assertNull(BookNav.step(BookInfo(8, 0, 90_000, emptyList()), 50_000, next = true))
    }

    @Test fun onlyAPassingFaultIsRetried() {
        assertTrue(Recovery.isTransient(androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED))
        assertTrue(Recovery.isTransient(androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(Recovery.isTransient(androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertFalse(Recovery.isTransient(androidx.media3.common.PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE))
        assertEquals("This file can't be played on this phone.", Recovery.message(androidx.media3.common.PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED))
        assertTrue(Recovery.DELAYS_MS.toList().zipWithNext().all { (a, b) -> b > a })
    }

    @Test fun repeatCyclesOffAllOneAndHasTheSessionsNames() {
        val off = androidx.media3.common.Player.REPEAT_MODE_OFF; val all = androidx.media3.common.Player.REPEAT_MODE_ALL; val one = androidx.media3.common.Player.REPEAT_MODE_ONE
        assertEquals(listOf(all, one, off), listOf(off, all, one).map(PlayPolicy::nextRepeat))
        assertEquals(listOf("off", "all", "one"), listOf(off, all, one).map(PlayPolicy::repeatName))
        assertEquals(listOf(off, all, one, off), listOf("off", "all", "one", "loop").map(PlayPolicy::repeatOf))
    }

    @Test fun aSessionsShuffleAndRepeatAreItsQueuesPolicy() {
        val s = SessionWire.session(JSONObject("""{"rev":2,"active_device":"d","queue":{"items":["kouros:1","kouros:2"],"cursor":0,"policy":{"shuffle":true,"repeat":"one","shuffleSeed":0,"shuffleOrder":[1,0]}},"item_ref":"kouros:1","position_ms":0,"playing":false,"rate":1}"""))!!
        assertTrue(s.shuffle); assertEquals("one", s.repeat)
        val bare = SessionWire.session(JSONObject("""{"rev":1,"queue":{"items":[],"cursor":-1},"position_ms":0,"playing":false}"""))!!
        assertFalse(bare.shuffle); assertEquals("off", bare.repeat)
    }

    @Test fun aRemotesReorderMovesABookWithAllItsFiles() {
        val v = SessionCore.collapse(listOf("book:7:0", "book:7:1", "12", "13"), 0)   // [book:7, kouros:12, kouros:13]
        assertEquals(Triple(0, 2, 2), v.move(0, 2))    // the book to the end: [12, 13, b0, b1]
        assertEquals(Triple(3, 4, 0), v.move(2, 0))    // 13 to the front: [13, b0, b1, 12]
        assertEquals(Triple(0, 2, 1), v.move(0, 1))    // the book after 12: [12, b0, b1, 13]
        assertNull(v.move(1, 1)); assertNull(v.move(5, 0)); assertNull(v.move(0, 9))
    }

    @Test fun theStreamsFraming() {
        val p = SseParser()
        val got = listOf(": ping", "", "event: session", "data: {\"a\":", "data: 1}", "", "data: x\r", "", "event: empty", "").mapNotNull(p::feed)
        assertEquals(listOf("session" to "{\"a\":\n1}", "message" to "x"), got)
    }

    @Test fun aSessionAndWhereItIsNow() {
        val s = SessionWire.session(JSONObject("""{"rev":4,"active_device":"d","queue":{"items":["kouros:12","book:7"],"cursor":1},"context":null,"item_ref":"book:7","position_ms":1000,"playing":true,"rate":1.5,"sleep_mode":null,"sleep_remaining_ms":null,"reported_at":"2026-11-17T00:00:00.000Z"}"""))!!
        assertEquals(listOf("kouros:12", "book:7"), s.items); assertEquals(1, s.cursor); assertNull(s.context); assertNull(s.sleepMode)
        val at = java.time.Instant.parse("2026-11-17T00:00:00.000Z").toEpochMilli()
        assertEquals(1000 + 3000, s.positionAt(at + 2000))               // 2 s at 1.5×
        assertEquals(1000, s.copy(playing = false).positionAt(at + 2000))
        assertEquals(1000, s.positionAt(at - 5000))                        // a clock behind the report never goes back
    }

    @Test fun reconnectsBackOffAndDeviceIdsAreTheServers() {
        assertEquals(3000, SessionWire.backoffMs(0, 0.5)); assertEquals(30000, SessionWire.backoffMs(9, 0.5)); assertEquals(2400, SessionWire.backoffMs(0, 0.0))
        assertTrue(SessionWire.isDeviceId(SessionWire.newDeviceId())); assertFalse(SessionWire.isDeviceId("not-a-uuid"))
    }

    @Test fun aSessionItemMapsBackToItsFirstFile() {
        val v = SessionCore.collapse(listOf("book:7:0", "book:7:1", "12", "13"), 3)
        assertEquals(listOf("book:7", "kouros:12", "kouros:13"), v.items)
        assertEquals(2, v.cursor); assertEquals(0, v.entryOf(0)); assertEquals(2, v.entryOf(1)); assertEquals(-1, v.entryOf(9))
    }
}

/** The HUD shelf and BeigeBoard's half, held to the case files the web and the server pass too. */
class BeigeBoardTest {
    private fun cases(prop: String) = JSONObject(File(System.getProperty(prop) ?: error("$prop not set")).readText())

    private fun canon(v: Any?): Any? = when (v) {
        is JSONObject -> v.keys().asSequence().associateWith { canon(v.opt(it)) }.toSortedMap()
        is JSONArray -> (0 until v.length()).map { canon(v.opt(it)) }
        is Number -> v.toDouble()
        JSONObject.NULL -> null
        else -> v
    }

    private fun refJson(r: net.jkos.app.alpha.auth.HudRef?): Any = if (r == null) JSONObject.NULL else JSONObject().apply {
        put("app", r.app); put("id", r.id); put("label", r.label); r.deeplink?.let { put("deeplink", it) }; r.tone?.let { put("tone", it) }; r.ts?.let { put("ts", it) }
    }

    @Test fun theShelfIsReadAndWrittenAsHudPrefsTsDoes() {
        val doc = cases("jkos.hudShelfCases")
        val reads = doc.getJSONArray("read")
        val wrong = mutableListOf<String>()
        for (i in 0 until reads.length()) {
            val c = reads.getJSONObject(i)
            val s = net.jkos.app.alpha.auth.HudShelf.read(c.getJSONObject("preferences"))
            val got = JSONObject().put("pins", JSONArray(s.pins.map(::refJson))).put("focus", refJson(s.focus))
            if (canon(got) != canon(c.getJSONObject("expect"))) wrong += "${c.getString("name")}: got $got"
        }
        val writes = doc.getJSONArray("write")
        for (i in 0 until writes.length()) {
            val c = writes.getJSONObject(i)
            val body = when (c.getString("key")) {
                "hudPins" -> {
                    val a = c.getJSONArray("value")
                    net.jkos.app.alpha.auth.HudShelf.pinsBody(net.jkos.app.alpha.auth.HudShelf.read(JSONObject().put("hudPins", a)).pins)
                }
                else -> net.jkos.app.alpha.auth.HudShelf.focusBody(net.jkos.app.alpha.auth.HudShelf.read(JSONObject().put("hudFocus", c.get("value"))).focus)
            }
            if (canon(JSONObject(body).getJSONObject("preferences")) != canon(c.getJSONObject("expect"))) wrong += "${c.getString("name")}: got $body"
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun pinningTogglesAndFocusIsOne() {
        val r = net.jkos.app.alpha.auth.HudRef("beigeboard", "4", "Call the bank")
        val empty = net.jkos.app.alpha.auth.Shelf(emptyList(), null)
        val pinned = net.jkos.app.alpha.auth.HudShelf.togglePin(empty, r, 99)
        assertEquals(listOf(r.copy(ts = 99)), pinned)
        assertEquals(emptyList<Any>(), net.jkos.app.alpha.auth.HudShelf.togglePin(net.jkos.app.alpha.auth.Shelf(pinned, null), r, 100))
        assertEquals(r, net.jkos.app.alpha.auth.HudShelf.toggleFocus(empty, r))
        assertNull(net.jkos.app.alpha.auth.HudShelf.toggleFocus(net.jkos.app.alpha.auth.Shelf(emptyList(), r), r))
    }

    @Test fun everyBodyIsTheDeclaredOne() {
        val all = cases("jkos.beigeboardBodyCases").getJSONArray("cases")
        val wrong = (0 until all.length()).mapNotNull { i ->
            val c = all.getJSONObject(i)
            val b = c.getJSONObject("build")
            var notSent = emptyList<String>()
            fun s(k: String) = if (b.has(k) && !b.isNull(k)) b.getString(k) else null
            val got = when (b.getString("kind")) {
                "create" -> net.jkos.app.alpha.beigeboard.Items.createBody(b.getString("title"), b.getString("itemKind"), s("dueDate"), s("time"), b.getString("key"), if (b.has("parentId")) b.getLong("parentId") else null)
                "complete" -> net.jkos.app.alpha.beigeboard.Items.completeBody(b.getBoolean("completed"))
                "update" -> {
                    val ch = b.getJSONObject("changes")
                    net.jkos.app.alpha.beigeboard.Items.updateBody(ch.keys().asSequence().associateWith { if (ch.isNull(it)) null else ch.get(it) })
                }
                "dependency" -> net.jkos.app.alpha.beigeboard.Items.dependencyBody(b.getLong("dependsOn"))
                "deload" -> net.jkos.app.alpha.beigeboard.Items.deloadBody(b.getBoolean("on"))
                "librarySave", "libraryEdit" -> {
                    val ch = b.getJSONObject("changes")
                    fun v(k: String): Any? = when (val x = ch.opt(k)) { JSONObject.NULL -> null; is JSONArray -> (0 until x.length()).map { x.getString(it) }; else -> x }
                    net.jkos.app.alpha.beigeboard.Library.body(ch.keys().asSequence().associateWith(::v), edit = b.getString("kind") == "libraryEdit")
                }
                "routineImport" -> net.jkos.app.alpha.beigeboard.Routines.importBody(b.getJSONObject("document"), s("note")).also { notSent = it.notSent }.body
                "bundleImport" -> net.jkos.app.alpha.beigeboard.Routines.bundleBody(b.getJSONObject("document")).also { notSent = it.notSent }.body
                "libraryImport" -> net.jkos.app.alpha.beigeboard.Library.importBody(b.getString("text"))!!
                else -> error("unknown kind")
            }
            val wantNotSent = c.optJSONArray("notSent")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            if (canon(got) == canon(c.getJSONObject("body")) && notSent == wantNotSent) null
            else "${c.getString("name")}: expected ${c.getJSONObject("body")} (not sent $wantNotSent), got $got (not sent $notSent)"
        }
        assertTrue(wrong.joinToString("\n"), all.length() >= 8 && wrong.isEmpty())
    }

    @Test fun anUndeclaredFieldCannotBeWritten() {
        val thrown = runCatching { net.jkos.app.alpha.beigeboard.Items.updateBody(mapOf("parent_id" to 3)) }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
    }

    private fun item(id: Long, kind: String = "task", due: String? = null, done: Boolean = false, time: String? = null, end: String? = null, parent: Long? = null, accent: String? = null) =
        net.jkos.app.alpha.beigeboard.Items.item(JSONObject().apply {
            put("id", id); put("kind", kind); put("title", "#$id"); put("completed", if (done) 1 else 0)
            put("due_date", due ?: JSONObject.NULL); put("scheduled_time", time ?: JSONObject.NULL); put("end_date", end ?: JSONObject.NULL)
            put("parent_id", parent ?: JSONObject.NULL); put("accent", accent ?: JSONObject.NULL)
        })

    @Test fun todayIsWhatTheWebsMobileTodayShows() {
        val d = "2026-11-17"
        val items = listOf(
            item(1, due = d, time = "14:00"), item(2, due = d), item(3, due = d, time = "09:00"), item(4, due = d, done = true),
            item(5, due = "2026-11-10"), item(6, due = "2026-11-10", done = true), item(7, due = "2026-11-18"),
            item(8, kind = "event", due = "2026-11-16", end = "2026-11-18", time = "08:00"), item(9, kind = "event", due = d, time = "07:00"),
            item(10, kind = "goal", due = d),
        )
        val t = net.jkos.app.alpha.beigeboard.Today.of(items, d)
        assertEquals(listOf(3L, 1L, 2L), t.active.map { it.id })          // by time, untimed last
        assertEquals(listOf(4L), t.done.map { it.id }); assertEquals(listOf(5L), t.overdue.map { it.id })
        assertEquals(listOf(9L, 8L), t.events.map { it.id })              // a multi-day event shows on each of its days
        assertEquals(3L, t.next?.id); assertEquals(25, t.pct)
    }

    @Test fun progressIsTheLeafTasksLessARoutinesSessions() {
        val items = listOf(
            item(1, kind = "goal"), item(2, kind = "milestone", parent = 1), item(3, parent = 2, done = true), item(4, parent = 2),
            item(5, parent = 1), item(6, parent = 5, done = true),            // 5 has a child, so it isn't a leaf
            item(7, kind = "routine", parent = 1), item(8, parent = 7, done = true),   // a routine's session isn't progress
            item(9, kind = "goal"), item(10, kind = "goal", parent = 9),      // a goal under a goal isn't a top goal
        )
        val tree = net.jkos.app.alpha.beigeboard.Tree(items)
        assertEquals(net.jkos.app.alpha.beigeboard.Progress(2, 3), tree.progress(1))
        assertEquals(67, tree.progress(1).pct); assertEquals(0, tree.progress(9).pct)
        assertEquals(listOf(1L, 9L), tree.goals.map { it.id })
        assertEquals(listOf(3L, 4L), tree.children(2).map { it.id })
    }

    @Test fun aRoutinesReadsAndItsImportReports() {
        val prev = net.jkos.app.alpha.beigeboard.Routines.preview("""{"id":4,"sessions":[{"cycle":2,"phase":"build","deload":false,"line":"3 steps","steps":[{"key":"squat","title":"Back Squat","line":"3 × 5 @ 185 lb"}]}]}""")
        assertEquals(2, prev.single().cycle); assertEquals("3 × 5 @ 185 lb", prev.single().steps.single().line)
        val ser = net.jkos.app.alpha.beigeboard.Routines.series("""{"steps":[{"key":"go","title":"Go","points":[{"cycle":0,"date":"2026-11-02","completed":true,"deload":false,"prescribed":5,"performed":3,"met":false},{"cycle":1,"date":null,"completed":false,"deload":false,"prescribed":6,"performed":null,"met":null}]}]}""")
        assertEquals(listOf(3.0, null), ser.single().points.map { it.performed }); assertEquals(false, ser.single().points[0].met)
        assertNull(net.jkos.app.alpha.beigeboard.Routines.metric("""{"id":4,"metric":null}"""))
        assertEquals(40, net.jkos.app.alpha.beigeboard.Routines.metric("""{"metric":{"measure":"volume","unit":"reps","label":"Reps","target":500,"value":200,"pct":40}}""")!!.pct)
        val dry = net.jkos.app.alpha.beigeboard.Routines.routineReport("""{"ok":true,"dryRun":true,"slug":"lower","action":"update","warnings":[{"path":"steps[0]","code":"NO_PROGRESSION","message":"never gets harder"}],"summary":"Mon, Thu","sessions":[]}""")
        assertTrue(dry.dryRun); assertEquals(listOf("Would update “lower”"), dry.lines); assertEquals("never gets harder", dry.warnings.single().message)
        val b = net.jkos.app.alpha.beigeboard.Routines.bundleReport("""{"ok":true,"library":{"created":1,"updated":0},"routines":[{"slug":"pc","created":true}]}""")
        assertEquals(listOf("Library: 1 new, 0 updated", "Routine “pc”: created"), b.lines)
        assertTrue(net.jkos.app.alpha.beigeboard.Routines.isBundle(JSONObject("""{"routines":[]}"""))); assertFalse(net.jkos.app.alpha.beigeboard.Routines.isBundle(JSONObject("""{"title":"x","spec":{}}""")))
        assertTrue(runCatching { net.jkos.app.alpha.beigeboard.Library.body(mapOf("slug" to "x"), edit = true) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test fun theCalendarsDaysStartOnMonday() {
        assertEquals("2026-11-16", net.jkos.app.alpha.beigeboard.Days.weekStart("2026-11-22"))   // a Sunday
        assertEquals("2026-11-16", net.jkos.app.alpha.beigeboard.Days.weekStart("2026-11-16"))   // a Monday
        assertEquals(listOf("2026-11-16", "2026-11-22"), net.jkos.app.alpha.beigeboard.Days.week("2026-11-19").let { listOf(it.first(), it.last()) })
        val nov = net.jkos.app.alpha.beigeboard.Days.monthCells(2026, 11)                         // 1 Nov 2026 is a Sunday
        assertEquals(6 + 30, nov.size); assertNull(nov[5]); assertEquals("2026-11-01", nov[6])
        val items = listOf(item(1, due = "2026-11-17", time = "10:00"), item(2, kind = "event", due = "2026-11-16", end = "2026-11-18", time = "08:00"),
            item(3, kind = "goal", due = "2026-11-17"), item(4, due = "2026-11-16", end = "2026-11-18"))
        assertEquals(listOf(2L, 1L), net.jkos.app.alpha.beigeboard.Days.on(items, "2026-11-17").map { it.id })   // a task's end_date spans nothing
    }

    @Test fun anAccentIsTheNearestDrawableOne() {
        val goal = item(1, kind = "goal", accent = "#C0392B"); val ms = item(2, kind = "milestone", parent = 1, accent = "var(--color-accent)"); val task = item(3, parent = 2)
        val byId = listOf(goal, ms, task).associateBy { it.id }
        assertEquals(0xFFC0392BL, net.jkos.app.alpha.beigeboard.accentOf(task, byId))
        assertNull(net.jkos.app.alpha.beigeboard.accentOf(item(4), byId))
        assertEquals("9:05 AM", net.jkos.app.alpha.beigeboard.fmtTime("09:05")); assertEquals("12:30 PM", net.jkos.app.alpha.beigeboard.fmtTime("12:30"))
    }

    @Test fun looseLeavesAreTasksUnderNoGoal() {
        val bb = net.jkos.app.alpha.beigeboard.Tree(listOf(
            item(1, kind = "goal"), item(2, kind = "milestone", parent = 1), item(3, parent = 2),   // under a goal: filed
            item(4, due = "2026-11-20"), item(5, done = true, due = "2026-11-01"), item(6),          // loose
            item(7, kind = "routine"), item(8, parent = 7, due = "2026-11-18"),                      // a routine's session: its home
            item(9, kind = "milestone"), item(10, parent = 9),                                       // under a list but no goal: loose
        ))
        assertEquals(listOf(4L, 6L, 10L, 5L), bb.loose().map { it.id })   // open first; dated, then undated (ties keep their order); done last
        val desk = net.jkos.app.alpha.beigeboard.Desk
        val today = "2026-11-18"
        assertEquals("OVERDUE" to true, desk.looseState(item(11, due = "2026-11-17"), today))
        assertEquals("TODAY" to false, desk.looseState(item(12, due = today), today))
        assertEquals("NOV 20" to false, desk.looseState(item(13, due = "2026-11-20"), today))
        assertEquals("DONE" to false, desk.looseState(item(14, due = "2026-11-17", done = true), today))
        assertEquals("NO DATE" to false, desk.looseState(item(15), today))
    }
}
