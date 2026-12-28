<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/logo-on-dark.svg">
    <img src="docs/brand/logo-on-light.svg" alt="Kantropa" width="360">
  </picture>
</p>

<p align="center"><b>Isang speaker, buong tropa.</b><br>One speaker, the whole crew. Karaoke where everyone adds songs from their own phone.</p>

At most Filipino parties, karaoke is one phone on YouTube and a Bluetooth speaker. To add a song, you have to borrow that phone.

With **Kantropa** (*kanta*, song + *tropa*, your group of friends), nobody borrows anything:

- **One phone hosts.** It runs this Android app and plays the sound through your speaker.
- **Everyone else scans a QR code.** The room opens in their browser, on Android or iPhone, with nothing to install.
- **Anyone can search and queue** while a song is playing. Searching is private; the video stays on.
- **Every screen shows the lyrics in sync** with the speaker.
- **The app passes the mic.** It shows who's next, then counts down to their turn.

There is no server and no account. The host phone serves the page, the queue and the video over your Wi-Fi, or over its own hotspot where there's no Wi-Fi.

> **Status: early proof of concept.** The basic flow works (milestone M1). Expect rough edges.

## Install
You need an Android 8+ phone for the host. Guests install nothing.

1. On that phone, download `kantropa-v….apk` from the [latest release](https://github.com/freepeace13/kantropa/releases/latest). If the page shows no release, there isn't one yet: build the app yourself (below).
2. Open the file and allow your browser to install apps when Android asks.

**To update,** install the newer APK over the old one. The app doesn't update itself. Each release comes with a `.sha256` file if you want to check the download.

## Build and run
You need an Android 8+ phone and a recent Android Studio.

- **Android Studio:** open this folder, let Gradle sync, then press **Run**.
- **Command line:** `./gradlew installDebug`, with the Android SDK set up (`local.properties` → `sdk.dir`).
- **Unit tests:** `./gradlew testDebugUnitTest`

Development builds have their own app ID, so they install next to a downloaded release. To publish a version, see [docs/RELEASING.md](docs/RELEASING.md).

## Try it
1. Put the host phone and a second phone on the **same Wi-Fi**.
2. On the host phone, connect the Bluetooth speaker, open Kantropa and tap **Start a room**.
3. On the second phone, scan the QR code and enter a name.
4. Search for a song and tap **+**. After an 8-second countdown, the song plays on the speaker and the video plays muted on the second phone.

**Guest can't open the page?** Some Wi-Fi networks (cafés, hotels) block phones from reaching each other. Turn on the host phone's hotspot and have guests join that instead.

## Work on the guest page without a phone
```sh
node tools/mock-host/server.mjs --video path/to/any.mp4 --song-seconds 20
# open http://localhost:8080/ in two browser windows
# --guests-control shows the play and skip buttons
# host buttons: curl localhost:8080/mock/start   (or hold, resume, later, skip, pause, play)
```
The mock host speaks the same protocol as the app, returns canned search results, and plays the same file for every song.

## How it's built
Kotlin, Jetpack Compose, Media3 ExoPlayer and an embedded Ktor server. The guest page is plain HTML, CSS and JavaScript, bundled in the app.

```
app/src/main/java/dev/kinbasco/karaoke/
  domain/     queue rules, validation, search ranking (pure Kotlin, tested)
  protocol/   WebSocket messages
  media/      YouTube client, downloader, per-room song cache
  playback/   host player and room clock
  room/       the core: queue, preloading, playback, protocol
  server/     guest page and WebSocket on :8080, video on :8081
  service/    foreground service that keeps the room alive
  ui/         Compose screens
app/src/main/resources/guest/   the guest page
tools/mock-host/                mock host for guest-page work
docs/                           architecture and brand files
```

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) covers the design, the sync method and the message flow. Section numbers (§) in code comments refer to design specs kept outside this repository.

## About YouTube
Kantropa is a personal, non-commercial experiment. It is **not affiliated with, endorsed by or sponsored by YouTube or Google**.

It finds karaoke videos on YouTube and downloads them to the host phone without using YouTube's official API. Songs are deleted when the room ends, and there is no way to export them. YouTube's terms may not allow this kind of use, and it can stop working at any time. You are responsible for how you use it.

## License
[MIT](LICENSE) for the code in this repository. It gives no rights to YouTube content. The libraries in the app keep their own licenses: see [the notices](app/src/main/assets/licenses/NOTICE.txt).
