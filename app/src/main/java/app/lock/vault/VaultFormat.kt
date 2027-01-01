package app.lock.vault

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * On-disk format of a hidden file. Every byte is random or AES-256-GCM output, so nothing in the
 * file says what it is.
 *
 *   salt (32) | metadata block (8192 + 16 tag) | data chunks (64 KiB + 16 tag each)
 *
 * Each file has its own key, derived from the master key and the salt. Data is chunked so a video
 * can be played and seeked without writing a decrypted copy anywhere.
 */
object VaultFormat {
    const val CHUNK = 64 * 1024
    private const val TAG = 16
    private const val SALT = 32
    private const val META = 8192
    const val HEADER = SALT + META + TAG

    data class Meta(val path: String, val mime: String, val modified: Long, val hiddenAt: Long, val size: Long = 0)

    class Opened(val file: File, val meta: Meta, private val key: SecretKeySpec) {
        fun reader() = Reader(file, key, meta.size)
    }

    private fun fileKey(master: ByteArray, salt: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(master, "HmacSHA256"))
        mac.update("lock-file-v1".toByteArray())
        return SecretKeySpec(mac.doFinal(salt), "AES")
    }

    /** Unique per (domain, index) within a file; the file key itself is never reused. */
    private fun nonce(domain: Int, index: Long) =
        GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(domain).putLong(index).array())

    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")

    private fun diskSize(size: Long) = HEADER + size + (size + CHUNK - 1) / CHUNK * TAG

    /**
     * Encrypts [input] into [out] and returns the SHA-256 of the plain data. The metadata block is
     * written last, so a file that was interrupted halfway can never be opened as a valid one.
     */
    fun encrypt(master: ByteArray, input: InputStream, out: File, meta: Meta, onBytes: (Int) -> Unit = {}): ByteArray {
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val key = fileKey(master, salt)
        val digest = MessageDigest.getInstance("SHA-256")
        val c = cipher()
        RandomAccessFile(out, "rw").use { raf ->
            raf.setLength(0)
            raf.write(salt)
            raf.seek(HEADER.toLong())
            val plain = ByteArray(CHUNK)
            val sealed = ByteArray(CHUNK + TAG)
            var index = 0L
            var size = 0L
            while (true) {
                var n = 0
                while (n < CHUNK) {
                    val r = input.read(plain, n, CHUNK - n)
                    if (r < 0) break
                    n += r
                }
                if (n == 0) break
                digest.update(plain, 0, n)
                c.init(Cipher.ENCRYPT_MODE, key, nonce(0, index++))
                raf.write(sealed, 0, c.doFinal(plain, 0, n, sealed, 0))
                size += n
                onBytes(n)
                if (n < CHUNK) break
            }
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).run {
                writeLong(size); writeLong(meta.modified); writeLong(meta.hiddenAt)
                writeUTF(meta.mime); writeUTF(meta.path)
            }
            if (bytes.size() > META) throw IOException("File path is too long")
            c.init(Cipher.ENCRYPT_MODE, key, nonce(1, 0))
            raf.seek(SALT.toLong())
            raf.write(c.doFinal(bytes.toByteArray().copyOf(META)))
            raf.fd.sync()
        }
        return digest.digest()
    }

    /** Throws if the key is wrong or the file was damaged or cut short. */
    fun open(master: ByteArray, file: File): Opened {
        val header = ByteArray(HEADER)
        val length = RandomAccessFile(file, "r").use { it.readFully(header); it.length() }
        val key = fileKey(master, header.copyOf(SALT))
        val c = cipher()
        c.init(Cipher.DECRYPT_MODE, key, nonce(1, 0))
        val d = DataInputStream(ByteArrayInputStream(c.doFinal(header, SALT, META + TAG)))
        val size = d.readLong()
        val modified = d.readLong()
        val hiddenAt = d.readLong()
        val mime = d.readUTF()
        val meta = Meta(d.readUTF(), mime, modified, hiddenAt, size)
        if (length != diskSize(size)) throw IOException("File is incomplete")
        return Opened(file, meta, key)
    }

    class Reader(file: File, private val key: SecretKeySpec, val size: Long) : Closeable {
        private val raf = RandomAccessFile(file, "r")
        private val c = cipher()
        private val sealed = ByteArray(CHUNK + TAG)
        private val plain = ByteArray(CHUNK)
        private var loaded = -1L

        /** Returns the number of bytes read, or -1 at the end. */
        @Synchronized
        fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (pos >= size) return -1
            val index = pos / CHUNK
            val inChunk = minOf(CHUNK.toLong(), size - index * CHUNK).toInt()
            if (index != loaded) {
                loaded = -1
                raf.seek(HEADER + index * (CHUNK + TAG))
                raf.readFully(sealed, 0, inChunk + TAG)
                c.init(Cipher.DECRYPT_MODE, key, nonce(0, index))
                c.doFinal(sealed, 0, inChunk + TAG, plain, 0)
                loaded = index
            }
            val from = (pos % CHUNK).toInt()
            val n = minOf(len, inChunk - from)
            System.arraycopy(plain, from, buf, off, n)
            return n
        }

        fun forEachChunk(block: (ByteArray, Int) -> Unit) {
            val buf = ByteArray(CHUNK)
            var pos = 0L
            while (pos < size) {
                val n = read(pos, buf, 0, CHUNK)
                if (n < 0) throw EOFException()
                block(buf, n)
                pos += n
            }
        }

        fun sha256(onBytes: (Int) -> Unit = {}): ByteArray {
            val d = MessageDigest.getInstance("SHA-256")
            forEachChunk { b, n -> d.update(b, 0, n); onBytes(n) }
            return d.digest()
        }

        fun readAll(): ByteArray {
            val out = ByteArray(Math.toIntExact(size))
            var at = 0
            forEachChunk { b, n -> System.arraycopy(b, 0, out, at, n); at += n }
            return out
        }

        @Synchronized
        override fun close() = raf.close()
    }
}
