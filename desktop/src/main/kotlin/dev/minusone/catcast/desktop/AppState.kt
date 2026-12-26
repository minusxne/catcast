package dev.minusone.catcast.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.minusone.catcast.CastController
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.SearchableSource
import dev.minusone.catcast.media.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.swing.Swing
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI

/** What the window remembers while it is open: the page, searches, picked files. */
class AppState(val controller: CastController) {
    var page: Source by mutableStateOf(controller.sources.first())
    var showQueue by mutableStateOf(false)
    val files = mutableStateListOf<MediaEntry>()

    private val searches = mutableStateMapOf<String, SearchState>()
    fun search(source: SearchableSource) = searches.getOrPut(source.id) { SearchState(source) }

    /** Streams other apps handed over, newest first. */
    val received = mutableStateListOf<MediaEntry>()

    /**
     * What came from the command line, "Open with" or Stremio: links and playlists start playing as
     * soon as there is a Chromecast, other files are listed.
     */
    fun receive(args: List<String>, scope: CoroutineScope) {
        val (play, list) = args.partition { it.isLink() || it.substringAfterLast('.').lowercase() in setOf("m3u", "m3u8") }
        addFiles(list.map { if (it.startsWith("file:")) File(URI(it)) else File(it) })
        val link = play.firstOrNull() ?: return
        scope.launch {
            withTimeoutOrNull(20_000) { controller.status.first { it.connected } }
            val entry = controller.playLink(link) ?: return@launch
            withContext(Dispatchers.Swing) {
                received.removeAll { it.uri == entry.uri }
                received.add(0, entry)
                controller.sources.find { it.id == entry.sourceId }?.let { page = it }
            }
        }
    }

    fun addFiles(picked: List<File>) {
        val source = controller.sources.filterIsInstance<LocalFiles>().first()
        val found = source.entries(picked).filterNot { it in files }
        if (found.isEmpty()) return
        files += found
        page = source
    }
}

class SearchState(private val source: SearchableSource) {
    var query by mutableStateOf("")
    var category by mutableStateOf(source.categories.first())
    var results by mutableStateOf<List<MediaEntry>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    private var next: Any? = null
    private var searched = ""

    suspend fun run() {
        searched = query.trim()
        if (searched.isEmpty()) return
        next = null
        results = null
        fetch()
    }

    suspend fun more() {
        if (next != null && !busy) fetch()
    }

    private suspend fun fetch() {
        busy = true
        failure = null
        try {
            val page = source.search(searched, category, next)
            results = (results.orEmpty() + page.entries).distinctBy { it.uri }
            next = page.next
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure = "Search failed: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            busy = false
        }
    }
}

fun chooseFiles(owner: Frame): List<File> {
    val dialog = FileDialog(owner, "Choose media to cast", FileDialog.LOAD).apply {
        isMultipleMode = true
        setFilenameFilter { _, name -> LocalFiles.mimeOf(name) != null }
        isVisible = true
    }
    return dialog.files.toList()
}
