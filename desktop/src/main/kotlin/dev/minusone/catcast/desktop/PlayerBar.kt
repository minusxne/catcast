package dev.minusone.catcast.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.minusone.catcast.cast.CastMedia
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.Quality
import kotlinx.coroutines.delay

@Composable
fun PlayerBar(state: AppState, compact: Boolean) {
    val c = state.controller
    val status by c.status.collectAsState()
    val queue by c.queue.collectAsState()
    val loading by c.loading.collectAsState()
    val quality by c.quality.collectAsState()
    val media = status.media?.takeIf { it.state != PlayerState.IDLE }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)) {
        // Narrow windows give the seek bar a line of its own.
        if (compact) Box(Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp)) { SeekBar(media) { c.seek(it) } }
        Row(
            Modifier.fillMaxWidth().height(if (compact) 72.dp else 88.dp).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            // While loading, show what was asked for; otherwise what the TV says, which may come from a phone.
            val entry = queue.current
            val title = if (loading) entry?.title else media?.title ?: status.appName
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Thumbnail(if (loading) entry?.thumbnail else media?.image, entry?.kind ?: MediaKind.VIDEO, 52.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(
                        title ?: "Nothing playing", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                        color = if (title == null) muted else MaterialTheme.colorScheme.onSurface,
                    )
                    val detail = when {
                        loading -> "Opening on the TV…"
                        media?.state == PlayerState.BUFFERING -> "Buffering…"
                        // What the TV really shows, which can be less than the quality asked for.
                    else -> listOfNotNull(media?.height?.let { "${it}p" }, media?.subtitle?.ifEmpty { null }).joinToString("  ·  ")
                    }
                    if (detail.isNotEmpty()) Text(
                        detail, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                        color = if (loading || media?.state == PlayerState.BUFFERING) CatYellow else muted,
                    )
                }
            }

            Column(if (compact) Modifier else Modifier.weight(1.5f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(c::previous, enabled = queue.hasPrevious) { Icon(Icons.Rounded.SkipPrevious, "Previous") }
                    FilledIconButton({ c.togglePlay() }, Modifier.size(42.dp), enabled = media != null && !loading) {
                        if (loading || media?.state == PlayerState.BUFFERING) CircularProgressIndicator(Modifier.size(20.dp), color = CatYellow, strokeWidth = 2.dp)
                        else if (media?.state == PlayerState.PLAYING) Icon(Icons.Rounded.Pause, "Pause")
                        else Icon(Icons.Rounded.PlayArrow, "Play")
                    }
                    IconButton(c::next, enabled = queue.hasNext) { Icon(Icons.Rounded.SkipNext, "Next") }
                    IconButton({ c.stop() }, enabled = status.appId != null || loading) { Icon(Icons.Rounded.Stop, "Stop and clear the TV") }
                }
                if (!compact) SeekBar(media) { c.seek(it) }
            }

            Row(if (compact) Modifier else Modifier.weight(1f), Arrangement.End, Alignment.CenterVertically) {
                QualityMenu(quality, c::setQuality)
                IconButton({ c.toggleMute() }, enabled = status.connected) {
                    Icon(if (status.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, if (status.muted) "Unmute" else "Mute")
                }
                var drag by remember { mutableStateOf<Float?>(null) }
                ThinSlider(
                    drag ?: status.volume.toFloat(), { drag = it }, { drag?.let { c.setVolume(it.toDouble()) }; drag = null },
                    Modifier.width(if (compact) 72.dp else 96.dp), enabled = status.connected,
                )
                IconButton({ state.showQueue = !state.showQueue }) {
                    Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", tint = if (state.showQueue) CatBlue else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }
}

@Composable
private fun SeekBar(media: CastMedia?, onSeek: (Double) -> Unit) {
    // The Chromecast reports its position only now and then; count along in between.
    var now by remember { mutableStateOf(0.0) }
    var drag by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(media) {
        while (true) {
            now = media?.positionNow() ?: 0.0
            if (media?.state != PlayerState.PLAYING) break
            delay(500)
        }
    }
    val duration = media?.duration
    val position = drag?.toDouble() ?: now
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Time(position, media != null)
        ThinSlider(
            position.toFloat(), { drag = it }, { drag?.let { onSeek(it.toDouble()); now = it.toDouble() }; drag = null },
            Modifier.weight(1f), enabled = duration != null, max = duration?.toFloat() ?: 1f,
        )
        Time(duration ?: 0.0, duration != null)
    }
}

@Composable
private fun Time(seconds: Double, known: Boolean) = Box(Modifier.width(56.dp), Alignment.Center) {
    if (known) Text(clock(seconds), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun QualityMenu(quality: Quality, onPick: (Quality) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton({ open = true }) { Text(quality.label, maxLines = 1) }
        DropdownMenu(open, { open = false }) {
            Quality.entries.forEach { q ->
                DropdownMenuItem(
                    text = { Text(q.label, color = if (q == quality) CatBlue else MaterialTheme.colorScheme.onSurface) },
                    onClick = { open = false; onPick(q) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThinSlider(value: Float, onChange: (Float) -> Unit, onDone: () -> Unit, modifier: Modifier, enabled: Boolean, max: Float = 1f) {
    val state = remember(max) { SliderState(value.coerceIn(0f, max), trackRange = 0f..max) }
    state.value = value.coerceIn(0f, max)
    val active = if (enabled) CatBlue else MaterialTheme.colorScheme.outline
    val rest = MaterialTheme.colorScheme.surfaceContainerHighest
    Slider(
        state, onChange, modifier.height(24.dp), enabled = enabled, onValueChangeFinished = onDone,
        // The thumb only takes up space: drawn with the track, the two always line up.
        thumb = { Spacer(Modifier.size(12.dp)) },
        track = {
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val end = Offset(size.width * it.value / max, center.y)
                drawLine(rest, Offset(0f, center.y), Offset(size.width, center.y), 4.dp.toPx(), StrokeCap.Round)
                drawLine(active, Offset(0f, center.y), end, 4.dp.toPx(), StrokeCap.Round)
                drawCircle(active, 6.dp.toPx(), end)
            }
        },
    )
}
