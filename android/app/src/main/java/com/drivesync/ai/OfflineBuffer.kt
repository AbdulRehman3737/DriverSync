package com.drivesync.ai

import java.io.File

/**
 * Snapshots waiting to be uploaded, one JSON object per line.
 * Survives app restarts and dead zones; oldest lines are dropped beyond [maxLines].
 */
class OfflineBuffer(private val file: File, private val maxLines: Int = 5000) {

    @Synchronized
    fun append(line: String) {
        require(!line.contains('\n'))
        val lines = readAll()
        val kept = if (lines.size >= maxLines) lines.drop(lines.size - maxLines + 1) else lines
        if (kept.size != lines.size) write(kept + line) else file.appendText(line + "\n")
    }

    @Synchronized
    fun peek(n: Int): List<String> = readAll().take(n)

    @Synchronized
    fun drop(n: Int) = write(readAll().drop(n))

    @Synchronized
    fun size(): Int = readAll().size

    private fun readAll(): List<String> =
        if (file.exists()) file.readLines().filter { it.isNotBlank() } else emptyList()

    private fun write(lines: List<String>) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(if (lines.isEmpty()) "" else lines.joinToString("\n", postfix = "\n"))
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
