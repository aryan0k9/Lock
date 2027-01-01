package app.lock.vault

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Asks GitHub whether a newer version exists and installs it. Nothing about the user or the hidden
 * files is sent. A required update stops new files from being hidden, but never stops the user from
 * viewing or unhiding what is already there.
 */
object Updater {
    class Info(val code: Int, val name: String, val requiredBelow: Int, val sha256: String, val notes: String, val notesHi: String) {
        val newer get() = code > BuildConfig.VERSION_CODE
        /** Only ever true when there is a newer version to move to. */
        val required get() = newer && BuildConfig.VERSION_CODE < requiredBelow
    }

    private lateinit var app: Context
    private lateinit var prefs: SharedPreferences
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var checking: Job? = null
    private var download: Job? = null

    var info by mutableStateOf<Info?>(null)
        private set
    var asking by mutableStateOf(false)
        private set
    /** Null when nothing is being downloaded. */
    var fraction by mutableStateOf<Float?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private val apk get() = File(app.cacheDir, "update/Lock.apk")

    fun init(context: Context) {
        app = context
        prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
        // Remembered, so a required update stays required while the phone is offline.
        prefs.getString("json", null)?.let { use(runCatching { parse(it) }.getOrNull()) }
        if (info == null) apk.delete()
    }

    /** Runs when the app comes to the front; asks GitHub at most once an hour. */
    fun check() {
        val now = System.currentTimeMillis()
        if (checking?.isActive == true || now - prefs.getLong("checked", 0) in 0 until HOUR) { remind(); return }
        checking = scope.launch {
            try {
                val text = connect("${BuildConfig.UPDATE_INFO}/update.json").run {
                    try { inputStream.use { String(it.readNBytesCompat(64 * 1024)) } } finally { disconnect() }
                }
                val fresh = parse(text)
                prefs.edit().putString("json", text).putLong("checked", now).apply()
                use(fresh)
            } catch (e: Exception) {
                // Offline or GitHub is down: try again next time, and do not bother the user.
            }
            remind()
        }
    }

    private fun use(i: Info?) { info = i?.takeIf { it.newer } }

    private fun remind() {
        val i = info ?: return
        val later = prefs.getInt("laterCode", 0) == i.code && System.currentTimeMillis() - prefs.getLong("laterAt", 0) in 0 until DAY
        if (i.required || !later) asking = true
    }

    fun ask() { asking = true }

    fun dismiss() {
        asking = false
        error = null
        download?.cancel()
        val i = info ?: return
        prefs.edit().putInt("laterCode", i.code).putLong("laterAt", System.currentTimeMillis()).apply()
    }

    private fun parse(text: String): Info {
        val o = JSONObject(text)
        val name = o.getString("versionName")
        val sha = o.getString("sha256").lowercase()
        // The name becomes part of the download address.
        require(name.matches(Regex("[0-9]+(\\.[0-9]+)*")) && sha.matches(Regex("[0-9a-f]{64}")))
        return Info(o.getInt("versionCode"), name, o.optInt("requiredBelow"), sha, o.optString("notes"), o.optString("notes_hi"))
    }

    fun start() {
        val i = info ?: return
        if (download?.isActive == true) return
        error = null
        fraction = 0f
        download = scope.launch {
            try {
                if (!isGood(i)) {
                    fetch(i) { ensureActive() }
                    if (!isGood(i)) throw IOException(app.getString(R.string.update_bad))
                }
                ensureActive()
                install()
            } catch (e: Exception) {
                ensureActive()
                apk.delete()
                error = app.getString(R.string.update_failed, e.message ?: e.javaClass.simpleName)
            } finally {
                fraction = null
            }
        }
    }

    private fun fetch(i: Info, alive: () -> Unit) {
        val c = connect("${BuildConfig.UPDATE_APK}/v${i.name}/Lock.apk")
        try {
            val total = c.contentLengthLong
            if (total > MAX_APK) throw IOException(app.getString(R.string.update_bad))
            apk.parentFile!!.mkdirs()
            apk.outputStream().use { out ->
                c.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        alive()
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (done > MAX_APK) throw IOException(app.getString(R.string.update_bad))
                        out.write(buf, 0, n)
                        if (total > 0) fraction = (done.toFloat() / total).coerceAtMost(1f)
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    /** The bytes GitHub promised, for this app, and newer. Android itself checks the signing key. */
    private fun isGood(i: Info): Boolean {
        if (!apk.exists()) return false
        val d = MessageDigest.getInstance("SHA-256")
        apk.inputStream().use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; d.update(buf, 0, n) }
        }
        if (d.digest().joinToString("") { "%02x".format(it) } != i.sha256) return false
        val p = app.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return false
        @Suppress("DEPRECATION")
        return p.packageName == app.packageName && p.versionCode > BuildConfig.VERSION_CODE
    }

    private fun install() {
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.update", apk)
        app.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            // Clear the task: an installer left open on its permission page would come back instead.
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }

    private fun connect(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 20_000
        c.useCaches = false
        c.setRequestProperty("User-Agent", "Lock") // the default one names the phone model
        if (c.responseCode != 200) { c.disconnect(); throw IOException("HTTP ${c.responseCode}") }
        return c
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > max) throw IOException("Too long")
        }
    }

    private const val HOUR = 3_600_000L
    private const val DAY = 24 * HOUR
    private const val MAX_APK = 200L * 1024 * 1024
}
