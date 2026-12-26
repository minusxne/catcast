package dev.minusone.catcast

import dev.minusone.catcast.media.Quality
import java.io.File
import java.util.Properties

/** The few things worth remembering between runs. */
class Settings(private val file: File) {
    private val values = Properties().apply { if (file.exists()) file.inputStream().use(::load) }

    var lastHost: String?
        get() = values.getProperty("lastHost")
        set(value) = put("lastHost", value)

    var quality: Quality
        // 720p is what a first-generation Chromecast on ordinary Wi-Fi plays without stalling.
        get() = Quality.entries.find { it.name == values.getProperty("quality") } ?: Quality.P720
        set(value) = put("quality", value.name)

    @Synchronized
    private fun put(key: String, value: String?) {
        if (value == null) values.remove(key) else values.setProperty(key, value)
        file.absoluteFile.parentFile.mkdirs()
        file.outputStream().use { values.store(it, null) }
    }
}
