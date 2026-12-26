package dev.minusone.catcast.stremio

import dev.minusone.catcast.CastController
import dev.minusone.catcast.Settings
import dev.minusone.catcast.cast.CastDevice
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.media.FfmpegConverter
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.Source
import dev.minusone.catcast.server.ByteRange
import dev.minusone.catcast.server.Resource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

class StremioTest {
    private val source = StremioSource(OkHttpClient())
    private fun playlist(address: String) = File.createTempFile("playlist", ".m3u8").apply { deleteOnExit(); writeText("#EXTM3U\n\n#EXTINF:0\n$address\n") }

    /**
     * Muted, on an idle Chromecast: -Pcast=<ip> -Pstream=<address as Stremio would hand it over>.
     * The film should be at least a minute long.
     */
    @Test fun `casts a stream, seeks, pauses and shows subtitles`() = runBlocking {
        val host = System.getProperty("cast")
        val stream = System.getProperty("stream")
        assumeNotNull(host, stream)
        val http = OkHttpClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = Settings(File.createTempFile("catcast", ".settings")).apply { subtitles = "ro" }
        val fetched = CopyOnWriteArrayList<String>()
        val watched = object : Source by source {
            override suspend fun subtitles(entry: MediaEntry) = source.subtitles(entry).map { s ->
                s.copy(resource = object : Resource by s.resource {
                    override fun open(range: ByteRange?) = s.resource.open(range).also { fetched += s.label }
                })
            }
        }
        val c = CastController(listOf(watched), settings, http, scope, FfmpegConverter.find())
        val t0 = System.nanoTime()
        fun log(s: String) = println("%6.1fs  %s".format((System.nanoTime() - t0) / 1e9, s))
        fun media() = c.status.value.media
        suspend fun playsPast(seconds: Double) = withTimeout(90_000) {
            while (c.loading.value || media()?.state != PlayerState.PLAYING || media()!!.positionNow() < seconds) {
                c.error.value?.let { error(it) }
                delay(200)
            }
            log("${media()!!.height}p at ${media()!!.positionNow()} of ${media()!!.duration}, subtitles ${c.subtitle.value} of ${c.subtitles.value.size}")
        }
        c.connect(CastDevice.probe(host, http)!!).join()
        val before = c.status.first { it.connected }
        assumeTrue("Chromecast is in use", before.appId == null)
        try {
            c.setVolume(0.0).join()
            c.playLink(playlist(stream).path)
            log("playing ${c.queue.value.current}")
            playsPast(4.0)
            c.togglePlay().join()
            delay(12_000)
            val paused = media()!!.positionNow()
            c.togglePlay().join()
            playsPast(paused + 3)
            c.seek(35.0)!!.join()
            playsPast(38.0)
            assertTrue(media()!!.positionNow() < 50)
            log("subtitles the TV fetched: $fetched")
            assertTrue(c.subtitle.value == null || fetched.isNotEmpty())
            val other = c.subtitles.value.indexOfFirst { it.language == "fr" }
            c.setSubtitle(other).join()
            playsPast(40.0)
            log("after switching: $fetched, error: ${c.error.value}")
            assertTrue(other < 0 || "French" in fetched)
        } finally {
            c.stop().join()
            c.setVolume(before.volume).join()
            c.close(); scope.cancel()
        }
    }

    @Test fun `file names say what they are`() {
        fun p(s: String) = ReleaseName.parse(s)
        assertEquals(ReleaseName("Night of the Living Dead", 1968), p("Night.of.the.Living.Dead.1968.1080p.BluRay.x264-GRP.mkv"))
        assertEquals(ReleaseName("The Show", null, 2, 5), p("The.Show.S02E05.The.One.1080p.WEB-DL.DDP5.1.H.264.mkv"))
        assertEquals(ReleaseName("The Show", 2019, 1, 10), p("The Show (2019) - S01E10 - Name.mp4"))
        assertEquals(ReleaseName("The Show", null, 1, 3), p("[Group] The Show 1x03.avi"))
        assertEquals(ReleaseName("1917", 2019), p("1917.2019.2160p.UHD.HDR.mkv"))
        assertEquals(ReleaseName("2001 A Space Odyssey", 1968), p("2001.A.Space.Odyssey.1968.mkv"))
        assertEquals(ReleaseName("Sintel"), p("Sintel.mp4"))
        assertEquals(ReleaseName("Some Film"), p("Some_Film_1080p_WEBRip.mkv"))
    }

    @Test fun `language codes`() {
        assertEquals("ro", StremioSource.language("ron")?.toLanguageTag())
        assertEquals("ro", StremioSource.language("rum")?.toLanguageTag())
        assertEquals("pt-BR", StremioSource.language("pob")?.toLanguageTag())
        assertEquals("en", StremioSource.language("en")?.toLanguageTag())
        assertNull(StremioSource.language("xq"))
    }

    @Test fun `corrects the scheme Stremio for Android gives its own server`() = runBlocking {
        val hash = "0".repeat(40)
        assertEquals("http://127.0.0.1:11470/$hash/0", source.identify("https://127.0.0.1:11470/$hash/0").uri)
    }

    @Test fun `leaves other links alone`() = runBlocking {
        assertNull(source.open("https://www.youtube.com/watch?v=x"))
        assertNull(source.open("/tmp/film.mp4"))
    }

    @Test fun `names a stream and finds its poster and subtitles`() = runBlocking {
        assumeTrue(System.getProperty("live") == "true")
        val entry = source.open(playlist("https://example.org/dl/abc/Night.of.the.Living.Dead.1968.1080p.BluRay.x264.mkv").path)!!
        println(entry)
        assertEquals("Night of the Living Dead", entry.title)
        assertEquals("1968", entry.subtitle)
        assertTrue(entry.thumbnail!!.startsWith("https://"))
        val subtitles = source.subtitles(entry)
        println(subtitles.map { it.label })
        val ro = subtitles.first { it.language == "ro" }
        assertTrue(ro.resource.open(null).use { String(it.stream.readBytes()) }.contains("-->"))
    }
}
