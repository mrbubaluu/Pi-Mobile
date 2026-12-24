package dev.pimobile

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext

val PiColors = darkColorScheme(
    background=Color.Black,onBackground=Color(0xFFFAFAFA),surface=Color(0xFF171717),onSurface=Color(0xFFFAFAFA),
    onSurfaceVariant=Color(0xFFA8A8A8),primary=Color(0xFFFAFAFA),onPrimary=Color.Black,
    secondary=Color(0xFF87F0C3),onSecondary=Color.Black,outline=Color(0xFF313131),outlineVariant=Color(0xFF313131),
    primaryContainer=Color(0xFF262626),onPrimaryContainer=Color(0xFFFAFAFA),
    secondaryContainer=Color(0xFF0E3026),onSecondaryContainer=Color(0xFF87F0C3),tertiary=Color(0xFFD4D4D4),
    surfaceVariant=Color(0xFF262626),surfaceContainerLowest=Color.Black,surfaceContainerLow=Color(0xFF171717),
    surfaceContainer=Color(0xFF171717),surfaceContainerHigh=Color(0xFF171717),surfaceContainerHighest=Color(0xFF262626),
    surfaceTint=Color.Transparent,error=Color(0xFFFF958B)
)

private val LightPiColors = lightColorScheme(
    background=Color(0xFFF7F7F7),onBackground=Color(0xFF171717),surface=Color.White,onSurface=Color(0xFF171717),
    onSurfaceVariant=Color(0xFF555555),primary=Color(0xFF171717),onPrimary=Color.White,
    secondary=Color(0xFF006548),onSecondary=Color.White,outline=Color(0xFFCCCCCC),outlineVariant=Color(0xFFCCCCCC),
    primaryContainer=Color(0xFFE8E8E8),onPrimaryContainer=Color(0xFF171717),
    secondaryContainer=Color(0xFFD5F4E7),onSecondaryContainer=Color(0xFF006548),tertiary=Color(0xFF525252),
    surfaceVariant=Color(0xFFE8E8E8),surfaceContainerLowest=Color.White,surfaceContainerLow=Color(0xFFF7F7F7),
    surfaceContainer=Color(0xFFF0F0F0),surfaceContainerHigh=Color(0xFFEEEEEE),surfaceContainerHighest=Color(0xFFE8E8E8),
    surfaceTint=Color.Transparent,error=Color(0xFFAB302C)
)

val Bg: Color @Composable get() = MaterialTheme.colorScheme.background
val Surface: Color @Composable get() = MaterialTheme.colorScheme.surface
val Raised: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
// Historical names for the accent: menta is the default, not a fixed color.
val Mint: Color @Composable get() = MaterialTheme.colorScheme.secondary
val DarkMint: Color @Composable get() = MaterialTheme.colorScheme.secondaryContainer
val Muted: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
val Ink: Color @Composable get() = MaterialTheme.colorScheme.onSurface
val Edge: Color @Composable get() = MaterialTheme.colorScheme.outline
val Red: Color @Composable get() = MaterialTheme.colorScheme.error
val Lavender: Color @Composable get() = MaterialTheme.colorScheme.tertiary
internal val IsLightPi: Boolean @Composable get() = Bg.luminance() > .5f
internal val WarningTone: Color @Composable get() = if(IsLightPi) Color(0xFF805000) else Color(0xFFFFCF85)

internal enum class ThemeMode(val label: String) {
    System("Predeterminado del sistema"), Light("Claro"), Dark("Oscuro");

    fun isDark(systemDark: Boolean) = when(this) {
        System -> systemDark
        Light -> false
        Dark -> true
    }
}

internal sealed interface AccentChoice

internal enum class AccentColor(val label: String, private val light: Color, private val dark: Color) : AccentChoice {
    Mint("Turquesa · Predeterminado", LightPiColors.secondary, PiColors.secondary),
    Blue("Azul", Color(0xFF155B91), Color(0xFF9DCFFF)),
    Lilac("Lila", Color(0xFF694298), Color(0xFFD8B8FF)),
    Amber("Ámbar", Color(0xFF805000), Color(0xFFFFCF85));

    fun resolve(darkTheme: Boolean): Color = if(darkTheme) dark else light
}

internal data class RgbAccent(val rgb: Int) : AccentChoice {
    init { require(rgb in 0..0xFFFFFF) }

    val color get() = Color(rgb or 0xFF000000.toInt())
    val hex get() = "#" + rgb.toString(16).uppercase().padStart(6, '0')

    companion object {
        fun parse(value: String): RgbAccent? {
            if (value.length != 7 || !value.startsWith('#') || value.drop(1).any { it.digitToIntOrNull(16) == null }) return null
            return value.drop(1).toIntOrNull(16)?.let(::RgbAccent)
        }
    }
}

internal class AppThemeSettings(context: Context) {
    private val prefs = context.getSharedPreferences("app-theme", Context.MODE_PRIVATE)
    var mode by mutableStateOf(ThemeMode.entries.find { it.name == prefs.getString("mode", null) } ?: ThemeMode.System)
        private set
    var accent by mutableStateOf(readAccent())
        private set

    private fun readAccent(): AccentChoice {
        val saved = prefs.getString("accent", null) ?: prefs.getString("hint", null) ?: return AccentColor.Mint
        return RgbAccent.parse(saved) ?: AccentColor.entries.firstOrNull { it.name == saved } ?: AccentColor.Mint
    }

    fun selectMode(value: ThemeMode) {
        mode = value
        prefs.edit().putString("mode", value.name).apply()
    }
    fun selectAccent(value: AccentChoice) {
        val saved = when (value) {
            is AccentColor -> value.name
            is RgbAccent -> value.hex
        }
        accent = value
        prefs.edit().putString("accent", saved).remove("hint").apply()
    }
}

internal fun accentScheme(dark: Boolean, accent: AccentChoice): ColorScheme {
    val base = if (dark) PiColors else LightPiColors
    if (accent == AccentColor.Mint) return base
    fun fill(tone: Color) = tone.copy(alpha = if (dark) .16f else .14f).compositeOver(base.surface)
    val tone = when (accent) {
        is AccentColor -> accent.resolve(dark)
        is RgbAccent -> legibleAccent(accent.color, if (dark) Color.White else Color.Black) { candidate ->
            listOf(base.background, base.surface, base.surfaceVariant, fill(candidate)).all {
                contrast(candidate, it) >= 4.5f
            }
        }
    }
    return base.copy(secondary = tone, onSecondaryContainer = tone, secondaryContainer = fill(tone))
}

private fun contrast(first: Color, second: Color): Float {
    val a = first.luminance()
    val b = second.luminance()
    return (maxOf(a, b) + .05f) / (minOf(a, b) + .05f)
}

// Preserve the exact RGB when readable. Otherwise find the smallest lightness adjustment for the current theme.
private fun legibleAccent(raw: Color, neutral: Color, readable: (Color) -> Boolean): Color {
    if (readable(raw)) return raw
    var low = 0f
    var high = 1f
    repeat(12) {
        val mid = (low + high) / 2f
        if (readable(neutral.copy(alpha = mid).compositeOver(raw))) high = mid else low = mid
    }
    return neutral.copy(alpha = high).compositeOver(raw)
}

private val LocalAppThemeSettings = staticCompositionLocalOf<AppThemeSettings?> { null }

@Composable
internal fun rememberAppThemeSettings(): AppThemeSettings {
    val context = LocalContext.current.applicationContext
    return LocalAppThemeSettings.current ?: remember(context) { AppThemeSettings(context) }
}

@Composable
internal fun PiTheme(dark: Boolean, settings: AppThemeSettings, content: @Composable () -> Unit) {
    val accent = settings.accent
    val scheme = remember(dark, accent) { accentScheme(dark, accent) }
    CompositionLocalProvider(LocalAppThemeSettings provides settings) {
        MaterialTheme(colorScheme=scheme, content=content)
    }
}

@Composable
internal fun ThemeOptions(editAvatar: () -> Unit) {
    val settings = rememberAppThemeSettings()
    val dark = !IsLightPi
    val custom = settings.accent as? RgbAccent
    var editRgb by rememberSaveable { mutableStateOf(false) }
    if (editRgb) RgbAccentDialog(custom ?: RgbAccent(Mint.toArgb() and 0xFFFFFF), dark, dismiss = { editRgb = false }) {
        settings.selectAccent(it)
        editRgb = false
    }
    Section("Apariencia")
    Group {
        ThemeMode.entries.forEach { mode ->
            val icon = when(mode) {
                ThemeMode.System -> icons.SettingsBrightness
                ThemeMode.Light -> icons.LightMode
                ThemeMode.Dark -> icons.DarkMode
            }
            Option(icon,mode.label,selected=settings.mode==mode) { settings.selectMode(mode) }
        }
    }
    Section("Color de acento")
    Group {
        AccentColor.entries.forEach { accent ->
            Option(icons.Palette,accent.label,selected=settings.accent==accent,tone=accent.resolve(dark)) {
                settings.selectAccent(accent)
            }
        }
        Option(icons.Colorize,"Color personalizado (RGB)",custom?.hex ?: "Elige cualquier color",selected=custom != null) {
            editRgb = true
        }
    }
    Section("Modo llamada")
    Group {
        Option(icons.Image,"Avatar de llamada","Elegir un avatar o importar un GIF",click=editAvatar)
    }
}
