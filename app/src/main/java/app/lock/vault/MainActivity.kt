package app.lock.vault

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

sealed interface Screen {
    data object Home : Screen
    data object Picker : Screen
    data object ChangePin : Screen
    data class Viewer(val ids: List<String>, val start: String) : Screen
}

object Nav {
    var screen by mutableStateOf<Screen>(Screen.Home)
}

private val colors = darkColorScheme(
    primary = Color(0xFF7FD1C4), onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0xFF1F4F49), onPrimaryContainer = Color(0xFFC6F3EB),
    secondaryContainer = Color(0xFF1F4F49), onSecondaryContainer = Color(0xFFC6F3EB),
    background = Color(0xFF101418), surface = Color(0xFF101418),
    surfaceContainer = Color(0xFF1A2026), surfaceContainerHigh = Color(0xFF222A31),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val bar = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(bar, bar)
        // No screenshots, and a blank card in the recent apps list. Debug builds allow them for testing.
        if (!BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = colors) {
                Surface(Modifier.fillMaxSize(), color = if (Vault.master != null && Nav.screen is Screen.Viewer) Color.Black else colors.background,
                    contentColor = colors.onBackground) {
                  // Keeps content clear of a camera cutout when the phone is held sideways.
                  Box(Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
                    if (Vault.master == null) LockScreen()
                    else when (val s = Nav.screen) {
                        Screen.Home -> HomeScreen()
                        Screen.Picker -> PickerScreen()
                        Screen.ChangePin -> ChangePinScreen()
                        is Screen.Viewer -> ViewerScreen(s)
                    }
                    WorkDialogs()
                    if (Vault.master != null && Nav.screen == Screen.Home) UpdateDialog()
                  }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        Updater.check()
    }

    /** Leaving the app in any way locks it. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            Vault.lock()
            Nav.screen = Screen.Home
        }
    }
}
