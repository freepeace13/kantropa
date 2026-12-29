# Kantropa architecture (M1)

The design specs are kept outside this repository. This app implements `spec/android-first-mvp.md` and `spec/wifi-mode-mvp.md`, which builds on `media-playback-search.md`, `stream-resolver-and-room-rules.md` and `poc-results-and-changes.md`. Section references in code comments (§) point to those specs.

```text
 Guest phones (any browser)                    Host phone (this app)
 ┌──────────────────────────┐   :8080 page + WebSocket /ws    ┌───────────────────────────────────────────┐
 │ resources/guest          │◄───────────────────────────────►│ server/RoomServer  (Ktor CIO)             │
 │  app.js   join, search,  │                                 │        │ ClientMsg / HostMsg (protocol/)  │
 │           queue, overlay │   :8081 GET /media/{id}/video   │        ▼                                  │
 │  sync.js  clock offset,  │◄────────────────────────────────│ room/Room  (main-thread actor)            │
 │           drift follower │        (Range, room token)      │   ├─ domain/QueueManager, SearchRanking   │
 │  <video muted>           │                                 │   ├─ media/InnerTube, SongFetcher, Cache  │──► YouTube (Host's mobile data)
 └──────────────────────────┘                                 │   └─ playback/HostPlayer (ExoPlayer,      │
                                                              │       MergingMediaSource) ──► BT speaker  │
                                                              │ service/HostService (foreground, locks)   │
                                                              │ ui/MainActivity (Compose)                 │
                                                              └───────────────────────────────────────────┘
```

## Layers
| Package | Role | Depends on |
| :--- | :--- | :--- |
| `domain` | Queue rules, validation, search ranking, YouTube settings and their validation, failure reasons, update notice, and what About says (`DebugReport`). Pure Kotlin, unit-tested, no Android types. | nothing |
| `protocol` | WebSocket message types (kotlinx.serialization, `type` discriminator). The Guest page speaks the same JSON. | nothing |
| `media` | `ConfigStore` (YouTube settings), InnerTube client, pair selection, downloads with the 403 escalation, per-song cache. Blocking I/O, called on `Dispatchers.IO`. | domain |
| `playback` | `HostPlayer`: ExoPlayer with the two cached parts, `PLAY_AT` scheduling, start-delay learning. `HostClock` is the room clock. | Media3 |
| `room` | `Room`: the application core. Owns the queue, preloading, playback orchestration and the Guest protocol. Talks to Guests only through the `GuestTransport` port. | domain, protocol, media, playback |
| `server` | `RoomServer`: Ktor adapters for `GuestTransport` (WebSocket) and the media and page routes. | room, protocol |
| `service` | `HostService`: owns `Room` + `RoomServer`, keeps them alive (foreground service, wake lock, Wi-Fi lock). `RoomRuntime` exposes the room to the UI. | room, server |
| `ui` | Compose screens. `RoomScreen`: top bar, video (always visible), then now playing and the queue. `Panels`: search, invite, guests, settings and singer sheets, which open under the video. `About`: version, debug info, feedback, licenses and the share code; a dialog on the start screen (tap the version), a sheet in a room. `Icons` and `Theme` match the Guest page. | room, service |

## Network modes
Router Wi-Fi first, the Host's hotspot as the fallback (`spec/wifi-mode-mvp.md`). `net/NetUtil` reads the Wi-Fi client address from `ConnectivityManager` and any hotspot address from the network interfaces, leaving out those Android reports as mobile data or VPN; `NetworkMonitor` (started by `HostService`) keeps `RoomRuntime.endpoints` current from a network callback plus a 3 s poll, and the QR code follows it. Media URLs sent to a Guest use the address that Guest used to open the page, so both modes work at once. There is no relay: on a network with client isolation, Guests can't reach the Host and the screen says to use the hotspot.

## Threading
`Room` runs on the main thread, so ExoPlayer, the queue and the protocol never race. The server hops to `Dispatchers.Main` for every message; downloads and search hop to `Dispatchers.IO` and come back.

## Key flows
- **Pass the mic:** every song, the first one included, starts with an 8 s countdown. When an item becomes current, `Room` sends `HANDOVER { queueItemId, title, singer, startsAtMs }` (Host time; no `startsAtMs` = on hold) and keeps downloading. When the countdown ends, or the Host taps **Start now**, the song loads as soon as it is `READY`, and `HANDOVER` without a body clears it. "Sing after the next song" swaps the current item with the next (`QueueManager.postponeCurrent`). `WELCOME` carries a running countdown for late joiners.
- **Singer:** each item has a `singer`, by default the person who added it. `QUEUE_ADD.singer` or `QUEUE_SINGER` changes it (the Host, or the Guest who added the song).
- **Undo:** `QUEUE_RESTORE` puts a removed song back where it was (`QueueManager.restore`, last 20 removals, same rights and cap as adding).
- **"Next" cue:** no protocol. Host and Guests each show it when 20 s or less of the song is left and another song is waiting.
- **Add → play:** `QUEUE_ADD` → `QueueManager.add` (cap, permissions, validation) → `QUEUE_UPDATED` → preloader downloads the window one item at a time (`DOWNLOADING` + progress → `READY`) → when the current item is `READY` and its countdown is over, `HostPlayer.load` → `TRACK_LOAD` to Guests → Host and Guests ready (or 3 s) → `PLAY_AT` (300 ms lead, plus `expectedStartDelayMs`) → `PLAYBACK_ANCHOR` with `start: true` on the Host's real start, then every 1 s and on every state change.
- **End:** ExoPlayer `STATE_ENDED` → anchor `ENDED` → queue advances → countdown → next item starts when `READY`.
- **Guest sync:** `sync.js` keeps a clock offset (5 pings, lowest RTT, every 30 s), computes the target from the latest anchor and `btOffsetMs`, and corrects: < 40 ms nothing, 40–500 ms speed ±5 %, > 500 ms jump; within 10 s of a start, jump at > 150 ms.

## YouTube settings
`config/youtube.json` holds the client profiles, the search client version, the known karaoke channels and the latest app version. Gradle adds it to the APK as the built-in copy, and installed apps read the same file from `main` on GitHub. `ConfigStore`, owned by `KaraokeApp`, uses the copy with the highest `revision`: built-in, saved or downloaded. A file with one bad value is refused whole (`YouTubeConfig.parse`), and it can't carry addresses, on-screen text or code.

- **Checks:** when the app's process starts; when a room starts, when the app comes to the front with no room open, or when About opens, if GitHub hasn't answered in the last hour; and when YouTube refuses a song or search (at most every 10 minutes). Only that last one is waited for, up to 6 s; a check still stuck after that goes on in the background. A search answer with no videos counts as refused, unless YouTube found nothing or only channels, playlists or Shorts.
- **Retry:** `ConfigStore.retrying` runs a song or search with one fixed copy of the settings. If YouTube refuses and a newer file arrives, or arrived meanwhile, it runs once more.
- **Failure reasons:** `SongFailure` lists them in order, and the first one any client gave decides: `AGE_RESTRICTED`, `RESOLVE_ERROR` (YouTube refused), `NETWORK` (no answer), `UNAVAILABLE`. After three different songs in a row with `RESOLVE_ERROR`, the Host sees one message per room.
- **Update notice:** the start screen compares the installed version with `app.latest` and `app.minimum`. **Later** hides "New version available" for 7 days or until a newer version, but never "Update needed". The link is fixed in the app.
- **About:** `ConfigStore.status` says where the settings came from, whether a check is running, and when GitHub last gave a file that passed validation (an invalid one doesn't count). `VersionLine` shows "(latest)" only if that was within the last hour. **Update** shows at once if the settings in use name a newer version, and otherwise when nothing is confirmed after at most 6 s. A room shows no **Update** button, because installing closes it.
- **Debug report:** `KaraokeApp` keeps the last failed song download in memory, so it outlasts the room. The report never holds guest names, search text, song titles or IP addresses. The app doesn't send it: the mail app or GitHub's page does.

## Download page
`site/index.html` is one static file on GitHub Pages, and the address behind the app's share QR code. Its button downloads `kantropa.apk` from the latest release. `pages.yml` publishes it by hand.

## Downloaded songs
Songs live only as long as the room. Each room downloads into its own folder in the app's private cache (`cache/songs/{random}`), which other apps and file managers can't open. `Room.close()` deletes it, and `KaraokeApp` deletes anything a crash or force stop left behind the next time the app's process starts. There is no export or share. Guests get the video part only (no sound), only for the song that's on, and only with the room token; the page also hides the browser's "Download video" menu. That stops ordinary saving, not a determined Guest: a browser has to receive a video to show it. A rooted Host phone, or a debug build over USB, can also read the folder while a room is open.

## Host screen notes
`RoomLayout` places the top bar, the video and the rest for portrait, landscape and full screen. The activity handles configuration changes itself (`configChanges`: rotation and resizing, keyboards, dark mode, font and display size, language), so they don't recreate the player's surface. On a phone, turning it sideways is full screen and turning it upright leaves it (`FullScreen.kt`). The button and Back turn the screen themselves and hold it there until the phone is turned to match; with auto-rotate off, until the next press. The side-by-side landscape layout is for tablets and split screen, where only the button makes it full screen. Full screen hides the system bars and enlarges the whole stage, so the "Next" cue and the countdown stay visible. The video is kept clear of the camera cutout, so lyrics aren't clipped. Until the countdown ends it also shows **Start now** and **Wait**. While a song plays, the full screen button hides after a few seconds, so it doesn't cover lyrics; a tap on the video brings it back. With a screen reader it stays up.

Sheets (`Panel`) can slide over the lower half of the video (`sheetOverlap`). They close with Back, the Close button, a drag down, or a tap outside, the video included. What's under the video is blurred behind them on Android 12 and newer, and only dimmed on older versions; the video never is. While the keyboard is up, the top bar goes and, in portrait, the video shrinks (`stageHeight`), so a small phone keeps room for the sheet and still shows the lyrics. A sheet that's open when the phone is turned sideways is back when it's upright.

## Guest page notes
- Full screen enlarges the page's own stage, not the `<video>`: iPhone's native player would hide the "Next" cue and the countdown. In portrait the stage is rotated with CSS.
- `qr.js` draws the invite QR code from `location.origin`, the address that already works on that Guest's Wi-Fi.
- From 900 px wide, the queue is a panel under the video instead of a sheet.

## Not yet (milestone 2+)
`BY_LISTENER` order, input rate limits per guest beyond the socket limiter, OS-reported Bluetooth latency, automatic isolation detection, offline mode, persistent favourites. See `spec/android-first-mvp.md` §7.
