<p align="center"><img src="assets/catcast.svg" width="140" alt="A grumpy blue cat on a pastel blue ball"></p>

# catcast

Cast to a Chromecast and control it, without Google Home. A native Linux app; Android is next.

- **NewPipe**: search and cast YouTube, YouTube Music and SoundCloud with
  [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor). No account, no ads.
- **Files**: videos, music and pictures from this computer, played one after another.
- **Link**: a YouTube or SoundCloud page, or the address of a media file.
- **Remote control**: play, pause, seek, volume, stop. Also works on what a phone or another app started.

## Install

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
| `desktop` | The Compose window. |

YouTube serves video and audio as separate files, on addresses that only work from the network address
that asked for them. So catcast relays both and gives the Chromecast a DASH manifest that joins them.
It sticks to H.264 and AAC, up to 1080p30 or 720p60, which every Chromecast since the first (2013) plays.
Only the quality you pick is offered; the player shows the resolution the TV is really getting.

### Adding a source

Implement `Source` (or `SearchableSource`, which gets a search page for free) in a new module and add it
to `createController` in `desktop/.../Main.kt`. `resolve()` answers with the stream in one of three shapes: one
file, separate video and audio, or an HLS playlist.

## Tests

```
./gradlew test                                            # offline
./gradlew test -Plive=true                                # also against the real YouTube and SoundCloud
./gradlew test --max-workers=1 -Pcast=<ip> -Pclips=<dir>  # also on a real, idle Chromecast (muted)
```

With `-Plive=true` the desktop tests also draw the window into `desktop/build/snapshots`.

## Not yet

- Android app
- Stremio, Navidrome and other sources; playlists and channels from YouTube
- Live streams
- Converting files the Chromecast can't play (HEVC, AC-3 sound and so on)
- Subtitles

## Licence

GPL-3.0-or-later, as NewPipeExtractor requires. Not affiliated with Google.
