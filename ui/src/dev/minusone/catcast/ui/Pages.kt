package dev.minusone.catcast.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.SearchableSource
import kotlinx.coroutines.launch

fun Modifier.onEnter(action: () -> Unit) = onPreviewKeyEvent {
    val enter = it.key == Key.Enter || it.key == Key.NumPadEnter
    if (enter && it.type == KeyEventType.KeyDown) action()
    enter
}

fun String.isLink() = startsWith("http://") || startsWith("https://")

@Composable
fun SearchPage(state: AppState, source: SearchableSource) {
    val search = state.search(source)
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    var opening by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val submit: () -> Unit = {
        keyboard?.hide()
        scope.launch {
            if (search.query.trim().isLink()) {
                opening = true
                state.controller.playLink(search.query)
                opening = false
            } else search.run()
        }
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                search.query, { search.query = it },
                Modifier.fillMaxWidth().onEnter(submit), singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { submit() }, shape = RoundedCornerShape(14.dp),
                placeholder = { Text("Search ${search.category} or paste a link") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = if (search.query.isEmpty()) null else {
                    { IconButton({ search.query = "" }) { Icon(Icons.Rounded.Close, "Clear", Modifier.size(20.dp)) } }
                },
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                source.categories.forEach { c ->
                    FilterChip(search.category == c, { search.category = c; if (search.results != null) scope.launch { search.run() } }, { Text(c) })
                }
            }
        }
        val results = search.results
        val failure = search.failure
        when {
            opening || (search.busy && results == null) -> Centered { CircularProgressIndicator() }
            failure != null -> Hint("That didn't work", failure)
            results == null -> Hint("Find something to put on the TV", "Pick one to cast it, or add it to the queue for later.")
            results.isEmpty() -> Hint("No results", "Try other words or another category.")
            else -> {
                LazyColumn(state = list, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                    itemsIndexed(results, { _, e -> e.uri }) { _, entry ->
                        EntryRow(state, entry, onPlay = { state.controller.play(listOf(entry)) }) {
                            IconButton({ state.controller.enqueue(entry) }) {
                                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to queue", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (search.busy) item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) } }
                }
                LaunchedEffect(results) {
                    snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { if (it >= results.size - 4) scope.launch { search.more() } }
                }
            }
        }
    }
}

@Composable
fun FilesPage(state: AppState, onPick: () -> Unit) {
    if (state.files.isEmpty()) {
        val formats = if (state.controller.converts) "What the Chromecast can't play is converted on the way." else "MP4 with H.264 works on every Chromecast."
        Hint("Cast your own files", "Choose videos, music or pictures. $formats") {
            Button(onPick) { Text("Choose files") }
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Files", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
            Button(onPick, contentPadding = PaddingValues(start = 12.dp, end = 16.dp)) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Add files")
            }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
            itemsIndexed(state.files, { _, e -> e.uri }) { i, entry ->
                // Plays on through the rest of the list, like a folder of episodes or an album.
                EntryRow(state, entry, onPlay = { state.controller.play(state.files.toList(), i) }) {
                    IconButton({ state.files.remove(entry) }) {
                        Icon(Icons.Rounded.Close, "Remove from list", Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
fun LinkPage(state: AppState) {
    var link by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val submit: () -> Unit = {
        if (link.isNotBlank() && !busy) scope.launch {
            busy = true
            state.controller.playLink(link)
            busy = false
        }
    }
    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Cast a link", style = MaterialTheme.typography.headlineSmall)
        Text(
            "A YouTube or SoundCloud page, or the address of a video, song or picture.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                link, { link = it }, Modifier.weight(1f).onEnter(submit), singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go), keyboardActions = KeyboardActions { submit() },
                shape = RoundedCornerShape(14.dp), placeholder = { Text("https://") },
            )
            Button(submit, enabled = link.isNotBlank() && !busy) { Text(if (busy) "Opening…" else "Cast") }
        }
    }
}

@Composable
fun QueuePanel(state: AppState) {
    val queue by state.controller.queue.collectAsState()
    Column(Modifier.width(300.dp).background(MaterialTheme.colorScheme.surfaceContainerLow).fillMaxSize()) {
        Text("Queue", Modifier.padding(start = 20.dp, top = 24.dp, bottom = 8.dp), style = MaterialTheme.typography.titleMedium)
        if (queue.entries.isEmpty()) {
            Text("Nothing queued.", Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
        LazyColumn(contentPadding = PaddingValues(8.dp)) {
            itemsIndexed(queue.entries) { i, entry -> EntryRow(state, entry, compact = true, playing = i == queue.index, onPlay = { state.controller.jump(i) }) }
        }
    }
}

@Composable
fun EntryRow(
    state: AppState,
    entry: MediaEntry,
    compact: Boolean = false,
    playing: Boolean? = null,
    onPlay: () -> Unit,
    action: @Composable () -> Unit = {},
) {
    val queue by state.controller.queue.collectAsState()
    val current = playing ?: (queue.current == entry)
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onPlay).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumbnail(entry.thumbnail, entry.kind, if (compact) 40.dp else 64.dp, wide = !compact && entry.kind == MediaKind.VIDEO)
        Column(Modifier.weight(1f).padding(horizontal = if (compact) 12.dp else 16.dp)) {
            Text(
                entry.title, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium,
                color = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            val detail = listOfNotNull(entry.subtitle.ifEmpty { null }, entry.durationSec?.let { clock(it.toDouble()) }).joinToString("  ·  ")
            if (detail.isNotEmpty()) Text(
                detail, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        action()
    }
}

@Composable
fun Thumbnail(url: String?, kind: MediaKind, height: Dp, wide: Boolean = false) {
    Box(
        Modifier.height(height).width(if (wide) height * 16 / 9 else height).clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        Alignment.Center,
    ) {
        val icon = when (kind) { MediaKind.VIDEO -> Icons.Rounded.Movie; MediaKind.AUDIO -> Icons.Rounded.MusicNote; MediaKind.IMAGE -> Icons.Rounded.Image }
        Icon(icon, null, Modifier.size(height / 2.6f), MaterialTheme.colorScheme.outline)
        if (url != null) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) = Box(Modifier.fillMaxSize(), Alignment.Center) { content() }

@Composable
private fun Hint(title: String, detail: String, action: @Composable () -> Unit = {}) = Centered {
    Column(Modifier.width(380.dp).padding(16.dp), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        action()
    }
}

fun clock(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
