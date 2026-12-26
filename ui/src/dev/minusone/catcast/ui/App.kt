package dev.minusone.catcast.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.ui.Modifier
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

/**
 * The whole interface, for any window size. The parts only the platform can do are passed in: choosing
 * files, and explaining how to connect Stremio.
 */
@Composable
fun App(
    state: AppState, logo: Painter, modifier: Modifier = Modifier, dark: Boolean = true,
    onPickFiles: () -> Unit, stremioSetup: @Composable () -> Unit,
) = CatcastTheme(dark) {
    Surface(modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            val width = maxWidth
            val page: @Composable () -> Unit = {
                val page = state.page
                when {
                    page is SearchableSource -> SearchPage(state, page)
                    page is StremioSource -> StremioPage(state, page, stremioSetup)
                    page.id == LocalFiles.ID -> FilesPage(state, onPickFiles)
                    else -> LinkPage(state)
                }
            }
            if (width < 600.dp) PhoneLayout(state, logo, page)
            else Column {
                Row(Modifier.weight(1f)) {
                    // Half a screen in a tiling window manager
                    Sidebar(state, logo, compact = width < 840.dp)
                    Box(Modifier.weight(1f).fillMaxHeight()) { page() }
                    AnimatedVisibility(state.showQueue) { QueuePanel(state) }
                }
                ErrorBar(state)
                // Its row of controls needs more room than the pages do.
                PlayerBar(state, compact = width < 1060.dp)
            }
        }
    }
}

@Composable
private fun PhoneLayout(state: AppState, logo: Painter, page: @Composable () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(logo, null, Modifier.size(32.dp))
        Text("catcast", Modifier.weight(1f).padding(start = 10.dp), style = MaterialTheme.typography.headlineSmall)
        DevicePicker(state, compact = true, Modifier)
    }
    Box(Modifier.weight(1f).fillMaxWidth()) { page() }
    ErrorBar(state)
    MiniPlayer(state)
    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, windowInsets = WindowInsets(0)) {
        state.controller.sources.forEach { source ->
            NavigationBarItem(source == state.page, { state.page = source }, { Icon(source.icon(), null) }, label = { Text(source.name) })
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
        DevicePicker(state, compact, Modifier.fillMaxWidth())
    }
}

private fun Source.icon(): ImageVector = when (this) {
    is SearchableSource -> Icons.Rounded.Search
    is StremioSource -> Icons.Rounded.LiveTv
    is WebLinks -> Icons.Rounded.Link
    else -> if (id == LocalFiles.ID) Icons.Rounded.Folder else Icons.Rounded.Extension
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
private fun DevicePicker(state: AppState, compact: Boolean, modifier: Modifier) {
    val controller = state.controller
    val devices by controller.devices.collectAsState()
    val device by controller.device.collectAsState()
    val connecting by controller.connecting.collectAsState()
    var open by remember { mutableStateOf(false) }
    var askAddress by remember { mutableStateOf(false) }

    Box {
        Row(
            modifier.clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .clickable { open = true; controller.start() }.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (connecting) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else Icon(
                if (device != null) Icons.Rounded.CastConnected else Icons.Rounded.Cast, if (compact) device?.name ?: "Choose device" else null, Modifier.size(20.dp),
                if (device != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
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
                    leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(if (d.host == device?.host) MaterialTheme.colorScheme.primary else Color.Transparent)) },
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
                    OutlinedTextField(address, { address = it }, Modifier.fillMaxWidth().onEnter(connect), singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go), keyboardActions = KeyboardActions { connect() }, placeholder = { Text("192.168.1.20") })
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
