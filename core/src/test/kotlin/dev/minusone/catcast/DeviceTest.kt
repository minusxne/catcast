package dev.minusone.catcast

import dev.minusone.catcast.cast.CastClient
import dev.minusone.catcast.cast.CastDevice
import dev.minusone.catcast.cast.LoadRequest
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.server.FileResource
import dev.minusone.catcast.server.MediaServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Against a real, idle Chromecast: -Pcast=<ip> -Pclips=<dir>, the directory holding a few short
 * media files. Muted. Covers discovery, taking over another sender's playback, and the queue.
 */
class DeviceTest {
    @Test fun `finds, takes over and plays through a queue of files`() = runBlocking {
        val host = System.getProperty("cast")
        val clips = System.getProperty("clips")
        assumeNotNull(host, clips)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val files = LocalFiles()
        val c = CastController(listOf(files), Settings(File.createTempFile("catcast", ".settings")), OkHttpClient(), scope)
        val t0 = System.nanoTime()
        fun log(s: String) = println("%6.1fs  %s".format((System.nanoTime() - t0) / 1e9, s))

        c.start()
        val device = withTimeout(20_000) { c.devices.first { list -> list.any { it.host == host } } }.first { it.host == host }
        log("discovered $device")

        val entries = files.entries(listOf(File(clips)))
        // Someone else's phone
        val other = CastClient(device, scope).apply { open() }
        assumeTrue("Chromecast is in use", other.status.value.appId == null)
        val volume = other.status.value.volume
        val server = MediaServer(other.localAddress)
        try {
            other.setVolume(0.0)
            val first = entries.first { it.kind == MediaKind.VIDEO }
            other.load(LoadRequest(server.publish(FileResource(File(first.uri), "video/mp4")), "video/mp4", MediaKind.VIDEO, "From a phone"))
            c.connect(device).join()
            withTimeout(20_000) { c.status.first { it.media?.state == PlayerState.PLAYING } }
            assertEquals("From a phone", c.status.value.media?.title)
            c.togglePlay().join()
            withTimeout(5_000) { other.status.first { it.media?.state == PlayerState.PAUSED } }
            log("took over and paused: ${c.status.value.media?.title}")
            other.close()

            log("queue: ${entries.map { File(it.uri).name }}")
            c.play(entries)
            entries.forEachIndexed { i, e ->
                withTimeout(40_000) {
                    c.status.first { s ->
                        c.error.value?.let { error("${File(e.uri).name}: $it") }
                        c.queue.value.index == i && !c.loading.value && s.media?.title == e.title &&
                            (s.media?.state == PlayerState.PLAYING || e.kind == MediaKind.IMAGE)
                    }
                }
                log("on TV: ${File(e.uri).name} ${c.status.value.media?.state} duration=${c.status.value.media?.duration}")
            }
        } finally {
            c.stop().join()
            c.setVolume(volume).join()
            log("left as ${c.status.value}")
            c.close(); server.close(); scope.cancel()
        }
    }
}
