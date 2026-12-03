package fi.kuvatasku

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Android-independent archive encryption; shared by the app and host regression tests. */
object TransferCipher {
    private const val FORMAT_VERSION = 1
    private const val PBKDF2_ITERATIONS = 240_000
    private const val MAX_ARCHIVE_BYTES = 128 * 1024 * 1024
    private val MAGIC = byteArrayOf('K'.code.toByte(), 'T'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12

    fun encodeEncrypted(plain: ByteArray, password: CharArray): ByteArray {
        require(password.size >= 8) { "Käytä vähintään 8 merkin salasanaa." }
        require(plain.size <= MAX_ARCHIVE_BYTES) { "Varmuuskopio on liian suuri." }
        val salt = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
        val iv = ByteArray(IV_BYTES).also(SecureRandom()::nextBytes)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        key.fill(0)

        val encrypted = cipher.doFinal(plain)
        return ByteArrayOutputStream().also { bytes -> DataOutputStream(bytes).use { stream ->
            stream.write(MAGIC); stream.writeByte(FORMAT_VERSION); stream.write(salt); stream.write(iv); stream.writeInt(encrypted.size); stream.write(encrypted)
            stream.flush()
        } }.toByteArray()
    }

    fun readEncrypted(input: InputStream, password: CharArray): ByteArray {
        val bytes = readBounded(input)
        val stream = DataInputStream(bytes.inputStream())
        val magic = ByteArray(MAGIC.size); stream.readFully(magic)
        require(magic.contentEquals(MAGIC)) { "Tiedosto ei ole KuvaTaskun salattu varmuuskopio." }
        require(stream.readUnsignedByte() == FORMAT_VERSION) { "Varmuuskopion salausta ei tueta tässä sovellusversiossa." }
        val salt = ByteArray(SALT_BYTES); stream.readFully(salt)
        val iv = ByteArray(IV_BYTES); stream.readFully(iv)
        val size = stream.readInt()
        // GCM appends a 16-byte authentication tag to the bounded plaintext.
        require(size in 16..(MAX_ARCHIVE_BYTES + 16) && size == stream.available()) { "Varmuuskopiotiedosto on puutteellinen tai liian suuri." }
        val encrypted = ByteArray(size); stream.readFully(encrypted)
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        key.fill(0)
        val plain = try { cipher.doFinal(encrypted) } catch (_: AEADBadTagException) {
            throw IllegalArgumentException("Salasana on väärä tai varmuuskopio on vioittunut.")
        }
        require(plain.size <= MAX_ARCHIVE_BYTES) { "Varmuuskopio on liian suuri." }
        return plain
    }

    private fun readBounded(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val block = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(block)
            if (count < 0) break
            total += count
            require(total <= MAX_ARCHIVE_BYTES + 128) { "Varmuuskopio on liian suuri." }
            output.write(block, 0, count)
        }
        return output.toByteArray()
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

}
