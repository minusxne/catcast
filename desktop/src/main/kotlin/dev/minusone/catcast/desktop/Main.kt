package dev.minusone.catcast.desktop

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import okhttp3.OkHttpClient
import java.awt.Dimension
import java.io.File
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
    Instance.listen { more -> scope.launch(Dispatchers.Swing) { state.receive(more, scope) } }

    application {
        val logo = remember { loadLogo() }
        Window(
            onCloseRequest = ::exitApplication,
            title = "catcast",
            icon = logo,
            state = rememberWindowState(size = DpSize(1080.dp, 720.dp)),
        ) {
            window.minimumSize = Dimension(760, 480)
            App(state, logo, pickFiles = { chooseFiles(window) })
            DisposableEffect(Unit) { onDispose { controller.close() } }
        }
    }
}
