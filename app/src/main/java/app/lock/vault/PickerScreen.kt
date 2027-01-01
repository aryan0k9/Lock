package app.lock.vault

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.text.format.Formatter
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun rememberStorageAccess(): () -> Boolean {
    val context = LocalContext.current
    return {
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }
}

@Composable
fun AccessDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        onClose()
        // After a second "deny" Android stops asking, so the settings page is the only way left.
        if (!granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE) == false)
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.access_title)) },
        text = { Text(stringResource(if (Build.VERSION.SDK_INT >= 30) R.string.access_info else R.string.access_info_old), Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = {
            TextButton({
                if (Build.VERSION.SDK_INT >= 30) {
                    onClose()
                    try {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")))
                    } catch (e: ActivityNotFoundException) {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else ask.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }) { Text(stringResource(if (Build.VERSION.SDK_INT >= 30) R.string.access_go else R.string.ok)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

private class Media(val uri: Uri, val file: File, val kind: Kind)

private fun queryMedia(context: Context, kind: Kind): List<Media> {
    val base = if (kind == Kind.IMAGE) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    val out = mutableListOf<Media>()
    context.contentResolver.query(base, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA),
        null, null, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { c ->
        while (c.moveToNext()) {
            val path = c.getString(1) ?: continue
            out += Media(ContentUris.withAppendedId(base, c.getLong(0)), File(path), kind)
        }
    }
    return out
}

private fun mediaThumb(context: Context, m: Media): Bitmap? =
    if (Build.VERSION.SDK_INT >= 29) context.contentResolver.loadThumbnail(m.uri, Size(300, 300), null)
    else Vault.makeThumb(m.file, m.kind)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PickerScreen() {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var picked by remember { mutableStateOf(emptySet<File>()) }
    val toggle = { f: File -> picked = if (f in picked) picked - f else picked + f }
    BackHandler { Nav.screen = Screen.Home }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.choose)) },
                navigationIcon = { Action(R.drawable.ic_back, R.string.back) { Nav.screen = Screen.Home } },
            )
        },
        bottomBar = {
            if (picked.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Button({ Vault.hide(picked.toList()); Nav.screen = Screen.Home },
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp, 12.dp)) {
                    Text(stringResource(R.string.hide_n, picked.size))
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            PrimaryTabRow(tab) {
                listOf(R.string.photos, R.string.videos, R.string.files).forEachIndexed { i, label ->
                    Tab(tab == i, { tab = i }, text = { Text(stringResource(label)) })
                }
            }
            if (tab == 2) FileBrowser(picked, toggle)
            else key(tab) {
                val list by produceState<List<Media>?>(null) {
                    value = withContext(Dispatchers.IO) { queryMedia(context, if (tab == 0) Kind.IMAGE else Kind.VIDEO) }
                }
                val l = list
                when {
                    l == null -> Centered { CircularProgressIndicator() }
                    l.isEmpty() -> Centered { Text(stringResource(R.string.empty_picker)) }
                    else -> LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(4.dp)) {
                        items(l, key = { it.uri.toString() }) { m ->
                            Cell(m.uri.toString(), m.file.name, m.kind, m.file in picked, { mediaThumb(context, m) },
                                { toggle(m.file) }, { toggle(m.file) })
                        }
                    }
                }
            }
        }
    }
}

/** Internal storage plus any SD card. */
private fun storageRoots(context: Context) =
    context.getExternalFilesDirs(null).filterNotNull().map { File(it.path.substringBefore("/Android/")) }

@Composable
private fun FileBrowser(picked: Set<File>, toggle: (File) -> Unit) {
    val context = LocalContext.current
    val roots = remember { storageRoots(context) }
    var dir by remember { mutableStateOf(roots.singleOrNull()) }
    val up = dir?.let { d -> if (d in roots) null else d.parentFile }
    val canGoUp = dir != null && (up != null || roots.size > 1)
    BackHandler(canGoUp) { dir = up }

    val list by produceState(emptyList<File>(), dir) {
        val d = dir
        value = if (d == null) roots else withContext(Dispatchers.IO) {
            d.listFiles().orEmpty().sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        }
    }
    Column {
        ListItem(
            headlineContent = { Text(dir?.let { if (it in roots) stringResource(R.string.storage) else it.name } ?: stringResource(R.string.storage), maxLines = 1) },
            leadingContent = { if (canGoUp) Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) },
            modifier = Modifier.clickable(canGoUp) { dir = up },
        )
        HorizontalDivider()
        if (list.isEmpty()) Centered { Text(stringResource(R.string.empty_picker)) }
        else LazyColumn(Modifier.fillMaxSize()) {
            items(list, key = { it.path }) { f ->
                val isDir = f.isDirectory
                ListItem(
                    headlineContent = { Text(if (dir == null) f.path else f.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = if (isDir) null else ({ Text(Formatter.formatShortFileSize(context, f.length())) }),
                    leadingContent = { Icon(painterResource(if (isDir) R.drawable.ic_folder else R.drawable.ic_file), null, tint = MaterialTheme.colorScheme.primary) },
                    trailingContent = if (isDir) null else ({ Checkbox(f in picked, null) }),
                    modifier = Modifier.clickable { if (isDir) dir = f else toggle(f) },
                )
            }
        }
    }
}
