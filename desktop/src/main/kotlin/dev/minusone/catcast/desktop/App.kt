package dev.minusone.catcast.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.SearchableSource
import dev.minusone.catcast.media.Source
import dev.minusone.catcast.media.WebLinks
import dev.minusone.catcast.stremio.StremioSource
import java.io.File
import java.net.URI

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class)
@Composable
fun App(state: AppState, logo: Painter, pickFiles: () -> List<File>) = CatcastTheme {
    val drop = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val files = (event.dragData() as? DragData.FilesList)?.readFiles() ?: return false
                state.addFiles(files.map { File(URI(it)) })
                return true
            }
        }
    }
    Surface(Modifier.fillMaxSize().dragAndDropTarget({ it.dragData() is DragData.FilesList }, drop)) {
        BoxWithConstraints {
            // Half a screen in a tiling window manager
            val compact = maxWidth < 840.dp
            Column {
                Row(Modifier.weight(1f)) {
                    Sidebar(state, logo, compact)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        when (val page = state.page) {
                            is SearchableSource -> SearchPage(state, page)
                            is StremioSource -> StremioPage(state, page)
                            is LocalFiles -> FilesPage(state) { state.addFiles(pickFiles()) }
                            else -> LinkPage(state)
                        }
                    }
                    AnimatedVisibility(state.showQueue) { QueuePanel(state) }
                }
                ErrorBar(state)
                // Its row of controls needs more room than the pages do.
                PlayerBar(state, compact = this@BoxWithConstraints.maxWidth < 1060.dp)
            }
        }
    }
}

@Composable
private fun Sidebar(state: AppState, logo: Painter, compact: Boolean) {
    Column(
        Modifier.width(if (compact) 68.dp else 232.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.padding(start = 6.dp, top = 4.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(logo, null, Modifier.size(if (compact) 32.dp else 38.dp))
            if (!compact) Text("catcast", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.headlineSmall)
        }
        state.controller.sources.forEach { source ->
            NavItem(source.icon(), source.name, compact, selected = source == state.page) { state.page = source }
        }
        Spacer(Modifier.weight(1f))
        DevicePicker(state, compact)
    }
}

private fun Source.icon(): ImageVector = when (this) {
    is SearchableSource -> Icons.Rounded.Search
    is StremioSource -> Icons.Rounded.LiveTv
    is LocalFiles -> Icons.Rounded.Folder
    is WebLinks -> Icons.Rounded.Link
    else -> Icons.Rounded.Extension
}

@Composable
private fun NavItem(icon: ImageVector, label: String, compact: Boolean, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(if (selected) scheme.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, if (compact) label else null, Modifier.size(20.dp), tint)
        if (!compact) Text(label, Modifier.padding(start = 12.dp), color = tint, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun DevicePicker(state: AppState, compact: Boolean) {
    val controller = state.controller
    val devices by controller.devices.collectAsState()
    val device by controller.device.collectAsState()
    val connecting by controller.connecting.collectAsState()
    var open by remember { mutableStateOf(false) }
    var askAddress by remember { mutableStateOf(false) }

    Box {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { open = true }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (connecting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(
                if (device != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast, if (compact) device?.name ?: "Choose device" else null, Modifier.size(20.dp),
                if (device != null) CatGreen else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (compact) return@Row
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(device?.name ?: "Choose device", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                Text(
                    when {
                        connecting -> "Connecting…"
                        device != null -> "Connected"
                        devices.isEmpty() -> "Looking for devices…"
                        else -> "${devices.size} found"
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(Icons.Rounded.UnfoldMore, "Devices", Modifier.size(18.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(open, { open = false }) {
            devices.forEach { d ->
                DropdownMenuItem(
                    text = { Column { Text(d.name); Text(d.host, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
                    leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(if (d.host == device?.host) CatGreen else Color.Transparent)) },
                    onClick = { open = false; controller.connect(d) },
                )
            }
            if (devices.isNotEmpty()) HorizontalDivider()
            DropdownMenuItem(text = { Text("Connect by address…") }, onClick = { open = false; askAddress = true })
            if (device != null) DropdownMenuItem(text = { Text("Disconnect") }, onClick = { open = false; controller.disconnect() })
        }
    }

    if (askAddress) {
        var address by remember { mutableStateOf("") }
        val connect = { askAddress = false; controller.connectByAddress(address); Unit }
        AlertDialog(
            onDismissRequest = { askAddress = false },
            title = { Text("Connect by address") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("For when your Chromecast doesn't show up in the list. Your router shows its IP address.")
                    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth().onEnter(connect), singleLine = true, placeholder = { Text("192.168.1.20") })
                }
            },
            confirmButton = { TextButton(connect, enabled = address.isNotBlank()) { Text("Connect") } },
            dismissButton = { TextButton({ askAddress = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ErrorBar(state: AppState) {
    val error by state.controller.error.collectAsState()
    val message = error ?: return
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(message, Modifier.weight(1f).padding(vertical = 10.dp), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.bodyMedium)
        IconButton(state.controller::dismissError) { Icon(Icons.Rounded.Close, "Dismiss", tint = MaterialTheme.colorScheme.onErrorContainer) }
    }
}
