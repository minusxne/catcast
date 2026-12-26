package dev.minusone.catcast.desktop

import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.minusone.catcast.Settings
import dev.minusone.catcast.ui.Step
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether playlists, and so the streams Stremio hands out, open in catcast. */
object PlaylistHandler {
    private const val APP = "catcast.desktop"
    private const val PREVIOUS = "previousPlaylistApp"
    private val TYPES = listOf("audio/x-mpegurl", "application/vnd.apple.mpegurl")

    suspend fun isCatcast(): Boolean = withContext(Dispatchers.IO) { TYPES.all { current(it) == APP } }

    /** Turning it off gives playlists back to the app that had them before. */
    suspend fun set(on: Boolean, settings: Settings) = withContext(Dispatchers.IO) {
        if (on) {
            current(TYPES[0])?.takeIf { it != APP }?.let { settings[PREVIOUS] = it }
            assign(APP)
        } else {
            assign(settings[PREVIOUS] ?: "vlc.desktop")
        }
    }

    // gio rather than xdg-mime: it is what sandboxed apps like Stremio end up asking, and xdg-mime
    // gets it wrong when variables of another desktop linger in the session.
    private fun assign(app: String) = TYPES.forEach { gio(it, app) }
    private fun current(type: String) = gio(type)?.lineSequence()?.firstOrNull()?.let { DESKTOP_FILE.find(it) }?.value

    private val DESKTOP_FILE = Regex("""[^\s:]+\.desktop$""")
    private fun gio(vararg arguments: String): String? = runCatching {
        val process = ProcessBuilder(listOf("gio", "mime") + arguments).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        process.inputStream.bufferedReader().readText().also { process.waitFor() }
    }.getOrNull()
}

@Composable
fun StremioSetup(settings: Settings) {
    val scope = rememberCoroutineScope()
    var linked by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { linked = PlaylistHandler.isCatcast() }
    Step(1, "Let catcast open playlists", "Stremio hands streams over as playlist files.") {
        Switch(linked == true, enabled = linked != null, onCheckedChange = { on ->
            linked = on
            scope.launch { PlaylistHandler.set(on, settings); linked = PlaylistHandler.isCatcast() }
        })
    }
    Step(2, "Tell Stremio to use it", "In Stremio: Settings, Player, Play in external player, then M3U Playlist.")
    Step(3, "Pick a stream", "If you're asked which app to use, choose catcast. Keep Stremio open while you watch: torrents come through it.")
}
