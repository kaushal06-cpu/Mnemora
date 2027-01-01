package app.mnemora.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Day: soft crisp off-white (#F4F6F3) with clean white cards and deep indigo ink (#1A2340).
val RawSilk = Color(0xFFF4F6F3)
val RawSilkSurface = Color(0xFFFFFFFF)
val IndigoInk = Color(0xFF1A2340)

// Night: deep dyed indigo (#1F2A50) with silk text (#F1F3EF). Never harsh pure black.
val DyedIndigo = Color(0xFF1F2A50)
val DyedIndigoSurface = Color(0xFF172040)
val SilkText = Color(0xFFF1F3EF)

// Vivid natural pigments (stronger red so the logo and active states read clearly without zooming)
val Madder = Color(0xFFD92D24)
val Weld = Color(0xFFC99014)
val Woad = Color(0xFF3E6FA8)
val Verdigris = Color(0xFF2E7D63)

private val LoomLightColors = lightColorScheme(
    primary = Madder,
    onPrimary = Color(0xFFFFFFFF),
    secondary = Woad,
    onSecondary = Color(0xFFFFFFFF),
    tertiary = Verdigris,
    background = RawSilk,
    onBackground = IndigoInk,
    surface = RawSilkSurface,
    onSurface = IndigoInk,
    surfaceVariant = Color(0xFFE7EBE5),
    onSurfaceVariant = Color(0xFF3D4866),
    outline = Color(0xFFB8C2CE),
)

private val LoomDarkColors = darkColorScheme(
    primary = Color(0xFFF0554B),
    onPrimary = Color(0xFF172040),
    secondary = Color(0xFF7CA8D8),
    onSecondary = Color(0xFF172040),
    tertiary = Color(0xFF66B89D),
    background = DyedIndigo,
    onBackground = SilkText,
    surface = DyedIndigoSurface,
    onSurface = SilkText,
    surfaceVariant = Color(0xFF27345F),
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
