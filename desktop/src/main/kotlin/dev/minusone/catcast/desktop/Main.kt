package dev.minusone.catcast.desktop

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.minusone.catcast.CastController
import dev.minusone.catcast.Settings
import dev.minusone.catcast.media.FfmpegConverter
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.WebLinks
import dev.minusone.catcast.newpipe.NewPipeSource
import dev.minusone.catcast.stremio.StremioSource
import dev.minusone.catcast.ui.App
import dev.minusone.catcast.ui.AppState
import dev.minusone.catcast.ui.isLink
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.awt.Dimension
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

/** Every source the app knows. New ones are added here. */
fun createController(scope: CoroutineScope, settings: File): CastController {
    val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    // Order matters for pasted links: WebLinks accepts any URL, so it goes last.
    return CastController(
        listOf(NewPipeSource(http), StremioSource(http), LocalFiles(), WebLinks(http)), Settings(settings), http, scope, FfmpegConverter.find(),
    )
}

private fun settingsFile(): File {
    val config = System.getenv("XDG_CONFIG_HOME")?.takeIf { it.startsWith("/") } ?: "${System.getProperty("user.home")}/.config"
    return File(config, "catcast/settings.properties")
}

fun loadLogo(): Painter = object {}.javaClass.getResourceAsStream("/catcast.svg")!!.use {
    @Suppress("DEPRECATION") androidx.compose.ui.res.loadSvgPainter(it, Density(1f))
}

fun main(args: Array<String>) {
    val given = args.map(Instance::absolute)
    if (Instance.handOver(given)) return

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val controller = createController(scope, settingsFile())
    controller.start()
    val state = AppState(controller)
    state.receive(given, scope)
    Instance.listen { more -> scope.launch(Dispatchers.Main) { state.receive(more, scope) } }

    application {
        val logo = remember { loadLogo() }
        Window(
            onCloseRequest = ::exitApplication,
            title = "catcast",
            icon = logo,
            state = rememberWindowState(size = DpSize(1080.dp, 720.dp)),
        ) {
            window.minimumSize = Dimension(420, 480)
            App(state, logo, Modifier.fileDrop { state.addFiles(it) }, onPickFiles = { state.addFiles(chooseFiles(window)) }) { StremioSetup(controller.settings) }
            DisposableEffect(Unit) { onDispose { controller.close() } }
        }
    }
}

/** Links and playlists start playing as soon as there is a Chromecast; other files are listed. */
private fun AppState.receive(args: List<String>, scope: CoroutineScope) {
    val (play, list) = args.partition { it.isLink() || it.substringAfterLast('.').lowercase() in setOf("m3u", "m3u8") }
    addFiles(list.map { if (it.startsWith("file:")) File(URI(it)) else File(it) })
    play.firstOrNull()?.let { receive(scope) { playLink(it) } }
}

@JvmName("addDiskFiles")
private fun AppState.addFiles(picked: List<File>) =
    addFiles(controller.sources.filterIsInstance<LocalFiles>().first().entries(picked))

private fun chooseFiles(owner: Frame): List<File> {
    val dialog = FileDialog(owner, "Choose media to cast", FileDialog.LOAD).apply {
        isMultipleMode = true
        setFilenameFilter { _, name -> LocalFiles.mimeOf(name) != null }
        isVisible = true
    }
    return dialog.files.toList()
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.fileDrop(onFiles: (List<File>) -> Unit): Modifier {
    val target = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val files = (event.dragData() as? DragData.FilesList)?.readFiles() ?: return false
                onFiles(files.map { File(URI(it)) })
                return true
            }
        }
    }
    return dragAndDropTarget({ it.dragData() is DragData.FilesList }, target)
}
