package dev.minusone.catcast.android

import android.content.Intent
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.res.painterResource
import androidx.core.content.IntentCompat
import dev.minusone.catcast.ui.App
import dev.minusone.catcast.ui.Step
import dev.minusone.catcast.ui.isLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val app get() = application as CatcastApp
    private val controller get() = app.controller

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        app.scope.launch(Dispatchers.Main) { app.state.addFiles(app.files.entries(uris)) }
    }

    /** Without it Android drops the answers Chromecasts send to everyone on the network. */
    private val multicast by lazy { getSystemService(WifiManager::class.java).createMulticastLock("catcast").apply { setReferenceCounted(false) } }
    private val network = object : ConnectivityManager.NetworkCallback() {
        // Also called right after registering when there already is a network.
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = controller.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparent = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(transparent, transparent)
        setContent {
            App(app.state, painterResource(R.drawable.logo), dark = isSystemInDarkTheme(), onPickFiles = { picker.launch(arrayOf("video/*", "audio/*", "image/*")) }) {
                Step(1, "Tell Stremio to ask", "In Stremio: Settings, Player, Play in external player, then Allow Choosing.")
                Step(2, "Pick a stream", "When Android asks which app to use, choose catcast. Keep Stremio running while you watch: torrents come through it.")
                Step(3, "If it doesn't play", "A phone can't convert video, so choose a stream with H.264 (x264) and AAC, up to 1080p.")
            }
        }
        // After a rotation the same intent comes again.
        if (savedInstanceState == null) receive(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receive(intent)
    }

    override fun onStart() {
        super.onStart()
        multicast.acquire()
        val lan = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET).build()
        getSystemService(ConnectivityManager::class.java).registerNetworkCallback(lan, network)
    }

    override fun onStop() {
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network)
        multicast.release()
        super.onStop()
    }

    /** What other apps share or open with catcast plays right away. */
    private fun receive(intent: Intent) {
        // Reopened from the list of recent apps: that was played already.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                if (uri.toString().isLink()) app.state.receive(app.scope) { playFound { app.stremio.identify(uri.toString()) } }
                else playFiles(listOf(uri))
            }
            Intent.ACTION_SEND -> {
                val file = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                // Shared text often has the title in front of the link.
                val link = intent.getStringExtra(Intent.EXTRA_TEXT)?.let { LINK.find(it)?.value }
                if (file != null) playFiles(listOf(file))
                else if (link != null) app.state.receive(app.scope) { playLink(link) }
            }
            Intent.ACTION_SEND_MULTIPLE -> playFiles(IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty())
        }
    }

    private fun playFiles(uris: List<Uri>) {
        app.scope.launch(Dispatchers.Main) {
            val entries = app.files.entries(uris)
            app.state.addFiles(entries)
            if (entries.isEmpty()) controller.playFound { null } else controller.play(entries)
        }
    }

    /** The volume keys are the TV's while catcast is on screen; elsewhere the playback service sees to it. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val step = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> VOLUME_STEP
            KeyEvent.KEYCODE_VOLUME_DOWN -> -VOLUME_STEP
            else -> 0.0
        }
        val status = controller.status.value
        if (step == 0.0 || !status.connected) return super.onKeyDown(keyCode, event)
        controller.setVolume((status.volume + step).coerceIn(0.0, 1.0))
        return true
    }

    private companion object {
        const val VOLUME_STEP = 0.05
        val LINK = Regex("""https?://\S+""")
    }
}
