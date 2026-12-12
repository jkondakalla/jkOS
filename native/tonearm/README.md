# Tonearm lessons

The phone and watch half of SylibOS lessons, for Tonearm (Jag's watch face and its phone
companion, which live outside this repo). The phone fetches lessons from SylibOS and hands them
to the watch; the watch teaches them offline and sends the answers back.

```
SylibOS (jkOS)  ──HTTPS, Bearer──►  phone: :lessons-phone  ──Wear Data Layer──►  watch: :wear
  /api/courses/:id/pack (ETag)        sync, review queue                          lessons, tile,
  /api/courses/:id/state?since=       jkAuth sign-in                              complication,
  POST /api/reviews                                                               nudges
```

| Module | What | Builds here |
|---|---|---|
| `:lessons-core` | Pure Kotlin. The SylibOS engine's twin (FSRS-5, mastery, session, mcq), the stroke grader for drawn characters, the tone detector for spoken syllables. | Yes, with a JDK: `./gradlew :lessons-core:test` |
| `:lessons-phone` | Android library for Tonearm's companion: SylibOS client, jkAuth native sign-in, sync worker, the bridge to the watch. | Needs an Android SDK |
| `:wear` | The watch's lesson app: lesson screens (multiple choice, drawing, speaking, tones), a tile, a complication Tonearm's face can show, and nudges. | Needs an Android SDK |

`settings.gradle.kts` includes the Android modules only when an SDK is present, so the core
always builds. Dependencies are pinned by checksum in `gradle/verification-metadata.xml`; it
covers `:lessons-core` today. The first build with an SDK needs
`./gradlew --write-verification-metadata sha256 build` to add the Android artifacts, and that
change reviewed like any other.

## The one rule

`:lessons-core` and `apps/sylibos/backend/src/engine` must choose the same lesson and the same
schedule from the same data. Both are held to `native/sylibos-engine-cases.json`, which the JS
side writes (`node apps/sylibos/backend/scripts/engine-cases.js --write`). Change a formula on
one side and the other side's tests fail until it matches.

## Wiring it into Tonearm

**Phone.** Add `:lessons-phone` to Tonearm's companion and call, in its `Application`:

```kotlin
Lessons.init(this, LessonsConfig(
    apiBase = "https://sylibos.jkos.net",
    authOrigin = "https://auth.jkos.net",
    clientId = "<Tonearm's jkAuth native client id>",
    redirectUri = "<the redirect registered for it>",
))
```

Give it a "Sign in to jkOS" button that calls `Lessons.signIn(activity)`, and set the
`tonearmRedirectScheme` manifest placeholder to the redirect's scheme. After that it syncs on its
own: every few hours, whenever the watch sends answers, and when the watch asks.

**Watch.** Build `:wear` with Tonearm's own package and signing key, or the two halves won't
see each other (Wear pairs a phone app and a watch app only when both match):

```
./gradlew -Ptonearm.applicationId=<Tonearm's package> :wear:assembleRelease
```

Tonearm's face can then show the "cards waiting" complication (short text or ranged value).

## How the halves talk

All paths are in `lessons-core/.../Wire.kt`, shared by both sides.

| Path | Way | What |
|---|---|---|
| `/sylibos/pack/<course>` | phone → watch, DataItem + Asset | the course pack and its ETag |
| `/sylibos/state/<course>` | phone → watch, DataItem + Asset | every facet state the server has for the course |
| `/sylibos/settings` | phone → watch, DataItem | lesson size, new per day, nudge windows, time zone |
| `/sylibos/reviews` | watch → phone, message | answers not yet acknowledged |
| `/sylibos/reviews/ack` | phone → watch, message | the ids SylibOS now holds |
| `/sylibos/sync` | watch → phone, message | "sync now" |

The watch keeps every answer until the phone acknowledges it, and lays unacknowledged answers
over the server's states (`Sync.reconcile`), so a lesson done offline counts at once and is
never counted twice.
