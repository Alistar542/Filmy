package app.filmy.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.pm.PackageManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.Font
import app.filmy.R
import app.filmy.data.PROFILE_COLORS
import app.filmy.di
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The colours in use. On a TV they are all mixed from the profile's colour; a phone keeps the fixed set. */
data class Palette(
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val surface3: Color,
    val fg: Color,
    val muted: Color,
    val dim: Color,
    val accent: Color,
    /** The fill of whatever the remote is on. */
    val focus: Color,
    /** The quieter fill of the current tab or group. */
    val container: Color,
)

private val PhonePalette = Palette(
    bg = Color(0xFF0C0B0A), surface = Color(0xFF181614), surface2 = Color(0xFF26231F), surface3 = Color(0xFF34302B),
    fg = Color(0xFFF2E9D8), muted = Color(0xFFB7AE9E), dim = Color(0xFF7D766A), accent = Color(0xFFFF5A1F),
    focus = Color(0xFFF2E9D8), container = Color(0xFF34302B),
)

private fun tvPalette(p: Color): Palette {
    fun mix(base: Long, amount: Float) = lerp(Color(base), p, amount)
    val bg = mix(0xFF0B0B0D, 0.07f)
    return Palette(
        bg = bg, surface = mix(0xFF141416, 0.11f), surface2 = mix(0xFF1F1F22, 0.15f), surface3 = mix(0xFF2C2C30, 0.20f),
        fg = mix(0xFFF6F5F7, 0.05f), muted = mix(0xFFB4B2B8, 0.22f), dim = mix(0xFF807E85, 0.18f), accent = p,
        focus = p, container = lerp(bg, p, 0.26f),
    )
}

/** Set while "Who's watching?" has the cursor on a profile, so the screen takes its colour. */
object ProfileTint {
    var preview by mutableStateOf<Long?>(null)
}

object C {
    // Held as state, so everything that reads a colour redraws when the profile changes.
    internal var palette by mutableStateOf(PhonePalette)

    val Bg get() = palette.bg
    val Surface get() = palette.surface
    val Surface2 get() = palette.surface2
    val Surface3 get() = palette.surface3
    val Fg get() = palette.fg
    val Muted get() = palette.muted
    val Dim get() = palette.dim
    val Accent get() = palette.accent
    val Focus get() = palette.focus
    val Container get() = palette.container
    val Scrim get() = palette.bg.copy(alpha = 0.8f)

    // These mean something, so they don't follow the profile.
    val Gold = Color(0xFFFFC94A)
    val Good = Color(0xFF7AFFC1)
    val Danger = Color(0xFFFF6B6B)
}

/** True on Android TV (and on any device with no touchscreen, e.g. an Android box). */
val LocalIsTv = compositionLocalOf { false }

fun isTelevision(context: Context): Boolean {
    // Developer switch to preview the phone layout on a TV: adb shell settings put global filmy_force_phone 1
    if (android.provider.Settings.Global.getInt(context.contentResolver, "filmy_force_phone", 0) == 1) return false
    val ui = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    if (ui?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) return true
    val pm = context.packageManager
    return pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
        pm.hasSystemFeature("android.software.leanback_only") ||
        pm.hasSystemFeature("android.hardware.type.television")
}

private val GoogleSans = FontFamily(
    Font(R.font.google_sans_regular, FontWeight.Normal),
    Font(R.font.google_sans_medium, FontWeight.Medium),
    Font(R.font.google_sans_bold, FontWeight.Bold),
)

/** The display face: Google Sans on a TV. */
val Serif: FontFamily
    @Composable get() = if (LocalIsTv.current) GoogleSans else FontFamily.Serif

private fun typography(tv: Boolean): Typography {
    val display = if (tv) GoogleSans else FontFamily.Serif
    val text = if (tv) GoogleSans else FontFamily.SansSerif
    val label = if (tv) GoogleSans else FontFamily.Monospace
    fun spacing(phone: Double) = (if (tv) 0.0 else phone).sp
    return Typography(
        displayLarge = TextStyle(fontFamily = display, fontWeight = FontWeight.ExtraBold, fontSize = 44.sp, lineHeight = 48.sp, letterSpacing = (-1.2).sp),
        displayMedium = TextStyle(fontFamily = display, fontWeight = FontWeight.ExtraBold, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.6).sp),
        headlineMedium = TextStyle(fontFamily = display, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 31.sp, letterSpacing = (-0.3).sp),
        headlineSmall = TextStyle(fontFamily = display, fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 27.sp, letterSpacing = (-0.2).sp),
        titleLarge = TextStyle(fontFamily = text, fontWeight = if (tv) FontWeight.Medium else FontWeight.Bold, fontSize = 18.sp, lineHeight = 24.sp),
        titleMedium = TextStyle(fontFamily = text, fontWeight = if (tv) FontWeight.Medium else FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp),
        titleSmall = TextStyle(fontFamily = text, fontWeight = if (tv) FontWeight.Medium else FontWeight.SemiBold, fontSize = if (tv) 13.sp else 14.sp, lineHeight = 18.sp),
        bodyLarge = TextStyle(fontFamily = text, fontSize = 16.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontFamily = text, fontSize = if (tv) 13.sp else 14.sp, lineHeight = if (tv) 19.sp else 21.sp),
        bodySmall = TextStyle(fontFamily = text, fontSize = 12.sp, lineHeight = 17.sp),
        labelLarge = TextStyle(fontFamily = text, fontWeight = if (tv) FontWeight.Medium else FontWeight.Bold, fontSize = 14.sp, letterSpacing = spacing(0.2)),
        labelMedium = TextStyle(fontFamily = label, fontWeight = FontWeight.Bold, fontSize = if (tv) 12.sp else 11.sp, letterSpacing = spacing(1.2)),
        labelSmall = TextStyle(fontFamily = label, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = spacing(1.0)),
    )
}

private fun colorScheme() = darkColorScheme(
    primary = C.Accent,
    onPrimary = C.Bg,
    secondary = C.Gold,
    background = C.Bg,
    onBackground = C.Fg,
    surface = C.Surface,
    onSurface = C.Fg,
    surfaceVariant = C.Surface2,
    onSurfaceVariant = C.Muted,
    error = C.Danger,
    outline = C.Dim,
)

/** Width, in dp, that the TV layout is designed for (a 1080p TV at the usual 2x density). */
private const val TV_DESIGN_WIDTH_DP = 960f

@Composable
fun FilmyTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val tv = remember(context) { isTelevision(context) }
    val density = LocalDensity.current
    val widthPx = LocalConfiguration.current.screenWidthDp * density.density
    // On a TV, lay everything out as if the screen were 960dp wide, whatever density the TV reports,
    // so every TV looks the same as the design.
    val effective = if (tv && widthPx > 0) Density(density = widthPx / TV_DESIGN_WIDTH_DP, fontScale = 1f) else density
    val activeId by di.library.activeId.collectAsState()
    val profiles by di.library.profiles.collectAsState()
    val tint = ProfileTint.preview.takeIf { activeId == null }
        ?: profiles.firstOrNull { it.id == (activeId ?: di.library.lastProfileId) }?.color
        ?: PROFILE_COLORS[0]
    val palette = remember(tv, tint) { if (tv) tvPalette(Color(tint)) else PhonePalette }
    if (C.palette != palette) C.palette = palette
    CompositionLocalProvider(LocalIsTv provides tv, LocalDensity provides effective, LocalDimens provides remember(tv) { Dimens(tv) }) {
        MaterialTheme(colorScheme = remember(palette) { colorScheme() }, typography = remember(tv) { typography(tv) }, content = content)
    }
}

/** Layout measures that differ between the TV and a phone. */
class Dimens(val tv: Boolean) {
    /** Space on the left of every screen's content (TV: past the navigation rail). */
    val railWidth = if (tv) 72.dp else 0.dp
    val pad = if (tv) 40.dp else 16.dp
    val posterW = if (tv) 128.dp else 112.dp
    val posterH = posterW * 1.5f
    /** Space above and below a row's cards: on a TV, room for the focus ring. */
    val rowPad = if (tv) 12.dp else 8.dp
    val gap = if (tv) 14.dp else 10.dp
    /** A row's heading line: on a TV, tall enough that a focused button in it isn't cut off at the top. */
    val rowHeader = if (tv) 46.dp else 34.dp
    /** Between a poster and its title: on a TV, the focused poster grows into this space. */
    val captionGap = if (tv) 14.dp else 6.dp
    /** Room kept beside a scrolling line of buttons for the focused one to grow into. */
    val focusRoom = 12.dp
    /** Room for the chart numeral beside a Top 10 poster. */
    val rankW = if (tv) 58.dp else 48.dp
    /** Landscape cards (Continue watching). */
    val wideW = if (tv) 232.dp else 200.dp
    val wideH = wideW * 9 / 16
}

val LocalDimens = compositionLocalOf { Dimens(false) }
