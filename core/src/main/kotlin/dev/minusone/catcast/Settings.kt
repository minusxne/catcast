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
        get() = Quality.entries.find { it.name == values.getProperty("quality") } ?: Quality.P1080
        set(value) = put("quality", value.name)

    /** Language of the subtitles picked last; null means none. */
    var subtitles: String?
        get() = values.getProperty("subtitles")
        set(value) = put("subtitles", value)

    /** For whatever the user interface wants to keep. */
    operator fun get(key: String): String? = values.getProperty(key)
    operator fun set(key: String, value: String?) = put(key, value)

    @Synchronized
    private fun put(key: String, value: String?) {
        if (value == null) values.remove(key) else values.setProperty(key, value)
        file.absoluteFile.parentFile.mkdirs()
        file.outputStream().use { values.store(it, null) }
    }
}
