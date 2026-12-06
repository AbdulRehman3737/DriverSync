package com.drivesync.ai.carlink

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * The few bits of HTTP/1.1 the car display needs. Small on purpose: one request per connection,
 * bodies only up to [MAX_BODY]. Pure Kotlin so it is unit tested on the JVM.
 */
object MiniHttp {
    const val MAX_BODY = 4096
    private const val MAX_HEAD = 8192

    data class Request(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>, // lower-case names
        val body: ByteArray,
    ) {
        val bearer: String? get() = headers["authorization"]?.removePrefix("Bearer ")?.trim()?.takeIf { it.isNotEmpty() }
    }

    class Response(val status: Int, val contentType: String, val body: ByteArray) {
        companion object {
            fun json(status: Int, json: String) = Response(status, "application/json; charset=utf-8", json.toByteArray())
            fun error(status: Int, message: String) = json(status, "{\"error\":${quote(message)}}")
        }
    }

    class BadRequest(message: String) : Exception(message)

    fun read(input: InputStream): Request {
        val head = ByteArrayOutputStream()
        // read until the blank line that ends the headers
        var matched = 0
        while (matched < 4) {
            val b = input.read()
            if (b < 0) throw BadRequest("connection closed")
            head.write(b)
            if (head.size() > MAX_HEAD) throw BadRequest("headers too large")
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
        }
        val lines = head.toString(Charsets.ISO_8859_1.name()).split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size < 3 || !parts[2].startsWith("HTTP/")) throw BadRequest("bad request line")
        val headers = lines.drop(1).filter { it.contains(':') }.associate {
            it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length < 0 || length > MAX_BODY) throw BadRequest("body too large")
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(body, read, length - read)
            if (n < 0) throw BadRequest("body cut short")
            read += n
        }
        val target = parts[1]
        return Request(parts[0].uppercase(), target.substringBefore('?'), parseQuery(target.substringAfter('?', "")), headers, body)
    }

    fun write(out: OutputStream, r: Response) {
        val reason = when (r.status) {
            200 -> "OK"; 204 -> "No Content"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 403 -> "Forbidden"
            404 -> "Not Found"; 429 -> "Too Many Requests"; else -> "Error"
        }
        val head = "HTTP/1.1 ${r.status} $reason\r\n" +
            "Content-Type: ${r.contentType}\r\n" +
            "Content-Length: ${r.body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        out.write(head.toByteArray(Charsets.ISO_8859_1))
        out.write(r.body)
        out.flush()
    }

    private fun parseQuery(q: String): Map<String, String> = q.split('&').filter { it.isNotEmpty() }.associate {
        val k = it.substringBefore('=')
        val v = it.substringAfter('=', "")
        java.net.URLDecoder.decode(k, "UTF-8") to java.net.URLDecoder.decode(v, "UTF-8")
    }

    fun quote(s: String): String = buildString {
        append('"')
        for (c in s) when {
            c == '"' -> append("\\\"")
            c == '\\' -> append("\\\\")
            c == '\n' -> append("\\n")
            c == '\r' -> append("\\r")
            c == '\t' -> append("\\t")
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}
