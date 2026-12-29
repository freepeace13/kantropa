# CLAUDE.md: Kantropa

**Kantropa** (*kanta* + *tropa*): Android **Host** app for local-sync karaoke, milestone **M1 (walking skeleton)**. Guests join from a web browser served by this app. Read `docs/ARCHITECTURE.md` first.

## Where the design lives
The specs are in the claude.ai project "Local-sync Online Karaoke App", not in this repo. The ones this code implements are `spec/android-first-mvp.md`, `spec/branding.md` (name, voice, logo, colours), "Kantropa remote YouTube config spec" (v0.2.0, a separate doc) and `spec/wifi-mode-mvp.md` (router Wi-Fi is the primary network mode, the hotspot the fallback); § numbers in code comments refer to those specs. The PoC that proved the approach is `freepeace13/karaoke-poc`, a private repository (resolver probe, sync lab, `native-join/` join test). If a spec rule and the code disagree, say so; don't silently pick one.

## State of the code
**M1 is accepted as done** (2026-12-28). It builds with the versions in `gradle/libs.versions.toml` as they are, and the Ktor details that were in doubt work on Android, including `staticResources` serving the Guest page from the APK.

**What was checked**
- Emulator (API 36) and a TECNO KJ8 (Android 14) as Host, desktop Chrome as Guest: join, search, add, countdown, play, skip. Hold, sing later, undo, "Next" cue, landscape and the settings sheet on the emulator only.
- Guest page against `tools/mock-host` in headless Chrome: also singer change, pause, full screen, invite QR.
- Sync over home Wi-Fi with the phone: usually within 20 ms, up to 40 ms after a song start. `sync.js` leaves anything under 40 ms alone.
- Network changes on the emulator with a room open: Wi-Fi to hotspot and back. The QR code follows within a few seconds. A song kept playing through hotspot to Wi-Fi; the other direction was tried with an empty queue.
- Guest page on an iPhone (Brave): the layout with the keyboard open.
- The signed `v0.1.0` release APK on the emulator: installs, plays in sync with a desktop Chrome Guest, and shows the Kantropa logo, launcher icon and notification icon.
- Full screen on the Host, on the emulator only: entering and leaving mid-song without sound dropouts, the cue and countdown, and an emulated camera cutout.
- YouTube settings from GitHub (v0.2.0), on the emulator with a local server in GitHub's place: a build with only broken clients played a song after one check, an invalid file changed nothing, offline gave `NETWORK`, and the three-failures message showed.
- Update notice (v0.2.0), on the emulator with a local server in GitHub's place: both cards, **Update now**, **Later** across a restart, its return after 7 days (with an edited saved time) and for a newer version, a clock moved back, a check on coming to the front (with a shortened hour) but not with a room open, offline, landscape and 200% text.
- About, Share the app and feedback, on the emulator (API 36): both dialogs, both sheets with a song playing, `(latest)` after a real check, **Update** offline, an outdated build in and out of a room, a forced song failure that stayed after the room ended, no mail app, landscape and 200% text.
- Sheets on the emulator (API 36), with a song playing: blur, closing by drag and by a tap outside, and search with the keyboard open on a 360x640 dp screen.
- Full screen by turning the phone, on the emulator (API 36), with a song playing: sideways and upright, mixed with the button and Back, with a sheet open, and with auto-rotate off.

- The signed `v0.2.0` release APK on the emulator, with a desktop Chrome Guest: update over v0.1.0, search, sync (42 ms off at most), turning the phone, sheets and the browser mid-song, all Host controls, a dropped Guest, an offline song, a song's natural end, and ending the room.
- The published download page: its button gives the same `kantropa.apk` as the release.

**Not checked**
- Whether Smart mobile data can reach the YouTube settings on GitHub, and a new revision arriving from the real address. (Reading the same revision from there works, on the emulator.)
- Full screen on the Host on a real phone.
- The update notice with TalkBack, and installing a release APK over the previous version on a real phone.
- About and Share with TalkBack, the filled-in mail and GitHub issue (the emulator has no accounts), opening mail or the browser during a song on a real phone, and scanning the share code on a second phone.
- A Guest playing a song over a real hotspot's Wi-Fi. The emulator's hotspot was only tested with the Guest connected through `adb forward`; a second emulator could join and ping the Host, but crashed before it loaded the page.
- The side-by-side landscape layout on a tablet and in split screen, now that phones go to full screen instead.
- The NetUtil rule for VPNs, landscape on a real phone, and changing the singer in the app.

**Known leftovers**
- Guests aren't told when the Host ends the room: the page says "Reconnecting…", then asks them to reload.
- YouTube sometimes answers 403 to the `VISIONOS` client; the retries recover.
- The Guest never sends `DRIFT`, so the Host has no sync telemetry.
- Rotating the Host during a song put the Guest about 200 ms off for about 4 s (emulator). The Host now keeps its video surface when it rotates: the Guest stayed within 25 ms on the emulator. Not measured on a phone.
- "Add a song" covers part of the queue on small and landscape screens.

## Commands
- Build: `./gradlew assembleDebug` · install: `./gradlew installDebug` · tests: `./gradlew testDebugUnitTest`
- Development builds install as `dev.kinbasco.kantropa.debug`, next to a release.
- Release: set `kantropa.version` in `gradle.properties`, merge, then push the matching tag (`v0.1.0`). CI builds a **draft** GitHub release. Steps and the signing key: `docs/RELEASING.md`
- Logs: `adb logcat -s Room RoomServer SongFetcher InnerTube ConfigStore NetUtil`
- Hotspot without a phone: turn it on in the emulator's Settings (`adb shell am start -a android.settings.TETHER_SETTINGS`), then reach the room with `adb forward tcp:18080 tcp:8080` and `adb forward tcp:8081 tcp:8081` (Guest page: `http://127.0.0.1:18080/`)
- Guest page without a phone: `node tools/mock-host/server.mjs --video <mp4>` → `http://localhost:8080/`
- Download page: `site/index.html`. Published by hand with the **Pages** workflow, only once a release has `kantropa.apk`.

## Brand
- The name is **Kantropa**, with a capital K; the logo is lowercase. Logo files are in `docs/brand/`; the app and the Guest page use copies of the same shapes.
- **Buttons, errors and network help stay in plain English.** Filipino lines are for low-stakes moments (empty queue, your turn), and never carry an instruction alone. Mark them with `fil()` in Compose or `lang="fil"` on the page.
- Tease the situation, never the singer. Never use YouTube's name or logo in the branding.
- `applicationId` is `dev.kinbasco.kantropa`. The Kotlin packages stay `dev.kinbasco.karaoke` on purpose. Never change the ID once an APK has been shared: phones would treat it as a different app.

## Rules
- **Keep `Room` single-threaded** (main thread). Network and disk work go to `Dispatchers.IO` and come back; don't touch the queue or ExoPlayer from other threads.
- **`domain/` stays pure Kotlin** (no Android imports) and keeps its unit tests passing. Add tests when you change queue rules.
- **Protocol changes go in both places:** `protocol/Messages.kt` and the Guest page (`resources/guest/app.js`, `sync.js`), plus `tools/mock-host/server.mjs`.
- **The Guest page must work offline from the internet:** no CDN scripts, fonts or icons. Everything is bundled.
- **The video stays visible** while sheets are open, on the Host and the Guest page. On the Host a sheet may cover its lower half, never more. Don't replace `Panel` with `ModalBottomSheet`.
- **The Host's video keeps one place in the composition** (`RoomLayout`). Don't move `Stage` between layouts or drop `configChanges`: a new video surface interrupts the song.
- **Songs live only as long as the room:** they stay in the app's private cache and `Room.close()` deletes them. Don't keep songs between rooms or add a way to export them.
- **Never commit a signing key**, and never replace the release key: phones refuse an update signed with another one.
- **Update `assets/licenses/NOTICE.txt`** when you add a library.
- **Never re-encode media** and never commit downloaded songs, `build/` or `local.properties`.
- **Don't loosen validation** (`domain/Validation.kt`): video IDs become cache folder names.
- YouTube client profiles live in `config/youtube.json` and must stay in sync with `karaoke-poc/probe/innertube.mjs`. If YouTube changes something, update both and say what changed.
- **Merging `config/youtube.json` to `main` publishes it to every installed app.** Raise `revision` with every change, and never put addresses, on-screen text or code in it. Steps: `docs/RELEASING.md`.

## M1 done when (accepted 2026-12-28)
One Android Host and one browser Guest **on the same home Wi-Fi**: the Guest searches → adds a song → the song plays on the Host's speaker → the video plays in sync on the Guest. Then the same on the Host's hotspot (fallback). Also check that the QR code updates within a few seconds when the Host's Wi-Fi goes off and the hotspot comes on. The hotspot song was accepted without a run on real phones (see "Not checked").

## Next (M2)
Host-led start is partly in (`expectedStartDelayMs`, `start` anchor, early window in `sync.js`); M2 measures it on real phones. Then `BY_LISTENER` order, reconnect/late-join polish, and sync lab runs A, E and F on the real app.
