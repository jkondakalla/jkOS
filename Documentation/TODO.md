# jkOS — TODO

**The one list of open work.** When something is done, delete it; git is the history. Where this
and the code disagree, the code wins. Re-walked 2026-11-04 as the starting point after `v0.1`,
with open work collected from every session since.

---

## 1 · Yours — only you can do these

In order. Everything above "Deploy staging" must happen before the deploy; everything below it
follows.

- **Finish the off-box backup.** Run `infra/backup/setup.sh`
  ([README](../infra/backup/README.md)). It asks for a passphrase you choose, may ask for the NAS
  password, then takes the first backup and restores it as a test. ⚠️ **No backup has ever succeeded.** Do this before deploying anything, because
  `staging` holds migrations for jkAuth and KourOS. (The hourly on-box ZFS snapshot of
  `Luna/Backends` does exist, as `pool.snapshottask` id 1.)
- **Give `truenas_admin` docker access, durably.** The NAS rebooted 2026-12-04 and the access is
  gone (checked 2026-12-22), so agents can't reach containers. The Post-Init script edits
  `/etc/group`, which TrueNAS rewrites from its own database, and that database lists no members
  for `docker`. So add it there: **Credentials → Users → truenas_admin → Edit → Auxiliary Groups →
  `docker`**. (Not tried: if TrueNAS refuses it, run `sudo usermod -aG docker truenas_admin` after
  each reboot.) Then delete the Post-Init script (`initshutdownscript` id 1), and check
  `getent group docker` after the next reboot.
- **Generate the service-client secrets.** `JKOS_SERVICE_CLIENTS` and `JKOS_DELEGATION_CLIENTS` in
  [`apps/jkauth/.env.example`](../apps/jkauth/.env.example). Use `openssl rand -hex 32`, and
  grant `beigeboard:create`, not `beigeboard:write`.
  ⚠️ An id or secret containing `:` or `,` makes jkAuth refuse to boot, deliberately.
- **Rebuild jkos-deploy, prune its old images, and rotate `BREAK_GLASS_TOKEN` if it was ever set.**
  Images built before 2026-09-25 contain the host's `jkos-deploy/.env` in a layer
  (`docker image ls jkos-deploy*`, then remove the old ones). Not an incident: anyone who could
  read an image could already reach the docker socket. If §8's P2–P4 are ready by then, this is
  the same rebuild.
- **Rotate the Qobuz password at Qobuz.** It's still in git history at `e3c829a`. Rotation is the
  only fix; history is never rewritten.
- **Set up music-analysis delivery.** Run `infra/music-analysis/setup.sh`
  ([README](../infra/music-analysis/README.md)). Until you do, staging's KourOS shows "0 tracks
  analysed" and daily mixes group by genre instead of sound. The analysis is already finished, in `music/out/`. ⚠️ Then **restart the KourOS container**: the
  running one won't see a dataset mounted over its directory.
- **Deploy staging** ("Sync Staging"), then **restart nginx** (never reload). Staging was last
  deployed 2026-11-19 at `ab4b4ea`; §3 lists what it will pick up.
- **Retire the folded apps on the NAS** (after the deploy). The audiobook data exists on staging
  only. An agent can do steps 1–4 once docker works; step 5 is yours.
  1. **Snapshot the audiobook DB**, never the live file (its data is still all in the `-wal`):
     `docker exec staging-papyros-app node -e "require('better-sqlite3')('/data/papyros.db').exec(\"VACUUM INTO '/data/papyros.snapshot.db'\")"`.
     Copy `papyros.snapshot.db` and `covers/` from `…/Staging/papyros-data/` into
     `…/Staging/kouros-data/import/`.
  2. **Dry run, read the output, then apply:**
     `docker exec staging-kouros-app node scripts/import-papyros.js --from /data/import/papyros.snapshot.db --covers /data/import/covers`,
     then the same command with `--apply`. It never overwrites newer KourOS progress, and a second
     `--apply` does nothing ([the script's header](../apps/kouros/backend/scripts/import-papyros.js)).
  3. **Check** that a book you were partway through shows *Resume* in KourOS → Books.
  4. **Remove the containers:** `staging-papyros-app`, `sylibos-frontend`/`sylibos-api` and
     `staging-sylibos-*`. The deploy already unroutes them (jkAuth migrations 021/022).
  5. **Yours:** the `papyros.jkos.net` and `sylibos.jkos.net` DNS records, and the data dirs
     (`…/Staging/papyros-data`, `…/{Production,Staging}/sylibos-data`) once you're satisfied.
  6. **Then delete the importer**: `import-papyros.js`, its smoke, the schema fixture, its test-port
     claim and its `package.json` chain entry. Those are the last uses of the old names, apart from
     the SQL in jkAuth migrations 012/021/022, which stays as the record.
- **Try the listening session on real devices** (after the deploy; nothing to configure):
  1. The phone as the output with the screen locked: pause, skip, seek and change volume from the
     desktop.
  2. "Tap play on …": move playback to a device nobody has touched since it loaded. This path has
     never been seen, because headless Chromium autoplays.
  3. Through Cloudflare: confirm the real edge streams `text/event-stream`.
  4. Reload the output tab mid-song: the other devices should keep showing the song and its position.
- **The native apps.** Steps in
  [OPERATIONS.md § Native apps](OPERATIONS.md#native-apps-android--desktop).
  The Android toolchain is in `~/Android/jkos` (`eval "$(node native/android/toolchain.mjs env ~/Android/jkos)"`).
  1. **`pnpm android:signing`** creates the one release key for every jkOS Android app, with a
     password you choose. ⚠️ **Back up `~/.jkos/android-release.keystore` off this machine**: lose
     it and no app can be upgraded in place.
  2. **Asset links to the edge:** `node infra/nginx/gen-nginx-weave.mjs`, commit, deploy, restart
     nginx. Until then the TWAs open under a URL bar.
  3. **Install.** Staging APKs (`pnpm android:build`) work today, with a URL bar. KourOS's release
     app also needs the production DNS record below.
  4. **Desktop:** `sudo apt install ./native/desktop/out/jkos/jkos-jkos_0.2.0_amd64.deb` (and the
     KourOS one) after `pnpm dist` (Node ≥ 22.12, see OPERATIONS). The sudo is for the AppArmor
     profile the `.deb` installs.
  5. **jkOS Alpha** ([OPERATIONS.md § jkOS Alpha](OPERATIONS.md#android-jkos-alpha-the-native-app))
     builds, its JVM tests pass and its screens are rendered, but it has **never run on a
     device**. §10 J is the device pass. Production sign-in stays off (`JKOS_NATIVE_ENV` unset in
     the prod compose) until §10 K.
  6. **Try them on real hardware.** None has run on a phone, a tablet or an installed `.deb`: the
     TWAs' URL bar, KourOS's lock-screen controls through Chrome, jkOS Home as the default home (the
     corner hold, the offline screen, rotation), and the desktop app's media keys.
- **The S21 Ultra hub has no video out.** An agent can't reach the phone until there's a picture:
  USB debugging is off and its storage is locked. Try these in order:
  1. Wake the phone after plugging in.
  2. Force a restart: power and volume down for about 10 seconds.
  3. Connect in this order: power to the hub, then the monitor, then the phone last.
  4. Pick the monitor's input by hand.
  5. Try a plain USB-C-to-HDMI adapter to rule the hub in or out.

  Once there's any picture, turn on Wireless debugging and give an agent the pairing code. From
  there it can pin 16:9 1080p, set the refresh rate (a common cause of mirroring artifacts) and
  install jkOS Home with the controller.
- **Production DNS for KourOS.** It's reachable on staging only (`staging.jkos.net/kouros/`).
- **Re-download two zero-byte FLACs:**
  `Dodheimsgard - Black Medium Current (2023)/08. Abyss Perihelion Transit.flac` and
  `Geese - Getting Killed (2025)/11. Long Island City Here I Come.flac`.
- **Local leftovers on Emily, yours to delete** (gitignored, so nothing tracks them):
  - `apps/papyros/.env`: a retired app's env file, so read it for anything you still need first;
  - `music/meshes-2s.db` (396 MB, superseded by `meshes.db`);
  - the stray dev databases `./jkos-auth.db*` and `apps/jkauth/src/jkos-auth.db`;
  - `music/.backfill.pid`;
  - in `/mnt/Luna/Backends/Staging/kouros-data`, the hand-copied `music-index.db` and the old 2 s
    `music-meshes.db`, which nothing reads any more.
- **Promote and tag.** "Deploy to prod" promotes `origin/staging`, and GitHub's default branch is
  `staging`, so `main` is off every path (last merged 2026-07-30). Tag the promoted commit as the
  pre-release. The only tag so far is `v0.1`.

---

## 2 · Decisions you owe

Each one blocks work an agent could otherwise do alone. Answer in place.

- **What is the end-of-2026 pre-release, and what is it called?** ⭐ *Recommended:* "staging,
  hardened and deployed", meaning §1 through "Promote and tag", plus whatever of §8 P1–P4 and §4
  fits. Named as post-release work rather than left half-done: §6 phases 6–11, KourOS
  Alpha on a device, and the Node 22 move. Version `v0.2.0-pre`, with release notes an agent drafts
  from §3 once you've picked the scope. (Package versions are a mix of `0.1.0`, `0.5.0` and `1.0.0`;
  the release is the moment to make them one.)
- **The deploy console rebuild (§8) needs three answers:**
  1. **Port the controller to Node?** ⭐ Yes. It would use `@jkos/auth-middleware` directly, retire
     `jkos_auth.py` (a second copy of the admin check that already broke `/deploy` once), and put
     the controller on the gate. The alternative is to keep Python and add a test virtualenv.
  2. **Snapshot the databases before each deploy?** `VACUUM INTO` a dated copy of each app's DB
     before `up -d` runs migrations. Keeping the last N means pruning old copies automatically,
     which deletes data, so N is yours to pick.
  3. **Should P5 wait for phase 9's server renderer?** ⭐ Yes. The alternative makes the deploy
     console the renderer's first consumer, which pulls phase 9 forward.
- **Where does the backup status get published?** The backup runs on the workstation; no backend
  can see `last-run.txt`.
  - **(a) Nothing further.** The journal and desktop notification are enough. ⭐ *Recommended
    while no backup has ever succeeded.*
  - (b) The script POSTs a status line to a suite endpoint under a service client.
  - (c) The workstation copies `last-run.txt` to a path the edge serves (ungated).
- **BeigeBoard `/api/items`: page it, or record "unpaginated" as a standing decision?** It's the one
  unpaginated dataset, and ⚠️ that's load-bearing: it's why ORDECK's `bbDelta` merge is safe. A limit
  with `ORDER BY id ASC` silently drops rows, so **page it by the cursor column or not at all.**
  Only worth it if the production item count is growing, which you can read and an agent can't.
- **May an agent change machine state** (systemd units and the like)? Until you say otherwise,
  agents stop at "here is the installer, run it". A kickoff prompt can grant a one-off exception.

---

## 3 · What's not deployed

**Staging runs `ab4b4ea`,** deployed 2026-11-19 (read from the NAS checkout 2026-12-22;
invite-only registration and native sign-in both answer there). **Production's checkout is
`e8f0841`,** from 2026-06-29.

Staging's next deploy picks up:
- jkOS Alpha's player pass (2026-11-19), which is app only: nothing on the server changes;
- the new LazurOS (§5), its cards on ORDECK, and the retirement of the old one;
- the sign-in clients of jkOS Launcher and the KourOS app (`native-clients.json`): neither can sign in
  on staging before it;
- KourOS's daily mixes, its notes on listening with their switch (Settings), and the year so far;
- dependency updates for the December 2026 advisories.

**What each deploy migrates:**

- **The staging deploy runs two migrations.** KourOS's 16 adds the tables for listening notes and
  daily mixes. jkAuth's 026 carries an AI switch turned off
  under the old key (`preferences.lazuros`) to the new one (`preferences.ai`). LazurOS creates its
  own new database.
- **The production promote runs far more:** jkAuth 016–026, BeigeBoard 8–15, and KourOS 1–16 on a
  database that doesn't exist yet (its databases were read 2026-11-16). No migration drops
  a table or a column. Five rewrite stored values in place: jkAuth 020 and BeigeBoard 8 convert
  timestamps to millisecond ISO, BeigeBoard 11 backfills `spec_version`, and jkAuth 021/022 delete
  the two retired apps' `app_registry` rows, and jkAuth 026 adds the `ai` preference. That is why the backup comes first (§10 K3).

---

## 4 · KourOS

**The goal (Jag, 2026-12-22): replace Plexamp, with what Spotify does well.**

- **Import Plex's play history**, so taste and daily mixes know years of listening from the first
  day. Plex runs on the same NAS; its history needs a Plex token, which is Jag's to give.
- **More to build on the listening notes:** a shuffle that avoids what you keep skipping, "not this
  song" on a mix, and saving a mix as a playlist.
- **A listener-to-listener signal** ("people who play this also play…") is the next big gain for
  recommendations: in the offline test it scored about twice what sound does
  ([ALGORITHMS.md § 12](agents/ALGORITHMS.md)). ListenBrainz publishes such data under CC0. Downloading
  its whole set would tell nobody what is in the library; asking it per artist would. Jag's call.
- **Recommendation weights nobody could measure:** how far a skipped sound sinks, and how fast the
  time-of-day rail learns. Tune them once there are weeks of real skips.
- **Not in the notes yet:** BeigeBoard (focus hours, routine streaks) in the personal insights, and
  whether an AI answer was accepted. Both belong to other apps and need their own declared shape.
- **M5: walking shuffle.** Pick a start, then repeatedly step to a nearby unplayed track, so the set
  drifts. A temperature parameter trades album coherence for variety. This is the feature the
  vector pipeline exists for. It joins KourOS's `tracks` by absolute path. Then draw its path as a
  ribbon through the vibe space.
- **Check on a real phone:**
  - the rune layer (it has never met a thumb);
  - the 3-D pulsarmap's frame rate and feel;
  - the vaporwave `vapor` detail;
  - the vibe space's scrub frame rate;
  - whether the adaptive render scale settles;
  - how the density worker (1.5 s for 3,000 tracks on the workstation) scales to 47,000 on a phone CPU.
- **The vaporwave pulsarmap, if you want to take it further** (opt-in `detail: "vapor"`, a demo):
  tint the sun and sky from the album cover, or bring the video's on-screen display (PLAY ▶,
  timecode, level meter) into the app with real track info.
- **Listening session, not built yet:**
  - **A headless speaker** (a NAS or Pi running mpv). The protocol already admits one
    (`kind: 'speaker'`, a delegated service token writes as the listener); the daemon doesn't exist.
  - **A silent remote's presence lags.** Only the output heartbeats, so a remote that loses signal
    stays "online" until nginx's `send_timeout` (~1 min). A light ping from every device would fix
    it; not needed yet.
- **Listening session, never driven in a browser:** the Queue view as a remote (reorder and remove
  are built but never clicked), and iOS Safari at all.
- *Known behaviour, not a bug:* a private window is a new device every time. Unseen devices are
  forgotten after 90 days.

**The KourOS app** runs on the emulator against a placeholder library: signing in, mixes, albums, the
queue, a chaptered audiobook, the lock-screen player, and the listening notice and switch. Next:

- **On your phone, on staging:** real sign-in, your library's size, Bluetooth and headset buttons, a
  long listen with the screen off.
- **To replace Plexamp it still needs** downloads for offline, gapless playback checked and crossfade, loudness
  levelling, lyrics, Android Auto, and sorting and filters in the Library. Downloads are the big one.
- **Decide before a release build:** the package `net.jkos.kouros.app` is permanent once installed
  release-signed. When it covers the KourOS TWA, retire the TWA (its package can't be reused by this app
  without uninstalling).

---

## 5 · LazurOS — the AI app

Rebuilt from scratch 2026-12-22 and tested on Emily with real models; **never deployed**. How it
fits together: [ARCHITECTURE.md § 4](ARCHITECTURE.md#4--the-apps).

- **You:**
  1. Set up Emily: `emily-ai/README.md`, beside this repo (it replaces the Raspberry Pi, `wakepi`).
     Reserve 192.168.1.65 for Emily in the router.
  2. On the NAS, `apps/lazuros/.env` already exists with the sign-in key. Add
     `OLLAMA_URL=http://192.168.1.65:11435`. Leave `LAZUROS_UNCENSORED_MODEL` empty until `unbound`
     is installed on Emily. Without `OLLAMA_URL` the app runs and refuses questions.
  3. Deploy staging (§1), then ask something on the HUD's Assistant card.
- **After the deploy,** publish one card through the Widget Workshop. It has been validated and
  previewed locally, never published through jkAuth's real door.
- **The assistant has never searched a real music library.** The local test had no KourOS data.
- **The small model can't write a whole card reliably** (3 of 7 in one test). ORDECK therefore
  has it fill in a guided draft, and "Copy for Claude" hands the full brief to a stronger model.

### AngelOS, the news

Built 2026-12-23 and tested on Emily with live feeds and the real model; **never deployed**.

- **You:** put the sign-in key in `apps/angelos/.env` on the NAS (as for the other apps), deploy staging, and add the
  `angelos.jkos.net` DNS record before promoting to production. Reports need LazurOS running (above); without it they
  are the outlets' own sentences.
- **After the deploy,** open News on the phone signed in to jkOS. That path has run only against sample data: until
  AngelOS answers, the launcher shows headlines straight from AP, Reuters, BBC and NPR.

---

## 6 · The widget rescope — every screen is widgets

**Frozen 2026-11-16** until the alpha is in your hands (§10).

Widgets become what the whole suite is built from, so any piece of UI can be lifted out and reused.
Phases 1–5 are done: the tokens, the language, the harness and ratchets, and KourOS's Home, Now
Playing and Vibe Map as widget pages.
- **Background:** [the rescope report](https://claude.ai/artifact/GLLHmuTZkCnkLmjNzX37zf).
- **How it works:** [WIDGETS.md](agents/WIDGETS.md). The renderer is `@jkos/widget-render`, drawn
  in a `WidgetHost` each app declares.
- **Review:** every visible change is logged before and after on
  [the Rescope Review](https://claude.ai/artifact/5Ti5JYSCumLMNzhzeBYZaY).

**Decided 2026-09-29. Don't re-propose:**

- **Three layers.**
  - *Engines* (code, no JSX: the player, the listening session, the offline book store, calendar
    drag, the routine engine, the router) publish declared **slices** and **actions**.
  - *Widgets* (JSON files) are every screen.
  - *Primitives* (code, in packages) exist only for elements no composition of existing kinds can
    draw.

  Small one-off CSS may stay in an app's stylesheet; a hand-built component may not.
- **Scope is everything,** including jkAuth's pages and jkDeploy's console. **These two
  server-render:** per request for jkAuth, and at build time into a checked-in file for jkDeploy.
  - Forms keep posting.
  - Login works with JS off.
  - The nonce CSP doesn't loosen.
  - A control that needs script hydrates from a same-origin nonce'd bundle, on that page only.
- **Bindings stay `map`/`fmt`/`eq`/`in`/`not`.** A computed value is a declared field or an engine
  action, never a formula in a file.
- **Screens are repo files.** No runtime screen editing, but the format must admit per-user
  rearranging later (the HUD already does it).
- **A widget published through jkAuth binds only declared server contracts** (datasets and
  capabilities), never engine actions or host slices. Held by the validator and by jkAuth's publish.
- **Visuals may improve while moving.** Each screen lands on staging with before/after shots on the
  review page; the agent keeps going and stops only on what you flag.
- **Phones:** one widget per screen, responsive by container. A screen may declare a mobile-tier
  body where the phone UI genuinely differs.
- **Tokens:**
  - `--hub-*` / `--color-*` / `--jk-*` are tiers 1 / 2 / 3, and only tier 1 has a dark block.
  - Pigment names become role names.
  - jkAuth's token mirror stays a checked-in generated file held by `check:tokens`.
  - **hub.css keeps its order** (2026-09-30): sorting it changes what 175 elements render, because
    the order decides equal-specificity ties (TRAPS.md § CSS).

**Remaining phases, in order.** Each ends in something the gate proves, and a new assertion is shown
failing against the old code before it is trusted.

5. **Owed from the KourOS pilot** (take each up where it fits, at the latest with phase 6):
   - **The now-playing card lost its book shape**, the 2:3 spine and kind pill. The `cover`
     primitive's `book` shape exists; the card needs a `size` on `cover` to use it.
   - **Now Playing's small losses:**
     - the desktop pointer parallax;
     - the "30" on a book's ±30 s glyphs;
     - the count in "Bookmarks · 3";
     - the sleep popover, which is now a row of buttons;
     - the radio glyph on "Start a station" (a glyph button draws its glyph OR its text).
   - **Never driven with real audio, on a device, or as a book.** The book face has only been seen
     in its contact sheet.
   - **The Vibe Map's cloud has never been drawn by the new page.** Headless Chromium has no WebGL2,
     so look at it on a real screen.
   - **The Map's near list** lost its thumbnails, the whole-row highlight and its glass readout
     card, until phase 6's shared `TrackRow`. Its screen-reader line lost the track count.
   - **KourOS's host holds the AI kill switch closed** (`aiEnabled: false`). Read the profile's
     switch when a KourOS screen reaches an AI app.
6. **KourOS, the rest.**
   - A virtual list first (47,000 tracks).
   - Library, books, book detail, playlists (a `sortable` primitive), queue, search, album and
     artist.
   - The shell: tab bar, beacon, rune layer, device picker, action sheet, mini player.
   - Offline books.
   - **One `cover` primitive, with glass as the material for imported pixels.** Converge
     [`Cover.tsx`](../apps/kouros/src/components/Cover.tsx) (11 call sites) and
     [`BookDetail.tsx`](../apps/kouros/src/views/books/BookDetail.tsx)'s inline hero. Promote the
     glass tokens and delete [`glass.css`](../apps/kouros/src/glass.css)'s ambient decoration
     (275 lines).
   - **KourOS's inputs on `.jk-field`**: six raw `<input>`/`<select>`s and a local `appearance`
     reset. Remove KourOS from `check:fields`'s exemptions in the same commit.
7. **BeigeBoard.**
   - One tree: `MobileApp` goes, and the phone detail sheet gets the desktop panel's parity.
   - 763 inline styles down to zero.
   - A `timegrid` primitive folds the ~150 lines `DayView.tsx` and `WeekView.tsx` share.
   - The Workshop (RoutineForge, cadence) moves onto the form controls.
8. **ORDECK's own chrome.** Tray, settings, login and boot. The HUD grid and the Workshop canvas
   become primitives, and the Workshop's panels become widgets.
9. **jkAuth and jkDeploy, server-rendered.**
   - A prebuilt server renderer in jkAuth's image, and its nine pages as widgets.
   - Login, 2FA and recovery with no client JS, and the CSP unchanged.
   - Every jkAuth security suite green.
   - jkDeploy's console generated and checked in, held by a check. This is §8's P5.
10. **The UI action inventory,** generated from the files: every screen → the capabilities and
    actions it can fire → the scopes those require → the roles that reach them. Gated, so a new
    destructive control shows up in the diff.
11. **Then:**
    - Draw the jkOS mark. `apps/ordeck/public/icon.svg` / `icon-maskable.svg` and their PNGs are a
      placeholder dial, and every shell derives its icon from them.
    - Re-sync [DESIGN.md](agents/DESIGN.md) from §4 onward. It is stale until the rescope settles,
      and says so at its top.

---

## 7 · Smaller open items

- **Node 20 is end-of-life (2026-04-30).** Every app image is `node:20-slim`, as is the dev runtime,
  and every supported Electron needs Node ≥ 22.12 (why `native/desktop` sits outside the workspace).
  Moving to Node 22 or 24 is a deploy-gated change across every backend.
- **Each app's prod and staging compose files are mostly the same file.** KourOS's pair shares 95 of
  ~102 lines. A shared base (`extends:`) would stop a variable landing in one and not the other.
  Prove it by diffing `docker compose config` before and after **under Compose v2.32.3** (what
  jkos-deploy runs), and teach `95-env-conformance` and `check:docker` the base file in the same
  change. Deploy-gated.
- **Three controls held by configuration or habit** (each is a known gap in
  [CONTROLS.md](CONTROLS.md); close it there too):
  - BeigeBoard stores calendar OAuth tokens in plaintext when `CALENDAR_ENC_KEY` is unset. The fix
    is weaveAuth's pattern: refuse to start in production without the key. ⚠️ Check that the key is
    set on the NAS *before* that ships, or BeigeBoard won't boot.
  - jkDeploy's `jkos_auth.py` checks `aud` only when `JKOS_APP_ID` is set, and it isn't. It needs a
    registry row first, or the check refuses every token. §8's Node port would replace this.
  - Nothing runs the gate except the author: no CI, no commit hook. A pre-push hook is the cheap
    half; CI needs Python, Docker and Chromium on the runner.
- **jkAuth has two authorization policies.** `policy.js` holds route actions, while `roleClaims()`
  in `db.js` decides the `aud`/`scope` claims every token carries. Folding it in touches the
  token-minting path. It's pinned as an exact three-comparison exception so it can't grow.
- **From the widget factory:**
  - The AccuWeather key sits in `localStorage` and request URLs (ORDECK has no backend to host a
    `defineConnector`).
  - ORDECK's `BbItem` is hand-typed rather than BeigeBoard's `ITEM_SHAPE`. Phase 8 replaces it.
  - A dataset's prose is `description` in KourOS and `doc` nowhere, because
    `DatasetDef` declares neither.
- **KourOS `/api/albums` still pages by `offset`.** A deliberate exception, safe while the catalog
  changes only on rescan. ⚠️ It becomes a bug the moment the catalog gains incremental writes.
- **jkOS Home, not built yet:** file upload, downloads, keep-screen-on, and a real lock (device-owner
  lock-task mode). The bridge answers only `info`
  ([NATIVE.md § The bridge](agents/NATIVE.md)).
- **`pnpm start` for the desktop app crashes on Emily.** Ubuntu 24.04 blocks the unpackaged binary's
  sandbox, so test through the installed `.deb`. Never `--no-sandbox`.
- **Two deferred Weave seams** ([WEAVE.md §7](agents/WEAVE.md)):
  - registry-driven CORS, for when a peer genuinely can't be nginx-proxied;
  - runtime `app_registry` CRUD, for when apps must be added without a deploy.

---

## 8 · jkDeploy — rebuild the console around what's running

**Frozen 2026-11-16** until the alpha is in your hands (§10). P1–P4 come back first, before
§10 K's promote.

The deploy scripts (`infra/scripts/lib-deploy.sh`) are sound. The controller
([main.py](../jkos-deploy/main.py)) and page (`jkos-deploy/static/index.html`) are from June and
answer the wrong questions. The goal is a page that truthfully answers three audit questions: what's
running where (per service, by commit), what this button will change, and who did what, when.

**Found in the 2026-11-04 review:**
- **Running code:**
  - The Production card shows the checkout's commit, not what's running: a failed build leaves the
    card on the new commit while the old images run.
  - No image records its commit.
  - There's no per-service view.
- **Audit trail:**
  - Nothing records who deployed.
  - Every deploy truncates `last.log`, and `/var/log/jkos-deploy` isn't a volume.
  - The break-glass audit line is erased by the deploy it authorized: `_start()` clears the buffer.
  - The one-deploy-at-a-time guard is in-process only, so a by-hand `deploy-*.sh` can collide.
- **Page:**
  - Error alerts print `[object Object]`.
  - Nothing previews what a promote ships.
  - Blank `.env` files are only mentioned in the log.
  - It uses inline `onclick` handlers, loads Google Fonts, and has no CSP on `/deploy`.
- **Tests:** none for `main.py`. `selftest.sh` is off-gate, and system Python has no `fastapi`.

⚠️ The entry scripts copy themselves to a temp dir before `git reset`, so **a change to
`lib-deploy.sh` takes effect one deploy after the one that ships it.**

- **P1. Images record their commit** (shell and compose only, no controller rebuild):
  - `lib-deploy` exports `JKOS_REVISION`, and every built service gets the label
    `org.opencontainers.image.revision`. The label uses `:-unknown` for the one transitional
    deploy, then `:?`.
  - A `flock` stops two runners overlapping.
  - `check:docker` fails on any `build:` service without the label.
- **P2. A deploy ledger:**
  - A SQLite DB on a named volume, one row per deploy: environment, actor (`sub`, email,
    break-glass or not), from/to commit, start and finish times, outcome.
  - **Append-only, enforced by triggers:** no UPDATE of a finished row, no DELETE.
  - A log file per run, never truncated. Break-glass grants become ledger rows.
  - `PROD_BRANCH` must be set, with no default. It currently defaults to `STAGING_BRANCH` (2026-11-04).
- **P3. Endpoints that report the truth:**
  - `/info`: per environment, the services from `docker compose config`, each with its state,
    health and running commit. A service whose running commit differs from the checkout is flagged.
  - `/plan?env=prod`:
    - the commits from what prod is running up to `origin/staging`;
    - the apps they touch, and whether they touch a migration ladder;
    - services that exist in prod but never ran on staging;
    - keys in an app's `.env.example` that are missing from its `.env`.
- **P4. Tests on the gate**, using a fake `docker` and `git` on PATH. They assert:
  - the actor is recorded;
  - a break-glass row survives its deploy (shown failing on today's code first);
  - the triggers refuse UPDATE and DELETE;
  - the page shows running ≠ checkout after a failed build;
  - a concurrent run gets 409, and the lock refuses a second runner.
- **P5. The page, built from widgets** (§6 phase 9): generated at build time into a checked-in
  `index.html` plus a same-origin script, with a CSP allowing only same-origin scripts and
  self-hosted fonts. Screens: the per-environment service grid, the promote preview with
  confirmation, the live log and the history.
- **P6. Docs:** rewrite the deploy sections of OPERATIONS and ARCHITECTURE from the code. Update
  [CONTROLS.md](CONTROLS.md) CM-2/CM-3 and its known gaps to match.

Order: P1–P4 before the pre-release promote, so the first big promote has a preview and a ledger,
with a small throwaway change to today's page to show the new data. P5 comes after, with phase 9.
P2–P4 need one controller rebuild by you on the host; P1 ships with a normal staging deploy.

---

## 9 · Standing decisions — don't re-propose these

- **No scheduler, no cron in this suite.** A decision, not an omission.
- **Git history is never rewritten.**
- **No third party touches the backups.** The off-box copy is pulled onto your workstation.
- **Retired apps stay retired.** Don't resurrect one from history. (LazurOS came back at Jag's
  request, written new, not restored.)
- **No Python or numpy in KourOS's image.** The analysis stays in `music/`, with one copy of the
  transform.
- **No "is anything consuming this contract?" probe.** An unconsumed contract is the correct steady
  state.
- **KourOS runs as one process** (the session hub is in memory).
- **Session routing works like Spotify Connect.** Anything played from any device plays on the
  current output, and moving it is an explicit pick. Volume and crossfade are per device; queue,
  shuffle and repeat belong to the session. Long-term resume is for audiobooks only.

---

## 10 · The alpha — one native jkOS app

Decided 2026-11-16: the next milestone is **one native Android app for the whole suite**, grown
from the first native KourOS app. You test it on staging first; invited testers get it on production last. An
agent works this section top to bottom and deletes each step as it lands. Each
phase that changes the app ends in a staging APK you can install.

**Decided 2026-11-16. Don't re-propose:**

- **One app for the suite, hand-built.** jkOS Alpha grew from the first native KourOS app: Kotlin and Compose screens written
  against each app's declared datasets and capabilities. No WebView, no TWA inside it, and no
  native widget renderer until after the alpha.
- **The shells merge into it.** The native app's row in `native/shells.js` is jkOS Alpha's:
  one package, one jkAuth client. The jkOS and KourOS TWAs, jkOS Home and the desktop `.deb` are
  frozen. The TWAs retire once the app covers them (phase J). A phone app covers neither the
  kiosk launcher nor the Linux desktop, so those two stay.
- **KourOS has an app of its own again** (your call, 2026-12-22), to replace Plexamp: `:kouros`
  ([NATIVE.md § 5a](agents/NATIVE.md#5a--kouros--the-listening-app)). It shares its sign-in and player
  with jkOS Alpha through `:listen`. The KourOS TWA stays until it covers the TWA.
- **Backends stay separate apps.** The merge is in the client. Weave, each app's database and
  its migration ladder are unchanged.
- **Day-one scope:**
  - KourOS: what the app plays today, plus search, queue, playlists, audiobooks (chapters, speed,
    sleep, bookmarks, resume) and the listening session.
  - BeigeBoard: today and quick actions, then everything the web app edits. Connecting a
    calendar account stays on the web: it is an OAuth redirect bound to a browser session.
  - The HUD as the home screen.
  - Account and devices.
- **Testers:** you first, as an admin, on staging. Production sign-in for invited testers is the
  last phase (K), and it is switched on only when you decide.
- **Frozen until the alpha is in your hands:** §6 and §8. §4's web-only features (M5, the
  vapor pulsarmap) aren't alpha work either.

**Rules for every phase:**

- The gate stays green at every commit. A native change also runs
  `pnpm android:build -- :<module>:testDebugUnitTest`, which isn't on the node gate.
- **The app calls only declared routes.** Every `/api/…` path in its Kotlin source is a dataset
  or capability in that app's `discovery.js`
  ([KourOS](../apps/kouros/backend/discovery.js), [BeigeBoard](../apps/beigeboard/backend/discovery.js)),
  or is on a short, named list of routes that app's own web client also uses undeclared (the
  media streams, the session's event stream). A route the app needs that isn't declared gets
  declared first, in its own commit. Phase D adds the check that holds this.
- **The Bearer token goes only to derived bases:** today one `api_base`, from phase D one base per
  reached app. Both are derived from `native/shells.js`, generated into the app's `shell.xml`, and
  pinned by `check:native`.
- **One case file for both sides.** Where the app encodes something a server validates, a shared
  vector file holds both, the way [`native/play-context-cases.json`](../native/play-context-cases.json)
  does: the JVM test and `check:native` both run it.
- **Server changes ship in batches.** Each batch ends in "You: deploy staging". Native work
  continues against what's deployed in the meantime.
- A control that moves updates its [CONTROLS.md](CONTROLS.md) row in the same commit.
- Each phase's device checks join
  [OPERATIONS.md § Native apps](OPERATIONS.md#native-apps-android--desktop) as a list you can run.

### B · Deploy the backlog

1. **You:** §1 in order through "Deploy staging": the backup, the service-client secrets, the
   jkos-deploy rebuild, music-analysis delivery, then the deploy and the nginx restart. The Qobuz
   rotation can happen any time. The alpha's server half (D–I) is already on staging (§3).

   The NAS's `.env` files were compared with each `.env.example` (key names only, 2026-11-16).
   **Nothing the staging deploy needs to boot is missing.** What isn't set, on staging and
   production alike:
   - jkAuth: `JKOS_2FA_ENC_KEY` (until it is set, enrolling an authenticator answers 503),
     `GUEST_PASSWORD` (guest sign-in stays off) and `JKOS_SERVICE_CLIENTS` /
     `JKOS_DELEGATION_CLIENTS` (§1's service-client item). Its `GOOGLE_*` keys are leftovers:
     nothing reads them.
   - BeigeBoard: `CALENDAR_ENC_KEY` (calendar tokens would be stored in plaintext: CONTROLS.md's
     known gap) and the Google and Microsoft OAuth keys (no calendar account can be connected).
   - jkos-deploy: `BREAK_GLASS_TOKEN` is not set, so break-glass is off and there is nothing to
     rotate. Production has no `jkos-deploy/.env` or `apps/kouros/.env`; the promote needs both.
2. **Verify.**
   - `pnpm prove --live https://staging.jkos.net` with an admin token you paste (the
     `jkos_token_staging` cookie, valid 15 minutes), then the live round trip.
   - KourOS reports more than zero analysed tracks.
3. **Retire the folded apps:** §1's steps 1–4 (read the dry run before `--apply`), your step 5,
   then step 6, which deletes the importer.
4. **You:** §1's listening-session checks on real devices.

### D · One app

On staging since 2026-11-19: the row, the derivation, the module and its packages, the
tabbed shell, the tabs-by-`aud` rule and `check:native`'s declared-routes rule.

### E · jkAuth: the account routes take a Bearer token

On staging since 2026-11-19. The five account routes take the app's Bearer user token
(`resolveCaller`). The token endpoint names the app's own session (`family_id`), so the app
can mark "this device".

### F · Account and devices

On staging since 2026-11-19. It covers who you are, the display name and the theme mode
through `/auth/profile`, your devices from `/auth/sessions` with sign-out, the build, and sign
out. Password and two-factor open jkAuth's own page in a Custom Tab.

1. **You:** run OPERATIONS § Native apps' phase F checks.

### G · KourOS

One APK carries all of D–I: `~/Android/jkos-apks/jkos-alpha-0.2.0-staging.apk` (or build it:
`pnpm android:build -- :ordeck:assembleDebug`). Each step below has its device checklist.

1. **Search, queue and playlists.** On staging since 2026-11-19.
   **You:** run OPERATIONS § Native apps' G1 checks.
2. **Audiobooks.** On staging since 2026-11-19.
   - **No compat path.** `/api/books/stream` direct-plays the file, and every book in the
     library is a single `.m4b` (18 of 18, counted on the mount 2026-11-17), which ExoPlayer's
     MP4 extractor reads. The remux ladder is for Firefox's `mp4parse`. Add `?compat=1` only if
     a device check finds a book that won't play.
   - Not in the app, on purpose: the web's offline copies, downloads, "Fix metadata" and the
     admin rescan and match.
   - **You:** run OPERATIONS § Native apps' G2 checks.
3. **The listening session.** On staging since 2026-11-19. The
   phone is a device of the session, as the output or as a remote for another device, and edits
   the output's queue from its Queue screen. The design is in NATIVE.md § 5.
   - **You:** run OPERATIONS § Native apps' G3 checks.
   - Not done, on purpose: the phone cues the session only when the session names this
     phone; the web cues on every idle device. The phone's own volume isn't on its picker:
     its volume buttons set it.
   - If remotes need presence, §4's "silent remote" ping comes in here, in the next server batch.

### H · BeigeBoard

Each step ends in an APK and a device checklist. Everything goes through a capability declared in
[discovery.js](../apps/beigeboard/backend/discovery.js).

1. **Today and quick actions.** On staging since 2026-11-19. Pin and focus are the
   person's HUD shelf in jkAuth's preferences, read and written as the web's `hudPrefs.ts` does
   (`native/hud-shelf-cases.json`). Every body the app sends carries only its capability's
   declared fields (`native/beigeboard-body-cases.json`, CONTROLS.md CF-4).
   **You:** run OPERATIONS § Native apps' H1 checks.
2. **Goals and milestones.** On staging since 2026-11-19. `createItem` now declares the
   tree (`parent_id`, `scope`, `accent`, kinds goal and milestone) it always took. That's a
   server change, deployed with it. Moving an item to another parent isn't built:
   `updateItem` doesn't declare `parent_id`. Editing a goal's target and "done means" waits on
   the same thing.
   **You:** run OPERATIONS § Native apps' H2 checks.
3. **The calendar.** On staging since 2026-11-19. BeigeBoard now declares
   `calendarStatus` (`GET /api/auth/:provider/status`), the read that says whether a sync
   applies. Connecting a calendar stays on the web.
   **You:** run OPERATIONS § Native apps' H3 checks.
4. **Routines and the library.** On staging since 2026-11-19.
   - BeigeBoard first declared what the app needed, and fixed what it found wrong. That's three
     server changes, deployed with it:
     - the library's one-entry writes;
     - the routine's document read, and the import fields that document carries;
     - `importRoutineBundle`'s body, which declared `{ bundle, dryRun }` and never worked as
       declared.
   - A pasted document's undeclared keys are named back as "not sent", never forwarded.
   - Not built: the web's RoutineForge (a form-based routine editor). On the phone a routine is
     its document, checked by dry run before it's imported.
   - **You:** run OPERATIONS § Native apps' H4 checks.

### I · The HUD as home

Built 2026-11-18, on staging since 2026-11-19. The Home tab is your HUD: your cards in
the order you arranged them for a phone on the web, one column, pull to refresh. Clock, Today,
Calendar, Week, Focus, Pinned, Systems and Alerts. Tapping an item opens its BeigeBoard sheet
over the Home.

- The order is held to the web's own `loadHudState` (`native/hud-order-cases.json`).
- The health probes are derived in `native/shells.js`. The token goes with them on staging only,
  where the edge gates them (CONTROLS.md CF-3).
- Arranging stays on the web; the Home's ✎ opens it. **Weather isn't built**: its AccuWeather key
  lives in the browser's `localStorage` (§7), and an APK must not carry one. Another app's card
  (KourOS's, for one) is counted at the foot, not drawn.
- The web's own phone tier draws the Week card as a time grid squeezed into two columns; the app
  draws a seven-day agenda instead. Fixing the web's is §6 work.
- **You:** run OPERATIONS § Native apps' I checks.

### J · The alpha

Every shell is `0.2.0`, and the native docs are rewritten from the code (2026-11-18).

1. **You:** install `~/Android/jkos-apks/jkos-alpha-0.2.0-staging.apk` and run
   the full device pass from OPERATIONS § Native apps, every phase's checks. The app has no
   `ACCESS_NETWORK_STATE`, so watch that playback starts and recovers after a network change.
   Fixes land here.
2. **You:** does jkOS Alpha cover the jkOS and KourOS TWAs? If yes, retire them in one commit:
   their `shells.js` rows, the `:twa` flavors and their `assetlinks.json` entries.
3. The freeze on §5, §6 and §8 lifts. §8 P1–P4 come first: phase K's promote needs a preview and a
   ledger.

### K · Invited testers on production

Each step is your decision. In order:

1. §8 P1–P4 land: the first big promote gets a preview and a ledger.
2. Backups are proven: an off-box backup has succeeded and been restored, before production runs
   the migrations.
3. KourOS gets its production DNS record (orange-cloud: OPERATIONS § the TWA handshake, trap 3).
4. Production jkAuth gets `JKOS_NATIVE_ENV=production`. Until then a release build can't sign in.
5. **The release key.** `pnpm android:signing` is yours alone. Back the key up off this machine.
6. The release build: `pnpm android:build -- assembleRelease`, then
   `apksigner verify --print-certs`.
7. **Distribution.** Recommended: a jkAuth-gated download at the edge, with the APK's SHA-256
   beside it. The alternatives are Play Console internal testing, or handing the file over.
8. Invite the testers as `user`s; they reach BeigeBoard and KourOS. What they can reach of each
   other's data is CONTROLS.md AC-12, and the tests it cites.
9. Settle §2's pre-release question, then promote and tag (§1).
10. Remove the edge's refusal of production's `/auth/register` once production runs
    invite-only registration: the `location ~* ^/auth/register/?$` block in
    `infra/nginx/standalone.conf`, `checkRegistrationClosed` in
    `infra/nginx/gen-nginx-weave.mjs`, and the last sentence of CONTROLS.md AC-11.
