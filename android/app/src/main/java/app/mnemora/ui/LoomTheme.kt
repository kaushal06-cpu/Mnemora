package app.mnemora.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Day: raw silk (#E4E7E4) with indigo ink (#1E2A52). No pure white, no black.
val RawSilk = Color(0xFFE4E7E4)
val RawSilkSurface = Color(0xFFDCE0DC)
val IndigoInk = Color(0xFF1E2A52)

// Night: deep dyed indigo (#222E57) with silk text (#E9ECE6). Never black.
val DyedIndigo = Color(0xFF222E57)
val DyedIndigoSurface = Color(0xFF1B2547)
val SilkText = Color(0xFFE9ECE6)

// Natural thread pigments (always paired with pattern + label)
val Madder = Color(0xFFA3342B)
val Weld = Color(0xFFC99A1E)
val Woad = Color(0xFF4A75A0)
val Verdigris = Color(0xFF3D7A66)

private val LoomLightColors = lightColorScheme(
    primary = Madder,
    onPrimary = SilkText,
    secondary = Woad,
    onSecondary = SilkText,
    tertiary = Verdigris,
    background = RawSilk,
    onBackground = IndigoInk,
    surface = RawSilkSurface,
    onSurface = IndigoInk,
)

private val LoomDarkColors = darkColorScheme(
    primary = Color(0xFFCF5B52),
    onPrimary = DyedIndigoSurface,
    secondary = Color(0xFF7CA5CE),
    onSecondary = DyedIndigoSurface,
    tertiary = Color(0xFF65AA93),
    background = DyedIndigo,
    onBackground = SilkText,
    surface = DyedIndigoSurface,
    onSurface = SilkText,
)

/**
 * [mode] is the user's explicit choice from Settings ("system", "light", "dark"). "system" keeps
 * the original behaviour of following the phone's own setting; "light" and "dark" override it, so
 * the light theme that already existed here is reachable even when the phone stays in system dark
 * mode. [darkTheme] is kept only so any existing direct boolean caller still compiles unchanged;
 * passing [mode] is preferred everywhere else.
 */
@Composable
fun LoomTheme(
    mode: String = "system",
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val resolvedDark = when (mode) {
        "light" -> false
        "dark" -> true
        else -> darkTheme
    }
    MaterialTheme(
        colorScheme = if (resolvedDark) LoomDarkColors else LoomLightColors,
        content = content,
    )
}
