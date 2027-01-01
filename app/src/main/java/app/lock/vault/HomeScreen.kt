package app.lock.vault

import android.graphics.Bitmap
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class Filter(val label: Int, val accepts: (Kind) -> Boolean) {
    ALL(R.string.all, { true }),
    PHOTOS(R.string.photos, { it == Kind.IMAGE }),
    VIDEOS(R.string.videos, { it == Kind.VIDEO }),
    FILES(R.string.files, { it == Kind.AUDIO || it == Kind.OTHER }),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    var filter by remember { mutableStateOf(Filter.ALL) }
    var selected by remember { mutableStateOf(emptySet<String>()) }
    var needAccess by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val hasAccess = rememberStorageAccess()
    val all = Vault.items
    val shown = all.orEmpty().filter { filter.accepts(it.kind) }
    val chosen = all.orEmpty().filter { it.id in selected }

    BackHandler(selected.isNotEmpty()) { selected = emptySet() }

    Scaffold(
        topBar = {
            if (selected.isEmpty()) TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = { Action(R.drawable.ic_key, R.string.change_pin) { Nav.screen = Screen.ChangePin } },
            ) else TopAppBar(
                title = { Text(stringResource(R.string.selected_n, selected.size)) },
                navigationIcon = { Action(R.drawable.ic_close, R.string.cancel) { selected = emptySet() } },
                actions = {
                    TextButton({
                        if (hasAccess()) { Vault.unhide(chosen); selected = emptySet() } else needAccess = true
                    }) { Text(stringResource(R.string.unhide)) }
                    Action(R.drawable.ic_delete, R.string.delete) { confirmDelete = true }
                },
            )
        },
        floatingActionButton = {
            if (selected.isEmpty()) ExtendedFloatingActionButton(
                onClick = {
                    if (Updater.info?.required == true) Updater.ask()
                    else if (hasAccess()) Nav.screen = Screen.Picker
                    else needAccess = true
                },
            ) {
                Icon(painterResource(R.drawable.ic_add), null)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.hide))
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            UpdateBanner()
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
                Filter.entries.forEach { f ->
                    FilterChip(filter == f, { filter = f; selected = emptySet() }, { Text(stringResource(f.label)) })
                }
            }
            if (Vault.damaged > 0) Text(stringResource(R.string.damaged_n, Vault.damaged),
                Modifier.padding(16.dp, 8.dp), color = MaterialTheme.colorScheme.error)
            when {
                all == null -> Centered { CircularProgressIndicator() }
                shown.isEmpty() -> Centered {
                    Text(stringResource(R.string.empty), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyVerticalGrid(GridCells.Adaptive(108.dp), Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(4.dp, 4.dp, 4.dp, 96.dp)) {
                    items(shown, key = { it.id }) { item ->
                        val toggle = { selected = if (item.id in selected) selected - item.id else selected + item.id }
                        Cell(item.id, item.name, item.kind, item.id in selected, { Vault.loadThumb(item) },
                            onClick = {
                                if (selected.isNotEmpty()) toggle()
                                else Nav.screen = Screen.Viewer(shown.map { it.id }, item.id)
                            }, onLongClick = toggle)
                    }
                }
            }
        }
    }
    if (needAccess) AccessDialog { needAccess = false }
    if (confirmDelete) DeleteDialog(chosen.size, { confirmDelete = false }) { Vault.delete(chosen); selected = emptySet() }
}

@Composable
fun Centered(content: @Composable () -> Unit) =
    Box(Modifier.fillMaxSize().padding(32.dp), Alignment.Center) { content() }

@Composable
fun Action(icon: Int, label: Int, onClick: () -> Unit) =
    IconButton(onClick) { Icon(painterResource(icon), stringResource(label)) }

@kotlin.OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private val thumbIo = Dispatchers.IO.limitedParallelism(4)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Cell(key: String, name: String, kind: Kind, selected: Boolean, load: () -> Bitmap?, onClick: () -> Unit, onLongClick: () -> Unit) {
    val thumb by produceState<Bitmap?>(null, key) {
        value = withContext(thumbIo) { runCatching(load).getOrNull() }
    }
    Box(Modifier.padding(2.dp).aspectRatio(1f).clip(RoundedCornerShape(8.dp))
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        val t = thumb
        if (t != null) Image(t.asImageBitmap(), name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Column(Modifier.fillMaxSize().padding(8.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(painterResource(if (kind == Kind.VIDEO || kind == Kind.AUDIO) R.drawable.ic_play else R.drawable.ic_file), null,
                tint = MaterialTheme.colorScheme.primary)
            Text(name, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        if (kind == Kind.VIDEO && t != null) Icon(painterResource(R.drawable.ic_play), null,
            Modifier.align(Alignment.BottomStart).padding(6.dp).clip(CircleShape).background(Color(0x99000000)).padding(2.dp).size(18.dp),
            tint = Color.White)
        if (selected) {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)))
            Icon(painterResource(R.drawable.ic_check), null,
                Modifier.align(Alignment.TopEnd).padding(6.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).padding(3.dp).size(18.dp),
                tint = MaterialTheme.colorScheme.onPrimary)
        }
    }
}

@Composable
fun DeleteDialog(count: Int, onClose: () -> Unit, onDelete: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(R.string.delete_q, count)) },
    text = { Text(stringResource(R.string.delete_info), Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton({ onClose(); onDelete() }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
)

/** Progress while files move, then what happened. */
@Composable
fun WorkDialogs() {
    val p = Vault.progress
    val window = LocalActivity.current?.window
    DisposableEffect(p != null) {
        if (p != null) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    if (Vault.master == null) return
    if (p != null) AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(if (p.hiding) R.string.hiding else R.string.unhiding)) },
        text = {
            Column {
                Text(stringResource(R.string.working_info, p.index, p.total))
                LinearProgressIndicator({ p.fraction }, Modifier.fillMaxWidth().padding(top = 16.dp))
            }
        },
        confirmButton = { TextButton({ Vault.cancel() }) { Text(stringResource(R.string.cancel)) } },
    )
    val o = Vault.outcome
    if (p == null && o != null) AlertDialog(
        onDismissRequest = { Vault.outcome = null },
        title = { Text(stringResource(if (o.hiding) R.string.done_hide else R.string.done_unhide, o.done)) },
        text = if (o.errors.isEmpty()) null else ({
            Text(stringResource(R.string.failed_n, o.errors.size, o.errors.joinToString("\n")),
                Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()))
        }),
        confirmButton = { TextButton({ Vault.outcome = null }) { Text(stringResource(R.string.ok)) } },
    )
}
