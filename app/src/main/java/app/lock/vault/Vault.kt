package app.lock.vault

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaScannerConnection
import android.media.ThumbnailUtils
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.util.Size
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.SecureRandom

class LockApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Vault.init(this)
        Updater.init(this)
    }
}

enum class Kind { IMAGE, VIDEO, AUDIO, OTHER }

fun kindOf(mime: String) = when {
    mime.startsWith("image/") -> Kind.IMAGE
    mime.startsWith("video/") -> Kind.VIDEO
    mime.startsWith("audio/") -> Kind.AUDIO
    else -> Kind.OTHER
}

fun mimeOf(file: File) =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"

class Item(val id: String, val opened: VaultFormat.Opened) {
    val meta get() = opened.meta
    val name get() = meta.path.substringAfterLast('/')
    val kind = kindOf(meta.mime)
}

class Progress(val hiding: Boolean, val index: Int, val total: Int, val fraction: Float)
class Outcome(val hiding: Boolean, val done: Int, val errors: List<String>)

/** The hidden files, and the work of moving files in and out. */
object Vault {
    private lateinit var app: Context
    private lateinit var files: File
    private lateinit var thumbs: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var pins: PinStore
        private set

    /** Null while locked. */
    var master by mutableStateOf<ByteArray?>(null)
        private set
    var items by mutableStateOf<List<Item>?>(null)
        private set
    var damaged by mutableStateOf(0)
        private set
    var progress by mutableStateOf<Progress?>(null)
        private set
    var outcome by mutableStateOf<Outcome?>(null)
    @Volatile private var cancelled = false

    private class Cancelled : Exception()

    fun init(context: Context) {
        app = context
        pins = PinStore(context)
        files = File(context.filesDir, "d").apply { mkdirs() }
        thumbs = File(context.filesDir, "t").apply { mkdirs() }
        // Left over from a run that was killed halfway; the originals were not touched.
        files.listFiles { f -> f.name.endsWith(TMP) }?.forEach { it.delete() }
    }

    fun unlock(key: ByteArray) {
        master = key
        scope.launch { reload() }
    }

    fun lock() {
        master = null
        items = null
    }

    fun cancel() { cancelled = true }

    private fun reload() {
        val key = master ?: return
        var bad = 0
        val list = files.listFiles { f -> !f.name.endsWith(TMP) }.orEmpty().mapNotNull { f ->
            try { Item(f.name, VaultFormat.open(key, f)) } catch (e: Exception) { bad++; null }
        }.sortedByDescending { it.meta.hiddenAt }
        if (master === key) { items = list; damaged = bad }
    }

    fun hide(paths: List<File>) = work(true, paths, { it.length() }, { it.name }) { src, key, onBytes ->
        hideOne(src, key, onBytes)
    }

    fun unhide(list: List<Item>) = work(false, list, { it.meta.size }, { it.name }) { item, _, onBytes ->
        unhideOne(item, onBytes)
    }

    fun delete(list: List<Item>) {
        scope.launch {
            list.forEach { remove(it.id) }
            reload()
        }
    }

    private fun remove(id: String) {
        File(files, id).delete()
        File(thumbs, id).delete()
    }

    private fun <T> work(hiding: Boolean, list: List<T>, size: (T) -> Long, name: (T) -> String,
                         one: (T, ByteArray, (Int) -> Unit) -> Unit) {
        val key = master ?: return
        if (list.isEmpty() || progress != null) return
        cancelled = false
        progress = Progress(hiding, 1, list.size, 0f)
        scope.launch {
            var done = 0
            val errors = mutableListOf<String>()
            try {
                for ((i, x) in list.withIndex()) {
                    // Hiding reads everything twice: once to encrypt, once to verify.
                    val total = (size(x) * if (hiding) 2 else 1).coerceAtLeast(1)
                    var seen = 0L
                    var shown = -1L
                    try {
                        one(x, key) { n ->
                            if (cancelled) throw Cancelled()
                            seen += n
                            val pct = seen * 100 / total
                            if (pct != shown) {
                                shown = pct
                                progress = Progress(hiding, i + 1, list.size, (seen.toFloat() / total).coerceAtMost(1f))
                            }
                        }
                        done++
                    } catch (e: Cancelled) {
                        break
                    } catch (e: Exception) {
                        errors += "${name(x)}: ${e.message ?: e.javaClass.simpleName}"
                    }
                }
            } finally {
                reload()
                progress = null
                outcome = Outcome(hiding, done, errors)
            }
        }
    }

    private fun hideOne(src: File, key: ByteArray, onBytes: (Int) -> Unit) {
        val size = src.length()
        val modified = src.lastModified()
        if (files.usableSpace < size + SPARE) throw IOException(app.getString(R.string.no_space))
        val mime = mimeOf(src)
        val id = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val tmp = File(files, id + TMP)
        val dst = File(files, id)
        try {
            val meta = VaultFormat.Meta(src.path, mime, modified, System.currentTimeMillis())
            val sha = src.inputStream().use { VaultFormat.encrypt(key, it, tmp, meta, onBytes) }
            // Read the hidden copy back in full before the original may go.
            val opened = VaultFormat.open(key, tmp)
            val same = opened.reader().use { it.sha256(onBytes) }.contentEquals(sha)
            if (!same) throw IOException("Verification failed")
            if (opened.meta.size != src.length() || modified != src.lastModified()) throw IOException(app.getString(R.string.changed))
            runCatching { makeThumb(src, kindOf(mime)) }.getOrNull()?.let { bmp ->
                val jpg = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
                runCatching { VaultFormat.encrypt(key, jpg.inputStream(), File(thumbs, id), VaultFormat.Meta("", "", 0, 0)) }
            }
            if (!tmp.renameTo(dst)) throw IOException("Could not store the file")
            syncDir(files)
            src.delete()
            if (src.exists()) throw IOException(app.getString(R.string.cannot_delete))
        } catch (e: Throwable) {
            // Only drop the hidden copy while the original is still there.
            if (src.exists()) { tmp.delete(); remove(id) }
            throw e
        }
        forget(src)
    }

    private fun unhideOne(item: Item, onBytes: (Int) -> Unit) {
        val original = File(item.meta.path)
        val dir = original.parentFile?.takeIf { (it.isDirectory || it.mkdirs()) && it.canWrite() }
            ?: Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        if (dir.usableSpace < item.meta.size + SPARE) throw IOException(app.getString(R.string.no_space))
        var dst = File(dir, original.name)
        var n = 1
        while (!dst.createNewFile()) {
            val ext = original.extension.let { if (it.isEmpty()) "" else ".$it" }
            dst = File(dir, "${original.nameWithoutExtension} (${n++})$ext")
        }
        try {
            FileOutputStream(dst).use { out ->
                item.opened.reader().use { r -> r.forEachChunk { b, len -> out.write(b, 0, len); onBytes(len) } }
                out.fd.sync()
            }
            if (dst.length() != item.meta.size) throw IOException("Could not write the whole file")
        } catch (e: Throwable) {
            dst.delete()
            throw e
        }
        dst.setLastModified(item.meta.modified)
        syncDir(dir)
        remove(item.id)
        MediaScannerConnection.scanFile(app, arrayOf(dst.path), null, null)
    }

    /** Drops the gallery's own record of a file that is gone. */
    private fun forget(src: File) {
        runCatching {
            app.contentResolver.delete(MediaStore.Files.getContentUri("external"),
                "${MediaStore.MediaColumns.DATA}=?", arrayOf(src.path))
        }
        MediaScannerConnection.scanFile(app, arrayOf(src.path), null, null)
    }

    private fun syncDir(dir: File) {
        runCatching {
            val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
            try { Os.fsync(fd) } finally { Os.close(fd) }
        }
    }

    fun makeThumb(src: File, kind: Kind): Bitmap? = when (kind) {
        Kind.IMAGE -> if (Build.VERSION.SDK_INT >= 28) decode(ImageDecoder.createSource(src), THUMB) else decodeOld(THUMB) { src.inputStream() }
        Kind.VIDEO ->
            if (Build.VERSION.SDK_INT >= 29) ThumbnailUtils.createVideoThumbnail(src, Size(THUMB, THUMB), null)
            else @Suppress("DEPRECATION") ThumbnailUtils.createVideoThumbnail(src.path, MediaStore.Video.Thumbnails.MINI_KIND)
        else -> null
    }

    fun loadThumb(item: Item): Bitmap? {
        val f = File(thumbs, item.id)
        val key = master
        if (key == null || !f.exists()) return null
        val jpg = VaultFormat.open(key, f).reader().use { it.readAll() }
        return BitmapFactory.decodeByteArray(jpg, 0, jpg.size)
    }

    fun loadImage(item: Item): Bitmap {
        val bytes = item.opened.reader().use { it.readAll() }
        return if (Build.VERSION.SDK_INT >= 28) decode(ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)), 3000)
        else decodeOld(3000) { bytes.inputStream() }
    }

    /** Android 8 has no ImageDecoder: scale and rotate by hand. */
    private fun decodeOld(max: Int, open: () -> InputStream): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, o) }
        o.inJustDecodeBounds = false
        o.inSampleSize = 1
        while (maxOf(o.outWidth, o.outHeight) / o.inSampleSize > max) o.inSampleSize *= 2
        val bmp = open().use { BitmapFactory.decodeStream(it, null, o) } ?: throw IOException("Not an image")
        val turn = runCatching {
            open().use { ExifInterface(it) }.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val degrees = when (turn) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
    }

    @RequiresApi(28)
    private fun decode(source: ImageDecoder.Source, max: Int): Bitmap =
        ImageDecoder.decodeBitmap(source) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val w = info.size.width
            val h = info.size.height
            val big = maxOf(w, h)
            if (big > max) d.setTargetSize((w.toLong() * max / big).toInt().coerceAtLeast(1), (h.toLong() * max / big).toInt().coerceAtLeast(1))
        }

    private const val TMP = ".tmp"
    private const val THUMB = 384
    private const val SPARE = 20L * 1024 * 1024
}
