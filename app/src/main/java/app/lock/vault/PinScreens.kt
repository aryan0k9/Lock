package app.lock.vault

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val pinLength = 4..12

@Composable
fun LockScreen() {
    val context = LocalContext.current
    var isSet by remember { mutableStateOf(Vault.pins.isSet) }
    if (isSet) {
        PinPad(stringResource(R.string.enter_pin)) { pin ->
            when (val r = Vault.pins.unlock(pin)) {
                is PinStore.Result.Ok -> { OpenProvider.revokeAll(); Vault.unlock(r.master); null }
                else -> r.message(context)
            }
        }
    } else {
        NewPin(stringResource(R.string.pin_warning)) { pin ->
            val key = Vault.pins.create(pin)
            isSet = true
            Vault.unlock(key)
        }
    }
}

@Composable
fun ChangePinScreen() {
    val context = LocalContext.current
    var key by remember { mutableStateOf<ByteArray?>(null) }
    BackHandler { Nav.screen = Screen.Home }
    val k = key
    if (k == null) {
        PinPad(stringResource(R.string.old_pin)) { pin ->
            when (val r = Vault.pins.unlock(pin)) {
                is PinStore.Result.Ok -> { key = r.master; null }
                else -> r.message(context)
            }
        }
    } else {
        NewPin(stringResource(R.string.pin_warning)) { pin ->
            Vault.pins.save(pin, k)
            withContext(Dispatchers.Main) {
                Toast.makeText(context, R.string.pin_changed, Toast.LENGTH_SHORT).show()
                Nav.screen = Screen.Home
            }
        }
    }
}

private fun PinStore.Result.message(c: android.content.Context) = when (this) {
    is PinStore.Result.Wait -> c.getString(R.string.pin_wait, seconds)
    is PinStore.Result.Failed -> c.getString(R.string.pin_error, reason)
    else -> c.getString(R.string.pin_wrong)
}

/** Asks twice, so a typing slip cannot lock the user out. */
@Composable
private fun NewPin(note: String, onDone: suspend (String) -> Unit) {
    val context = LocalContext.current
    var first by remember { mutableStateOf<String?>(null) }
    var mismatch by remember { mutableStateOf(false) }
    key(first) {
        PinPad(
            stringResource(if (first == null) R.string.set_pin else R.string.repeat_pin), note,
            initialError = if (mismatch) stringResource(R.string.pin_mismatch) else null,
        ) { pin ->
            val f = first
            if (f == null) { mismatch = false; first = pin; null }
            else if (f != pin) { mismatch = true; first = null; null }
            else try { onDone(pin); null } catch (e: Exception) { context.getString(R.string.pin_error, e.toString()) }
        }
    }
}

/** [onSubmit] runs off the main thread and returns an error to show, or null. */
@Composable
private fun PinPad(title: String, note: String? = null, initialError: String? = null, onSubmit: suspend (String) -> String?) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(initialError) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun press(d: Char) { if (!busy && pin.length < pinLength.last) { pin += d; error = null } }
    fun submit() {
        if (busy || pin.length !in pinLength) return
        busy = true
        scope.launch {
            val e = withContext(Dispatchers.Default) { onSubmit(pin) }
            error = e
            pin = ""
            busy = false
        }
    }

    val header = @Composable {
        Column(Modifier.widthIn(max = 340.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(R.drawable.ic_lock), null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            if (note != null) Text(note, Modifier.padding(top = 8.dp), textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.height(48.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                else repeat(maxOf(pin.length, pinLength.first)) { i ->
                    Box(Modifier.size(12.dp).clip(CircleShape).background(
                        if (i < pin.length) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant))
                }
            }
            Text(error ?: "", Modifier.heightIn(min = 28.dp), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }
    val keys = @Composable { size: Dp ->
        Column {
            for (row in listOf("123", "456", "789", "<0>")) {
                Row(Modifier.padding(vertical = 5.dp), Arrangement.spacedBy(18.dp)) {
                    for (c in row) when (c) {
                        '<' -> FilledTonalIconButton({ if (!busy) pin = pin.dropLast(1) }, Modifier.size(size)) {
                            Icon(painterResource(R.drawable.ic_backspace), stringResource(R.string.delete))
                        }
                        '>' -> FilledIconButton(::submit, Modifier.size(size), enabled = pin.length in pinLength && !busy) {
                            Icon(painterResource(R.drawable.ic_check), stringResource(R.string.ok))
                        }
                        else -> FilledTonalButton({ press(c) }, Modifier.size(size), shape = CircleShape,
                            contentPadding = PaddingValues(0.dp),
                            colors = ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface)) {
                            Text("$c", fontSize = with(LocalDensity.current) { (size * 0.36f).toSp() })
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        val full = maxHeight
        if (maxWidth > maxHeight && maxHeight < 560.dp) {
            // Short and wide: a phone on its side, or split screen.
            Row(Modifier.fillMaxSize(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState()), Alignment.Center) { header() }
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState()), Alignment.Center) {
                    keys((full / 4 - 10.dp).coerceIn(48.dp, 72.dp))
                }
            }
        } else Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = full),
            Arrangement.Center, Alignment.CenterHorizontally,
        ) {
            header()
            Spacer(Modifier.height(8.dp))
            keys(((full - 240.dp) / 4 - 10.dp).coerceIn(52.dp, 76.dp))
        }
    }
}
