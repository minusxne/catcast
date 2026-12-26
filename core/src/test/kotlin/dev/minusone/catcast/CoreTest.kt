package dev.minusone.catcast

import dev.minusone.catcast.cast.CastMessage
import dev.minusone.catcast.media.DashManifest
import dev.minusone.catcast.media.FfmpegConverter
import dev.minusone.catcast.media.VttResource
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.Playable
import dev.minusone.catcast.media.Quality
import dev.minusone.catcast.media.WebLinks
import dev.minusone.catcast.server.ByteRange
import dev.minusone.catcast.server.FileResource
import dev.minusone.catcast.server.HttpResource
import dev.minusone.catcast.server.MediaServer
import dev.minusone.catcast.server.TextResource
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.net.InetAddress
import javax.xml.parsers.DocumentBuilderFactory

class CoreTest {
    private val http = OkHttpClient()
    private val server = MediaServer(InetAddress.getLoopbackAddress())
    private val bytes = ByteArray(200_000) { (it * 31).toByte() }
    private val file = File.createTempFile("catcast", ".mp4").apply { writeBytes(bytes); deleteOnExit() }

    @After fun tearDown() { server.close(); file.delete() }

    private fun get(url: String, range: String? = null, method: String = "GET") = http.newCall(
        Request.Builder().url(url).method(method, null).apply { range?.let { header("Range", it) } }.build(),
    ).execute()

    @Test fun `cast message survives encoding, including payloads over 127 bytes`() {
        val m = CastMessage("sender-0", "receiver-0", "urn:x", "{\"t\":\"${"pisică ".repeat(100)}\"}")
        assertEquals(m, CastMessage.decode(m.encode()))
        assertThrows(IllegalArgumentException::class.java) { CastMessage.decode(m.encode().copyOf(200)) }
    }

    @Test fun `byte ranges parse`() {
        assertEquals(ByteRange(5, 9), ByteRange.parse("bytes=5-9"))
        assertEquals(ByteRange(5), ByteRange.parse("bytes=5-"))
        assertEquals(ByteRange(-500), ByteRange.parse("bytes=-500"))
        listOf(null, "", "bytes=-", "bytes=a-b", "items=1-2").forEach { assertNull(ByteRange.parse(it)) }
    }

    @Test fun `server serves whole files, ranges and errors`() {
        val url = server.publish(FileResource(file, "video/mp4"))
        get(url).use {
            assertEquals(200, it.code)
            assertEquals("*", it.header("Access-Control-Allow-Origin"))
            assertArrayEquals(bytes, it.body.bytes())
        }
        get(url, "bytes=1000-1999").use {
            assertEquals(206, it.code)
            assertEquals("bytes 1000-1999/200000", it.header("Content-Range"))
            assertArrayEquals(bytes.copyOfRange(1000, 2000), it.body.bytes())
        }
        get(url, "bytes=199990-").use { assertEquals(10, it.body.bytes().size) }
        get(url, "bytes=-10").use { assertArrayEquals(bytes.copyOfRange(199_990, 200_000), it.body.bytes()) }
        get(url, "bytes=200000-").use { assertEquals(416, it.code) }
        get(url, method = "HEAD").use { assertEquals("200000", it.header("Content-Length")) }
        get(url.dropLast(1)).use { assertEquals(404, it.code) }
        server.clear()
        get(url).use { assertEquals(404, it.code) }
    }

    @Test fun `server relays web streams with their ranges`() {
        val origin = server.publish(FileResource(file, "video/mp4"))
        val relay = server.publish(HttpResource(http, origin, "video/mp4"))
        get(relay, "bytes=70000-150000").use {
            assertEquals("bytes 70000-150000/200000", it.header("Content-Range"))
            assertArrayEquals(bytes.copyOfRange(70_000, 150_001), it.body.bytes())
        }
        val broken = server.publish(HttpResource(http, "$origin-gone", "video/mp4"))
        get(broken).use { assertEquals(502, it.code) }
        assertNotNull(server.lastError)
    }

    @Test fun `dash manifest is well formed and points at both tracks`() {
        fun track(codec: String, mime: String, h: Int) =
            Playable.Track(TextResource("", mime), codec, 1000, 0L..740L, 741L..2000L, h * 16 / 9, h)
        val split = Playable.Split(
            track("avc1.4D401F", "video/mp4", 720),
            track("mp4a.40.2", "audio/mp4", 0), 212.5,
        )
        val xml = DashManifest.build(split) { "http://host/${it.codecs}" }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        assertEquals("PT212.500S", doc.documentElement.getAttribute("mediaPresentationDuration"))
        assertEquals(2, doc.getElementsByTagName("Representation").length)
        assertEquals("http://host/mp4a.40.2", doc.getElementsByTagName("BaseURL").item(1).textContent)
    }

    @Test fun `local files are recognised by type`() {
        val entry = LocalFiles().entry(file)!!
        assertEquals(MediaKind.VIDEO, entry.kind)
        assertEquals("audio/flac", LocalFiles.mimeOf("a.b.FLAC"))
        assertNull(LocalFiles.mimeOf("notes.txt"))
    }

    @Test fun `links are media only when the server says so`() = runBlocking {
        val links = WebLinks(http)
        val entry = links.open(server.publish(FileResource(file, "video/mp4")))!!
        assertEquals(MediaKind.VIDEO, entry.kind)
        val playable = links.resolve(entry, Quality.P720) as Playable.Single
        playable.resource.open(ByteRange(10, 19)).use { assertArrayEquals(bytes.copyOfRange(10, 20), it.stream.readBytes()) }
        assertNull(links.open(server.publish(TextResource("<html>", "text/html"))))
        assertNull(links.open("not a link"))
    }

    private fun plan(streams: String, format: String = "matroska,webm", quality: Quality = Quality.P1080, bitrate: Long = 5_000_000) =
        FfmpegConverter.plan(
            Json.parseToJsonElement("""{"streams":[$streams],"format":{"format_name":"$format","duration":"60.5","bit_rate":"$bitrate"}}""") as JsonObject, quality,
        )
    private val h264 = """{"index":0,"codec_type":"video","codec_name":"h264","pix_fmt":"yuv420p","level":40,"height":1080,"avg_frame_rate":"24000/1001"}"""
    private val hevc = """{"index":0,"codec_type":"video","codec_name":"hevc","pix_fmt":"yuv420p10le","height":2160,"avg_frame_rate":"24/1","color_transfer":"smpte2084"}"""
    private val aac = """{"index":1,"codec_type":"audio","codec_name":"aac","channels":2}"""
    private val ac3 = """{"index":2,"codec_type":"audio","codec_name":"ac3","channels":6,"disposition":{"default":1}}"""

    @Test fun `only what the Chromecast can't play is converted`() {
        assertNull(plan("$h264,$aac"))
        assertNull(plan(aac, "mp3"))
        plan("$h264,$ac3")!!.let { assertEquals(true, it.copyVideo); assertEquals(false, it.copyAudio) }
        plan("$hevc,$aac")!!.let { assertEquals(false, it.copyVideo); assertEquals(true, it.copyAudio); assertEquals(true, it.hdr); assertEquals(1080, it.height) }
        // the default sound track isn't the first
        assertEquals(2, plan("$h264,$aac,$ac3")!!.audio)
        assertEquals(true, plan("$h264,$aac", "avi")!!.copyVideo)
        assertEquals(720, plan("$h264,$aac", quality = Quality.P720)!!.height)
        assertEquals(720, plan("${h264.replace("24000/1001", "60/1")},$aac")!!.height)
        assertEquals(false, plan("$h264,$aac", bitrate = 30_000_000)!!.copyVideo)
        assertNull(plan("$h264,$aac", quality = Quality.AUDIO)!!.video)
    }

    @Test fun `subtitles become WebVTT and can be moved`() {
        val srt = "1\r\n00:00:01,500 --> 00:00:03,000\r\n{\\an8}<font color=\"red\">Bună</font>\r\n\r\n2\r\n01:00:10,000 --> 01:00:12,250\r\nA doua\r\n<i>linie</i>\r\n"
        assertEquals("WEBVTT\n\n00:00:01.500 --> 00:00:03.000\nBună\n\n01:00:10.000 --> 01:00:12.250\nA doua\n<i>linie</i>\n\n", VttResource.toVtt(srt, 0.0))
        assertEquals("WEBVTT\n\n00:00:09.000 --> 00:00:11.250\nA doua\n<i>linie</i>\n\n", VttResource.toVtt(srt, 3601.0))
        assertEquals("şi", VttResource.decode("şi".toByteArray(charset("windows-1250"))))
    }

    @Test fun `settings persist`() {
        val f = File(file.path + ".settings").apply { deleteOnExit() }
        Settings(f).apply { lastHost = "10.0.0.2"; quality = Quality.P480 }
        assertEquals("10.0.0.2", Settings(f).lastHost)
        assertEquals(Quality.P480, Settings(f).quality)
    }
}
