package dev.minusone.catcast.desktop

import dev.minusone.catcast.ui.isLink
import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import kotlin.concurrent.thread

/** Keeps catcast to one window: a second start passes its arguments to the first and ends. */
object Instance {
    private val socket = Path.of(System.getenv("XDG_RUNTIME_DIR") ?: System.getProperty("java.io.tmpdir"), "catcast-${System.getProperty("user.name")}.sock")

    /** true if a running catcast took [args]. */
    fun handOver(args: List<String>): Boolean = runCatching {
        SocketChannel.open(UnixDomainSocketAddress.of(socket)).use { channel ->
            Channels.newWriter(channel, Charsets.UTF_8).use { w -> args.forEach { w.write(it + "\n") } }
        }
    }.isSuccess

    fun listen(onArgs: (List<String>) -> Unit) {
        runCatching {
            // Nobody answered in handOver, so whatever is there was left behind by a crash.
            Files.deleteIfExists(socket)
            val server = ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(UnixDomainSocketAddress.of(socket))
            socket.toFile().deleteOnExit()
            thread(name = "instance", isDaemon = true) {
                while (true) runCatching {
                    server.accept().use { onArgs(Channels.newReader(it, Charsets.UTF_8).readLines()) }
                }
            }
        }
    }

    /** The other instance has another working directory, so files need their full path. */
    fun absolute(arg: String): String = if (arg.isLink() || arg.startsWith("file:")) arg else File(arg).absolutePath
}
