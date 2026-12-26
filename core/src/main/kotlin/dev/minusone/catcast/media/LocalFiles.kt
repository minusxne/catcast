package dev.minusone.catcast.media

import dev.minusone.catcast.server.FileResource
import java.io.File
import java.io.IOException

/** Files on this computer. */
class LocalFiles : Source {
    override val id = ID
    override val name = "Files"

    override suspend fun resolve(entry: MediaEntry, quality: Quality): Playable {
        val file = File(entry.uri)
        if (!file.canRead()) throw IOException("Can't read ${file.name}")
        return Playable.Single(FileResource(file, mimeOf(file.name) ?: throw IOException("Unknown file type: ${file.name}")))
    }

    override suspend fun open(link: String): MediaEntry? =
        entry(File(link.removePrefix("file://"))).takeIf { link.startsWith("/") || link.startsWith("file://") }

    /** null when it isn't a media file. */
    fun entry(file: File): MediaEntry? {
        val mime = mimeOf(file.name)?.takeIf { file.isFile } ?: return null
        return MediaEntry(id, file.absolutePath, file.nameWithoutExtension, file.parentFile?.name.orEmpty(), kind = kindOf(mime))
    }

    /** Media files among [files], looking one level into folders, in name order. */
    fun entries(files: List<File>): List<MediaEntry> = files
        .flatMap { f -> if (f.isDirectory) f.listFiles().orEmpty().sortedBy { it.name.lowercase() } else listOf(f) }
        .mapNotNull(::entry)

    companion object {
        const val ID = "files"
        private val TYPES = mapOf(
            "mp4" to "video/mp4", "m4v" to "video/mp4", "mov" to "video/mp4", "webm" to "video/webm",
            // Not officially supported, but the player accepts Matroska when the codecs inside are fine.
            "mkv" to "video/x-matroska",
            "mp3" to "audio/mpeg", "m4a" to "audio/mp4", "aac" to "audio/aac", "flac" to "audio/flac",
            "ogg" to "audio/ogg", "opus" to "audio/ogg", "wav" to "audio/wav",
            "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        )
        val extensions: Set<String> get() = TYPES.keys

        fun mimeOf(name: String): String? = TYPES[name.substringAfterLast('.', "").lowercase()]
        fun kindOf(mime: String) = when (mime.substringBefore('/')) {
            "audio" -> MediaKind.AUDIO
            "image" -> MediaKind.IMAGE
            else -> MediaKind.VIDEO
        }
    }
}
