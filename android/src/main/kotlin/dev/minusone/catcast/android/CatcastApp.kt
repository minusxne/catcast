package dev.minusone.catcast.android

import android.app.Application
import android.content.Intent
import android.util.Log
import dev.minusone.catcast.CastController
import dev.minusone.catcast.Settings
import dev.minusone.catcast.cast.PlayerState
import dev.minusone.catcast.media.WebLinks
import dev.minusone.catcast.newpipe.NewPipeSource
import dev.minusone.catcast.stremio.StremioSource
import dev.minusone.catcast.ui.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Holds what outlives the screen: the connection, the queue and what the interface was showing. */
class CatcastApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var controller: CastController private set
    lateinit var state: AppState private set
    lateinit var files: ContentFiles private set
    lateinit var stremio: StremioSource private set

    override fun onCreate() {
        super.onCreate()
        val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
        files = ContentFiles(contentResolver)
        stremio = StremioSource(http)
        // Order matters for pasted links: WebLinks accepts any URL, so it goes last.
        controller = CastController(
            listOf(NewPipeSource(http), stremio, files, WebLinks(http)), Settings(File(filesDir, "settings.properties")), http, scope,
        )
        state = AppState(controller)
        scope.launch(Dispatchers.Main) {
            combine(controller.status, controller.loading) { status, loading ->
                loading || status.media?.state in setOf(PlayerState.PLAYING, PlayerState.BUFFERING)
            }.distinctUntilChanged().collect { if (it) startPlaybackService() }
        }
    }

    private fun startPlaybackService() {
        try {
            startForegroundService(Intent(this, PlaybackService::class.java))
        } catch (e: IllegalStateException) {
            // Android refuses while catcast is in the background, e.g. when another phone starts something.
            Log.i("catcast", "No playback notification: ${e.message}")
        }
    }
}
