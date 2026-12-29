<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/brand/logo-on-dark.svg">
    <img src="docs/brand/logo-on-light.svg" alt="Kantropa" width="360">
  </picture>
</p>

<p align="center"><b>Isang speaker, buong tropa.</b><br>One speaker, the whole crew. Karaoke where everyone adds songs from their own phone.</p>

<p align="center">
  <a href="https://github.com/freepeace13/kantropa/releases/latest"><img src="https://img.shields.io/github/v/release/freepeace13/kantropa?label=download&color=c3ec52&labelColor=121318" alt="Download the latest release"></a>
  <a href="https://github.com/freepeace13/kantropa/actions/workflows/ci.yml"><img src="https://github.com/freepeace13/kantropa/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI status"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/freepeace13/kantropa?color=b4b4c2&labelColor=121318" alt="MIT license"></a>
</p>

At most Filipino parties, karaoke is one phone on YouTube and a Bluetooth speaker. To add a song, you have to borrow that phone.

With **Kantropa** (*kanta*, song + *tropa*, your group of friends), nobody borrows anything. One Android phone hosts the room, and everyone else joins from their browser.

<p align="center">
  <img src="docs/screenshots/join.png" width="30%" alt="A guest enters their name to join the room">
  <img src="docs/screenshots/your-turn.png" width="30%" alt="A countdown tells Maria it's her turn to sing">
  <img src="docs/screenshots/playing.png" width="30%" alt="The lyrics play while a guest searches for the next song">
</p>
<p align="center"><sub>What guests see: joining, their turn, and searching while a song plays. Shown with a made-up demo song.</sub></p>

- **Scan to join.** Guests scan a QR code, on Android or iPhone. They install nothing.
- **Queue without interrupting.** Anyone can search and add songs while one is playing. Searching is private; the video stays on.
- **Lyrics in sync.** Every screen follows the speaker.
- **Pass the mic.** The app shows who's next, then counts down to their turn.
- **Full screen** on the host and on guests' phones.
- **No server, no account, no ads.** The room runs on the host phone.

> **Status: early proof of concept.** The basic flow works. Expect rough edges.

## Install
The host needs an Android 8+ phone. Guests need only a browser.

1. On the host phone, open the [download page](https://freepeace13.github.io/kantropa/) and tap **Download for Android**. The file is also on the [latest release](https://github.com/freepeace13/kantropa/releases/latest).
2. Open it, and allow your browser to install apps when Android asks.

**To update,** install the newer APK over the old one. From v0.2.0, the start screen says when there's a newer version; v0.1.0 doesn't, so update it by hand. The app doesn't update itself. Each release comes with a `.sha256` file if you want to check the download.

## Start singing
1. Connect the host phone to **Wi-Fi** and to your **Bluetooth speaker**.
2. Open Kantropa and tap **Start a room**.
3. Guests on the **same Wi-Fi** scan the QR code and enter a name.
4. Search for a song and tap **+**. After an 8-second countdown, it plays on the speaker, and the video plays muted on every guest's phone.

**No Wi-Fi?** Turn on the host phone's hotspot and have guests join that. Songs then use the host's mobile data: about 5 MB for a 4-minute song in our tests, however many guests are watching.

### If something's wrong
| Problem | Try this |
| :--- | :--- |
| A guest can't open the page | Check that they're on the same Wi-Fi as the host. Some networks (cafés, hotels) block phones from reaching each other: use the host's hotspot instead. |
| The lyrics are ahead of or behind the sound | Bluetooth speakers add a delay. Adjust **Bluetooth offset** in the host's **Room settings**. |
| Songs won't load | Check the host's internet connection, then check for a [newer release](https://github.com/freepeace13/kantropa/releases/latest). YouTube changes can break the app. Some are fixed without a new version: the app looks for new settings by itself. Still broken? Use **About > Send feedback** in the app, which fills in the debug info, or [open an issue](https://github.com/freepeace13/kantropa/issues). |

## How it works
```mermaid
flowchart LR
  YT[YouTube] -->|each song, once| H[Host phone<br>Android app]
  H -->|sound| S[Bluetooth speaker]
  H <-->|page, queue, muted video<br>over Wi-Fi or hotspot| G1[Guest's browser]
  H <--> G2[Guest's browser]
```

The host downloads each song once and serves everything to guests over the local network. Guests measure the difference between their clock and the host's, then nudge their video's speed to stay with the speaker. In tests over home Wi-Fi, a guest was usually within 20 ms of the host.

It's built with Kotlin, Jetpack Compose, Media3 ExoPlayer and an embedded Ktor server. The guest page is plain HTML, CSS and JavaScript, bundled in the app. [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) covers the design, the sync method and the message flow.

### What the app downloads from GitHub
Now and then, the host app checks [`config/youtube.json`](config/youtube.json) in this repository for newer YouTube settings: when you open it or come back to it, when a room starts, when you open **About** and when songs won't load. GitHub sees the phone's IP address, as with any download. These checks send no names, room or song information.

**Send feedback** in About is separate: it opens your mail app or a public GitHub issue with debug info filled in, including the YouTube ID of the last song that failed to download. You can edit it before you send it, but GitHub receives it when the page opens.

## Development
### Build and run
You need an Android 8+ phone and a recent Android Studio.

- **Android Studio:** open this folder, let Gradle sync, then press **Run**.
- **Command line:** `./gradlew installDebug`, with the Android SDK set up (`local.properties` → `sdk.dir`).
- **Unit tests:** `./gradlew testDebugUnitTest`

Development builds have their own app ID, so they install next to a downloaded release. To publish a version, see [docs/RELEASING.md](docs/RELEASING.md).

### Work on the guest page without a phone
```sh
node tools/mock-host/server.mjs --video path/to/any.mp4 --song-seconds 20
# open http://localhost:8080/ in two browser windows
# --guests-control shows the play and skip buttons
# host buttons: curl localhost:8080/mock/start   (or hold, resume, later, skip, pause, play)
```
The mock host speaks the same protocol as the app, returns canned search results, and plays the same file for every song.

### Code layout
```
config/youtube.json             YouTube settings: built into the app, and read from main by installed copies
app/src/main/java/dev/kinbasco/karaoke/
  domain/     queue rules, validation, search ranking, YouTube settings (pure Kotlin, tested)
  protocol/   WebSocket messages
  media/      YouTube client, downloader, per-room song cache
  playback/   host player and room clock
  room/       the core: queue, preloading, playback, protocol
  server/     guest page and WebSocket on :8080, video on :8081
  service/    foreground service that keeps the room alive
  ui/         Compose screens
app/src/main/resources/guest/   the guest page
site/                           the download page, published to GitHub Pages by hand
tools/mock-host/                mock host for guest-page work
docs/                           architecture, releasing, brand files and screenshots
```

Section numbers (§) in code comments refer to design specs kept outside this repository.

## About YouTube
Kantropa is a personal, non-commercial experiment. It is **not affiliated with, endorsed by or sponsored by YouTube or Google**.

It finds karaoke videos on YouTube and downloads them to the host phone without using YouTube's official API. Songs are deleted when the room ends, and there is no way to export them. YouTube's terms may not allow this kind of use, and it can stop working at any time. You are responsible for how you use it.

## License
[MIT](LICENSE) for the code in this repository. It gives no rights to YouTube content. The libraries in the app keep their own licenses: see [the notices](app/src/main/assets/licenses/NOTICE.txt).
