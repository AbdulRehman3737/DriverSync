package com.drivesync.ai.carlink

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Pairing between the phone and a car display.
 * The phone shows a 6-digit code for [CODE_TTL_MS]; the display sends it back once and gets a
 * long-lived token. Only SHA-256 hashes of tokens are stored. A code allows [MAX_ATTEMPTS] tries.
 */
class CarPairing(
    private val store: TokenStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    interface TokenStore {
        var tokenHashes: Set<String>
    }

    @Volatile var code: String? = null
        private set
    @Volatile var codeExpiresAt: Long = 0
        private set
    private var attempts = 0

    @Synchronized
    fun newCode(): String {
        val c = (random.nextInt(900_000) + 100_000).toString()
        code = c
        codeExpiresAt = now() + CODE_TTL_MS
        attempts = 0
        return c
    }

    @Synchronized
    fun cancelCode() {
        code = null
    }

    /** Returns a new token if [attempt] matches the current code, else null. The code is single-use. */
    @Synchronized
    fun pair(attempt: String): String? {
        val c = code ?: return null
        if (now() > codeExpiresAt) {
            code = null
            return null
        }
        if (!MessageDigest.isEqual(c.toByteArray(), attempt.trim().toByteArray())) {
            if (++attempts >= MAX_ATTEMPTS) code = null
            return null
        }
        code = null
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        store.tokenHashes = store.tokenHashes + hash(token)
        return token
    }

    fun isValid(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        val h = hash(token).toByteArray()
        return store.tokenHashes.any { MessageDigest.isEqual(it.toByteArray(), h) }
    }

    val pairedCount: Int get() = store.tokenHashes.size

    fun forgetAll() {
        store.tokenHashes = emptySet()
    }

    companion object {
        const val CODE_TTL_MS = 5 * 60_000L
        const val MAX_ATTEMPTS = 5

        fun hash(token: String): String =
            MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
