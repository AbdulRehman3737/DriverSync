package com.drivesync.ai.carlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class MiniHttpTest {
    private fun read(raw: String) = MiniHttp.read(raw.byteInputStream(Charsets.ISO_8859_1))

    @Test
    fun parsesRequestLineHeadersQueryAndBody() {
        val r = read("POST /pair?x=1&name=Car%20One HTTP/1.1\r\nHost: a\r\nAuthorization: Bearer abc\r\nContent-Length: 15\r\n\r\n{\"code\":\"1234\"}")
        assertEquals("POST", r.method)
        assertEquals("/pair", r.path)
        assertEquals(mapOf("x" to "1", "name" to "Car One"), r.query)
        assertEquals("abc", r.bearer)
        assertEquals("{\"code\":\"1234\"}", String(r.body))
    }

    @Test
    fun requestWithoutBody() {
        val r = read("GET /state HTTP/1.1\r\nHost: a\r\n\r\n")
        assertEquals("/state", r.path)
        assertEquals(0, r.body.size)
        assertNull(r.bearer)
    }

    @Test(expected = MiniHttp.BadRequest::class)
    fun rejectsLargeBodies() {
        read("POST /pair HTTP/1.1\r\nContent-Length: 999999\r\n\r\n")
    }

    @Test(expected = MiniHttp.BadRequest::class)
    fun rejectsGarbage() {
        read("hello\r\n\r\n")
    }

    @Test
    fun writesResponse() {
        val out = ByteArrayOutputStream()
        MiniHttp.write(out, MiniHttp.Response.error(401, "Not \"paired\""))
        val text = out.toString("ISO-8859-1")
        assertTrue(text.startsWith("HTTP/1.1 401 Unauthorized\r\n"))
        assertTrue(text.contains("Content-Length: 26\r\n"))
        assertTrue(text.endsWith("{\"error\":\"Not \\\"paired\\\"\"}"))
    }
}

class CarPairingTest {
    private class Memory : CarPairing.TokenStore {
        override var tokenHashes: Set<String> = emptySet()
    }

    private var clock = 1_000L
    private val store = Memory()
    private val pairing = CarPairing(store, now = { clock })

    @Test
    fun correctCodeGivesTokenOnce() {
        val code = pairing.newCode()
        assertEquals(6, code.length)
        val token = pairing.pair(code)
        assertNotNull(token)
        assertTrue(pairing.isValid(token))
        assertEquals(1, pairing.pairedCount)
        assertFalse(store.tokenHashes.contains(token)) // only the hash is stored
        assertNull(pairing.pair(code)) // single use
    }

    @Test
    fun expiredCodeFails() {
        val code = pairing.newCode()
        clock += CarPairing.CODE_TTL_MS + 1
        assertNull(pairing.pair(code))
    }

    @Test
    fun tooManyWrongAttemptsBurnTheCode() {
        val code = pairing.newCode()
        val wrong = if (code == "111111") "222222" else "111111"
        repeat(CarPairing.MAX_ATTEMPTS) { assertNull(pairing.pair(wrong)) }
        assertNull(pairing.pair(code))
    }

    @Test
    fun forgetAllRevokesTokens() {
        val token = pairing.pair(pairing.newCode())
        pairing.forgetAll()
        assertFalse(pairing.isValid(token))
        assertFalse(pairing.isValid(null))
    }
}
