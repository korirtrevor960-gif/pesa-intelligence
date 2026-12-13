package ke.pesa.intelligence.core.common

import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Passphrase-encrypted backup container: MAGIC | iterations(4) | salt(16) | iv(12) | AES-256-GCM ciphertext.
 * The key is derived with PBKDF2-HMAC-SHA256. A wrong passphrase or any tampering fails authentication.
 */
object BackupCrypto {
    private val MAGIC = "PESABK1".toByteArray(Charsets.US_ASCII)
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    const val DEFAULT_ITERATIONS = 210_000
    private val random = SecureRandom()

    class BadPassphraseOrCorrupt : Exception("Wrong passphrase or the backup file is damaged")
    class NotABackup : Exception("This file is not a Pesa Intelligence backup")

    fun encrypt(passphrase: CharArray, plaintext: ByteArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        require(passphrase.isNotEmpty()) { "Passphrase must not be empty" }
        val salt = ByteArray(SALT_LEN).also(random::nextBytes)
        val iv = ByteArray(IV_LEN).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(passphrase, salt, iterations), GCMParameterSpec(128, iv))
        cipher.updateAAD(MAGIC)
        val ct = cipher.doFinal(plaintext)
        val iter = java.nio.ByteBuffer.allocate(4).putInt(iterations).array()
        return MAGIC + iter + salt + iv + ct
    }

    fun decrypt(passphrase: CharArray, data: ByteArray): ByteArray {
        val header = MAGIC.size + 4 + SALT_LEN + IV_LEN
        if (data.size < header + 16 || !data.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) throw NotABackup()
        val iterations = java.nio.ByteBuffer.wrap(data, MAGIC.size, 4).int
        if (iterations !in 10_000..5_000_000) throw NotABackup()
        val salt = data.copyOfRange(MAGIC.size + 4, MAGIC.size + 4 + SALT_LEN)
        val iv = data.copyOfRange(MAGIC.size + 4 + SALT_LEN, header)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(passphrase, salt, iterations), GCMParameterSpec(128, iv))
            cipher.updateAAD(MAGIC)
            cipher.doFinal(data, header, data.size - header)
        } catch (e: GeneralSecurityException) {
            throw BadPassphraseOrCorrupt()
        }
    }

    private fun key(passphrase: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase, salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }
}
