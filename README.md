<p align="center"><img src="assets/catcast.svg" width="140" alt="A grumpy blue cat on a pastel blue ball"></p>

# catcast

Cast to a Chromecast and control it, without Google Home. Native apps for Linux and Android.

One of a pair: catcast plays things, and [catcast manager](https://github.com/minusxne/catcast-manager), the red one, sets the Chromecast up.

<p align="center"><img src="assets/screenshots/linux.png" width="820" alt="catcast on Linux: search results, the queue and the player"></p>
<p align="center">
  <img src="assets/screenshots/android-search.png" width="260" alt="Searching on Android">
  <img src="assets/screenshots/android-player.png" width="260" alt="The player on Android">
  <img src="assets/screenshots/android-stremio.png" width="260" alt="Setting up Stremio on Android">
</p>

- **NewPipe**: search and cast YouTube, YouTube Music and SoundCloud with
  [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor). No account, no ads.
- **Stremio**: pick a stream in the Stremio app and it plays on the TV, with its poster and subtitles.
- **Files**: your own videos, music and pictures, played one after another.
- **Link**: a YouTube or SoundCloud page, or the address of a media file.
- **Conversion** (Linux): HEVC, HDR, Dolby and DTS sound and other things an old Chromecast can't play are
  converted while they play, if ffmpeg is installed. What it can play is passed on untouched.
- **Remote control**: play, pause, seek, volume, stop. Also works on what a phone or another app started.

## Android

Download the APK from [Releases](https://github.com/minusxne/catcast/releases) and open it on the phone.
Android 10 or newer.

- **Share** a YouTube or SoundCloud page, or files from the gallery, to catcast to play them on the TV.
- The TV shows up as a player in the notifications and on the lock screen, and the volume keys control it.
- Playing goes on with the screen off. The phone has to stay on the same Wi-Fi, because the TV streams from it.

<p align="center"><img src="assets/screenshots/android-notification.png" width="344" alt="The TV as a player in Android's notifications"></p>

For Stremio: Settings, Player, *Play in external player*, then *Allow Choosing*, and choose catcast when Android
asks. The phone can't convert video, so pick streams with H.264 (x264) and AAC sound, up to 1080p.

To build it, put the Android SDK's path in `local.properties` (`sdk.dir=...`) or `ANDROID_HOME`, then
`./gradlew :android:assembleRelease`. It is signed with `~/.android/debug.keystore`; an update only installs
over a build signed with the same key.

## Linux

From [Releases](https://github.com/minusxne/catcast/releases), for 64-bit x86:

- **Debian, Ubuntu and relatives**: `sudo apt install ./catcast_1.0.0_amd64.deb`
- **Anything else**: unpack `catcast-1.0.0-linux-x86_64.tar.gz` and run `./install.sh`. It installs for the current
  user, without root; `./install.sh uninstall` removes it. Or just start `app/bin/catcast`.

Both bring their own Java. Install `ffmpeg` too if you want conversion.

From the source, `./install.sh` builds first, which needs a full JDK 17 or newer (with `javac` and `jpackage`).
`./package.sh` builds everything a release has, APK included, into `dist`.

```
catcast                                         # open the app
catcast film.mp4 song.mp3                       # open with these files listed
catcast "https://www.youtube.com/watch?v=..."   # cast a link right away
```

### Stremio

1. In catcast, open the Stremio page and switch on *Let catcast open playlists*.
2. In Stremio: Settings, Player, *Play in external player*, then *M3U Playlist*.
3. Pick a stream. Keep Stremio open while watching, because torrents come through it.

Stremio only passes on the stream's address. catcast works out the film from the file name, then gets the
poster from Stremio's Cinemeta catalogue and subtitles from its OpenSubtitles addon.

### Good to know

It reconnects to the last Chromecast by itself. If yours isn't found, use *Connect by address*.
The app has to stay open while something plays, because the Chromecast streams from it.

## How it works

```
YouTube, files, links ──► Source ──► CastController ──► MediaServer (HTTP on the LAN) ──► Chromecast
                                           └──────────── Cast v2 (TLS :8009) ───────────────┘
```

| Module | What's in it |
|---|---|
| `core` | Cast v2 client, mDNS discovery, media server, queue, and the `Source` interface. Plain JVM, for Android too. |
| `source-newpipe` | YouTube, YouTube Music and SoundCloud. |
| `source-stremio` | Streams handed over by Stremio, with names, posters and subtitles. |
| `ui` | The interface, shared by both apps. |
| `desktop` | The Linux app: window, file dialog, single instance. |
| `android` | The Android app: sharing, playback service, notification. |

YouTube serves video and audio as separate files, on addresses that only work from the network address
that asked for them. So catcast relays both and gives the Chromecast a DASH manifest that joins them.
It sticks to H.264 and AAC, up to 1080p30 or 720p60, which every Chromecast since the first (2013) plays.
Only the quality you pick is offered; the player shows the resolution the TV is really getting.

Converted streams are made on the fly and have no end to jump to, so seeking starts a new conversion from
there. If only the sound is a problem, the video is copied as it is, which costs next to nothing. Video is
encoded on the CPU: 4K HDR to 1080p ran at twice playback speed on 16 threads.

### Adding a source

Implement `Source` (or `SearchableSource`, which gets a search page for free) in a new module and add it
to `createController` in `desktop/.../Main.kt` and to `android/.../CatcastApp.kt`. `resolve()` answers with the stream in one of three shapes: one
file, separate video and audio, or an HLS playlist.

## Tests

```
./gradlew test                                            # offline
./gradlew test -Plive=true                                # also against the real YouTube, SoundCloud and Stremio services
./gradlew test --max-workers=1 -Pcast=<ip> -Pclips=<dir>  # also on a real, idle Chromecast (muted)
```

With `-Plive=true` the desktop tests also draw the window into `desktop/build/snapshots`.

## Not yet

- Conversion on Android
- Navidrome and other sources; playlists and channels from YouTube
- Choosing between sound tracks
- YouTube live streams
- Subtitles for local files, and those inside a video file

## License

GPL-3.0-or-later, as NewPipeExtractor requires. Not affiliated with Google, YouTube, SoundCloud, NewPipe or Stremio.
