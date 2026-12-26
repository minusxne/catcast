package dev.minusone.catcast.media

import dev.minusone.catcast.server.HttpResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** Direct links to media files on the web. */
class WebLinks(private val http: OkHttpClient) : Source {
    override val id = "links"
    override val name = "Link"

    override suspend fun open(link: String): MediaEntry? = withContext(Dispatchers.IO) {
        val url = link.toHttpUrlOrNull() ?: return@withContext null
        val mime = mime(link) ?: return@withContext null
        val title = url.pathSegments.lastOrNull { it.isNotEmpty() } ?: url.host
        MediaEntry(id, link, title, url.host, kind = LocalFiles.kindOf(mime))
    }

    override suspend fun resolve(entry: MediaEntry, quality: Quality): Playable = withContext(Dispatchers.IO) {
        Playable.Single(HttpResource(http, entry.uri, mime(entry.uri) ?: throw IOException("That link isn't a media file")))
    }

    /** The server's word for it, or the file extension when the server is vague. null if it isn't media. */
    private fun mime(link: String): String? {
        val type = http.newCall(Request.Builder().url(link).header("Range", "bytes=0-0").build()).execute().use {
            if (!it.isSuccessful) throw IOException("The server answered ${it.code}")
            it.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
        }
        return type?.takeIf { it.substringBefore('/') in setOf("video", "audio", "image") }
            ?: LocalFiles.mimeOf(link.toHttpUrlOrNull()?.pathSegments?.lastOrNull().orEmpty())?.takeIf { type != "text/html" }
    }
}
