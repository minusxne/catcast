package dev.minusone.catcast.newpipe

import dev.minusone.catcast.CastController
import dev.minusone.catcast.Settings
import dev.minusone.catcast.cast.CastDevice
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.Playable
import dev.minusone.catcast.media.Quality
import dev.minusone.catcast.server.ByteRange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Against the real YouTube (-Plive=true) and a real, idle Chromecast (-Pcast=<ip>). Plays muted. */
class LiveTest {
    private val http = OkHttpClient()

    @Test fun `every category finds something playable`() = runBlocking {
        assumeTrue(System.getProperty("live") == "true")
        val source = NewPipeSource(http)
        for (category in source.categories) {
            val page = source.search("daft punk around the world", category)
            // SoundCloud mixes in tracks only subscribers can play
            val (entry, playable) = page.entries.take(8).firstNotNullOf { e ->
                runCatching { e to source.resolve(e, Quality.P720) }.onFailure { println("  skipped ${e.title}: ${it.message}") }.getOrNull()
            }
            println("$category: ${page.entries.size} results, more=${page.next != null}, first: $entry")
            when (playable) {
                is Playable.Single -> playable.resource.open(null).use { println("  ${playable.resource.mime}, ${it.total} bytes") }
                is Playable.Hls -> println("  HLS, fragmented MP4: ${playable.fragmentedMp4}")
                is Playable.Split -> println("  ${playable.videos.map { it.height }} + ${playable.audio.codecs}")
            }
            assertTrue(source.search("daft punk", category, page.next).entries.isNotEmpty())
        }
    }

    @Test fun `streams can be read to the end every time`() = runBlocking {
        assumeTrue(System.getProperty("live") == "true")
        val source = NewPipeSource(http)
        val entry = MediaEntry(source.id, "https://www.youtube.com/watch?v=Jb6gcoR266U", "Song", kind = MediaKind.AUDIO)
        List(24) {
            async(Dispatchers.IO.limitedParallelism(3)) {
                val resource = (source.resolve(entry, Quality.P720) as Playable.Single).resource
                val size = resource.open(ByteRange(0, 0)).use { it.total }
                resource.open(ByteRange(size - 10)).use { assertTrue(it.stream.readBytes().size == 10) }
            }
        }.awaitAll()
        Unit
    }

    @Test fun `casts video and audio`() = runBlocking {
        val host = System.getProperty("cast")
        assumeNotNull(host)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val source = NewPipeSource(http)
        val c = CastController(listOf(source), Settings(File.createTempFile("catcast", ".settings")), http, scope)
        val t0 = System.nanoTime()
        fun log(s: String) = println("%6.1fs  %s".format((System.nanoTime() - t0) / 1e9, s))
        c.connect(CastDevice.probe(host, http)!!).join()
        val before = c.status.first { it.connected }
        log("connected: $before")
        assumeTrue("Chromecast is in use", before.appId == null)
        try {
            c.setVolume(0.0).join()
            suspend fun playsPast(seconds: Double) = withTimeout(60_000) {
                while ((c.status.value.media?.takeIf { it.state == PlayerState.PLAYING }?.positionNow() ?: 0.0) < seconds) {
                    c.error.value?.let { error(it) }
                    delay(250)
                }
                log("playing: ${c.status.value.media}")
            }
            c.play(source.search("big buck bunny", "YouTube").entries.take(1))
            playsPast(8.0)
            c.togglePlay().join(); delay(800)
            assertTrue(c.status.value.media?.state == PlayerState.PAUSED)
            c.togglePlay().join()
            c.seek(120.0).join(); log("sought")
            playsPast(124.0)
            c.play(listOf(MediaEntry(source.id, "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "Song", kind = MediaKind.AUDIO)))
            delay(3000)
            playsPast(3.0)
            val track = source.search("lofi", "SoundCloud").entries.first { runCatching { source.resolve(it, Quality.AUDIO) }.isSuccess }
            c.play(listOf(track))
            delay(3000)
            playsPast(3.0)
        } finally {
            c.stop().join()
            c.setVolume(before.volume).join()
            log("left as: ${c.status.value}")
            c.close(); scope.cancel()
        }
    }
}
