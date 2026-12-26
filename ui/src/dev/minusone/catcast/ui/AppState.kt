package dev.minusone.catcast.ui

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
import kotlinx.coroutines.launch

/** What the interface remembers while it is open: the page, searches, picked files. */
class AppState(val controller: CastController) {
    var page: Source by mutableStateOf(controller.sources.first())
    var showQueue by mutableStateOf(false)
    val files = mutableStateListOf<MediaEntry>()

    private val searches = mutableStateMapOf<String, SearchState>()
    fun search(source: SearchableSource) = searches.getOrPut(source.id) { SearchState(source) }

    /** What other apps handed over, newest first. */
    val received = mutableStateListOf<MediaEntry>()

    /** Plays something from outside this window: the command line, "Share", Stremio. */
    fun receive(scope: CoroutineScope, open: suspend CastController.() -> MediaEntry?) {
        scope.launch(Dispatchers.Main) {
            val entry = controller.open() ?: return@launch
            received.removeAll { it.uri == entry.uri }
            received.add(0, entry)
            controller.sources.find { it.id == entry.sourceId }?.let { page = it }
        }
    }

    fun addFiles(entries: List<MediaEntry>) {
        val found = entries.filterNot { it in files }
        if (found.isEmpty()) return
        files += found
        page = controller.sources.first { it.id == LocalFiles.ID }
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
