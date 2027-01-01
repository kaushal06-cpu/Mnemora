package app.mnemora.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Day: original v1 warm raw silk (#E4E7E4) with soft silk cards (#E9ECE6) and deep indigo ink (#1E2A52).
val RawSilk = Color(0xFFE4E7E4)
val RawSilkSurface = Color(0xFFE9ECE6)
val IndigoInk = Color(0xFF1E2A52)

// Night: original v1 deep dyed indigo (#222E57) with silk text (#E9ECE6). Never harsh pure black.
val DyedIndigo = Color(0xFF222E57)
val DyedIndigoSurface = Color(0xFF1B2547)
val SilkText = Color(0xFFE9ECE6)

// Original v1 natural pigments (classic brick-red Madder #A3342B).
val Madder = Color(0xFFA3342B)
val Weld = Color(0xFFC99014)
val Woad = Color(0xFF3E6FA8)
val Verdigris = Color(0xFF2E7D63)

private val LoomLightColors = lightColorScheme(
    primary = Madder,
    onPrimary = Color(0xFFE9ECE6),
    secondary = Woad,
    onSecondary = Color(0xFFE9ECE6),
    tertiary = Verdigris,
    background = RawSilk,
    onBackground = IndigoInk,
    surface = RawSilkSurface,
    onSurface = IndigoInk,
    surfaceVariant = Color(0xFFDCE0DC),
    onSurfaceVariant = Color(0xFF424D70),
    outline = Color(0xFFB4BDC4),
)

private val LoomDarkColors = darkColorScheme(
    primary = Color(0xFFD66057),
    onPrimary = Color(0xFF1B2547),
    secondary = Color(0xFF7CA8D8),
    onSecondary = Color(0xFF1B2547),
    tertiary = Color(0xFF66B89D),
    background = DyedIndigo,
    onBackground = SilkText,
    surface = DyedIndigoSurface,
    onSurface = SilkText,
    surfaceVariant = Color(0xFF2A3868),
    onSurfaceVariant = Color(0xFFC9D0DF),
    outline = Color(0xFF425180),
)

/**
 * [mode] is the user's explicit choice from Settings ("system", "light", "dark"). "system" follows
 * the phone's own setting; "light" and "dark" override it directly.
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
