# jkOS — Native shells (Android + Linux desktop)

Installable apps that show the suite. They come in two kinds:

- **Web shells** load the live site at its real origin. None bundles a copy of a frontend, so
  auth, the `.jkos.net` session cookie and the CORS-free peer proxy work unchanged. A bundled
  app would run at a local origin (`capacitor://localhost`, `file://`) where none of them do,
  which is why Capacitor was rejected for KourOS.
- **Native apps** (`android: 'native'`) have no page at all. Their UI is Kotlin and Compose,
  they call their start app's API directly, and they sign in through jkAuth's **native sign-in**
  (PKCE in a Custom Tab), holding a Bearer token rather than a cookie. There are three: jkOS Alpha
  (§ [5](#5--jkos-alpha--the-native-app)), the KourOS app (§ [5a](#5a--kouros--the-listening-app)) and jkOS Launcher.

For the operator's runbook (build, sign, install, verify), see
[OPERATIONS.md § Native apps](../OPERATIONS.md#native-apps-android--desktop).

| Shell | Package | Platforms | Kind | Opens on | Keeps inside itself |
|---|---|---|---|---|---|
| **jkOS** | `net.jkos.app` | Android, Linux | TWA / Electron | ORDECK | every suite app with its own origin |
| **KourOS** | `net.jkos.kouros` | Android, Linux | TWA / Electron | KourOS | KourOS + jkAuth |
| **jkOS Home** | `net.jkos.home` | Android | home-screen launcher | ORDECK | every suite app with its own origin |
| **jkOS Alpha** | `net.jkos.app.alpha` | Android | native (Compose + Media3) | ORDECK | BeigeBoard's and KourOS's APIs, jkAuth, and (staging) the health probes, by Bearer token |
| **KourOS (native)** | `net.jkos.kouros.app` | Android | native (Compose + Media3), module `:kouros` | its own Home | KourOS's API and jkAuth's `/auth/`, by Bearer token |
| **jkOS Launcher** | `net.jkos.launcher` | Android | native home screen (Compose), module `:launcher` | its own Home | BeigeBoard's API and jkAuth's `/auth/`, by Bearer token |

KourOS is part of jkOS **and** its own app (Plex and Plexamp): its own icon, its own entry in
recents, and `kouros.jkos.net` links open in it. jkOS Home is ORDECK as a home panel on a
dedicated tablet or phone, as a kiosk (see [below](#jkos-home--the-launcher)). jkOS Alpha is
the suite as one **native** app (see [below](#5--jkos-alpha--the-native-app)). Its version carries
the channel (`0.2.0-alpha`).

A **debug build is a staging build**: package `<id>.staging`, name "… (staging)", pointed at
`staging.jkos.net`. It installs beside the release app, never over it.

---

## 1 · Layout

```
native/
├── shells.js              THE list of shells — one row each. Everything below derives from it.
├── gen-native.mjs         projects shells.js into the generated files (--check in the gate)
├── origin-cases.json      the navigation rule, as test vectors both implementations pass
├── android/               one Gradle project (AGP 9.4, Gradle 9.8, JDK 21, compileSdk 37, targetSdk 36)
│   ├── toolchain.json     the pinned JDK + command-line tools + SDK levels (sha256)
│   ├── toolchain.mjs      installs exactly that, into Docker or a local dir
│   ├── build.mjs          `pnpm android:build` — Docker or local SDK, same caches + debug key
│   ├── signing.mjs        `pnpm android:signing` — the release key → assetlinks.json
│   ├── Dockerfile         the build image: node:20-slim by digest + toolchain.mjs
│   ├── shells.json        GENERATED — flavors, package ids, icons, version
│   ├── gradle/verification-metadata.xml   sha256 of every Maven artifact
│   ├── twa/               :twa — one flavor per TWA shell; no app code
│   │   └── src/<shell><Debug|Release>/res/   GENERATED per variant
│   ├── home/              :home — the launcher (Kotlin)
│   │   └── src/<debug|release>/res/          GENERATED per build type
│   ├── listen/            :listen — the library both listening apps stand on: auth/ (jkAuth: sign-in, the
│   │                      session, the one API client) and kouros/ (the API, the player, the listening session)
│   ├── kouros/            :kouros — the KourOS app: the look and the screens, nothing else
│   └── ordeck/            :ordeck — jkOS Alpha, the native app (Kotlin + Compose + Media3)
│       ├── src/<debug|release>/res/          GENERATED: api_apps + api_bases, auth_origin, client_id, redirect_uri, portal_url, the health probes
│       └── src/main/java/net/jkos/app/alpha/ the shell; one package per app beneath it:
│           auth/ (the account screen), kouros/ (its screens), beigeboard/, ordeck/
├── *-cases.json           shared vectors the app and the web or server both pass: play contexts, the session,
│                          the HUD shelf, the HUD's order, BeigeBoard's bodies
└── desktop/               Electron — OUTSIDE the pnpm workspace (own lockfile)
    ├── src/policy.js      every security decision, pure (the gate requires it)
    ├── src/main.js        applies policy.js; nothing else
    ├── src/shells.json    GENERATED
    └── scripts/dist.mjs   `pnpm dist` → out/<shell>/*.deb
```

## 2 · What derives from what

Nothing about a shell is typed twice. `shells.js` declares only what is a real decision: id,
name, package, which app it opens on, what it reaches, and its Android kind. From that:

- **Origins** come from `@jkos/suite-manifest`. `reach: 'suite'` means every app with its own
  production origin (so not an origin-less gateway, and not jkDeploy, which lives under the
  staging origin). jkAuth is always added, because sign-in is a full-page redirect to it.
  Adding an app to the suite reaches those shells with no edit in `native/`.
- **The icon and bar colour** come from the start app's **web manifest**
  (`apps/<start>/public/manifest.webmanifest`): its 512 px PNGs by purpose, and `theme_color`.
  The Android build copies the maskable PNG in at build time (`ShellIcon` in
  `native/android/build.gradle.kts`). Nothing is redrawn and nothing is committed twice.
- **Staging URLs** are `staging.jkos.net` + `/` for ORDECK or `/<id>/` for any other app.
  `check:native` holds each one to a real `location` in the staging server block.
- **The asset links** (what Chrome checks before hiding the URL bar) come from `signing.mjs`.
  It writes every TWA package with the one release fingerprint into `infra/nginx/assetlinks.json`,
  and `gen-nginx-weave.mjs --check` fails if any origin a TWA trusts doesn't serve them.
- **SDK levels** (`compileSdk`, build-tools) come from `toolchain.json`, which both the installer
  and Gradle read. From API 37 the SDK names a platform with a minor version (`android-37.0`),
  so `platform` names the package the installer lays down, and the installer refuses one that
  isn't a platform of `compileSdk`. AGP maps `compileSdk = 37` to that directory. compileSdk is
  37 because Compose 1.12 requires it; targetSdk, the runtime behaviour, stays 36. **The version** (`VERSION` in `shells.js`) sets Android's `versionName` and
  `versionCode` (`1.2.3` → `10203`), and the desktop `package.json` must equal it.

- **A native app's identity** comes from `nativeConfig()`: its package is its jkAuth client id,
  and `<package>:/oauth2redirect` its redirect URI. `gen-native.mjs` writes the same pair into
  the app's `shell.xml` *and* into `apps/jkauth/src/native-clients.json`, the list jkAuth
  honours, so the APK and the server can't disagree about where a code may be sent. A native
  app's Gradle module is its row's `module`, or its start app when it names none (`:ordeck`), and `settings.gradle.kts`
  includes every one listed in `shells.json`.

The generated files are **checked in**, not built inside Gradle: an origin list is a grant, and a
grant should be reviewable in a diff in the exact form the APK will carry it. So is a redirect
URI.

## 3 · The trust model

**The origin list is the trust boundary.** Each shell keeps a navigation inside itself only if
it lands on one of its origins. What happens to anything else depends on the shell:

| | Off-list navigation | Page gets | Native code beside the page |
|---|---|---|---|
| TWA (jkOS, KourOS) | Chrome shows its URL bar / opens it in the browser | nothing Chrome doesn't give any site | none |
| Desktop (Electron) | handed to the system browser (`https:`/`http:`/`mailto:` only; never `file:` or a custom scheme) | no Node, no preload, one permission (`clipboard-sanitized-write`) | the main process, which decides by `policy.js` |
| jkOS Home | **refused**: a kiosk doesn't give a guest the browser | the `jkosShell` bridge on the start origin only | the launcher |
| jkOS Alpha | there are no navigations: no WebView, no page | nothing | the whole app; its trust list is generated (`api_bases`, `auth_origin`, the health probes), and only those get its token |

**One navigation rule, two implementations.** The rule is https only, no userinfo, the default
port only, and the origin exactly equal to a listed origin, with no prefix, suffix or pattern
match. It lives in `native/origin-cases.json` as 25 test vectors. `OriginPolicy.kt` (Android,
JVM unit test) and `policy.js` (desktop, `check:native`) must both return the declared answer
for every case. They can't share code (Kotlin vs JS), so they share a declared behaviour.

**Least privilege, as shipped:**

- **The TWAs** declare no permissions and no code. Merged in from the libraries: a `<queries>`
  entry to find a browser (from androidbrowserhelper), plus androidx's standard non-exported
  startup provider and a profile-installer receiver gated by the system-only `DUMP` permission.
- **jkOS Home** asks for `INTERNET` only. `<queries>` is exactly MAIN/LAUNCHER, never
  `QUERY_ALL_PACKAGES`. The network security config allows https and system CAs only, and the
  drawer activity isn't exported.
- **Both Android apps** set `allowBackup="false"` *and* data-extraction rules that exclude the
  data root from cloud backup **and** device transfer. `allowBackup` alone doesn't stop Android
  12+'s device-to-device copy, and the WebView's cookie jar holds a live session.
- **The desktop app** flips Electron fuses in the binary itself: no run-as-Node, no
  `NODE_OPTIONS`/`--inspect`, only its own integrity-checked asar, and cookies encrypted at rest
  with the OS keyring. It also keeps a separate profile per shell × environment.

### The bridge (jkOS Home only)

On the start origin (ORDECK) only, in the main frame only, the page gets `window.jkosShell`.
It's injected by `WebViewCompat.addWebMessageListener`, **never** `addJavascriptInterface`:
that one is injected into every frame of every origin the WebView ever shows and can't tell
them apart. `check:native` fails on any `addJavascriptInterface`.

| Message (page → shell) | Reply |
|---|---|
| `{"type":"info"}` | `{"type":"info","shell":"home","package":"net.jkos.home","version":"0.2.0"}` |
| anything else | `{"type":"error","error":"unknown message type"}` |

```js
if (window.jkosShell) {                      // absent everywhere except jkOS Home
  jkosShell.onmessage = (e) => console.log(JSON.parse(e.data))
  jkosShell.postMessage(JSON.stringify({ type: 'info' }))
}
```

That's the whole surface today. To add a message, add a row here and a `when` branch in
`Bridge.kt`, and keep each reply a declared shape. An app on a WebView too old for
origin-scoped listeners gets no bridge at all (the page still works).

## 4 · jkOS Home — the launcher

- **It never strands the device.** An unreachable portal (NAS rebooting, Wi-Fi down, a 5xx at
  the edge) shows a native offline screen that retries every 30 s. A renderer crash rebuilds
  the activity. Home, while the portal is down, retries at once.
- **The hidden drawer:** hold one finger still in the **top-left corner (48 dp) for 2 s**. It
  lists **Android settings** and **Choose home app** first (the way out in every state), then
  every app with a launcher icon. The gesture watches touches without consuming them, so the
  page underneath gets every event until it fires. It keeps guests out, not someone who knows
  it's there. For a real lock, use device-owner lock-task mode, which needs a factory reset
  and isn't built.
- Back walks the page's history and stops: a home screen has nothing behind it.
- **Not built yet:** file upload (`<input type=file>` does nothing), downloads, keep-screen-on
  (use Android's "Stay awake while charging" for now), and lock-screen media controls. A
  WebView doesn't forward Media Session the way Chrome does, so for music on a phone, use the
  KourOS app.

## 4b · jkOS Launcher — the native home screen

A phone's everyday home screen (`native/android/launcher`, row `jkos-launcher` in `shells.js`,
`module: 'launcher'` because `:ordeck` is taken). The device's apps in one of four looks (below),
with the phone's own calendar,
Open-Meteo weather and Health Connect steps/calories beside the person's BeigeBoard day, which
can be ticked off from Home. Signs in through jkAuth's native sign-in under its own client id,
and reaches **BeigeBoard alone** (plus `/auth/profile` for the look). Every first-frame input is
read from local files before `setContent`, and even its debug (staging) build is
non-debuggable and R8-shrunk, so Home opens without a load. check:native § 7b holds its
permissions, Tonearm's guards, exported components, redirect filter, package visibility, and that only
`jkos/SessionStore.kt` writes jkOS data (Keystore-sealed). Renders:
`pnpm android:build -- :launcher:testDebugUnitTest -Pjkos.screens` → `launcher/build/screens/`.

- **The masthead is fixed** (`Masthead.kt`): date tab, the headline, clock and the lines beside it.
  It is the standard jkOS part over every arrangement, so it is not a `Block` and no setting moves,
  sizes or hides it. The clock (`BigTime`), Fraunces on light and Josefin Slab on dark, fills one box in every look: same figure height, same cell
  per digit, same foot line, with AM/PM pinned to it. Beside it is the record, always (`MastheadPlayer`): what
  is playing, or was last. Without a record app or access to it, battery and alarm (`MastheadInfo`).
- **Home is one page and never scrolls.** Under the masthead is a list of blocks (`Block` in
  `Logic.kt`, saved in `Config.blocks`): readouts, today, weather, any app's widget. `shareOut` gives
  each row its height so the page is exactly full; `eventsIn` decides how many events
  fit, and "+N more" opens the whole day. Beside Today the weather is one line at its foot (`DayWeather.kt`): a swipe goes through
  the days, a hold opens the hours inside the card, with the finger as the time and what is on then lit in the list. `HomeRoom.fits` is asked before anything is added: a
  widget that won't fit is offered another's place. If large text or a turned phone leaves too
  little, the last blocks give way and a line says which. `Lines` holds the line heights both the
  sums and the drawing use, so change them there.
- **Made for the Pixel 11 Pro** (1280 × 2856 at 480 dpi, 427 × 952 dp): the renders use that size.
- **Two settings make the look, two choices each**: Styling (`Config.styling`: Journal or Deck) and
  Color (`Config.color`: light or dark, or empty to go as jkOS is). Journal is cardstock (`kraft`,
  `tube`), with grain, optional pressed type, and on dark a layer of depth (`Glass.kt`: edge shading
  alone). Deck is a device's screen (`moss`, and `oled` in true black): mono type and no paper
  effects, which `Config.worn()` takes off without losing the person's Journal settings.
- **Icons are glyphs, made by styling** (`Glyph` in `Pin.kt`): matte vinyl pins on Journal, inlays on
  Deck (a screen's colours on black, quiet inks on moss). An app with no drawn glyph has its own icon
  traced into one (`smallIcon`, `trace`). A glyph in three colours or more has neutral lines.
- **Widgets** (`Widgets.kt`) are ordinary AppWidgets. There is no BIND_APPWIDGET permission, so
  Android asks the person. A widget takes the face's theme colours, is re-inked, or stays as made.
  `PinWidgetActivity` (exported) receives another app's "add to home screen", the Claude app's
  included; it checks the request and accepts only on Add, after binding. `Brief.kt` writes the
  design brief a person hands to Claude for a widget in the current face; it holds nothing personal.
- **Apps on Home open at once; from the Apps list they ask for a code** (`CodeGate.kt`): four digits
  shown on screen, on a pad shuffled each time. It is friction, not access control. App shortcuts
  held from Apps go through it too. A focus app's pause comes after it. `Config.appsCode` turns it off.
- **Headers have an edge** (`PageHeader` in `Header.kt`): a folder's flap, round-shouldered on light
  Journal and cut square on Deck. There is no back key: the Back gesture, or a
  press on the title. What scrolls goes under it, and lists run to the foot of the screen; nothing fades. A
  scrolling part pads itself with `underHeader()` and `aboveFoot()`.

- **The lock screen** (`LockScreen.kt`, Settings → Look → Lock screen): a wallpaper, since an app can't
  draw a clock there or learn where it is. `LockPlan`'s places were measured: the full view on Jag's Pixel
  11 Pro with the Weather clock, the view with notifications on Android 16's own. The unlock
  disc is the record's label. Two designs, each worked out rather than drawn by eye: *Black hole* (`LockHole.kt`
  traces light round the hole to find where the disc's stripes are seen; `LockSky.kt` holds the real galaxies and
  stars round M87, from NASA's catalogues, their light bent the same way, running on behind the phone's words) and
  *Zen garden* (`LockGarden.kt`, one unbroken stroke of a rake over raked sand). `paint` takes a second or more
  at full size, so never call it on the main thread. Android shows a
  wallpaper 1.1 times its size (`config_wallpaperMaxScale`), so the picture is drawn that much smaller.
  Set only when asked (Android lets no app keep the old one), then it follows the look; one the person
  sets later is never overwritten. The clock's color is theirs to pick in Wallpaper & style.
- **The live record** (`LiveRecord.kt`, Settings → Look → Lock screen → Live lock screen; the still picture and the preview there are one frame of it): the same two
  designs as a live wallpaper, with the cover pressed on the whole record and no tonearm (Jag's call). No app
  may put a live wallpaper on, so the row opens Android's own preview. One clock moves all of it: `Spin`, the
  record's turning, which goes on at a crawl with no music. The still picture is frame zero of it and
  looks the same, so Settings says which one is on, and Home offers the live one once.
  - *`LiveHole`* is two shaders. One bends an unbent sheet of `LockSky` round the hole for every frame while it
    slides in a small ring and is dragged round by the disc, faster near it, in seven rings that each turn
    whole (a smooth swirl would wind the sky up); every other ring is on its own sheet, so nothing is cut between two; the other carries a soft change of hue along each stripe (deeper, never white or brown: both looked like metal), by a map of which
    gas each pixel sees (`LockHole.disc`'s `orbit`), and two thin tapered cuts along each stripe, placed by a second map (`across`), so the turning can be read: the innermost at 1.25 turns to the record's one, the outer ones
    slower (Kepler). Shaders need API 33 and a hardware
    canvas; `ScreensTest.onChip` renders them. Below 33 the still picture stands in.
  - *`LiveGarden`* rakes one pass after another at the speed of the record's edge. `Ways` picks two places on
    the edge of a grid and finds the way between them, round 3 to 5 stones (laid anew each day) and the curves of
    the last passes; two in three go round the record. The grid, the rake and the rings round
    stones and record share one 12 dp pitch: change one alone and slivers show between lanes. The heap before the rake is sand, but in the ridges' color on OLED black, where black sand reads as a hole. Only the pass being raked is drawn; done ones are laid
    into the picture off the main thread.
  - *It must cost nothing unseen.* Hidden or in the always-on display (Android reports a live wallpaper
    hidden there) there is no frame, no timer and no session watched. Seen, it draws 30 frames a second, music or not. To measure
    it, count `Total frames rendered` in `dumpsys gfxinfo <package>` with only the lock screen up;
    SurfaceFlinger's `--latency` reads 0 for this layer even while it draws.
  - *Android does not enlarge a live wallpaper*, so it is painted without the still picture's 1.1 correction.
  - `Wallpaper.sync` stands aside while it is on the home screen, and `LockScreen.sync` only ever replaces a
    still picture of ours.
- **Tonearm is inside it** (`tonearm/`, `TonearmActivity`, `Record.kt`): the phone half of Jag's watch
  app, with its own icon, name and Recents card. It shows and controls what Plexamp or Audible plays
  (`Sessions.RECORD_APPS`), puts it on the watch, and takes steps and heart rate back; the watch's
  steps and calories stand in on Home while Health Connect has none.
  - *Notification access* is Android's only way to see another app's media session. The person gives
    it. Every notification type is filtered out in the manifest and no code reads one.
  - *Its listeners run in `:tonearm`*, so a fault there leaves Home up. They tell Home by small files
    (`WatchFiles`); the player on Home reads the sessions itself.
  - *The record on Home has no arm* (Jag's call; Tonearm's page keeps it). Tap plays and pauses, a swipe up or
    down goes through the favorites and starts the one it is left on, a hold opens them (`Crate.kt`). Home itself
    hands `RecordSwipe` every swipe that begins in the corner beside the clock, out to the screen's edge: a
    gesture on the disc alone was missed by a thumb and opened Apps or the shade. `:tonearm`
    writes the last record and the last Audible book to files, so both can be resumed with their apps closed.
  - *Favorites* (`Favorites.kt`) are albums, artists and playlists in Plexamp, and the current Audible book.
    Plexamp documents no way to start one from outside, so `Starter` tries several, listens to its session for
    the right music, and remembers per kind which one worked. Tonearm's page shows what came of each. Proven
    against a stand-in on the emulator only, until someone has read that page on a phone with Plexamp.
  - *Starting a closed player* (`Resume`): it answers before its queue is loaded, and a play that early is
    lost, so play is pressed until music is heard, and the app's service is held meanwhile. Only then, and
    only from Home, is the app opened. The watch comes in through `:tonearm`, where no screen may be opened.
    `Starter` counts no way as failed while the player was still starting.
  - *The song always has its own place in the swipe* (`Shelf.ring`), right after the playlist or artist it was
    started from; a favorite album or book that is on is that place. What can be added is a whole album, playlist or book
    (`offerOf`), never a song.
  - *Search asks Plex, not Plexamp*, which lets no app browse it (`plex/`). The person signs in on Plex's own
    page (a PIN). Titles are kept on the phone and searched there; covers come from the server. § 7b of
    check:native holds where the token is kept and where it may go; CONTROLS.md CF-5 says why.
  - *`AppBridge`* lets the person's own apps reach the watch, both ways behind a signature permission.
  - *The watch app must be made for this launcher*: the Wear Data Layer only joins apps with the same
    application id and key. `launcher/watch/build.sh <tonearm project> <out dir>` builds the watch app
    and face from the Tonearm project (which it only reads) under the staging id and this repo's debug
    key. A release launcher would need them under `net.jkos.launcher` and the release key.
  - `play-services-wearable` is the launcher's one Google Play services dependency. It adds no
    permission; Fragment is pinned beside it only because it drags in a broken 1.1.

- **News is inside it too** (`NewsActivity`, `Ticker.kt`, `jkos/News.kt`, `jkos/Wire.kt`): its own icon and Recents
  card, AngelOS's stories and reports, and every news setting. The masthead's right end is its headline.
  - *Home never asks for a report.* `News.beat` runs while Home is drawn, reads the list at most every ten
    minutes, and so never uses the AI. Only the News screen calls `POST /api/reports`.
  - *`Wire` stands in* while AngelOS can't be asked: four public feeds, headlines only, no token sent.
    check:native holds its three hosts. AP and Reuters come through Google News.
  - *A photo lies behind the open story's words* (`NewsPhoto.kt`): toned between two colours the ink can be read
    on, with its broad light taken off so it makes no bright patch. `NewsTest` holds both for any photo. From
    AngelOS it comes through AngelOS; `Wire`'s come from BBC's and NPR's own picture hosts. None: a sun and orbits.
  - *The headline changes every 15 minutes* (or 30, or 60) to the best story not shown for six hours.
  - Its settings are in their own file (`Ticker`), because Home writes `Config` whole.

Pure rules (blocks, the page's sums, search, sections, the code, day arithmetic) are in `Logic.kt`, held by `LogicTest`.

## 5 · jkOS Alpha — the native app

One native Android app for the suite: Compose UI, Media3 playback, no WebView, no bundled
frontend. Package `net.jkos.app.alpha` (a debug build is `….staging`, against
`staging.jkos.net`), module `native/android/ordeck` (named after its start app), jkAuth client
`app: 'ordeck'`. Its versionName carries the channel: `0.2.0-alpha` (release),
`0.2.0-alpha-staging` (debug). That string is on screen as "ALPHA · staging · …", at the foot of
the Home tab and on the Account tab.

### The shell and the tabs

`Shell.kt` signs in, then draws a bottom bar of tabs, each with its own back stack (`Nav`, no
navigation library; Back pops the tab's stack, then returns to Home), and the mini player above
the bar. **A tab exists only for an app in the access token's `aud`** (`Tabs.forAud`): least
privilege in the UI, read from a claim the servers enforce on every request anyway. The audience
is kept in the sealed session file, so the tabs are right at a cold start. Consent rests on
ORDECK being in the person's `aud`: a user or an admin, not a guest.

One Kotlin package per app under `net.jkos.app.alpha`:

- **`ordeck/` — Home: the HUD.** `HudOrder` reads the person's arrangement
  (`preferences.ordeck.hud`, the legacy top-level key as the fallback) as the web's
  `loadHudState` + `layoutForBreakpoint` do for the mobile tier, read top to bottom, left to
  right. `native/hud-order-cases.json` holds both to it (`check:native` runs the web's real
  code; the JVM test runs `HudOrder`). `Slices.kt` ports the web's slices (`useHudData.ts`):
  clock, today, month, focus, pinned, alerts. `HudModel` reads the profile once (the
  arrangement, the shelf, the AI switch), holds a BeigeBoard `Board`, and probes each app's
  health (`HealthApi`, the URLs `shells.js` derives). It refreshes every minute, the probes every
  30 s, only while Home is up and the app is in front, and keeps the last arrangement per person
  in the sealed prefs so a cold start draws at once. Cards: clock, Today (tick in place, quick
  add), calendar, the week as an agenda, focus (END FOCUS), pinned, systems, alerts. Weather
  isn't drawn (its key lives in the browser); another app's card is counted at the foot.
  Tapping an item opens BeigeBoard's `ItemSheet` over the Home. Arranging stays on the web: the
  ✎ opens `portal_url` in a Custom Tab.
- **`beigeboard/`**: `BeigeBoardApi` over the declared routes, `Items` for the shape and the
  bodies (each holds only its capability's declared fields; `check:native` holds them,
  CONTROLS.md CF-4), and a `Board` holding the items with optimistic writes. Today, goals and
  lists (`Tree`, measured as the web's getProgress), the calendar (the web's phone week and
  month; an event's colour is its own, its source's from `SOURCE_TINTS`, or its goal's),
  routines (`Cadence` ports the web's week strip and streak) and the library. A routine is
  changed as its document, through the import's dry run and then the import. Pin and focus are
  the HUD shelf in jkAuth's preferences (`auth/HudShelf.kt`), read with the web's XC-5 fallback.
- **`kouros/`**: KourOS opens on its **Home** (the web's `kouros-home`, from the one
  declared read `discoverHome` with the listener's own hour: continue listening, recently
  played, runs, this hour's picks, the artists the listener is deep in, what's new), beside
  the albums, the artists and the books. Then search, playlists, the queue (Media3's own, so
  every edit is a player call), the album and artist pages (Play, Shuffle once, discs, "If
  you like this" from `discoverSimilar`), audiobooks and the listening session. A recent row
  opens the place it was played from by reading its play context back
  (`PlayContext.parse`, the server's `parsePlayContext` ported and held to the same case
  file). **One face draws Now Playing and the mini player** (`NowPlayingUi.kt`): `PlayerFace`
  is plain values and every verb goes through `PlayerControls`, which drives the player here
  (`LocalControls`) or sends the session's output a command (`RemoteControls`), so the
  phone's own playback and its remote can't drift apart. A playlist's tracks are read by id
  (`/api/tracks?ids=`, in pieces of Weave's `IN_MAX`), never by pulling the catalog.
  Reordering, in the queue and in a playlist, is one grip-bound `ReorderList` over pure
  `Reorder` arithmetic. The tab's root keeps its section, its search and the album grid's
  place, so coming back from an album finds the grid where it was.
- **`auth/`**: sign-in, the session, the one transport, and the Account tab: the display name
  and the theme mode through `/auth/profile`, the devices list and sign-out-a-device through
  `/auth/sessions` (the app marks "this device" by the `family_id` the token endpoint returned).
  Password and two-factor stay jkAuth's own pages, opened in a Custom Tab.

### What the app may call

- **Its whole trust list is generated** into `shell.xml` from `nativeConfig()`: one API base per
  reached app (`api_apps` / `api_bases`), the jkAuth that signs it in (`auth_origin`), its
  client id and redirect URI, the web portal (`portal_url`), and the systems card's health
  probes (`health_apps` / `health_urls` / `ai_apps`, `health_bearer`). No `jkos.net` URL is
  typed in the Kotlin (`check:native`).
- **One transport holds the token** (`BearerClient`), attaching it only to URLs under the root
  it was built for. `AppApi` builds one for `${an app's base}/api/`, `AccountApi` one for
  `${auth_origin}/auth/`, and `HealthApi` one per derived probe URL, on a staging build only:
  the staging edge gates the probes behind `auth_request`, which reads the Bearer; production's
  `/health/<peer>` routes are open, so no token goes there (`check:native` holds the flag to
  both edge confs, probe by probe). The player's data source asks KourOS's client the same
  question before it adds the header. Nothing else may build the header.
- **Every `/api/…` path** an app's package types is a route that app's `discovery.js`
  declares, or is on `check:native`'s short named list of routes its web client also uses
  undeclared (the media streams and covers).
- **Redirects are not followed.** Behind the staging edge gate an unauthenticated call is
  answered with a **302 to the sign-in page**, not a 401; followed, it would become a 200 of
  HTML. A 3xx is treated as a 401: renew once, retry once.

### Sign-in: jkAuth's native sign-in

OAuth 2.0 for native apps (RFC 8252), authorization code + PKCE (RFC 7636):

1. The app makes a PKCE pair and a `state`, **seals them to disk first**, then opens
   `${auth_origin}/auth/native/authorize?…&code_challenge=…&code_challenge_method=S256&state=…`
   in a **Custom Tab**: the system browser's engine, with its cookies. The password is typed into
   jkAuth's own page, never into the app.
2. jkAuth signs the person in if needed (its normal login and 2FA), then shows a consent page
   naming the app and the account. **Allow** → `302 <applicationId>:/oauth2redirect?code&state`.
3. `RedirectActivity` (the only filter: VIEW/BROWSABLE on scheme `${applicationId}`) hands the
   URI to `Auth`, which requires the exact registered redirect path, a `state` equal to the
   pending attempt's (and no older than 15 min), and then spends the attempt.
4. `POST /auth/native/token` (`authorization_code` + the verifier) → an access token (the
   suite's ordinary user JWT, `azp: ordeck`) and a refresh token.

Android ignores a filter's `path` when it names no `host`, so the filter is the scheme alone and
the path is checked in code. Any app could fire the redirect intent, which is why `state` and
PKCE exist: an injected code fails the state check, and an intercepted one has no verifier.

### The session is transport-bound

A native session is a jkAuth `sessions` row like a browser's (same 30-day idle window, same
absolute cap, same rotation and reuse detection), with one more column: **`client_id`**.
NULL means a cookie session and the app's client id means a native one, and each path accepts
only its own kind. A native refresh token presented as the `jkos_refresh` cookie is a
non-session (`/auth/refresh` 401s and the gate's cookie fallback ignores it). A browser's
refresh cookie at `/auth/native/token` is `invalid_grant`. A trigger (migration 024) makes the
column immutable, and the devices list at `/auth/security` names the app. Codes are 256 bits,
stored as sha256, live 60 s, single-use (another trigger), and are bound to client, redirect
and challenge. A code presented twice burns the session its first redemption minted.

In the app:

- **The refresh token** lives only in `no_backup/session.bin`: AES-256-GCM under an Android
  Keystore key, written atomically. The **access token** lives in memory and renews 60 s
  before it expires. The device's preferences (the look last seen, a book's rate, the session
  device id, the last HUD arrangement per person) go through the same sealed write into
  `prefs.bin`; they survive a sign-out on purpose.
- **Refreshes are serialised** (one `Mutex`). jkAuth rotates refresh tokens, and a phone has no
  shared cookie jar, so two concurrent refreshes would spend one token twice and the second
  use, seconds later, is theft to the server. A new refresh token is written to disk *before*
  the new access token is used. `invalid_grant` = signed out. A `409 REFRESH_RACE` should be
  impossible with the lock and is reported, not retried.
- **Sign out** calls `POST /auth/native/revoke` (the whole family) and deletes the session.
- **The staging gate** (`/_auth_admin_check` → `/auth/require-admin`) accepts the app's Bearer
  token. nginx's `auth_request` forwards the request's `Authorization` header by default, and
  `standalone.conf` says so explicitly (`check:native` § 8 holds the line). Only a *user* token
  passes; a service token is refused there. Staging is admin-only, so the staging app works
  for admins only.

### Playback and history

`PlaybackService` is a Media3 `MediaSessionService` around ExoPlayer, so the notification, the
lock screen and Bluetooth drive it with the screen off. It uses music audio attributes, audio
focus, pause-on-unplug and the network wake mode. One `ResolvingDataSource` adds the token to
every request: each range request of a stream, and the artwork the notification draws.
Queue items are rebuilt from their media id in `onAddMediaItems`, so a controller never
chooses a URL. Any media controller on the device can drive playback (that is what a media
session is for); none can read a token through it.

- **The session's player is `KourosPlayer`** (`PlayerCore.kt`), a `ForwardingSimpleBasePlayer`
  around the ExoPlayer, so what the notification, the lock screen, a headset, a car and the
  app's own buttons ask for is decided in one place:
  - while a book plays, next and previous are chapter moves (`BookNav`, the web's
    `nextSegment`/`prevSegment`), offered even for a single-file book, which ExoPlayer alone
    would answer with no next and a previous that jumps to the start of the whole book. The
    notification shows −30 s and +30 s either side of play for a book (media button
    preferences, 30 s seek increments);
  - shuffle and repeat are the person's standing choice (`PlayPolicy`, in the sealed prefs,
    as the web keeps them per browser). Shuffle's order starts at the current entry, and a
    replaced queue gets a fresh order. A queue holding a book never shuffles or loops;
  - loads retry 6 times, and when the player still stops on a network error, `Recovery`
    re-prepares it in place after 2, 6 and 15 s. Why it stopped is on Now Playing and the
    mini bar, with "Try again".
- The notification's tap opens Now Playing (the intent names that one screen, and
  `MainActivity` reads nothing else from an intent).
- **Audiobooks:** a book is its files in the queue, one entry each, as
  `book:<bookId>:<fileIndex>` (`MediaRef`; a bare number is a track). Each entry's extras carry
  its book, where it starts in the book, the book's length and its chapters, so the service
  needs no lookup. `BookLayout` turns a position in the book into a file and an offset. The
  service's `BookKeeper` saves `progress` (a PATCH of the row by id, a POST only when there is
  none) every 5 s of playing, on pause, on a switch and at the end; sets the device's book rate
  on a book and 1× on anything else; and fires the `SleepTimer`. A book's listen goes to
  `book_history`, one stretch across its files.
- **The listening session:** `SessionLink` is the transport: a device id per install in the
  sealed prefs, registration, and `/api/session/events` read through `BearerClient.stream`. A
  cancel closes the connection, since a blocked read notices nothing else. It reconnects with
  the web's backoff and reopens on `reauth`. `SessionOutput`, in the service, is the output
  role; `SessionCore` is its pure half, held to `native/session-{mode,state,command}-cases.json`.
  As a remote, `SessionLink.role` routes the screens' plays to the output as commands, and
  `RemoteUi` feeds the output's session, on the server's clock, to the same face, and edits
  its queue. The output reports its shuffle order as `validate.js` requires (a permutation of
  the items, else shuffle off), and takes a remote's shuffle and repeat through `PlayPolicy`.
- **History** is written **from the service** (`HistoryRecorder` → `ListenLedger`), so a listen
  counts with the UI closed. It follows the web player's `flushSession`: one row per track per
  playing stretch, at least 1 s, closed on pause, on a track change and when the app goes to the
  background. The `context` is `album/…`, `artist/…`, `station/<seed>`, `playlist/<id>` or
  `book/<id>`, encoded exactly as JavaScript's `encodeURIComponent` (`PlayContext.kt`, held with
  the server's `parsePlayContext` to `native/play-context-cases.json`). A context longer than the
  server's 600 characters is dropped, not sent.

### The look: the web's, not Material's

The app draws in the suite's own visual language, so it reads as jkOS rather than as a stock
Android app. Everything lives in `ordeck/…/look/`:

- **`Tokens.kt`** holds both faces' colours, derived the way `hub.css` derives them: the literal
  grounds, inks and lines, and the accent chain computed from the person's own pair
  (`preferences.theme.primary` / `.secondary`) with CSS `color-mix` arithmetic. Paper deepens
  the pair, and the tube shows it raw and makes it glow. **`TokensTest`** holds every token, on
  both faces, to what Chromium computes from `hub.css`
  (`packages/design/tokens/computed-baseline.json`, written by `test/token-identity.mjs`).
- **`Type.kt`** sets up the four typefaces: Fraunces (text and display cuts), IBM Plex Sans,
  IBM Plex Mono, and Big Shoulders Display for the tube's readouts, bundled in `res/font` and
  pinned in `native/android/fonts.json` (upstream commit + sha256, OFL licence).
- **`Atmosphere.kt`** paints the ground: film grain, the rake and buzz with halation on, the
  scan-line veil when the person turns it on. `LocalStill` holds it still for the renders.
- **`Kit.kt`** holds the primitives, named after `@jkos/ui`'s (`Sheet`, `Chip`, `Well`, `Check`,
  `Bar`, `VU`, `Eyebrow`, `Lab`, `PressTitle`, `Seg`, `TButton`, `Field`, `Pill`, `Lamp`,
  `JkSlider`, `Knob`). ORDECK's cards (`ordeck/HudCards.kt`) follow the widget renderer's chrome
  at ORDECK's radius; BeigeBoard's Workshop cards (`beigeboard/WorkshopCards.kt`) and KourOS's
  book and queue screens follow their web views. **A screen builds from these, never from
  Material's defaults.** Material components that remain take their colours and shapes from
  the theme, which is built from the face.
- **`Look`** (`auth/AccountModels.kt`) is the person's mode, accent pair and effects, read from
  `/auth/profile` as auth-client reads them.

Render after any visual change, in both faces, and put the renders beside the web's: phone
views where the web has them (BeigeBoard's `src/mobile/`, the HUD's mobile tier through
`pnpm widget shot`), the desktop web where it doesn't (the Workshop). For a web app's own
views, use a scratchpad mock backend, `vite build` and headless Chromium.

### What hasn't been seen yet

**It has never run on a device.** Everything is held by its JVM tests (94 on 2026-11-19: PKCE
against RFC 7636's own vector, redirect parsing, the ledger, the JSON shapes, the shared case
files, the HUD's order and slices, the cadence, the shuffle order, a book's chapter steps, the
play context read back, the KourOS Home read from the web widget's own fixture) and looked at
in the renders (36 screens, including landscape and a 1.5× font scale). What only a device
can show: the notification's and the lock screen's buttons for a book, a headset's presses,
and playback carrying on across a network change. The first Gradle build (2026-11-16) found that
Compose 1.12 needs compileSdk 37 and that Media3 merges in `ACCESS_NETWORK_STATE`, which the
manifest now removes; the build refuses an APK whose merged manifest asks for anything beyond
the four permissions and androidx.core's signature-level self permission.

## 5a · KourOS — the listening app

Music and audiobooks, meant to replace Plexamp. Package `net.jkos.kouros.app` (staging:
`….staging`), so it installs beside the KourOS TWA `net.jkos.kouros`. ⚠️ The package is permanent
from the first release-signed install: it is the app's identity on the phone and its jkAuth client id.

- **`:kouros` is screens only.** Sign-in, the token, the API, the player and the listening session
  are `:listen`'s, shared with jkOS Alpha: a fix there reaches both. `check:native` refuses a token,
  an HTTP client or an API path in `:kouros`. `:listen`'s own `shell.xml` holds empty placeholders;
  each app's generated one overrides them.
- **Its look is its own** (`Look.kt`), more a music app than a jkOS page. It is always dark, and a page takes its
  colour from the cover (`Tint.kt`). From jkOS it keeps the warm near-black, the person's accent
  (lightened until it reads), Plex Sans and Mono, and Fraunces for the wordmark and the mixes' names.
- **Three tabs, a back stack each** (`Root.kt`): Home (the mixes, the book in progress, picks for the
  time of day), Search, Library. The mini player floats over them. The full player drags down to close, and
  its cover throws sideways to change song. A book is steered by its chapter.
- **It notes how you listen only with consent.** `Signals` starts off, and only this app turns it on, once the
  person has answered the notice on Home (CONTROLS.md AC-16).
- **To run it on an emulator against this PC**, copy `native/android` outside the repo and point the
  copy's `shell.xml` at `http://10.0.2.2:<port>`, with `Http.kt`'s https check and the network
  security config loosened **in the copy**. The app in the repo refuses http on purpose, and
  `check:native` holds that. `scripts/placeholder-music` serves the library.

## 6 · Building

```bash
pnpm native:gen                         # after editing shells.js or a start app's web manifest
pnpm android:build                      # staging APKs → native/android/out/*-staging.apk
pnpm android:build -- assembleRelease   # production (signed if the keystore env is set)
pnpm android:build -- :home:testDebugUnitTest   # OriginPolicy vs origin-cases.json
pnpm android:build -- :ordeck:testDebugUnitTest # jkOS Alpha's pure core vs the shared case files
pnpm android:build -- :ordeck:assembleDebug     # → out/jkos-alpha-0.2.0-staging.apk
pnpm android:build -- :kouros:testDebugUnitTest :kouros:assembleDebug  # the KourOS app
pnpm android:build -- :ordeck:testDebugUnitTest -Pjkos.screens  # → ordeck/build/screens/*.png
```

`build.mjs` uses the **local SDK** when `JAVA_HOME` and `ANDROID_HOME` are set, otherwise
**Docker** (`--local`/`--docker` force one). Both use the same toolchain, installed by the same
`toolchain.mjs`, and share `native/android/.gradle-home` and `.android-home` (gitignored). The
second holds the **debug signing key**, so staging APKs from either path install over each other.

```bash
node native/android/toolchain.mjs install ~/Android/jkos --adb   # no sudo; one directory
eval "$(node native/android/toolchain.mjs env ~/Android/jkos)"
```

**Bumping an Android dependency** (in `gradle/libs.versions.toml`) means regenerating the
checksums, or the build refuses the new artifact, which is the point:

```bash
cd native/android && ./gradlew --write-verification-metadata sha256 \
  assembleDebug assembleRelease :home:testDebugUnitTest :ordeck:testDebugUnitTest :kouros:testDebugUnitTest
# review the diff: every new sha256 is a new thing you are trusting
```

**Desktop** needs Node ≥ 22.12 (Electron's tooling). The suite runs 20, so this package sits
outside the workspace with its own lockfile:

```bash
cd native/desktop
export PATH="$HOME/.nvm/versions/node/v24.16.0/bin:$PATH"
pnpm install --ignore-workspace      # the flag is required: see TRAPS.md
pnpm dist                            # → out/jkos/*.deb, out/kouros/*.deb
```

**.deb only, never an AppImage.** Ubuntu 24.04+ blocks unprivileged user namespaces, so
Chromium's sandbox needs an AppArmor profile, which the `.deb` installs. An AppImage can't carry
one and only runs with `--no-sandbox`. For the same reason, `pnpm start` (an unpackaged run)
**crashes on Emily**: the dev Electron binary has no profile. Test through the installed `.deb`,
or give the dev binary a profile as root. Don't add `--no-sandbox`.

## 7 · What holds it

| Check | Where | What |
|---|---|---|
| `pnpm check:native` | `native/gen-native.mjs --check` + `test/native.mjs` | generated files in sync (and no stale variant dirs, and jkAuth's `native-clients.json`); desktop policy vs origin-cases; webPreferences, permissions, external schemes; main.js applies the policy; fuses; .deb-only; manifests least-privilege; no `addJavascriptInterface`/`proceed()`/file access/mixed content; signing from env; wrapper, dependencies, toolchain and image pinned; staging URLs routed; **jkOS Alpha (§ 7 of the test):** exactly four permissions, Media3's `ACCESS_NETWORK_STATE` removed, the build's merged-manifest allow-list equal to the four, exactly three exported components, the redirect filter's scheme = `${applicationId}`, no WebView, tokens written only Keystore-sealed into `noBackupFilesDir`, every refresh under the Mutex, store-before-use, the state check, no redirect following, the Bearer token only to a derived base or a gated health probe, every `/api/` path declared, the tabs from `aud`, and the shared case files (play contexts, the session, the HUD shelf, the HUD's order through the web's own `loadHudState`, BeigeBoard's bodies, source tints); **native sign-in (§ 8):** staging jkAuth alone sets `JKOS_NATIVE_ENV`, the edge gate forwards `Authorization`, every native app's staging API base is routed, every health probe routed and carrying the token exactly where the edge gates it |
| `apps/jkauth/test/native.mjs` | `npm test` in jkAuth (gate step 2) | the native sign-in, over real HTTP: dead-end refusals, the login round trip, consent bound to person and request, the scheme in `form-action`, codes single-use / verifier-bound / short-lived / replay-burns, refresh rotation + 409 race + reuse burn, the transport binding both ways (and its triggers), an S256-shaped challenge held by a CHECK, a role the app doesn't admit refused before consent, the Bearer gate, revoke, the audit trail, off when `JKOS_NATIVE_ENV` is unset and no boot on an unknown value |
| Gradle unit test | `:ordeck:testDebugUnitTest` | PKCE (RFC 7636 vector), redirect parsing, `ListenLedger`, JSON shapes, the shared case files, the HUD's order and slices, the cadence, the shuffle order, a book's chapter steps, `PlayContext.parse` on the play-context vectors, the KourOS Home read from the web widget's fixture |
| Gradle unit test | `:kouros:testDebugUnitTest` | the colour taken from a cover (dark enough for text over it, whatever the sleeve), the accent's contrast, how a song ended (the web's `noteEnding`), a batch of notes, the mixes read from the web widget's fixture |
| Token parity | `:ordeck:testDebugUnitTest` (`TokensTest`) | every colour token on both faces equals what Chromium computes from hub.css (`computed-baseline.json`); seen to fail on a changed mix before it was trusted |
| Font pinning | `pnpm check:native` § 5 | every file under a module's `res/font` is in `fonts.json`, matches its sha256, comes from a pinned google/fonts commit, and ships its OFL licence; seen to fail on an unlisted file and on a changed hash |
| Screen renders | `:ordeck:testDebugUnitTest -Pjkos.screens` | `ScreensTest`: the real Compose screens drawn on Robolectric (Roborazzi) from sample data, as PNGs to look at: the Home (light, dark, focus, landscape, a 1.5× font scale, an item's sheet), BeigeBoard's, and KourOS's Home (both faces), library, an album, Now Playing (playing, shuffled and buffering, as a remote, stopped on an error), the mini bars, books, a book, the book player, the queue, the playlists and the action sheet. Test-only dependencies (none reaches an APK); Robolectric's Android runtime is resolved and checksum-pinned by Gradle and loaded offline (`robolectric.offline`), never fetched by Robolectric itself. Out of the normal test run unless asked for. Their first run found two app-wide theme bugs (TRAPS.md § Native shells). |
| `pnpm check:nginx` | `infra/nginx/gen-nginx-weave.mjs --check` | every origin a TWA trusts serves `/.well-known/assetlinks.json` |
| `pnpm check:audit` | `test/supply-chain.mjs` | **every tracked** `pnpm-lock.yaml`, so the desktop's too, at the `high` floor |
| Gradle unit test | `:home:testDebugUnitTest` | `OriginPolicy` vs origin-cases (not on the node gate: it needs the JDK) |
| Gradle verification | `gradle/verification-metadata.xml` | a tampered or unexpected artifact fails the build |
| Gradle permission check | `:ordeck:` and `:kouros:check<Variant>Permissions`, which `assemble` depends on | the **merged** manifest, the one the APK carries, asks for exactly `ALLOWED_PERMISSIONS` plus androidx.core's signature-level self permission; `check:native` holds that list equal to the source manifest's |

Each `check:native` assertion was seen to fail on a mutated copy before it was trusted.

## 8 · Adding a shell

1. Add a row to `SHELLS` in `native/shells.js`. Its `start` app needs a web manifest with 512 px
   `any` and `maskable` PNGs and a `theme_color`.
2. `pnpm native:gen`. A TWA becomes a new flavor automatically. A second `home` shell isn't
   supported (the generator refuses it). A **native** shell (`android: 'native'`, plus a
   `channel`) needs its own module at `native/android/<module>/` (`kouros/` is the smaller one to copy), and
   its client lands in jkAuth's `native-clients.json`. Deploying jkAuth is what lets it sign in.
3. For a TWA: `pnpm android:signing`, which adds its package to `assetlinks.json`. Then
   `node infra/nginx/gen-nginx-weave.mjs` and deploy.
4. `pnpm check:native && pnpm check:nginx`. For a desktop shell, `pnpm dist` picks it up.
