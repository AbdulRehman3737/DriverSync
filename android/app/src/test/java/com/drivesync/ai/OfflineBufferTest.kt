package com.drivesync.ai

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class OfflineBufferTest {
    private fun buffer(max: Int = 5000) =
        OfflineBuffer(Files.createTempDirectory("buf").resolve("q.jsonl").toFile(), max)

    @Test
    fun appendPeekDrop() {
        val b = buffer()
        b.append("{\"ts\":1}")
        b.append("{\"ts\":2}")
        b.append("{\"ts\":3}")
        assertEquals(listOf("{\"ts\":1}", "{\"ts\":2}"), b.peek(2))
        b.drop(2)
        assertEquals(listOf("{\"ts\":3}"), b.peek(10))
        assertEquals(1, b.size())
    }

    @Test
    fun dropsOldestBeyondLimit() {
        val b = buffer(max = 3)
        (1..5).forEach { b.append("{\"ts\":$it}") }
        assertEquals(listOf("{\"ts\":3}", "{\"ts\":4}", "{\"ts\":5}"), b.peek(10))
    }
}
