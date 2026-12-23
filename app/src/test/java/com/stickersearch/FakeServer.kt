package com.stickersearch

import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import kotlin.concurrent.thread

/** A local HTTP server that remembers each request body and answers with [code] and [reply]. Never the live service. */
class FakeServer(@Volatile var code: Int = 200, @Volatile var reply: String = "", @Volatile var headers: String = "") : AutoCloseable {
    /** Sent instead of [reply] when set. */
    @Volatile var bytes: ByteArray? = null
    private val socket = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val url = "http://127.0.0.1:${socket.localPort}/x"

    init {
        thread(isDaemon = true) {
            while (!socket.isClosed) {
                val c = runCatching { socket.accept() }.getOrNull() ?: break
                runCatching {
                    c.use {
                        val input = it.getInputStream().buffered()
                        var length = 0
                        while (true) {
                            val line = StringBuilder()
                            while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; if (b != '\r'.code) line.append(b.toChar()) }
                            if (line.isEmpty()) break
                            if (line.startsWith("Content-Length:", ignoreCase = true)) length = line.substring(15).trim().toInt()
                        }
                        val body = ByteArray(length); var n = 0
                        while (n < length) { val r = input.read(body, n, length - n); if (r < 0) break; n += r }
                        bodies += String(body, 0, n)
                        val b = bytes ?: reply.toByteArray()
                        it.getOutputStream().apply {
                            write("HTTP/1.1 $code X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n$headers\r\n".toByteArray()); write(b); flush()
                        }
                    }
                }
            }
        }
    }

    override fun close() = socket.close()
}
