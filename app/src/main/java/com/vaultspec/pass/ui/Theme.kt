package com.vaultspec.pass.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultspec.pass.R

// ─── Tokens ──────────────────────────────────────────────────────────────────

/** Monochrome, solid surfaces (tone steps and a soft light from the top) with one brand colour: Ember. */
@Immutable
data class PassColors(
    val background: Color, val surface: Color, val raised: Color, val pressed: Color, val well: Color,
    val outline: Color, val strong: Color, val highlight: Color,
    val text: Color, val muted: Color, val faint: Color,
    /** [accent] fills selected and primary controls under [onAccent]; [accentText] is the brand colour for text and icons. */
    val accent: Color, val onAccent: Color, val accentText: Color, val dark: Boolean,
)

// Contrast (WCAG): text on surface 15.8:1, muted on surface 6.2:1, white on accent 4.6:1, accentText 6.1:1 on dark
// surfaces and 5.2:1 on white. Faint is for placeholders only.
private val DarkColors = PassColors(
    background = Color(0xFF0B0B0C), surface = Color(0xFF1B1B1E), raised = Color(0xFF26262A), pressed = Color(0xFF2E2E33),
    well = Color(0xFF0E0E10), outline = Color(0xFF29292D), strong = Color(0xFF3A3A40), highlight = Color.White.copy(alpha = 0.07f),
    text = Color(0xFFF5F5F7), muted = Color(0xFF9A9AA3), faint = Color(0xFF6B6B73),
    accent = Color(0xFFD83A16), onAccent = Color.White, accentText = Color(0xFFFF6A45), dark = true,
)
private val LightColors = PassColors(
    background = Color(0xFFF2F2F4), surface = Color.White, raised = Color(0xFFEBEBEE), pressed = Color(0xFFE2E2E6),
    well = Color(0xFFF2F2F4), outline = Color(0xFFE4E4E8), strong = Color(0xFFD4D4DA), highlight = Color.White,
    text = Color(0xFF18181B), muted = Color(0xFF6E6E76), faint = Color(0xFFA1A1AA),
    accent = Color(0xFFD83A16), onAccent = Color.White, accentText = Color(0xFFC4341A), dark = false,
)

val LocalPassColors = staticCompositionLocalOf { DarkColors }
val Palette: PassColors @Composable get() = LocalPassColors.current

/** The brand colour for text, icons, cursors and sliders. Fills use [Palette].accent or [BrandGradient]. */
val Accent: Color @Composable get() = Palette.accentText
val OnAccent: Color @Composable get() = Palette.onAccent

/** The brand pair, as on the app icon (brand/vaultspec-pass-logo.svg). For artwork, not behind text. */
val Ember = Color(0xFFFF5A36)
val Magenta = Color(0xFFFF2E7E)
val LogoGradient = Brush.linearGradient(listOf(Ember, Magenta))

/** Primary actions: the same hues, deep enough that white labels pass 4.5:1 at both ends. */
val BrandGradient = Brush.horizontalGradient(listOf(Color(0xFFD83A16), Color(0xFFD41F63)))

val Danger = Color(0xFFFF5A5F)
val Warning = Color(0xFFFFB020)
val Success = Color(0xFF34D399)
val Favorite = Color(0xFFFFD23F)

/** 8pt spacing scale. */
object Space {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** Corner radii: chips, cards, sheets. Controls (buttons, fields, search, nav) are full pills. */
object Radius {
    val small = 14.dp
    val medium = 24.dp
    val large = 30.dp
}

val Pill: Shape = RoundedCornerShape(50)

/** Control heights: large (fields, primary buttons, search), medium (circle buttons), small (chips). */
object ControlSize {
    val large = 56.dp
    val medium = 44.dp
    val small = 32.dp
}

/** How much room the floating navigation takes at the bottom of phone screens. */
val LocalNavClearance = compositionLocalOf { 0.dp }

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal), Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold), Font(R.font.inter_bold, FontWeight.Bold),
)

private fun style(size: Double, weight: FontWeight, line: Double = size * 1.3, tracking: Double = 0.0, features: String? = null) =
    TextStyle(fontFamily = Inter, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp, letterSpacing = tracking.sp,
              fontFeatureSettings = features)

private val PassTypography = Typography(
    displayLarge = style(48.0, FontWeight.Medium, line = 56.0, tracking = -2.0),
    displayMedium = style(42.0, FontWeight.Medium, line = 50.0, tracking = -1.6),
    displaySmall = style(36.0, FontWeight.Medium, line = 44.0, tracking = -1.2),
    headlineLarge = style(32.0, FontWeight.Medium, tracking = -1.0), headlineMedium = style(28.0, FontWeight.Medium, tracking = -0.8),
    headlineSmall = style(24.0, FontWeight.Medium, tracking = -0.5),
    titleLarge = style(18.0, FontWeight.Medium, tracking = -0.2), titleMedium = style(16.0, FontWeight.Medium, tracking = -0.1),
    titleSmall = style(14.0, FontWeight.Medium), bodyLarge = style(15.0, FontWeight.Normal), bodyMedium = style(14.0, FontWeight.Normal),
    bodySmall = style(13.0, FontWeight.Normal), labelLarge = style(15.0, FontWeight.Medium),
    labelMedium = style(13.0, FontWeight.Medium, features = "tnum"),
    labelSmall = style(11.0, FontWeight.Medium, tracking = 0.6, features = "tnum"),
)

private val PassShapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.small), small = RoundedCornerShape(Radius.small),
    medium = RoundedCornerShape(Radius.medium), large = RoundedCornerShape(Radius.large), extraLarge = RoundedCornerShape(Radius.large),
)

/** Light, dark, or the same as Android: kept in the app's preferences, read by every screen through [PassTheme]. */
object Appearance {
    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"
    val choices = listOf(SYSTEM to "System", LIGHT to "Light", DARK to "Dark")

    private const val PREFS = "appearance"
    private const val KEY = "mode"
    private var state: MutableState<String>? = null

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mode(context: Context): MutableState<String> =
        state ?: mutableStateOf(prefs(context).getString(KEY, SYSTEM) ?: SYSTEM).also { state = it }

    fun set(context: Context, mode: String) {
        mode(context).value = mode
        prefs(context).edit().putString(KEY, mode).apply()
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable
fun PassTheme(content: @Composable () -> Unit) {
    val dark = when (Appearance.mode(LocalContext.current).value) {
        Appearance.DARK -> true
        Appearance.LIGHT -> false
        else -> isSystemInDarkTheme()
    }
    val p = if (dark) DarkColors else LightColors
    // The status and navigation bar icons follow the app's choice, not only the system's
    val view = LocalView.current
    if (!view.isInEditMode) SideEffect {
        view.context.activity()?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val base = if (p.dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = p.accentText, onPrimary = p.onAccent, primaryContainer = p.raised, onPrimaryContainer = p.text,
        secondary = p.muted, onSecondary = p.background, secondaryContainer = p.raised, onSecondaryContainer = p.text,
        tertiary = p.muted, background = p.background, onBackground = p.text, surface = p.surface, onSurface = p.text,
        surfaceVariant = p.raised, onSurfaceVariant = p.muted, outline = p.strong, outlineVariant = p.outline,
        surfaceContainerLowest = p.background, surfaceContainerLow = p.surface, surfaceContainer = p.surface,
        surfaceContainerHigh = p.raised, surfaceContainerHighest = p.pressed, surfaceTint = Color.Transparent,
        inverseSurface = p.text, inverseOnSurface = p.background, error = Danger, onError = Color.White,
    )
    CompositionLocalProvider(LocalPassColors provides p) {
        MaterialTheme(colorScheme = scheme, typography = PassTypography, shapes = PassShapes) {
            CompositionLocalProvider(LocalContentColor provides p.text, content = content)
        }
    }
}

// ─── Surfaces ────────────────────────────────────────────────────────────────

/** A hairline that catches the light along the top edge, fading out by the bottom. */
@Composable
fun edgeLight(selected: Boolean = false): BorderStroke {
    val p = Palette
    return when {
        selected -> BorderStroke(1.dp, p.accent.copy(alpha = 0.7f))
        p.dark -> BorderStroke(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.02f))))
        else -> BorderStroke(1.dp, p.outline)
    }
}

/** A solid card: one tone up from the page with a lit top edge. */
@Composable
fun Modifier.card(radius: Dp = Radius.medium, selected: Boolean = false): Modifier = cardShape(RoundedCornerShape(radius), selected)

@Composable
fun Modifier.cardShape(shape: Shape, selected: Boolean = false, color: Color? = null): Modifier {
    val p = Palette
    return this.clip(shape).background(color ?: if (selected) p.pressed else p.surface).border(edgeLight(selected), shape)
}

/** The page background: solid near-black with a soft light falling from the top, like the reference's studio lighting. */
@Composable
fun Modifier.spotlight(): Modifier {
    val p = Palette
    val glow = if (p.dark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.9f)
    return this.background(p.background).drawBehind {
        val center = Offset(size.width * 0.6f, -size.width * 0.15f)
        val radius = size.width * 1.1f
        drawCircle(Brush.radialGradient(listOf(glow, Color.Transparent), center = center, radius = radius), radius = radius, center = center)
    }
}

/** A raised, lit control face: brighter at the top, used for icon chips, the "+" button and promo icons. */
@Composable
fun litFace(inverted: Boolean = false): Brush {
    val p = Palette
    return when {
        inverted -> Brush.verticalGradient(listOf(Color.White, Color(0xFFBDBDC3)))
        p.dark -> Brush.verticalGradient(listOf(Color(0xFF3A3A40), Color(0xFF17171A)))
        else -> Brush.verticalGradient(listOf(Color.White, Color(0xFFE6E6EA)))
    }
}

// ─── Brand ───────────────────────────────────────────────────────────────────

/** The VaultSpec mark: twelve rounded bars, with the Pass keyhole cut out of the centre (brand/render-icons.swift). */
@Composable
fun LogoMark(size: Dp, color: Color = Color.White, keyhole: Boolean = true) {
    val bars = listOf(21 to 34, 27 to 42, 33 to 52, 39 to 62, 45 to 72, 51 to 78, 57 to 78, 63 to 72, 69 to 62, 75 to 52, 81 to 42, 87 to 34)
    // Offscreen, so the keyhole clears only the bars and whatever is behind the mark shows through
    Canvas(Modifier.size(size).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val s = this.size.minDimension / 84f
        val ox = (this.size.width - 84 * s) / 2 - 12 * s
        val oy = (this.size.height - 88 * s) / 2 - 10 * s
        for ((cx, h) in bars) {
            drawRoundRect(color, topLeft = Offset(ox + (cx - 2) * s, oy + (54 - h / 2f) * s), size = Size(4 * s, h * s),
                          cornerRadius = CornerRadius(2 * s))
        }
        if (keyhole) {
            val hole = Path().apply {
                addOval(Rect(Offset(ox + 54 * s, oy + 47 * s), 7.5f * s))
                moveTo(ox + 51 * s, oy + 50 * s); lineTo(ox + 57 * s, oy + 50 * s)
                lineTo(ox + 59.5f * s, oy + 70 * s); lineTo(ox + 48.5f * s, oy + 70 * s); close()
            }
            drawPath(hole, Color.Black, blendMode = BlendMode.Clear)
        }
    }
}

/** The app icon in miniature: white mark on the Ember tile. */
@Composable
fun LogoBadge(size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.225f)).background(LogoGradient), contentAlignment = Alignment.Center) {
        LogoMark(size * 0.66f)
    }
}

/** The badge in a circle, for small headers. */
@Composable
fun LogoCircle(size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(LogoGradient), contentAlignment = Alignment.Center) {
        LogoMark(size * 0.62f)
    }
}
