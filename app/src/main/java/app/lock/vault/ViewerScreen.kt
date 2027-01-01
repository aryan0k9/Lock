package app.lock.vault

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(s: Screen.Viewer) {
    val close = { Nav.screen = Screen.Home }
    BackHandler(onBack = close)
    val byId = remember(Vault.items) { Vault.items.orEmpty().associateBy { it.id } }
    val pager = rememberPagerState(s.ids.indexOf(s.start).coerceAtLeast(0)) { s.ids.size }
    val current = byId[s.ids[pager.currentPage]]
    var zoomed by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var needAccess by remember { mutableStateOf(false) }
    val hasAccess = rememberStorageAccess()

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        TopAppBar(
            title = { Text(current?.name ?: "", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium) },
            navigationIcon = { Action(R.drawable.ic_back, R.string.back, close) },
            actions = {
                if (current != null) {
                    TextButton({
                        if (hasAccess()) { close(); Vault.unhide(listOf(current)) } else needAccess = true
                    }) { Text(stringResource(R.string.unhide)) }
                    Action(R.drawable.ic_delete, R.string.delete) { confirmDelete = true }
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Black),
        )
        HorizontalPager(pager, Modifier.weight(1f).navigationBarsPadding(), userScrollEnabled = !zoomed) { page ->
            val item = byId[s.ids[page]]
            val active = pager.settledPage == page
            when (item?.kind) {
                null -> {}
                Kind.IMAGE -> ImagePage(item, active) { zoomed = it }
                Kind.VIDEO, Kind.AUDIO -> if (active) PlayerPage(item) else Box(Modifier.fillMaxSize())
                Kind.OTHER -> FilePage(item)
            }
        }
    }
    if (needAccess) AccessDialog { needAccess = false }
    if (confirmDelete && current != null) DeleteDialog(1, { confirmDelete = false }) { close(); Vault.delete(listOf(current)) }
}

@kotlin.OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ImagePage(item: Item, active: Boolean, onZoom: (Boolean) -> Unit) {
    val image by produceState<Result<Bitmap>?>(null, item.id) {
        value = withContext(Dispatchers.IO) { runCatching { Vault.loadImage(item) } }
    }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }

    fun set(newScale: Float, newOffset: Offset) {
        scale = newScale.coerceIn(1f, 6f)
        val x = size.width * (scale - 1) / 2
        val y = size.height * (scale - 1) / 2
        offset = Offset(newOffset.x.coerceIn(-x, x), newOffset.y.coerceIn(-y, y))
        onZoom(scale > 1f)
    }
    LaunchedEffect(active) { if (!active) { scale = 1f; offset = Offset.Zero } else onZoom(false) }
    val state = rememberTransformableState { zoom, pan, _ -> set(scale * zoom, offset + pan) }

    val r = image
    when {
        r == null -> Centered { CircularProgressIndicator() }
        r.isFailure -> FilePage(item)
        else -> Image(r.getOrThrow().asImageBitmap(), item.name,
            Modifier.fillMaxSize().clipToBounds().onSizeChanged { size = it }
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1f) set(1f, Offset.Zero) else set(2.5f, Offset.Zero) }) }
                .transformable(state, canPan = { scale > 1f })
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y })
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun PlayerPage(item: Item) {
    val context = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val player = remember(item.id) {
        ExoPlayer.Builder(context).build().apply {
            val source = ProgressiveMediaSource.Factory(DataSource.Factory { VaultDataSource(item) })
            setMediaSource(source.createMediaSource(MediaItem.fromUri(Uri.parse("vault:///${item.id}"))))
            addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) { failed = true }
            })
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    if (failed) FilePage(item)
    else AndroidView({ PlayerView(it).apply { this.player = player; keepScreenOn = true; setEnableComposeSurfaceSyncWorkaround(true) } }, Modifier.fillMaxSize())
}

/** For anything Lock cannot show itself: hand it to another app. */
@Composable
private fun FilePage(item: Item) {
    val context = LocalContext.current
    Centered {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_file), null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
            Text(item.name, Modifier.padding(vertical = 12.dp), textAlign = TextAlign.Center)
            Button({
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(OpenProvider.share(context, item), item.meta.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try { context.startActivity(intent) }
                catch (e: ActivityNotFoundException) { Toast.makeText(context, R.string.no_app, Toast.LENGTH_LONG).show() }
            }) { Text(stringResource(R.string.open)) }
            Text(stringResource(R.string.open_info), Modifier.padding(top = 12.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
