package de.kiwi.storage.infrastructure.local

import de.kiwi.api.application.service.ClockProvider
import de.kiwi.storage.infrastructure.local.LocalFileTokenService.FileAccessToken
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Default [LocalFileTokenService] generating compact, URL-safe tokens of the form `{payload}.{signature}`:
 * - `payload` is the Base64URL-encoded string `v1:{fileUuid}:{expiresOnEpochSeconds}`
 * - `signature` is the Base64URL-encoded HMAC-SHA256 of the encoded payload, using the configured secret key
 *
 * Tokens are stateless, so all application instances sharing the same secret key accept each other's tokens.
 */
class HmacLocalFileTokenService(
    secretKey: ByteArray,
    private val clockProvider: ClockProvider,
) : LocalFileTokenService {

    private val key = SecretKeySpec(secretKey.copyOf(), HMAC_ALGORITHM)

    init {
        require(secretKey.size >= MIN_SECRET_KEY_BYTES) {
            "Local file token secret key must have at least ${MIN_SECRET_KEY_BYTES * 8} bits"
        }
    }

    companion object {
        const val HMAC_ALGORITHM = "HmacSHA256"
        const val MIN_SECRET_KEY_BYTES = 32

        private const val TOKEN_VERSION = "v2"
        private val encoder = Base64.getUrlEncoder().withoutPadding()
        private val decoder = Base64.getUrlDecoder()
    }

    private fun encodeBase64(content: String): String {
        return encoder.encodeToString(content.toByteArray(Charsets.UTF_8))
    }

    private fun decodeBase64(encoded: String): ByteArray? {
        return try {
            decoder.decode(encoded)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    override fun generateToken(fileUuid: UUID, filename: String, duration: Duration): FileAccessToken {
        val clock = clockProvider.clock()
        val expiresOn = Instant.now(clock).plus(duration)
        val tokenContent = TokenContent(
            version = TOKEN_VERSION,
            fileUuid = fileUuid,
            filename = filename,
            expiresOn = expiresOn,
        )

        val token = tokenContent.encodeAndSign()
        return FileAccessToken(token, expiresOn)
    }

    override fun verifyToken(token: String, fileUuid: UUID, filename: String): Boolean {
        val clock = clockProvider.clock()
        val tokenContent = decodeAndValidateToken(token) ?: return false
        return tokenContent.verify(fileUuid, filename, clock)
    }

    private fun signatureOf(payload: String): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(key)
        return mac.doFinal(payload.toByteArray())
    }

    private fun decodeAndValidateToken(token: String): TokenContent? {
        // Split payload and signature by "."
        val (encodedPayload, encodedSignature) = token.split('.').takeIf { it.size == 2 } ?: return null

        // Verify signature before interpreting the payload, using a constant-time comparison
        val expectedSignature = signatureOf(encodedPayload)
        val actualSignature = decodeBase64(encodedSignature) ?: return null
        if (!MessageDigest.isEqual(expectedSignature, actualSignature)) return null

        // Decode and interpret payload from ":" separated fields
        val payload = decodeBase64(encodedPayload) ?: return null
        val (version, fileUuidString, encodedFilename, expiresOnString) =
            payload.decodeToString().split(':').takeIf { it.size == 4 } ?: return null

        val filename = decodeBase64(encodedFilename)?.decodeToString() ?: return null
        val expiresOnEpochSecond = expiresOnString.toLongOrNull() ?: return null
        return TokenContent(
            version = version,
            fileUuid = UUID.fromString(fileUuidString),
            filename = filename,
            expiresOn = Instant.ofEpochSecond(expiresOnEpochSecond),
        )
    }

    private inner class TokenContent(
        val version: String,
        val fileUuid: UUID,
        val filename: String,
        val expiresOn: Instant,
    ) {
        fun encode(): String {
            val encodedFilename = encodeBase64(filename)
            val payload = listOf(version, fileUuid, encodedFilename, expiresOn.epochSecond).joinToString(":")
            return encodeBase64(payload)
        }

        fun encodeAndSign(): String {
            val encodedPayload = encode()
            val signature = signatureOf(encodedPayload)
            val encodedSignature = encoder.encodeToString(signature)
            return "$encodedPayload.$encodedSignature"
        }

        fun verify(expectedFileUuid: UUID, expectedFilename: String, clock: Clock): Boolean {
            val now = Instant.now(clock)
            return version == TOKEN_VERSION &&
                    expectedFileUuid == fileUuid &&
                    expectedFilename == filename &&
                    now.isBefore(expiresOn)
        }
    }
}
