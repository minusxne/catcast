package dev.minusone.catcast.server

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Minimal HTTP server the Chromecast streams from. Listens only on the address that faces the
 * Chromecast, and every item gets an unguessable path so others on the network can't browse files.
 */
class MediaServer(private val address: InetAddress) : Closeable {
    private val socket = ServerSocket(0, 50, address)
    private val items = ConcurrentHashMap<String, Resource>()
    private val workers = Executors.newCachedThreadPool { Thread(it, "media-server").apply { isDaemon = true } }

    /** Last reason a stream couldn't be served; the Chromecast itself only reports "failed". */
    @Volatile var lastError: String? = null
        private set

    init {
        workers.execute {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: continue
                workers.execute { client.use { runCatching { serve(it) } } }
            }
        }
    }

    fun publish(resource: Resource): String {
        val path = UUID.randomUUID().toString()
        items[path] = resource
        return "http://${address.hostAddress}:${socket.localPort}/$path"
    }

    fun clear() {
        items.clear()
        lastError = null
    }

    override fun close() {
        socket.close()
        workers.shutdownNow()
    }

    private fun serve(client: Socket) {
        client.soTimeout = 15_000
        val input = client.getInputStream().buffered()
        val out = client.getOutputStream()
        val (method, target) = input.line()?.split(' ')?.takeIf { it.size == 3 } ?: return
        val headers = generateSequence { input.line()?.ifEmpty { null } }.take(100)
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }

        if (method == "OPTIONS") return out.head("204 No Content")
        if (method != "GET" && method != "HEAD") return out.head("405 Method Not Allowed")
        val resource = items[target.removePrefix("/").substringBefore('?')] ?: return out.head("404 Not Found")
        val body = try {
            resource.open(ByteRange.parse(headers["range"]))
        } catch (e: RangeNotSatisfiable) {
            return out.head("416 Range Not Satisfiable", "Content-Range" to "bytes */${if (e.total >= 0) e.total else "*"}")
        } catch (e: IOException) {
            lastError = e.message
            return out.head("502 Bad Gateway")
        }
        body.use {
            val extra = buildList {
                add("Content-Type" to resource.mime)
                if (body.length >= 0) add("Accept-Ranges" to "bytes")
                if (body.length >= 0) add("Content-Length" to "${body.length}")
                if (body.partial) add("Content-Range" to "bytes ${body.first}-${body.last}/${if (body.total >= 0) body.total else "*"}")
            }
            out.head(if (body.partial) "206 Partial Content" else "200 OK", *extra.toTypedArray())
            if (method == "GET") out.copy(body)
        }
    }

    private fun OutputStream.copy(body: Body) {
        val buffer = ByteArray(64 * 1024)
        var left = if (body.length >= 0) body.length else Long.MAX_VALUE
        while (left > 0) {
            val n = try {
                body.stream.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            } catch (e: IOException) {
                lastError = e.message
                throw e
            }
            if (n < 0) break
            write(buffer, 0, n)
            left -= n
        }
        flush()
    }

    private fun OutputStream.head(status: String, vararg headers: Pair<String, String>) {
        // The player on the TV is a web page, so everything it fetches needs CORS.
        val all = listOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Headers" to "Range, Content-Type, Accept-Encoding",
            "Access-Control-Expose-Headers" to "Content-Length, Content-Range, Accept-Ranges",
            "Connection" to "close",
        ) + headers
        write(("HTTP/1.1 $status\r\n" + all.joinToString("") { "${it.first}: ${it.second}\r\n" } + "\r\n").toByteArray())
        flush()
    }

    private fun BufferedInputStream.line(): String? {
        val line = StringBuilder()
        while (true) {
            val c = read()
            if (c < 0) return null
            if (c == '\n'.code) return line.toString().trimEnd('\r')
            if (line.length > 8192) throw IOException("Header too long")
            line.append(c.toChar())
        }
    }
}
