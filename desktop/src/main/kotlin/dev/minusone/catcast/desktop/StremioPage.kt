package dev.minusone.catcast.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.minusone.catcast.Settings
import dev.minusone.catcast.media.Source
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
fun StremioPage(state: AppState, source: Source) {
    val scope = rememberCoroutineScope()
    var linked by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { linked = PlaylistHandler.isCatcast() }
    val received = state.received.filter { it.sourceId == source.id }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Stremio on your TV", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Pick a stream in the Stremio app and it plays on the Chromecast instead of this screen.",
                Modifier.padding(top = 4.dp, bottom = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
        }
        item {
            Step(1, "Let catcast open playlists", "Stremio hands streams over as playlist files.") {
                Switch(linked == true, enabled = linked != null, onCheckedChange = { on ->
                    linked = on
                    scope.launch { PlaylistHandler.set(on, state.controller.settings); linked = PlaylistHandler.isCatcast() }
                })
            }
        }
        item { Step(2, "Tell Stremio to use it", "In Stremio: Settings, Player, Play in external player, then M3U Playlist.") }
        item { Step(3, "Pick a stream", "If you're asked which app to use, choose catcast. Keep Stremio open while you watch: torrents come through it.") }
        if (received.isNotEmpty()) {
            item { Text("From Stremio", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium) }
            items(received, { it.uri }) { entry -> EntryRow(state, entry, onPlay = { state.controller.play(listOf(entry)) }) }
        }
    }
}

@Composable
private fun Step(number: Int, title: String, detail: String, control: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape), Alignment.Center) {
            Text("$number", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        control()
    }
}
