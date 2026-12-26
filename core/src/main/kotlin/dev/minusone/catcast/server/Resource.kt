package dev.minusone.catcast.server

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/** `bytes=first-last`, `bytes=first-` or, with a negative [first], the last n bytes. */
data class ByteRange(val first: Long, val last: Long? = null) {
    override fun toString() = if (first < 0) "bytes=$first" else "bytes=$first-${last ?: ""}"

    companion object {
        private val FORMAT = Regex("""bytes=(\d*)-(\d*)""")

        fun parse(header: String?): ByteRange? {
            val (first, last) = FORMAT.matchEntire(header?.trim() ?: return null)?.destructured ?: return null
            return when {
                first.isNotEmpty() -> ByteRange(first.toLongOrNull() ?: return null, last.toLongOrNull())
                last.isNotEmpty() -> ByteRange(-(last.toLongOrNull() ?: return null))
                else -> null
            }
        }
    }
}

/** The bytes meant by a request for [range] out of [total]; without a range, all of them. */
fun bytesOf(range: ByteRange?, total: Long): LongRange {
    val first = when {
        range == null -> 0
        range.first < 0 -> (total + range.first).coerceAtLeast(0)
        else -> range.first
    }
    if (range != null && first >= total) throw RangeNotSatisfiable(total)
    return first..(range?.last ?: (total - 1)).coerceAtMost(total - 1)
}

class RangeNotSatisfiable(val total: Long) : IOException()

/** The bytes [first]..[last] of something [total] long; -1 where the origin didn't say. */
class Body(val stream: InputStream, val first: Long, val last: Long, val total: Long, val partial: Boolean) : Closeable {
    val length get() = if (last >= 0) last - first + 1 else -1
    override fun close() = stream.close()
}

/** Bytes the media server can hand to the Chromecast. */
interface Resource {
    val mime: String

    /** Where a program on this machine can read the same thing directly: a path or plain URL. */
    val origin: String? get() = null
    fun open(range: ByteRange?): Body
}

class FileResource(private val file: File, override val mime: String) : Resource {
    override val origin: String get() = file.absolutePath

    override fun open(range: ByteRange?): Body {
        val total = file.length()
        val bytes = bytesOf(range, total)
        val raf = RandomAccessFile(file, "r").apply { seek(bytes.first) }
        val stream = object : InputStream() {
            override fun read() = raf.read()
            override fun read(b: ByteArray, off: Int, len: Int) = raf.read(b, off, len)
            override fun close() = raf.close()
        }
        return Body(stream, bytes.first, bytes.last, total, range != null)
    }
}

open class BytesResource(private val bytes: ByteArray, override val mime: String) : Resource {
    override fun open(range: ByteRange?) = Body(bytes.inputStream(), 0, bytes.size - 1L, bytes.size.toLong(), false)
}

class TextResource(text: String, mime: String) : BytesResource(text.toByteArray(), mime)

/** Relays a web address, for streams the Chromecast isn't allowed to fetch itself. */
class HttpResource(
    private val http: OkHttpClient,
    private val url: String,
    override val mime: String,
    private val headers: Map<String, String> = emptyMap(),
) : Resource {
    override val origin get() = url.takeIf { headers.isEmpty() }

    override fun open(range: ByteRange?): Body {
        val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
        headers.forEach { (k, v) -> request.header(k, v) }
        range?.let { request.header("Range", it.toString()) }
        val response = http.newCall(request.build()).execute()
        val contentRange = response.header("Content-Range")
        if (response.code == 416) {
            response.close()
            throw RangeNotSatisfiable(contentRange?.substringAfter('/')?.toLongOrNull() ?: -1)
        }
        if (!response.isSuccessful) {
            response.close()
            throw IOException("${request.build().url.host} answered ${response.code}")
        }
        val length = response.body.contentLength()
        val parts = contentRange?.let { Regex("""bytes (\d+)-(\d+)/(\d+|\*)""").find(it) }?.groupValues
        return if (response.code == 206 && parts != null) {
            Body(response.body.byteStream(), parts[1].toLong(), parts[2].toLong(), parts[3].toLongOrNull() ?: -1, true)
        } else {
            Body(response.body.byteStream(), 0, length - 1, length, false)
        }
    }
}
