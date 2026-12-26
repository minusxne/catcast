<p align="center"><img src="assets/catcast.svg" width="140" alt="A grumpy blue cat on a pastel blue ball"></p>

# catcast

Cast to a Chromecast and control it, without Google Home. Native apps for Linux and Android.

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

For Stremio: Settings, Player, *Play in external player*, then *Allow Choosing*, and choose catcast when Android
asks. The phone can't convert video, so pick streams with H.264 (x264) and AAC sound, up to 1080p.

To build it, put the Android SDK's path in `local.properties` (`sdk.dir=...`) or `ANDROID_HOME`, then
`./gradlew :android:assembleRelease`. It is signed with `~/.android/debug.keystore`; an update only installs
over a build signed with the same key.

## Linux

```
./install.sh            # build and install for the current user, no root
./install.sh uninstall
```

Building needs a full JDK 17 or newer (with `javac` and `jpackage`); the installed app carries its own
runtime. `./gradlew :desktop:packageDeb` makes a .deb instead.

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

## Licence

GPL-3.0-or-later, as NewPipeExtractor requires. Not affiliated with Google.
