package app.lock.vault

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.random.Random

class VaultFormatTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = Random(1).nextBytes(32)
    private val meta = VaultFormat.Meta("/sdcard/DCIM/छुट्टी 1.mp4", "video/mp4", 123L, 456L)

    private fun hide(data: ByteArray): File = tmp.newFile().also {
        val sha = VaultFormat.encrypt(key, data.inputStream(), it, meta)
        assertArrayEquals(MessageDigest.getInstance("SHA-256").digest(data), sha)
    }

    @Test fun roundTripAtChunkBoundaries() {
        val c = VaultFormat.CHUNK
        for (n in listOf(0, 1, c - 1, c, c + 1, 3 * c, 5 * c + 77)) {
            val data = Random(n).nextBytes(n)
            val o = VaultFormat.open(key, hide(data))
            assertEquals(meta.copy(size = n.toLong()), o.meta)
            o.reader().use { assertArrayEquals(data, it.readAll()) }
        }
    }

    @Test fun randomSeeks() {
        val data = Random(7).nextBytes(400_000)
        VaultFormat.open(key, hide(data)).reader().use { r ->
            val rnd = Random(3)
            repeat(500) {
                val pos = rnd.nextInt(data.size)
                val buf = ByteArray(1 + rnd.nextInt(5000))
                val n = r.read(pos.toLong(), buf, 0, buf.size)
                assertTrue(n > 0)
                assertArrayEquals(data.copyOfRange(pos, pos + n), buf.copyOf(n))
            }
            assertEquals(-1, r.read(data.size.toLong(), ByteArray(4), 0, 4))
        }
    }

    @Test fun nothingReadableOnDisk() {
        val f = hide("ftypmp42 secret secret".repeat(5000).toByteArray())
        val raw = f.readBytes().toString(Charsets.ISO_8859_1)
        for (s in listOf("ftyp", "secret", "mp4", "sdcard")) assertFalse(s, raw.contains(s))
    }

    @Test fun wrongKeyTamperAndTruncationAreRejected() {
        val data = Random(9).nextBytes(200_000)
        val f = hide(data)
        assertThrows(Exception::class.java) { VaultFormat.open(Random(2).nextBytes(32), f) }

        val cut = tmp.newFile().also { it.writeBytes(f.readBytes().copyOf(f.length().toInt() - 100)) }
        assertThrows(Exception::class.java) { VaultFormat.open(key, cut) }

        RandomAccessFile(f, "rw").use { it.seek(VaultFormat.HEADER + 100L); val b = it.read(); it.seek(VaultFormat.HEADER + 100L); it.write(b xor 1) }
        VaultFormat.open(key, f).reader().use { r -> assertThrows(Exception::class.java) { r.readAll() } }
    }
}
