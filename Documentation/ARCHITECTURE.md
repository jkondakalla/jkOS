# jkOS — Architecture

Self-hosted suite on TrueNAS SCALE: one pnpm + Turbo monorepo, one nginx front door,
one identity provider. **ORDECK** is the portal — a widget HUD reading live data from
every other app. **jkAuth** is the SSO and app directory. **BeigeBoard** and **KourOS**
(music and audiobooks) are full peers on the same fabric, each owning its own data
and its own SQLite database. **jkDeploy** is the delivery pipeline. **Weave** is the
contract that lets any of them be reached without the others knowing their internals.

This is the engineering entry point — read this before touching any app. It states what
the code actually does, not what a design doc once proposed; where a claim below can't
be traced to a specific file, it isn't in here. For the integration contract itself, see
[WEAVE.md](agents/WEAVE.md) — this document only summarizes it. For running and deploying, see
[OPERATIONS.md](OPERATIONS.md). For test anatomy, see [TESTING.md](agents/TESTING.md).

---

## 1 · Shape

```
jkOS/
├── apps/
│   ├── ordeck/          static SPA (Vite+React), no backend — nginx serves it
│   ├── jkauth/           SSO + app directory, Node/Express, SSR login views
│   ├── beigeboard/       tasks/goals/routines SPA + Node backend
│   ├── kouros/            music + audiobook SPA + Node backend
│   ├── lazuros/           AI job queue, Node backend, no page of its own
│   ├── extrudos/          the 3D printer: live view, control, failure watcher (admin only)
│   └── angelos/           the news: one written report per story, with its sources
├── packages/@jkos/
│   ├── auth-middleware   Express JWT verify — the one place every backend checks a token
│   ├── auth-client       frontend auth + preferences hook, theme appliers
│   ├── weave             fabric: manifest, resource bus, capability/dataset types, dispatch
│   ├── design            hub.css tokens + theme factory + responsive breakpoints
│   ├── ui                primitives, useBreakpoint, usePointerDrag
│   ├── widgets            ORDECK's widget vocabulary as data: manifest, validator, walker, brief
│   ├── harness            the assistant's loop: declared data and actions in, confirmed writes out
│   ├── cards              shared calendar card kit (Week/Calendar views)
│   ├── player             media primitive: timeline/queue math, MediaBackend, headless engine
│   ├── scene              3-D view primitive: WebGL2 lifecycle (useScene), orbit rig, pure math
│   ├── files              Range-stream + path-containment primitive
│   ├── suite-manifest    the app directory's one source row per app
│   └── suite-prober      conformance instrument (prove + roundtrip)
├── music/                Python, numpy+onnxruntime only — OUTSIDE the pnpm workspace
├── native/                the installable shells: shells.js (one row per app) + generator
│   ├── android/           Gradle: TWAs (jkOS, KourOS), the jkOS Home launcher, and the native apps (jkOS Alpha, KourOS)
│   └── desktop/           Electron (Linux .deb) — OUTSIDE the pnpm workspace, own lockfile
├── infra/nginx/          standalone.conf + generated peer-proxy + compose
├── jkos-deploy/          FastAPI deploy controller, own Compose project
├── scripts/               new-app scaffolder, placeholder-music generator, templates
├── test/                  root-level static conformance gates (the `check:*` family)
└── pnpm-workspace.yaml   turbo.json  docker-compose.yml  docker-compose.staging.yml
```

`pnpm-workspace.yaml` globs exactly `apps/*`, `apps/*/backend`, and `packages/*` — three
patterns, nothing else. `music/` is Python and is **not matched by any of them**, on
purpose: it keeps the two-line dependency budget (`numpy` + `onnxruntime`, no `torch`,
no fallback) honest and Python off the node gate entirely. It runs its own test suite
(`./.venv/bin/python -m unittest discover`) that `pnpm test:contracts` never touches.

Shared `@jkos/*` packages are **source-only** — no build step. Consumers' Vite/tsc compile
them straight from `src/` via `exports`. Every Docker image builds from the **repo root
context** (`context: ../..` in each app's compose file) so `@jkos/*` resolves; a per-app
build context breaks shared-package resolution.

---

## 2 · Runtime topology

One standalone nginx container (`infra/nginx/`) owns both Docker networks and fronts prod
and staging from a single checkout:

```
internet
    │ HTTPS :443  (Cloudflare Origin Certificate, *.jkos.net)
    ▼
standalone-nginx
    ├── jkos.net              → ordeck-shell:80
    ├── auth.jkos.net         → jkos-auth:3100
    ├── beigeboard.jkos.net   → bb-app:3001
    ├── kouros.jkos.net       → kouros-app:3011      (generated, apps-generated.conf)
    └── staging.jkos.net      → path-routed, admin-gated
            /          → staging-ordeck-shell:80
            /auth/     → staging-jkos-auth:3100
            /beigeboard/ → staging-bb-app:3001
            /kouros/   → staging-kouros-app:3011    (apps-generated-staging.conf)
            /deploy/   → jkos-deploy:8090
```

**Two Docker networks.** `jkos-internal` carries prod services; `nginx-staging-proxy`
carries the staging mirrors plus jkos-deploy. nginx joins both and must start first on a
cold boot (it creates them).

**`standalone.conf` is a *file* bind-mount, and its inode pins across `git reset`.**
Reloading nginx after a deploy serves the stale inode; **restart, don't reload.**
`jkos-deploy`'s pipeline does this correctly — see §7.

**Adding a "standard" app** (SPA at root, one upstream) is `pnpm new-app <id>`: it writes
one row to `@jkos/suite-manifest`, and `infra/nginx/gen-nginx-weave.mjs` regenerates the
server block (`apps-generated*.conf`) and the peer-proxy routes from it. A bespoke origin
(the portal, jkAuth) is hand-written in `standalone.conf` instead. `--check`
guards that the generated files match; it runs in `pnpm test:contracts`.

**Same-origin peer proxy.** Every server block includes `weave-proxy.conf`, adding
`/api/<peer>/*` and `/health/<peer>` for every registered peer. A page on any `*.jkos.net`
origin calls a sibling app same-origin — the `jkos_token` cookie flows, there is no CORS
surface. Prod and staging get separate generated files (`weave-proxy.conf` /
`weave-proxy-staging.conf`), both derived from one `PEERS` table so they can't drift.

**Data.** Each app's SQLite lives on the NAS under
`/mnt/Luna/Backends/{Production,Staging}/<app>-data`, bind-mounted read-write into its
container. Media libraries mount read-only (`AUDIOBOOKS_DIR`, `MUSIC_DIR`). TLS material
is a flat `cert.pem`/`key.pem` under `/mnt/Luna/Backends/ssl`, mounted into nginx.

**Prod/staging isolation** is three env-var facts that must move together: the cookie name
(`jkos_token` vs `jkos_token_staging`), the JWT issuer (`jkos-auth` vs `jkos-auth-staging`),
and the staging admin gate — every `staging.jkos.net` location runs `auth_request` against
**staging** jkAuth's `/auth/require-admin` (`standalone.conf`'s `/_auth_admin_check` sets
`$auth_upstream` to `staging-jkos-auth:3100`). The isolation comes from the first two facts
rather than from crossing environments: staging jkAuth reads `jkos_token_staging` and verifies
issuer `jkos-auth-staging`, so a prod session grants nothing there and vice versa — and a prod
jkAuth outage does not take `staging.jkos.net/deploy`, the recovery tool, down with it. The gate also accepts a
staging **user** token sent as `Authorization: Bearer` (`auth_request` forwards the header): that
is how the native jkOS Alpha app, which holds no cookie, reaches `staging.jkos.net/<app>/api`
and the systems card's `/health/<id>` probes. A service token is refused there.
Code defaults are prod values; staging
overrides live exclusively in `docker-compose.staging.yml`, so a merge into prod is safe
by construction.

**Native shells** (`native/`, see [NATIVE.md](agents/NATIVE.md)) are installable apps on the
same topology, not a second one: each web shell loads its start app **at its real origin** (a
debug build, at `staging.jkos.net`), so the cookie, the issuer and the peer proxy above apply
unchanged. Their origin lists derive from `@jkos/suite-manifest`, and every origin an Android
TWA trusts must serve `/.well-known/assetlinks.json` from the edge (`pnpm check:nginx`). The
native app (jkOS Alpha, KourOS) has no page: it signs in through jkAuth's native sign-in (PKCE in a
Custom Tab) and calls each reached app's declared API with a Bearer token, to bases
`native/shells.js` derives and nowhere else.

---

## 3 · The fabric, in one page

Full contract: [WEAVE.md](agents/WEAVE.md) (read it for the
transport model, the capability/dataset shapes, and onboarding steps). What matters here:

**Apps declare, they don't call.** Each backend ships a `discovery.js` at its root (an app may
name its equivalent `docs.js`) — plain data, zero side effects, safe to
`require()` with no env, no DB, no network. It lists **capabilities** (what can be done —
`createItem`, `importRoutine`, …), **datasets** (what can be read, with declared filters),
and — for the four apps that keep one — **activity** (what the user *did* there).
`packages/weave/src/shared/docShape.js`'s `checkDocShape` validates the same envelope shape
on both the serving side (boot-time throw) and the reading side (evict a malformed doc
rather than trust it); `shared/activity.js` does the same for the third.

**One shape, several implementations.** The activity contract (XC-2) is the clearest statement
of how this suite shares things: two apps had grown *field-for-field identical*
play-history tables independently, because nothing gave them a common word for it. The fix
was a declared shape and **not** a shared table — each app keeps its own ledger (KourOS's
`history` and `book_history`, BeigeBoard's pair of columns on
`items`) and merely answers in the common shape; `fetchActivity` fans the question out and merges. That makes *"what did I
do today"* answerable across the suite, and is the same mechanism as the action-audit trail.
See [WEAVE.md §2a](agents/WEAVE.md).

**Discovery over hardcoding.** Apps register in jkAuth's `app_registry`; ORDECK and every
peer read that registry rather than embedding per-app knowledge. Adding an app is one DB
row (and, per §2, one nginx generator run) and zero portal code changes.

**Zero cross-app runtime calls is the steady state, not a gap.** Each app is built to own
its data and be legible to a fresh reader — human or AI — composing against its
*declaration*, not its source. Weave exists so that declaration can be trusted without
reading the app's internals; measuring "how much traffic crosses between apps" is the
wrong axis. `packages/suite-prober` is the instrument built for the right one: it loads
the same source-of-truth files (registry, manifest, nginx config, each app's
discovery/docs file) and asserts they agree — declared filters actually enforced,
invalidation keys actually fired, nginx routes actually covering what's registered. It
reports findings in five buckets (`drift` / `consolidate` / `gap` / `info` / `ok`) and only
`drift` — a hard disagreement between two sources that both claim authority — fails the
build. `pnpm prove` runs it in file mode; `--live <url>` turns on a handful of
liveness-only probes against a deployed stack.

**Widgets are declarations, drawn.** ORDECK's HUD cards are data — a JSON file in the app
each belongs to (`apps/<app>/widgets/<id>.json`, ORDECK's own cards included), compiled into
ORDECK at build time. A card binds only what its app *declares*: a dataset source is read
through its DatasetDoc with a state the card's frame draws, and a form runs a declared
capability (an async one is followed through the app's common-shape jobs dataset to its
answer), in the same binding model triggers use (`@jkos/weave/binding`). `packages/widgets`
holds the vocabulary as data — the manifest ORDECK's node types, the Workshop's editors and
`pnpm widget vocab` are derived from — and two validation tiers: structure and safety (what
jkAuth holds a publish to) and meaning (every binding against the declarations). The gate
draws every card in every state. So an app adds its card without touching ORDECK. How:
[WIDGETS.md](agents/WIDGETS.md).

**The edge proxy is the trust boundary**, not app-side CORS — see §2. Every backend still
verifies its own JWT independently; the proxy only removes the need for cross-origin
requests.

---

## 4 · The apps

**jkAuth** (`apps/jkauth`, port 3100) is identity and the app directory in one process —
co-located so `app_registry` is the single source for both "what can this token reach" and
"where does this app live." Node/Express + SQLite (WAL). Mints RS256 JWTs (private key
never leaves the process; other backends verify via the published JWKS and
`@jkos/auth-middleware`). The access token (`jkos_token`, 15-minute TTL, httpOnly) carries
`sub` (stringified user id — a deliberate fix: python-jose ≥3.4 and PyJWT ≥2.10 reject a
numeric `sub`), `scope` (role-derived, checked by resource apps), `azp` (which app minted
the session, best-effort provenance), and `aud` — computed at mint time from
`app_registry.allowed_roles` into the set of app ids the user's role may reach. **`aud` is
verified**, and it is the containment that matters here: one cookie reaches every
`*.jkos.net` subdomain, so without it a token minted for one app is spendable at all of
them. jkAuth checks its own audience in both `jwt.verify` calls (`tokens.js`, `SELF_AUD`).
Every Node backend passes an `appId` to `weaveAuth` — BeigeBoard and KourOS through
`JKOS_APP_ID` in both compose files — and `weaveAuth`
**refuses to start in production without one** (`packages/weave/src/server/auth.js`), so the
check cannot quietly go back to being decorative after a config edit. `apps/jkauth/test/security.mjs`
forges a token valid in every way except its audience and asserts it is refused. The one
holdout is jkDeploy: `jkos_auth.py` checks `aud` only when `JKOS_APP_ID` is set, and it is
not; the nginx staging admin gate is what fronts it. The refresh token (`jkos_refresh`,
30-day, rotating) burns its whole session family on reuse outside a short grace window.
User preferences (theme, HUD layout, widget placement) are a JSON blob in `users.preferences`,
read/written by `GET`/`PATCH /auth/profile` — every frontend calls this endpoint for the
values it stores there.

**BeigeBoard** (`apps/beigeboard`, port 3001) is the primary data app — goals, tasks,
milestones, calendar-synced events, and routines (a commitment to a rhythm — see
[ROUTINES.md](agents/ROUTINES.md) for the cadence engine, the spec document, and the mint rules).
Node/Express backend, one SQLite database (WAL), one `items` table holding all five kinds
(`task`/`event`/`goal`/`milestone`/`routine` — a routine's occurrences are themselves
ordinary `task` rows) plus a separate `library` table for reusable sub-tasks a routine step
can reference. `discovery.js` at the backend
root declares `createItem`/`completeItem`/`updateItem`/`deleteItem`/`importItems`/
`importRoutine`/`importLibrary` as capabilities and `items`/`routines`/`library` as
datasets. Calendar sync (Google/Outlook/iCloud) is pull-only; OAuth tokens are
AES-256-GCM-encrypted at rest when `CALENDAR_ENC_KEY` is set (plaintext otherwise — a
safe no-op, not a default to ship with). Its Week/Calendar tabs are thin wrappers over the
shared `@jkos/cards` kit.

**KourOS** (`apps/kouros`, port 3011) is the suite's listening app — music and
audiobooks. Fully native: its own scanners, catalogs
and Range-streamed playback, not a client of any external media server. One SQLite
database split on a scope boundary: `tracks` and `books` are scanner-populated shared
catalogs (no `user_id`) — two instances of the same `defineLibraryScanner` brick over two
roots, `unit: 'file'` under `MUSIC_DIR` (one row per audio file) and `unit: 'dir'` under
`AUDIOBOOKS_DIR` (one row per book folder); `playlists`/`history`/`ratings` and
`progress`/`bookmarks`/`book_history` are per-user `defineCollection`s. Music streams
direct-play only; books carry the Firefox-m4b compat-remux ladder, under `/api/books/*` so
book 12 and track 12 never share a URL (`backend/src/books/media.js`). Audiobook metadata
enrichment calls the iTunes Search API (`defineConnector`, keyless) — the only external
network call the app makes. ONE `@jkos/player` engine plays both kinds; the item's kind
picks the controls (chapters, rate, sleep and bookmarks for a book; queue, shuffle, repeat
and crossfade for music — `src/player/sources.ts`), and the persisted rate never reaches a
track (`rateAppliesTo`). The library bind-mounts are environment knobs; the compose file
documents at length why the obvious host path (`/mnt/Luna/Plex/Music`) is wrong on the
TrueNAS host itself (the real data is under `/mnt/Luna/Luna/Plex/Music` — a CIFS-share vs.
host-dataset spelling mismatch that mounts cleanly empty rather than failing). The player
is `@jkos/player`'s second consumer.

**One listening session per listener, across every device** (since 2026-09-24; Jag's
Spotify-Connect brief). Every KourOS instance signed in as one user shows the same session —
what is playing, where it has got to, the queue — and any of them can be the OUTPUT while the
rest are remotes for it. The server RELAYS and never plays: a command goes to the output, which
applies it through its own player and reports the state it lands in (`POST /api/session/state`),
so the session is always what the output says is true and queue logic lives in one place.
Down: one SSE stream per tab (`GET /api/session/events`), read with `fetch` through `authFetch`
so an expired token refreshes rather than loops, and closed by the server at the token's `exp`.
Up: plain POSTs, the command door on the suite's `withIdempotency`. Each tab is `local`,
`remote`, `idle` (the session's item cued at its second) or `solo` (no session — the old app)
by one pure decision (`src/session/route.ts`); a Web Lock makes one browser one device, and a
remote's scrubber is extrapolated on the SERVER's clock. The device you touch plays: a claim
starts the audio inside the press and transfers after, which is what browser autoplay rules
(and iOS's) require. An output that vanishes is recorded paused — at the second its stream
closed, or, when it goes silent without closing anything, 45 s after its last report. ⚠️ The
hub of who is connected is in memory: **KourOS is one process**, and must stay one. A separate discovery layer (`backend/src/discover/`) serves similarity/radio/
vibe-space results sourced from `music/`'s offline-computed vector index, its stored 4-D map basis
(`music/mapbasis.py`, verified at load against five golden tracks), and pulsarmap
meshes, read from a read-only `/analysis` mount (`VECTOR_DB_PATH`, `MESH_DB_PATH`); when a
file is absent every discovery surface degrades to metadata affinity rather than breaking.
Those files are built on the workstation by `music/analyze.py --watch` and delivered by a
write-only rrsync key ([infra/music-analysis/README.md](../infra/music-analysis/README.md)).
KourOS re-reads their identity on its discovery TTL, and a replaced file means new music: it
reloads and **rescans the library**, so an upload's track arrives with its analysis.

**What KourOS learns, and what it does with it** (since 2026-12-22). `backend/src/signals/` notes
finishes, skips, searches, what was shown and picked, and playback problems, per person, with the
rules held by the database ([CONTROLS.md](CONTROLS.md) AC-16). Four things read it:

- `discover/taste.js` turns plays, skips and ratings into liking. A skipped song also counts against
  songs that sound like it, whoever plays them;
- `discover/rank.js` is the one score for "does this fit them", used by the mixes, stations and the
  time-of-day rail: like the artists they play, from the same years, collected in depth, and not just
  close to everything ([ALGORITHMS.md § 12](agents/ALGORITHMS.md) has the measurements);
- `discover/mixes.js` makes up to six **daily mixes**, one per group of music the person really
  plays. Groups come from the sound vectors, or from genre without them. Playing one album over and
  over counts for less, and most of a mix is music they don't already play. A day's mixes are stored
  the first time they are asked for, because nothing here runs on a schedule;
- `discover/recap.js` answers `GET /api/recap`, the year so far.

**LazurOS** (`apps/lazuros`, port 3012) is the suite's AI. It runs no model: it keeps a small
job queue (reached only through the peer proxy, `/api/lazuros/`, since it has no page) and sends each question to `OLLAMA_URL`, the gate on Jag's PC (`emily-ai`, a separate project). The
gate has the same address in Linux and in Windows, and answers "busy" while a game or other heavy
work has the graphics card. While the PC is busy, restarting or off, jobs stay in line as `WAITING`
for up to 12 hours; only then do they fail. Each request also tells the gate the names of the tasks
in line, never their text or owner, so the PC can list them before it shuts down.

- **Every capability is async:** `202 { job_id }`, then the `jobs` dataset until it ends
  ([WEAVE.md § 3.1](agents/WEAVE.md)). They are `query`, `parse-task`, `breakdown-goal`,
  `parse-document`, `widget-generate`, `write-report` and `converse`.
- **`write-report` is checked by code, not trusted** (`src/report.js`, AC-18): what no source says is
  dropped.
- **It writes to no other app.** A proposed task reaches BeigeBoard only when the person adds it,
  from the browser, with their own session.
- **The assistant** (ORDECK's `assistant` card) is `@jkos/harness` running in the browser. It gives
  the model each app's declared datasets and capabilities as tools, runs reads itself, and asks
  before every write (CONTROLS AC-15). `converse` is one step of that loop. It is built for a 9B
  model: code, not the model, turns "friday", "next week" and "the dentist" into dates and rows, and
  a call that looks wrong goes back to the model with what to do instead. Several changes of one kind
  are one question. `undo` reverses the last change while the page is open. `pnpm ai:eval` scores a
  model on it.
- **Two models:** `LAZUROS_MODEL` for everyone and `LAZUROS_UNCENSORED_MODEL` for admins (AC-14).

**ExtrudOS** (`apps/extrudos`, port 3013) is the Creality K2 from anywhere, admin only (CONTROLS AC-17).
The backend holds one Moonraker WebSocket to `PRINTER_HOST` and, while a print runs, the printer's
WebRTC camera, decoded by ffmpeg.

- **The watcher** looks every 10 s with Obico's failure model (ONNX, on the CPU, about half a second
  a look) and pauses the print when three of the last five looks show a mess. It learned spaghetti,
  not first layers: it misses plastic wrapped round the nozzle, and the camera is level with the
  plate at the start. When it cannot see, the page and `/health` say the print is unwatched.
- **Slicing is not here.** It needs Cura, so it stays in the desktop app (`The Forge/ExtrudOS`, outside this
  repo), which imports this app's printer link and views. Changing `backend/src/printer.mjs` or the
  shared views changes both.
- **One environment only:** two watchers would both pause the same print, so `PRINTER_HOST` is set
  in production or staging, never both.

**AngelOS** (`apps/angelos`, port 3014) is the news. It reads about 80 outlets' public feeds, groups the
articles that tell the same story, and keeps one report per story with its sources beside it.

- **Nothing runs on a schedule.** The feeds are read when somebody asks for stories and the last
  round is over ten minutes old. Articles stay 7 days.
- **Reports are asked for, not made ahead.** `POST /api/reports` is the only call that uses the
  PC. The server gathers up to a dozen sources, opens article pages only on hosts in `sources.js`'s
  `OPEN` list and only where `robots.txt` allows, and asks LazurOS's `write-report` with the reader's own
  session. With the AI off or out of reach the report is the outlets' own sentences, marked as such.
- **A story's photo** is one its outlets put in their feeds: the headline's own outlet if it has one, else
  the next most reputable, named in `picture`. `GET /api/picture/:id` fetches it, only from a host in
  `sources.js`'s `PICTURES` list, so no outlet hears from a reader. One its outlet calls graphic is left out.
- **AP and Reuters publish no feeds.** Their headlines come from Google News' feed for each site. The
  links pass through Google, and Google allows that feed for personal, non-commercial use only.
- **Where an outlet leans** (`sources.js`) is an estimate typed in by hand, shown as one.

There is exactly one AI-related user preference in the suite, `preferences.ai.enabled`
(owned by jkAuth, read by other apps only to hide their own AI surfaces).

**jkDeploy** (`jkos-deploy/`) is a FastAPI server behind `staging.jkos.net/deploy/`, its own
isolated Compose project (it cannot redeploy itself). `jkos_auth.py` is a Python port of
`@jkos/auth-middleware` — same issuer, same cookie name, same JWKS/RS256 verify — so an
operator's jkOS session gates deploy actions, and the shared error-code vocabulary
(`packages/auth-middleware/codes.js`, mirrored into this file and asserted key-for-key equal
by `pnpm test:contracts`) can't silently drift between the two languages. "Deploy Staging"
and "Promote to Production" both call `infra/scripts/lib-deploy.sh`: fetch + hard-reset the
target checkout, `docker compose up --build -d`, verify every container is actually
`running`, then (staging only) validate and restart nginx. Promotion resets the prod
checkout to `origin/<PROD_BRANCH>` (default `staging`) — there is no merge step and no push
credential on the server, so it ships exactly the commit already tested on staging.

---

## 5 · The data layer

Every backend (jkAuth, BeigeBoard, KourOS) runs SQLite in WAL mode,
opened directly in-process (`better-sqlite3`) with a hand-rolled migration ladder that runs
on require/boot — no separate migration tool. Two shapes recur across apps:

- **Scanner-populated shared catalogs** (`books`, `tracks`) — hand-rolled migrations with
  no `user_id`, because the row's owner is the filesystem scan, not a user.
- **Per-user CRUD collections** (`progress`, `bookmarks`, `history`, `book_history`,
  `playlists`, `ratings`, BeigeBoard's `items`) — built from `@jkos/weave/collection`'s
  `defineCollection`, a single spec that derives the table DDL, the CRUD routes, and the
  served capability/dataset docs together, so they cannot drift from each other. An
  `only: ['create']` option (used by every `history` table) removes update/delete routes
  entirely rather than merely denying them at runtime.

`@jkos/weave/server` also exports two higher-level bricks that KourOS's music and audiobook
halves both build on with **zero brick-level changes
between them** — `defineLibraryScanner`
(folder walk → ffprobe pool → mtime-incremental skip → upsert → prune, parameterized by
`unit: 'dir' | 'file'`) and `defineMediaRoutes` (Range-stream/cover/download, built on
`@jkos/files`' `rangeStream`/`containPath`). Common plumbing — `weaveAuth`, `weaveWriteGate`,
`healthHandler`, `serveCapabilities`/`serveDatasets`, `buildItemFilters` — lives in the same
package so declared dataset filters and enforced query filters are the same code, not two
hand-typed lists that can disagree.

⚠️ **`localStorage` is not dead** despite the theme/preferences model in §4: **KourOS and
ORDECK each persist real per-app state client-side that never touches jkAuth.** KourOS
persists volume/mute through `@jkos/player`'s `persistVolume` and the audiobook playback
rate under `kouros.player.rate` (applied to books only — `rateAppliesTo`) — per DEVICE on
purpose (Jag, 2026-09-23), as is crossfade under `kouros.player.queue`. Shuffle and repeat are
kept there too but only SEED a fresh tab: the queue and its policy now follow the listener
through the listening session (§ KourOS above), and `kouros.device.id` names the device to it;
ORDECK persists its weather
widget's location/API-key config under a dedicated key. None of this round-trips through
`PATCH /auth/profile`, so it does not follow the user across devices the way theme mode and
HUD layout do. (BeigeBoard's only `localStorage` touch is a pre-hydration read of the
shared `jkos-mode` key that `@jkos/design` itself writes — a flash-avoidance cache of the
server-stored value, not an independent store.)

---

## 6 · The design factory

`packages/design` is the single source for suite styling: `buildJkOSTheme()` derives a
per-app theme (accent pair, neutrals, radius, fonts, responsive breakpoints) and
`hub.css` is the token sheet every app's CSS is built against — mode (paper/dark) and
motion axes are runtime attributes on `<html>`, not separate stylesheets. Because jkAuth is
static-served rather than bundled through the same Vite pipeline as the React apps, it
consumes a **generated mirror** of `hub.css` rather than importing the package directly (so
does jkos-deploy's console); `pnpm check:tokens` asserts the mirrors and the source haven't
drifted, and `pnpm sync:tokens` regenerates both. `pnpm check:design` re-derives the `/design` reference page's inlined CSS
and fails if it's stale.

This section is deliberately short — Stage F ([TODO.md](TODO.md) §6) restructures the factory.

---

## 7 · The gate

`pnpm test:contracts` is the suite-wide gate, run by [`test/gate.mjs`](../test/gate.mjs): the
first failure stops the run. Its steps are derived rather than listed. It runs every workspace
package's `test` scripts (jkAuth's smokes and contracts, `@jkos/auth-middleware`, `@jkos/weave`,
`@jkos/player`, `@jkos/scene`, `@jkos/files`, and the BeigeBoard and KourOS backends),
then `pnpm roundtrip` (a live write round-trip across the fabric). After the behavioral smokes
it runs every `check:*` conformance gate (catalogued in [agents/TESTING.md](agents/TESTING.md)) — each a small Node script under `test/` or an app's own `scripts/`, asserting one
suite-wide invariant by re-deriving it from source rather than trusting a doc. The exception
is `check:build`, which is not a scan at all: it runs `vite build` for every SPA, because
until it existed the gate could be entirely green while an app was unbuildable. It finishes
with `pnpm prove` (§3). None of this touches `music/`, which runs its own unittest suite
outside the pnpm workspace (§1) — a green `test:contracts` says nothing about it.

`pnpm prove` (`packages/suite-prober/prove.mjs`) is the conformance instrument on its own:
it loads the registry, the manifest, every app's discovery/docs file, and the generated
nginx config as data, runs each probe in `src/probes/`, and buckets findings as `drift` /
`consolidate` / `gap` / `info` / `ok`. Only `drift` — two sources that both claim authority
and disagree — fails the run; the rest are logged as opportunities. `--live <url>` (with
`--token`) turns on liveness-only probes against a deployed stack instead of the checked-out
files, for a post-deploy smoke.

Full anatomy of both: [TESTING.md](agents/TESTING.md).

---

## 8 · Where to go next

- **Testing** — harness structure, how to add a smoke/probe/gate: [TESTING.md](agents/TESTING.md).
- **Operations** — running locally, deploying, rotating keys, backups:
  [OPERATIONS.md](OPERATIONS.md).
- **The integration contract** — what an app implements to weave in, the transport and
  security model: [WEAVE.md](agents/WEAVE.md).
- **Widgets** — how an app puts a card on the HUD, and what checks it:
  [WIDGETS.md](agents/WIDGETS.md).
- **Routines** — the cadence engine, the spec document, the mint rules:
  [ROUTINES.md](agents/ROUTINES.md).
- **The music design record** — why the vector space is built
  the way they are: [ALGORITHMS.md](agents/ALGORITHMS.md).
