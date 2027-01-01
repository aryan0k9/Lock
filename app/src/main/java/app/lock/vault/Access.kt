package app.lock.vault

import android.annotation.SuppressLint
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.MatrixCursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Feeds the player straight from the encrypted file; nothing decrypted touches the disk. */
@OptIn(UnstableApi::class)
class VaultDataSource(private val item: Item) : BaseDataSource(false) {
    private var reader: VaultFormat.Reader? = null
    private var uri: Uri? = null
    private var pos = 0L
    private var left = 0L

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        uri = spec.uri
        reader = item.opened.reader()
        pos = spec.position
        left = (item.meta.size - pos).coerceAtLeast(0)
        if (spec.length != C.LENGTH_UNSET.toLong()) left = minOf(left, spec.length)
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val n = reader!!.read(pos, buffer, offset, minOf(length.toLong(), left).toInt())
        if (n < 0) return C.RESULT_END_OF_INPUT
        pos += n
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        val r = reader ?: return
        reader = null
        uri = null
        r.close()
        transferEnded()
    }
}

/**
 * Lets one chosen app read one hidden file (a PDF, say). The data is decrypted on the fly through a
 * proxy descriptor, and only for files the user opened since the last unlock.
 */
class OpenProvider : ContentProvider() {
    companion object {
        private val shared = ConcurrentHashMap<String, Item>()

        fun share(context: Context, item: Item): Uri {
            val token = UUID.randomUUID().toString()
            shared[token] = item
            return Uri.parse("content://${context.packageName}.open/$token")
        }

        fun revokeAll() = shared.clear()
    }

    private val handler by lazy { Handler(HandlerThread("open").apply { start() }.looper) }

    private fun find(uri: Uri) = shared[uri.lastPathSegment ?: ""]

    override fun onCreate() = true
    override fun getType(uri: Uri) = find(uri)?.meta?.mime

    @SuppressLint("Recycle")
    override fun query(uri: Uri, projection: Array<String>?, s: String?, a: Array<String>?, o: String?): MatrixCursor? {
        val item = find(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(cols).apply {
            addRow(cols.map {
                when (it) {
                    OpenableColumns.DISPLAY_NAME -> item.name
                    OpenableColumns.SIZE -> item.meta.size
                    else -> null
                }
            })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val item = find(uri) ?: throw FileNotFoundException()
        if (mode != "r") throw SecurityException("Read only")
        val reader = item.opened.reader()
        return context!!.getSystemService(StorageManager::class.java).openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY,
            object : ProxyFileDescriptorCallback() {
                override fun onGetSize() = reader.size
                override fun onRead(offset: Long, size: Int, data: ByteArray): Int = try {
                    var n = 0
                    while (n < size) {
                        val r = reader.read(offset + n, data, n, size - n)
                        if (r < 0) break
                        n += r
                    }
                    n
                } catch (e: Exception) {
                    throw ErrnoException("read", OsConstants.EIO)
                }
                override fun onRelease() = reader.close()
            }, handler)
    }

    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
}
