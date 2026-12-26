package dev.minusone.catcast.android

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import dev.minusone.catcast.media.LocalFiles
import dev.minusone.catcast.media.MediaEntry
import dev.minusone.catcast.media.MediaKind
import dev.minusone.catcast.media.Playable
import dev.minusone.catcast.media.Quality
import dev.minusone.catcast.media.Source
import dev.minusone.catcast.server.Body
import dev.minusone.catcast.server.ByteRange
import dev.minusone.catcast.server.BytesResource
import dev.minusone.catcast.server.Resource
import dev.minusone.catcast.server.bytesOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max

/** Files on the phone, as pickers and other apps hand them over: content:// addresses. */
class ContentFiles(private val resolver: ContentResolver) : Source {
    override val id = LocalFiles.ID
    override val name = "Files"

    suspend fun entries(uris: List<Uri>): List<MediaEntry> = withContext(Dispatchers.IO) { uris.mapNotNull(::entry) }

    /** null when it isn't a media file. */
    private fun entry(uri: Uri): MediaEntry? {
        val name = name(uri)
        val mime = mime(uri, name) ?: return null
        return MediaEntry(id, uri.toString(), name.substringBeforeLast('.'), kind = LocalFiles.kindOf(mime))
    }

    override suspend fun resolve(entry: MediaEntry, quality: Quality): Playable = withContext(Dispatchers.IO) {
        val uri = Uri.parse(entry.uri)
        val mime = mime(uri, name(uri)) ?: throw IOException("Unknown file type: ${entry.title}")
        val still = entry.kind == MediaKind.IMAGE && mime != "image/gif"
        Playable.Single(if (still) reading { photo(uri) } else ContentResource(uri, mime))
    }

    private fun name(uri: Uri): String = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment ?: "File"

    private fun mime(uri: Uri, name: String): String? = LocalFiles.mimeOf(name)
        ?: runCatching { resolver.getType(uri) }.getOrNull()?.takeIf { it.substringBefore('/') in setOf("video", "audio", "image") }

    /** Phone cameras make HEIC, sideways and 50-megapixel pictures, none of which suit a Chromecast. */
    private fun photo(uri: Uri): Resource {
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = max(info.size.width / 1920.0, info.size.height / 1080.0)
            if (scale > 1) decoder.setTargetSize((info.size.width / scale).toInt().coerceAtLeast(1), (info.size.height / scale).toInt().coerceAtLeast(1))
        }
        val bytes = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
        return BytesResource(bytes, "image/jpeg")
    }

    private inner class ContentResource(private val uri: Uri, override val mime: String) : Resource {
        override fun open(range: ByteRange?): Body = reading {
            val file = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Can't open this file")
            val total = file.statSize
            val stream = ParcelFileDescriptor.AutoCloseInputStream(file)
            // Some apps, such as cloud drives, stream the file and can't jump around in it.
            if (total < 0) return@reading Body(stream, 0, -1, -1, false)
            try {
                val bytes = bytesOf(range, total)
                stream.channel.position(bytes.first)
                Body(stream, bytes.first, bytes.last, total, range != null)
            } catch (e: IOException) {
                stream.close()
                throw e
            }
        }
    }

    private inline fun <T> reading(block: () -> T): T = try {
        block()
    } catch (e: SecurityException) {
        throw IOException("Android no longer lets catcast read this file. Choose it again.", e)
    }
}
