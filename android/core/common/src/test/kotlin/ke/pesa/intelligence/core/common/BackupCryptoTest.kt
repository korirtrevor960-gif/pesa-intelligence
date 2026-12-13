package ke.pesa.intelligence.core.common

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class BackupCryptoTest {
    private val pass = "correct horse battery".toCharArray()
    private val data = "{\"transactions\":[{\"amount\":150000}]}".toByteArray()
    private val fast = 10_000

    @Test fun roundTrips() {
        assertContentEquals(data, BackupCrypto.decrypt(pass, BackupCrypto.encrypt(pass, data, fast)))
    }

    @Test fun ciphertextDoesNotContainPlaintextAndDiffersEachTime() {
        val a = BackupCrypto.encrypt(pass, data, fast)
        val b = BackupCrypto.encrypt(pass, data, fast)
        assertFalse(String(a, Charsets.ISO_8859_1).contains("transactions"))
        assertNotEquals(a.toList(), b.toList())
    }

    @Test fun wrongPassphraseFails() {
        val enc = BackupCrypto.encrypt(pass, data, fast)
        assertFailsWith<BackupCrypto.BadPassphraseOrCorrupt> { BackupCrypto.decrypt("wrong".toCharArray(), enc) }
    }

    @Test fun tamperingIsDetected() {
        val enc = BackupCrypto.encrypt(pass, data, fast)
        enc[enc.size - 3] = (enc[enc.size - 3].toInt() xor 1).toByte()
        assertFailsWith<BackupCrypto.BadPassphraseOrCorrupt> { BackupCrypto.decrypt(pass, enc) }
    }

    @Test fun nonBackupFilesAreRejected() {
        assertFailsWith<BackupCrypto.NotABackup> { BackupCrypto.decrypt(pass, "hello".toByteArray()) }
        assertFailsWith<BackupCrypto.NotABackup> { BackupCrypto.decrypt(pass, ByteArray(100)) }
    }

    @Test fun emptyPassphraseIsRejected() {
        assertTrue(runCatching { BackupCrypto.encrypt(CharArray(0), data, fast) }.isFailure)
    }
}
