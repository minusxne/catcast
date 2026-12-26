package dev.minusone.catcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.media.MediaKind

/** One line above the navigation while something is on the TV; tap it for all the controls. */
@Composable
fun MiniPlayer(state: AppState) {
    val status by state.controller.status.collectAsState()
    val loading by state.controller.loading.collectAsState()
    val media = status.media?.takeIf { it.state != PlayerState.IDLE }
    var open by remember { mutableStateOf(false) }
    if (!loading && status.appId == null) return
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).clickable { open = true }.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NowPlaying(state, status, media, loading, Modifier.weight(1f))
        PlayPause(state, media, loading)
    }
    if (open) PlayerSheet(state) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerSheet(state: AppState, onClose: () -> Unit) {
    val c = state.controller
    val status by c.status.collectAsState()
    val loading by c.loading.collectAsState()
    val queue by c.queue.collectAsState()
    val media = status.media?.takeIf { it.state != PlayerState.IDLE }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        LazyColumn(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                val entry = queue.current
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val kind = entry?.kind ?: MediaKind.VIDEO
                    Thumbnail(if (loading) entry?.thumbnail else media?.image, kind, 180.dp, wide = kind == MediaKind.VIDEO)
                    Text(
                        (if (loading) entry?.title else media?.title ?: status.appName) ?: "Nothing playing",
                        Modifier.padding(top = 16.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center, maxLines = 3,
                    )
                    Text(playingDetail(media, loading), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
            }
            item { SeekBar(media) { c.seek(it) } }
            item { Box(Modifier.fillMaxWidth(), Alignment.Center) { Transport(state, status, media, loading) } }
            item { Volume(state, status, Modifier.fillMaxWidth(), wide = true) }
            item { Row(Modifier.fillMaxWidth(), Arrangement.Center) { Options(state, withQueue = false) } }
            if (queue.entries.size > 1) {
                item { Text("Queue", style = MaterialTheme.typography.titleMedium) }
                itemsIndexed(queue.entries) { i, entry -> EntryRow(state, entry, compact = true, playing = i == queue.index, onPlay = { c.jump(i) }) }
            }
        }
    }
}
