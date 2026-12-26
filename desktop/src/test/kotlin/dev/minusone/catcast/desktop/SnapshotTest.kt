package dev.minusone.catcast.desktop

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import dev.minusone.catcast.media.SearchableSource
import dev.minusone.catcast.ui.App
import dev.minusone.catcast.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Draws the real window without a display into desktop/build/snapshots (needs -Plive=true; add -Pcast=<ip> for the player). */
@OptIn(ExperimentalComposeUiApi::class)
class SnapshotTest {
    private val out = File("build/snapshots").apply { mkdirs() }

    private fun ImageComposeScene.save(name: String) =
        File(out, "$name.png").writeBytes(render(System.nanoTime()).encodeToData(EncodedImageFormat.PNG)!!.bytes)

    private fun ImageComposeScene.click(x: Float, y: Float) {
        sendPointerEvent(PointerEventType.Move, Offset(x, y))
        sendPointerEvent(PointerEventType.Press, Offset(x, y))
        sendPointerEvent(PointerEventType.Release, Offset(x, y))
    }

    @Test fun window() {
        assumeTrue(System.getProperty("live") == "true")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val settings = File.createTempFile("catcast", ".settings").apply { deleteOnExit() }
        val host = System.getProperty("cast")
        if (host != null) settings.writeText("lastHost=$host")
        val state = AppState(createController(scope, settings))
        val logo = loadLogo()
        // On the UI thread, as in the real app: the state isn't meant for concurrent access.
        runBlocking(Dispatchers.Swing) {
            val mark = ImageComposeScene(512, 512, Density(1f)) { androidx.compose.foundation.Image(logo, null) }
            mark.save("logo"); mark.close()
        }
        val scene = ImageComposeScene(1080, 720, Density(1f), Dispatchers.Swing) { App(state, logo, onPickFiles = {}) { StremioSetup(state.controller.settings) } }
        fun step(ms: Long, name: String? = null, act: ImageComposeScene.() -> Unit = {}) {
            runBlocking(Dispatchers.Swing) { scene.act() }
            val end = System.currentTimeMillis() + ms
            while (System.currentTimeMillis() < end) {
                runBlocking { withContext(Dispatchers.Swing) { scene.render(System.nanoTime()) } }
                Thread.sleep(40)
            }
            if (name != null) runBlocking(Dispatchers.Swing) { scene.save(name) }
        }
        try {
            step(800, "1-start")
            state.controller.start()
            val source = state.controller.sources.first() as SearchableSource
            state.search(source).query = "blender open movie"
            runBlocking { state.search(source).run() }
            step(4000, "2-results")
            assertTrue(state.search(source).results!!.isNotEmpty())
            state.showQueue = true
            if (host != null && state.controller.status.value.connected && state.controller.status.value.appId == null) {
                val volume = state.controller.status.value.volume
                state.controller.setVolume(0.0)
                step(500) { click(420f, 170f) }       // first result
                step(1500, "3-loading")
                step(32_000, "4-playing")
                println("after click: ${state.controller.status.value.media} error=${state.controller.error.value}")
                runBlocking { state.controller.stop().join(); state.controller.setVolume(volume).join() }
            } else println("player skipped: ${state.controller.status.value} ${state.controller.error.value}")
            state.showQueue = false
            listOf("stremio", "files", "links").forEach { id -> state.page = state.controller.sources.first { it.id == id }; step(900, "page-$id") }
            state.page = state.controller.sources.first()
            val narrow = ImageComposeScene(636, 900, Density(1f), Dispatchers.Swing) { App(state, logo, onPickFiles = {}) { StremioSetup(state.controller.settings) } }
            repeat(40) { runBlocking(Dispatchers.Swing) { narrow.render(System.nanoTime()) }; Thread.sleep(40) }
            runBlocking(Dispatchers.Swing) { narrow.save("7-narrow") }
            val phone = ImageComposeScene(411, 860, Density(1f), Dispatchers.Swing) { App(state, logo, onPickFiles = {}) { StremioSetup(state.controller.settings) } }
            repeat(40) { runBlocking(Dispatchers.Swing) { phone.render(System.nanoTime()) }; Thread.sleep(40) }
            runBlocking(Dispatchers.Swing) { phone.save("8-phone") }
        } finally {
            state.controller.close(); scope.cancel()
        }
    }
}
