package app.readyo.core.playback.cast

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** An open file. [length] is null when a document provider cannot report or seek it. */
internal class ServedFile(
    val length: Long?,
    val openAt: (Long) -> InputStream,
    private val onClose: () -> Unit,
) : Closeable {
    override fun close() = onClose()
}

/**
 * Read-only HTTP server for the songs in the current Cast queue. Cast devices fetch media by URL,
 * so a file on the phone needs one. Every file has an unguessable path, nothing can be listed, and
 * the port closes with the Cast session.
 */
internal class LocalMediaServer(private val open: (source: String) -> ServedFile?) : Closeable {
    private class Entry(val source: String, val contentType: String)

    private val entries = ConcurrentHashMap<String, Entry>()
    private val paths = ConcurrentHashMap<String, String>()
    private val clients: MutableSet<Socket> = ConcurrentHashMap.newKeySet()
    private var socket: ServerSocket? = null
    private var workers: ExecutorService? = null

    /** Returns the port and path for a file, starting the server on first use. */
    @Synchronized
    fun publish(source: String, contentType: String): Pair<Int, String> {
        val port = (socket ?: start()).localPort
        val path =
            paths.getOrPut(source) {
                val bytes = ByteArray(16).also(SecureRandom()::nextBytes)
                val token = bytes.joinToString("") { "%02x".format(it) }
                "/$token".also { entries[it] = Entry(source, contentType) }
            }
        return port to path
    }

    private fun start(): ServerSocket {
        val server = ServerSocket(0)
        val pool = Executors.newCachedThreadPool()
        socket = server
        workers = pool
        pool.execute {
            while (!server.isClosed) {
                val client =
                    try {
                        server.accept()
                    } catch (_: IOException) {
                        break
                    }
                if (clients.size >= MAX_CLIENTS) {
                    client.close()
                    continue
                }
                clients += client
                try {
                    pool.execute { serve(client) }
                } catch (_: java.util.concurrent.RejectedExecutionException) {
                    clients -= client
                    client.close()
                }
            }
        }
        return server
    }

    @Synchronized
    override fun close() {
        socket?.close()
        socket = null
        clients.forEach { runCatching { it.close() } }
        workers?.shutdownNow()
        workers = null
        entries.clear()
        paths.clear()
    }

    private fun serve(client: Socket) {
        try {
            client.use {
                it.soTimeout = 15_000
                val input = it.getInputStream()
                val request = readLine(input)?.split(' ') ?: return
                val headers = mutableMapOf<String, String>()
                repeat(MAX_HEADERS) { _ ->
                    val line = readLine(input) ?: return
                    if (line.isEmpty()) {
                        respond(
                            BufferedOutputStream(it.getOutputStream(), 64 * 1024),
                            method = request.first(),
                            path = request.getOrElse(1) { "" }.substringBefore('?'),
                            range = headers["range"],
                        )
                        return
                    }
                    headers[line.substringBefore(':').trim().lowercase()] =
                        line.substringAfter(':', "").trim()
                }
            }
        } catch (_: IOException) {
            // The receiver drops connections whenever it seeks or changes track.
        } finally {
            clients -= client
        }
    }

    private fun respond(output: OutputStream, method: String, path: String, range: String?) {
        if (method == "OPTIONS") return output.head("204 No Content")
        if (method != "GET" && method != "HEAD") return output.head("405 Method Not Allowed")
        val entry = entries[path] ?: return output.head("404 Not Found")
        val file =
            try {
                open(entry.source)
            } catch (_: Exception) {
                null
            } ?: return output.head("404 Not Found")
        file.use {
            val length = file.length
            val type = "Content-Type: ${entry.contentType}"
            if (length == null) {
                output.head("200 OK", type)
                if (method == "GET") file.openAt(0).copyTo(output)
                output.flush()
                return
            }
            when (val requested = parseRange(range, length)) {
                is RequestedRange.Invalid ->
                    output.head(
                        "416 Range Not Satisfiable",
                        "Content-Range: bytes */$length",
                        "Content-Length: 0",
                    )
                is RequestedRange.Whole -> {
                    output.head(
                        "200 OK",
                        type,
                        "Accept-Ranges: bytes",
                        "Content-Length: $length",
                    )
                    if (method == "GET") output.copy(file.openAt(0), length)
                }
                is RequestedRange.Part -> {
                    val size = requested.last - requested.first + 1
                    output.head(
                        "206 Partial Content",
                        type,
                        "Accept-Ranges: bytes",
                        "Content-Range: bytes ${requested.first}-${requested.last}/$length",
                        "Content-Length: $size",
                    )
                    if (method == "GET") output.copy(file.openAt(requested.first), size)
                }
            }
        }
    }

    private fun OutputStream.head(status: String, vararg headers: String) {
        val lines =
            listOf(
                "HTTP/1.1 $status",
                *headers,
                "Connection: close",
                "Cache-Control: no-store",
                "Access-Control-Allow-Origin: *",
                "Access-Control-Allow-Methods: GET, HEAD, OPTIONS",
                "Access-Control-Allow-Headers: Range",
                "Access-Control-Expose-Headers: Content-Length, Content-Range",
            )
        write((lines.joinToString("\r\n") + "\r\n\r\n").encodeToByteArray())
        flush()
    }

    private fun OutputStream.copy(input: InputStream, size: Long) {
        val buffer = ByteArray(64 * 1024)
        var remaining = size
        while (remaining > 0) {
            val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            if (count < 0) break
            write(buffer, 0, count)
            remaining -= count
        }
        flush()
    }

    private fun readLine(input: InputStream): String? {
        val line = StringBuilder()
        while (line.length < MAX_LINE) {
            val next = input.read()
            if (next < 0) return null
            if (next == '\n'.code) return line.toString().trimEnd('\r')
            line.append(next.toChar())
        }
        return null
    }

    private companion object {
        const val MAX_CLIENTS = 16
        const val MAX_HEADERS = 64
        const val MAX_LINE = 8 * 1024
    }
}

internal sealed interface RequestedRange {
    data object Whole : RequestedRange

    data object Invalid : RequestedRange

    data class Part(val first: Long, val last: Long) : RequestedRange
}

/** Single byte ranges only. Anything else falls back to the whole file, as HTTP allows. */
internal fun parseRange(header: String?, length: Long): RequestedRange {
    val match =
        header?.let { Regex("""bytes=(\d*)-(\d*)""").matchEntire(it.trim()) }
            ?: return RequestedRange.Whole
    val (from, to) = match.destructured
    val start = from.toLongOrNull()
    val end = to.toLongOrNull()
    return when {
        start == null && end == null -> RequestedRange.Whole
        start == null ->
            if (end == 0L || length == 0L) RequestedRange.Invalid
            else RequestedRange.Part((length - end!!).coerceAtLeast(0), length - 1)
        start >= length || (end != null && end < start) -> RequestedRange.Invalid
        else -> RequestedRange.Part(start, minOf(end ?: (length - 1), length - 1))
    }
}
