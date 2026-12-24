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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultspec.pass.R

// ─── Tokens ──────────────────────────────────────────────────────────────────

/**
 * The VaultSpec family look, as in Mail: paper and navy ink by day, navy paper at night, hairline rows. Ember is
 * Pass's one action colour (primary buttons); selection uses ink and links the family blue. Mirrors the web app's
 * styles.css and Apple's Theme.swift.
 */
@Immutable
data class PassColors(
    val background: Color, val surface: Color, val raised: Color, val pressed: Color, val well: Color,
    val outline: Color, val strong: Color, val highlight: Color,
    val text: Color, val muted: Color, val faint: Color,
    /** [accent] fills primary controls under [onAccent]; [accentText] is ember for text, kept for warnings of loss. */
    val accent: Color, val onAccent: Color, val accentText: Color,
    /** Navy ink for selection and filled secondary marks, and the blue for links and interactive icons. */
    val ink: Color, val onInk: Color, val link: Color, val dark: Boolean,
)

// Contrast (WCAG): text on surface 15:1, muted on paper 6.1:1, faint 4.8:1, white on ember 4.6:1, link 9:1 on paper.
private val DarkColors = PassColors(
    background = Color(0xFF0D1322), surface = Color(0xFF152035), raised = Color(0xFF1C2842), pressed = Color(0xFF24314F),
    well = Color(0xFF101828), outline = Color(0xFF222E47), strong = Color(0xFF34425F), highlight = Color.Transparent,
    text = Color(0xFFEEF1F7), muted = Color(0xFFA0AAC0), faint = Color(0xFF8E99B2),
    accent = Color(0xFFD83A16), onAccent = Color.White, accentText = Color(0xFFFF8A66),
    ink = Color(0xFFE8ECF5), onInk = Color(0xFF101A2E), link = Color(0xFFA9BFF2), dark = true,
)
private val LightColors = PassColors(
    background = Color(0xFFFBFBF8), surface = Color.White, raised = Color(0xFFEEF0F4), pressed = Color(0xFFE4E8EF),
    well = Color(0xFFF4F5F8), outline = Color(0xFFE1E5EC), strong = Color(0xFFC6CDD9), highlight = Color.Transparent,
    text = Color(0xFF16213A), muted = Color(0xFF56607A), faint = Color(0xFF626B82),
    accent = Color(0xFFD83A16), onAccent = Color.White, accentText = Color(0xFFBF3010),
    ink = Color(0xFF16213A), onInk = Color.White, link = Color(0xFF24448A), dark = false,
)

val LocalPassColors = staticCompositionLocalOf { LightColors }
val Palette: PassColors @Composable get() = LocalPassColors.current

/** The colour for interactive text and icons, cursors and sliders: the family's link blue. Fills use [Palette].accent. */
val Accent: Color @Composable get() = Palette.link
val OnAccent: Color @Composable get() = Palette.onAccent

/** Pass's ember, as on the app icon. (Magenta was the old gradient's second stop; it is the link blue now.) */
val Ember = Color(0xFFD83A16)
val Magenta = Color(0xFF3B63B8)
val LogoGradient = Brush.linearGradient(listOf(Ember, Ember))

/** Primary actions: solid ember. Kept as a brush so call sites don't change. */
val BrandGradient = Brush.horizontalGradient(listOf(Ember, Ember))

val Danger = Color(0xFFD94A42)
val Warning = Color(0xFFC88A1C)
val Success = Color(0xFF3F9A6E)
val Favorite = Color(0xFFC98A1E)

/** 8pt spacing scale. */
object Space {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** Corner radii, as on the web: 10 for controls, 14 for cards, 18 for sheets. */
object Radius {
    val small = 10.dp
    val medium = 14.dp
    val large = 18.dp
}

/** Buttons, fields and chips: softly rounded like the web's 10px controls. (The name stays from the older pill look.) */
val Pill: Shape = RoundedCornerShape(Radius.small)

/** Control heights: large (fields, primary buttons, search), medium (circle buttons), small (chips). */
object ControlSize {
    val large = 56.dp
    val medium = 44.dp
    val small = 32.dp
}

/** How much room the bottom bar takes at the bottom of phone screens. */
val LocalNavClearance = compositionLocalOf { 0.dp }

// Public Sans for the interface, Source Serif 4 for titles, as in Mail: one variable file each (OFL, see licenses/).
@OptIn(ExperimentalTextApi::class)
private fun variable(res: Int, weight: FontWeight) =
    Font(res, weight, variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)))

private val Sans = FontFamily(
    variable(R.font.public_sans, FontWeight.Normal), variable(R.font.public_sans, FontWeight.Medium),
    variable(R.font.public_sans, FontWeight.SemiBold), variable(R.font.public_sans, FontWeight.Bold),
)
val Serif = FontFamily(variable(R.font.source_serif_4, FontWeight.SemiBold), variable(R.font.source_serif_4, FontWeight.Bold))

private fun style(size: Double, weight: FontWeight, line: Double = size * 1.3, tracking: Double = 0.0, features: String? = null,
                  family: FontFamily = Sans) =
    TextStyle(fontFamily = family, fontSize = size.sp, fontWeight = weight, lineHeight = line.sp, letterSpacing = tracking.sp,
              fontFeatureSettings = features)

private val PassTypography = Typography(
    displayLarge = style(44.0, FontWeight.SemiBold, line = 52.0, tracking = -0.6, family = Serif),
    displayMedium = style(38.0, FontWeight.SemiBold, line = 46.0, tracking = -0.5, family = Serif),
    displaySmall = style(32.0, FontWeight.SemiBold, line = 40.0, tracking = -0.4, family = Serif),
    headlineLarge = style(28.0, FontWeight.SemiBold, line = 34.0, tracking = -0.3, family = Serif),
    headlineMedium = style(24.0, FontWeight.SemiBold, line = 30.0, tracking = -0.25, family = Serif),
    headlineSmall = style(21.0, FontWeight.SemiBold, line = 27.0, tracking = -0.2, family = Serif),
    titleLarge = style(18.0, FontWeight.SemiBold, tracking = -0.2), titleMedium = style(16.0, FontWeight.SemiBold, tracking = -0.1),
    titleSmall = style(14.0, FontWeight.Medium), bodyLarge = style(15.0, FontWeight.Normal), bodyMedium = style(14.0, FontWeight.Normal),
    bodySmall = style(13.0, FontWeight.Normal), labelLarge = style(15.0, FontWeight.Medium),
    labelMedium = style(13.0, FontWeight.Medium, features = "tnum"),
    labelSmall = style(12.0, FontWeight.Medium, features = "tnum"),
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
        primary = p.ink, onPrimary = p.onInk, primaryContainer = p.raised, onPrimaryContainer = p.text,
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

/** A card's hairline edge; ink when selected. (The name stays from the older lit-edge look.) */
@Composable
fun edgeLight(selected: Boolean = false): BorderStroke {
    val p = Palette
    return if (selected) BorderStroke(1.dp, p.text) else BorderStroke(1.dp, p.outline)
}

/** A card: white (navy at night) on the paper, with a hairline edge. */
@Composable
fun Modifier.card(radius: Dp = Radius.medium, selected: Boolean = false): Modifier = cardShape(RoundedCornerShape(radius), selected)

@Composable
fun Modifier.cardShape(shape: Shape, selected: Boolean = false, color: Color? = null): Modifier {
    val p = Palette
    return this.clip(shape).background(color ?: if (selected) p.pressed else p.surface).border(edgeLight(selected), shape)
}

/** The page background: plain paper (navy at night). (The name stays from the older lit look.) */
@Composable
fun Modifier.spotlight(): Modifier = this.background(Palette.background)

/** A control face for icon chips and the "+" button: flat surface, or ink when [inverted]. */
@Composable
fun litFace(inverted: Boolean = false): Brush {
    val p = Palette
    return if (inverted) SolidColor(p.ink) else SolidColor(p.surface)
}

/** The security tint printed inside a VaultSpec envelope: two crossed sets of fine lines, as in Mail. */
fun Modifier.securityTint(dark: Boolean): Modifier = drawBehind {
    val ink = if (dark) Color(0xFF8B98B3) else Color(0xFF5D6B85)
    val d = 4.dp.toPx() * 1.4142f
    var x = -size.height
    while (x < size.width) {
        drawLine(ink.copy(alpha = 0.22f), Offset(x, 0f), Offset(x + size.height, size.height), strokeWidth = 0.75.dp.toPx())
        x += d
    }
    val e = 6.dp.toPx() * 1.4142f
    x = -size.height
    while (x < size.width + size.height) {
        drawLine(ink.copy(alpha = 0.13f), Offset(x, size.height), Offset(x + size.height, 0f), strokeWidth = 0.75.dp.toPx())
        x += e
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
