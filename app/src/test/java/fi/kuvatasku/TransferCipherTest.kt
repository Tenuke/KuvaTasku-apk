package fi.kuvatasku

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

class TransferCipherTest {
    private val password get() = "Testi-salasana-123".toCharArray()
    private val payload get() = "{\"title\":\"Perämoottori Yamaha – huolto\",\"tags\":[\"öljy\",\"Testikuva\"],\"text\":\"Talvisäilytys\\nToinen rivi\"}".toByteArray(Charsets.UTF_8)
    private fun archive() = TransferCipher.encodeEncrypted(payload, password)
    private fun rejects(bytes: ByteArray, secret: CharArray = password) {
        assertTrue("Archive must be rejected", runCatching { TransferCipher.readEncrypted(ByteArrayInputStream(bytes), secret) }.isFailure)
    }
    @Test fun unicodeAndBinaryPayloadSurviveRoundTrip() {
        listOf(payload, ByteArray(4096) { it.toByte() }, byteArrayOf()).forEach { original ->
            val encrypted = TransferCipher.encodeEncrypted(original, password)
            assertArrayEquals(original, TransferCipher.readEncrypted(encrypted.inputStream(), password))
        }
    }
    @Test fun samePayloadUsesFreshSaltAndNonce() {
        val first = archive(); val second = archive()
        assertFalse(first.contentEquals(second))
        assertFalse(first.copyOfRange(5, 33).contentEquals(second.copyOfRange(5, 33)))
    }
    @Test fun wrongPasswordAndChangedCiphertextAreRejected() {
        val original = archive()
        rejects(original, "Wrong-password".toCharArray())
        rejects(original.copyOf().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() })
    }
    @Test fun modifiedSaltAndNonceAreRejected() {
        val original = archive()
        listOf(5, 21).forEach { position -> rejects(original.copyOf().apply { this[position] = (this[position].toInt() xor 1).toByte() }) }
    }
    @Test fun unknownMagicAndFormatVersionAreRejected() {
        val original = archive()
        rejects(original.copyOf().apply { this[0] = 0 })
        rejects(original.copyOf().apply { this[4] = 2 })
    }
    @Test fun truncatedHeadersAndPayloadAreRejected() {
        val original = archive()
        listOf(0, 3, 5, 20, 32, 36, original.size - 1).forEach { rejects(original.copyOf(it)) }
    }
    @Test fun trailingBytesAndInvalidDeclaredLengthsAreRejected() {
        val original = archive()
        rejects(original + byteArrayOf(0))
        listOf(-1, 0, Int.MAX_VALUE).forEach { length ->
            val changed = original.copyOf()
            val bytes = ByteArrayOutputStream().also { DataOutputStream(it).writeInt(length) }.toByteArray()
            bytes.copyInto(changed, 33)
            rejects(changed)
        }
    }
    @Test fun shortExportPasswordIsRejected() {
        assertTrue(runCatching { TransferCipher.encodeEncrypted(payload, "short".toCharArray()) }.exceptionOrNull() is IllegalArgumentException)
    }
    @Test fun archiveCanBeReadAgainWithoutChangingItsBytes() {
        val encrypted = archive(); val before = encrypted.copyOf()
        repeat(2) { assertArrayEquals(payload, TransferCipher.readEncrypted(encrypted.inputStream(), password)) }
        assertArrayEquals(before, encrypted)
    }
}
