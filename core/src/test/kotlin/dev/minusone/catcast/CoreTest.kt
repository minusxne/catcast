package dev.minusone.catcast

import dev.minusone.catcast.cast.CastMessage
import dev.minusone.catcast.media.DashManifest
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
            listOf(track("avc1.4D401F", "video/mp4", 720), track("avc1.4D401E", "video/mp4", 480)),
            track("mp4a.40.2", "audio/mp4", 0), 212.5,
        )
        val xml = DashManifest.build(split) { "http://host/${it.codecs}" }
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        assertEquals("PT212.500S", doc.documentElement.getAttribute("mediaPresentationDuration"))
        assertEquals(3, doc.getElementsByTagName("Representation").length)
        assertEquals("http://host/mp4a.40.2", doc.getElementsByTagName("BaseURL").item(2).textContent)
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

    @Test fun `settings persist`() {
        val f = File(file.path + ".settings").apply { deleteOnExit() }
        Settings(f).apply { lastHost = "10.0.0.2"; quality = Quality.P480 }
        assertEquals("10.0.0.2", Settings(f).lastHost)
        assertEquals(Quality.P480, Settings(f).quality)
    }
}
