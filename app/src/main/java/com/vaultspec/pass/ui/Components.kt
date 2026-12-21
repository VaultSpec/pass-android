package com.vaultspec.pass.ui

import com.vaultspec.pass.data.OrgRules
import com.vaultspec.pass.data.SiteIcons
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultspec.pass.data.FieldKind
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.OneTimeCode
import com.vaultspec.pass.data.VaultHealth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.security.SecureRandom
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import androidx.compose.ui.graphics.lerp

// ─── Item visuals ────────────────────────────────────────────────────────────

val ItemType.icon: ImageVector
    get() = when (this) {
        ItemType.LOGIN -> Ph.Key
        ItemType.PASSWORD -> Ph.Password
        ItemType.NOTE -> Ph.Note
        ItemType.API_CREDENTIAL -> Ph.PlugsConnected
        ItemType.CARD -> Ph.CreditCard
        ItemType.IDENTITY -> Ph.IdentificationCard
        ItemType.BANK_ACCOUNT -> Ph.Bank
        ItemType.WIFI -> Ph.WifiHigh
        ItemType.SSH_KEY -> Ph.TerminalWindow
        ItemType.DATABASE -> Ph.Database
        ItemType.SERVER -> Ph.HardDrives
        ItemType.SOFTWARE_LICENSE -> Ph.Certificate
        ItemType.CRYPTO_WALLET -> Ph.CurrencyBtc
        ItemType.EMAIL_ACCOUNT -> Ph.At
        ItemType.PASSPORT -> Ph.AirplaneTilt
        ItemType.DRIVER_LICENSE -> Ph.Car
        ItemType.AADHAAR -> Ph.IdentificationBadge
        ItemType.PAN -> Ph.CurrencyInr
        ItemType.MEMBERSHIP -> Ph.Ticket
        ItemType.ONE_TIME_CODE -> Ph.Timer
        ItemType.ENVIRONMENT -> Ph.BracketsCurly
        ItemType.OTHER -> Ph.SquaresFour
    }

/** Each type's glyph colour: the only colour in the UI, like brand logos on black discs. */
val ItemType.tint: Color
    get() = when (this) {
        ItemType.LOGIN -> Color(0xFF6EA8FF)
        ItemType.PASSWORD -> Color(0xFF2DD4BF)
        ItemType.NOTE -> Color(0xFFFBBF24)
        ItemType.API_CREDENTIAL -> Color(0xFF34D399)
        ItemType.CARD -> Color(0xFFF472B6)
        ItemType.IDENTITY -> Color(0xFFA78BFA)
        ItemType.BANK_ACCOUNT -> Color(0xFFFB923C)
        ItemType.WIFI -> Color(0xFF22D3EE)
        ItemType.SSH_KEY -> Color(0xFFA3E635)
        ItemType.DATABASE -> Color(0xFFF87171)
        ItemType.SERVER -> Color(0xFF818CF8)
        ItemType.SOFTWARE_LICENSE -> Color(0xFFFACC15)
        ItemType.CRYPTO_WALLET -> Color(0xFFF59E0B)
        ItemType.EMAIL_ACCOUNT -> Color(0xFF38BDF8)
        ItemType.PASSPORT -> Color(0xFFC084FC)
        ItemType.DRIVER_LICENSE -> Color(0xFF4ADE80)
        ItemType.AADHAAR -> Color(0xFFFB923C)
        ItemType.PAN -> Color(0xFF60A5FA)
        ItemType.MEMBERSHIP -> Color(0xFFFB7185)
        ItemType.ONE_TIME_CODE -> Color(0xFF5EEAD4)
        ItemType.ENVIRONMENT -> Color(0xFF86EFAC)
        ItemType.OTHER -> Color(0xFFA1A1AA)
    }

val ItemType.blurb: String
    get() = when (this) {
        ItemType.LOGIN -> "Username, password and one-time codes for a site"
        ItemType.PASSWORD -> "A single password, nothing else"
        ItemType.NOTE -> "Encrypted free-form text"
        ItemType.API_CREDENTIAL -> "Keys and tokens for an API or service"
        ItemType.CARD -> "Number, expiry and security code"
        ItemType.IDENTITY -> "Name, address and contact details"
        ItemType.BANK_ACCOUNT -> "Account, routing and SWIFT numbers"
        ItemType.WIFI -> "Network name and password"
        ItemType.SSH_KEY -> "Private key, public key and passphrase"
        ItemType.DATABASE -> "Host, port and credentials"
        ItemType.SERVER -> "Admin URL and credentials"
        ItemType.SOFTWARE_LICENSE -> "License key and registration details"
        ItemType.CRYPTO_WALLET -> "Recovery phrase and wallet address"
        ItemType.EMAIL_ACCOUNT -> "Mailbox login and server settings"
        ItemType.PASSPORT -> "Passport number and dates"
        ItemType.DRIVER_LICENSE -> "License number, class and expiry"
        ItemType.AADHAAR -> "Aadhaar number, VID and address"
        ItemType.PAN -> "PAN, name and date of birth"
        ItemType.MEMBERSHIP -> "Loyalty, gym or club membership"
        ItemType.ONE_TIME_CODE -> "Two-factor codes for an account"
        ItemType.ENVIRONMENT -> "A project's KEY=value variables"
        ItemType.OTHER -> ""
    }

/** How the "New Item" sheet groups the types. Every creatable type appears once. */
val newItemGroups: List<Pair<String, List<ItemType>>> = listOf(
    "Popular" to listOf(ItemType.LOGIN, ItemType.PASSWORD, ItemType.NOTE, ItemType.ONE_TIME_CODE, ItemType.API_CREDENTIAL),
    "Finance" to listOf(ItemType.CARD, ItemType.BANK_ACCOUNT, ItemType.CRYPTO_WALLET),
    "Identity" to listOf(ItemType.IDENTITY, ItemType.AADHAAR, ItemType.PAN, ItemType.PASSPORT, ItemType.DRIVER_LICENSE, ItemType.MEMBERSHIP),
    "Infrastructure" to listOf(ItemType.SERVER, ItemType.DATABASE, ItemType.SSH_KEY, ItemType.ENVIRONMENT, ItemType.WIFI, ItemType.EMAIL_ACCOUNT,
                               ItemType.SOFTWARE_LICENSE),
)

val FieldKind.icon: ImageVector
    get() = when (this) {
        FieldKind.CONCEALED, FieldKind.CONCEALED_MULTILINE -> Ph.Key
        FieldKind.TOTP -> Ph.ClockCountdown
        FieldKind.URL -> Ph.Link
        FieldKind.EMAIL -> Ph.EnvelopeSimple
        FieldKind.PHONE -> Ph.Phone
        FieldKind.DATE -> Ph.CalendarBlank
        FieldKind.MONTH_YEAR -> Ph.CalendarDots
        FieldKind.MULTILINE -> Ph.TextAlignLeft
        FieldKind.TEXT -> Ph.TextAa
        FieldKind.NUMBER -> Ph.Hash
    }

val FieldKind.blurb: String
    get() = when (this) {
        FieldKind.TEXT -> "Any visible text"
        FieldKind.CONCEALED -> "Hidden until revealed, with a generator"
        FieldKind.TOTP -> "Six-digit codes from a setup key"
        FieldKind.URL -> "A link you can open"
        FieldKind.EMAIL -> "An address you can write to"
        FieldKind.PHONE -> "A number you can call"
        FieldKind.DATE -> "A calendar date"
        FieldKind.MONTH_YEAR -> "Expiry or renewal month"
        FieldKind.MULTILINE -> "Longer text over several lines"
        FieldKind.NUMBER, FieldKind.CONCEALED_MULTILINE -> ""
    }

/** A dark disc holding the type's coloured duotone icon. */
@Composable
fun TypeTile(type: ItemType, size: Dp = 48.dp) {
    val p = Palette
    Box(Modifier.size(size).clip(CircleShape).background(p.well).border(edgeLight(), CircleShape), contentAlignment = Alignment.Center) {
        Icon(type.icon, null, tint = type.tint, modifier = Modifier.size(size * 0.5f))
    }
}

/**
 * The first bundled brand logo matching any of [queries] (URLs, domains or names, in priority order), on a dark disc.
 * Shows [fallback] while looking up and when nothing matches.
 */
@Composable
fun ServiceIcon(queries: List<String>, size: Dp = 48.dp, fallback: @Composable () -> Unit) {
    val context = LocalContext.current
    val keys = queries.map { it.trim() }.filter { it.length >= 2 }
    val cached = keys.firstNotNullOfOrNull { BrandIconPack.cached(it) }
    val icon by produceState(cached, keys) {
        value = cached ?: withContext(Dispatchers.IO) { keys.firstNotNullOfOrNull { BrandIconPack.find(context.applicationContext, it) } }
    }
    // No bundled logo: the site's own icon, fetched from that site only
    val host = keys.firstNotNullOfOrNull(SiteIcons::host)
    val site by produceState(host?.let(SiteIcons::cached), host, icon == null) {
        if (icon != null || host == null || value != null || SiteIcons.looked(host)) return@produceState
        delay(150)   // skip rows that scroll straight past
        value = SiteIcons.image(context, host)
    }
    when {
        icon != null -> BrandDisc(icon!!, size)
        site != null -> SiteDisc(site!!, size)
        else -> fallback()
    }
}

/** A website's own icon on the same disc as bundled logos. */
@Composable
private fun SiteDisc(image: Bitmap, size: Dp) {
    val bitmap = remember(image) { image.asImageBitmap() }
    Box(Modifier.size(size).clip(CircleShape).background(Palette.well).border(edgeLight(), CircleShape), contentAlignment = Alignment.Center) {
        Image(bitmap, null, Modifier.size(size * 0.56f).clip(RoundedCornerShape(size * 0.12f)), contentScale = ContentScale.Fit,
              filterQuality = FilterQuality.High)
    }
}

@Composable
private fun BrandDisc(icon: BrandIcon, size: Dp) {
    val p = Palette
    val lum = icon.color.luminance()
    // Near-black brands vanish on the dark disc and near-white ones on the light one: draw those in the text colour
    val glyph = when {
        p.dark && lum < 0.08f -> p.text
        !p.dark && lum > 0.8f -> p.text
        // Dark brand colours (Atlassian, Codecademy, PayPal…) fade into the dark disc: lift them, keeping the hue.
        p.dark -> readableOn(icon.color, p.well)
        else -> icon.color
    }
    Box(Modifier.size(size).clip(CircleShape).background(p.well).border(edgeLight(), CircleShape).semantics { contentDescription = icon.slug },
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size * 0.5f)) {
            scale(this.size.width / BrandIconPack.VIEWPORT, pivot = Offset.Zero) { drawPath(icon.path, glyph) }
        }
    }
}

/** A dark disc with the item's initial, coloured consistently from its name. */
@Composable
fun Monogram(name: String, size: Dp = 48.dp) {
    // Same hash as the iOS app (64-bit, wrapping, over Unicode code points), so items match across devices
    var hash = 5381L
    name.lowercase().codePoints().forEach { hash = hash * 33 + it }
    val hue = (abs(hash) % 360).toFloat()
    val p = Palette
    Box(Modifier.size(size).clip(CircleShape).background(p.well).border(edgeLight(), CircleShape), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = if (p.dark) Color.hsv(hue, 0.55f, 1f) else Color.hsv(hue, 0.7f, 0.65f),
             fontWeight = FontWeight.Bold, fontSize = (size.value * 0.44f).sp)
    }
}

/** A raised disc for a field kind, used in the "Add Field" sheet. */
@Composable
fun KindTile(kind: FieldKind, size: Dp = 44.dp) {
    val p = Palette
    Box(Modifier.size(size).clip(CircleShape).background(p.raised).border(edgeLight(), CircleShape), contentAlignment = Alignment.Center) {
        Icon(kind.icon, null, tint = p.text, modifier = Modifier.size(size * 0.46f))
    }
}

// ─── Hero ────────────────────────────────────────────────────────────────────

/** A lit pill with an icon, set into a headline between words. */
@Composable
fun IconChip(icon: ImageVector, width: Dp = 64.dp, height: Dp = 44.dp, inverted: Boolean = false) {
    val p = Palette
    Box(Modifier.size(width, height).clip(Pill).background(litFace(inverted)).border(edgeLight(), Pill), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = if (inverted) Color(0xFF111113) else p.text, modifier = Modifier.size(height * 0.58f))
    }
}

// ─── Layout ──────────────────────────────────────────────────────────────────

/**
 * A screen header. [centered] for sub-screens (circle buttons either side of a short title);
 * otherwise a large left-aligned title with a small eyebrow above it.
 */
@Composable
fun TopBar(
    title: String, modifier: Modifier = Modifier, eyebrow: String? = null, divider: Boolean = false, centered: Boolean = false,
    navigation: (@Composable () -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(if (centered || title.isEmpty()) 64.dp else 76.dp).padding(horizontal = Space.lg),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            navigation?.invoke()
            Column(Modifier.weight(1f), horizontalAlignment = if (centered) Alignment.CenterHorizontally else Alignment.Start) {
                eyebrow?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Palette.muted, maxLines = 1) }
                Text(title, style = if (centered) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                     maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            actions()
        }
        if (divider) HorizontalDivider(thickness = 1.dp, color = Palette.outline)
    }
}

/** A heading over a list: title on the left, an optional action ("See all") on the right. */
@Composable
fun SectionTitle(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    val p = Palette
    Row(modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        action?.let {
            Text(it, style = MaterialTheme.typography.labelMedium, color = p.muted,
                 modifier = Modifier.clip(Pill).then(if (onAction != null) Modifier.clickable(onClick = onAction) else Modifier)
                     .padding(horizontal = 8.dp, vertical = 4.dp))
        }
    }
}

/** A card of rows separated by hairlines, with a heading above it. */
@Composable
fun RowGroup(modifier: Modifier = Modifier, title: String? = null, trailing: (@Composable () -> Unit)? = null,
             content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth()) {
        if (title != null || trailing != null) {
            Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 4.dp, bottom = Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Text(title.orEmpty(), style = MaterialTheme.typography.titleSmall, color = Palette.muted, modifier = Modifier.weight(1f))
                trailing?.invoke()
            }
        }
        Column(Modifier.fillMaxWidth().card(), content = content)
    }
}

@Composable
fun RowDivider(inset: Dp = Space.lg) = HorizontalDivider(Modifier.padding(start = inset), thickness = 1.dp, color = Palette.outline)

/** A small pill label: an item's type, a vault, a filter. */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, tint: Color = Palette.muted, selected: Boolean = false) {
    val p = Palette
    Row(modifier.height(30.dp).clip(Pill).background(if (selected) p.accent else p.raised).padding(horizontal = Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        icon?.let { Icon(it, null, tint = if (selected) p.onAccent else tint, modifier = Modifier.size(14.dp)) }
        Text(text, style = MaterialTheme.typography.labelMedium, color = if (selected) p.onAccent else p.text, maxLines = 1)
    }
}

/** A key-cap style count, e.g. results in the search pill. */
@Composable
fun Kbd(text: String) {
    val p = Palette
    Text(text, style = MaterialTheme.typography.labelSmall, color = p.muted,
         modifier = Modifier.clip(Pill).background(p.raised).padding(horizontal = 8.dp, vertical = 3.dp))
}

/** Pick one of a few options, as a pill track with a solid accent thumb. */
@Composable
fun <T> SegmentedControl(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val p = Palette
    Row(modifier.fillMaxWidth().height(48.dp).cardShape(Pill).padding(4.dp)) {
        options.forEach { (value, label) ->
            val on = value == selected
            Box(Modifier.weight(1f).fillMaxHeight().clip(Pill).then(if (on) Modifier.background(p.accent) else Modifier)
                    .clickable { onSelect(value) }, contentAlignment = Alignment.Center) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (on) p.onAccent else p.muted, maxLines = 1)
            }
        }
    }
}

/** A bottom sheet with a title, holding a list of [SheetRow]s. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PassSheet(onDismiss: () -> Unit, title: String, subtitle: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = Palette
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.statusBarsPadding(),
        containerColor = p.surface, contentColor = p.text, scrimColor = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(topStart = Radius.large, topEnd = Radius.large), tonalElevation = 0.dp,
        dragHandle = { Box(Modifier.padding(vertical = Space.md).size(width = 40.dp, height = 4.dp).clip(CircleShape).background(p.strong)) },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = Space.lg)) {
            Column(Modifier.padding(horizontal = Space.xl).padding(bottom = Space.sm)) {
                Text(title, style = MaterialTheme.typography.headlineSmall)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = p.muted, modifier = Modifier.padding(top = 4.dp)) }
            }
            content()
        }
    }
}

@Composable
fun SheetHeading(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = Palette.muted,
         modifier = Modifier.padding(start = Space.xl, end = Space.xl, top = Space.lg, bottom = Space.xs))
}

@Composable
fun SheetRow(title: String, description: String?, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null, leading: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.xl, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (!description.isNullOrEmpty()) Text(description, style = MaterialTheme.typography.bodySmall, color = Palette.muted)
        }
        trailing?.invoke()
    }
}

/** A brief confirmation pill at the bottom of the screen ("Password copied"). */
@Composable
fun PassSnackbar(message: String?, modifier: Modifier = Modifier) {
    var last by remember { mutableStateOf("") }
    if (message != null) last = message
    val p = Palette
    AnimatedVisibility(message != null, modifier,
                       enter = fadeIn(tween(140)) + slideInVertically(tween(180)) { it / 2 },
                       exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 2 }) {
        Row(Modifier.height(48.dp).clip(Pill).background(p.accent).padding(start = 14.dp, end = 18.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            Icon(Icons.Rounded.CheckCircle, null, tint = p.onAccent, modifier = Modifier.size(18.dp))
            Text(last, style = MaterialTheme.typography.labelLarge, color = p.onAccent)
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, message: String, modifier: Modifier = Modifier) {
    val p = Palette
    Column(modifier.padding(Space.xxl), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(64.dp).clip(CircleShape).background(litFace()).border(edgeLight(), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = p.text, modifier = Modifier.size(26.dp))
        }
        Spacer(Modifier.height(Space.sm))
        Text(title, style = MaterialTheme.typography.titleLarge)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = p.muted, textAlign = TextAlign.Center)
    }
}

@Composable
fun Toggle(label: String, value: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, onChange: (Boolean) -> Unit) {
    val p = Palette
    Row(modifier.fillMaxWidth().clickable { onChange(!value) }.padding(horizontal = Space.lg, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        icon?.let { IconDisc(it); Spacer(Modifier.width(Space.md)) }
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(value, onChange, colors = SwitchDefaults.colors(
            checkedTrackColor = p.accent, checkedThumbColor = p.onAccent, checkedBorderColor = p.accent, checkedIconColor = p.accent,
            uncheckedTrackColor = p.raised, uncheckedThumbColor = p.muted, uncheckedBorderColor = p.strong,
        ))
    }
}

/** A small raised disc around a row's icon. */
@Composable
fun IconDisc(icon: ImageVector, tint: Color = Palette.text, size: Dp = 36.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Palette.raised), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(size * 0.5f))
    }
}

@Composable
fun ConfirmDialog(title: String, message: String, action: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val p = Palette
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                text = { Text(message, style = MaterialTheme.typography.bodyMedium, color = p.muted) },
                containerColor = p.surface, shape = RoundedCornerShape(Radius.large), tonalElevation = 0.dp,
                modifier = Modifier.border(edgeLight(), RoundedCornerShape(Radius.large)),
                confirmButton = { TextButton(onClick = { onDismiss(); onConfirm() }) { Text(action, color = Danger) } },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = p.muted) } })
}

/** A message with a single OK. */
@Composable
fun InfoDialog(title: String, message: String, onDismiss: () -> Unit) {
    val p = Palette
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title, style = MaterialTheme.typography.titleLarge) },
                text = { Text(message, style = MaterialTheme.typography.bodyMedium, color = p.muted) },
                containerColor = p.surface, shape = RoundedCornerShape(Radius.large), tonalElevation = 0.dp,
                modifier = Modifier.border(edgeLight(), RoundedCornerShape(Radius.large)),
                confirmButton = { TextButton(onClick = onDismiss) { Text("OK", color = p.text) } })
}

// ─── Inputs ──────────────────────────────────────────────────────────────────

/** A standalone pill field with its label above, used on the sign-in and settings forms. */
@Composable
fun PassField(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    icon: ImageVector? = null, secret: Boolean = false, keyboard: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next, onDone: () -> Unit = {}, singleLine: Boolean = true, monospace: Boolean = false,
) {
    var reveal by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val p = Palette
    val style = MaterialTheme.typography.bodyLarge.copy(color = p.text, fontFamily = if (monospace) FontFamily.Monospace else null)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (focused) p.text else p.muted, modifier = Modifier.padding(start = Space.lg))
        Row(Modifier.fillMaxWidth().height(ControlSize.large).clip(Pill).background(p.surface)
                .border(if (focused) BorderStroke(1.5.dp, p.accent) else edgeLight(), Pill)
                .padding(start = 18.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            icon?.let { Icon(it, null, tint = if (focused) p.text else p.muted, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(Space.md)) }
            BasicTextField(
                value = value, onValueChange = onValueChange, textStyle = style, cursorBrush = SolidColor(p.accent), singleLine = singleLine,
                visualTransformation = if (secret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else keyboard, imeAction = imeAction,
                                                  autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onDone = { onDone() }, onGo = { onDone() }, onSearch = { onDone() }),
                modifier = Modifier.weight(1f).onFocusChanged { focused = it.isFocused },
            )
            if (secret) RoundAction(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "Hide" else "Show",
                                    { reveal = !reveal })
            else Spacer(Modifier.width(Space.md))
        }
    }
}

/**
 * One row of an item form: a small label over a borderless input, like a line on a card.
 * [labelEditor] replaces the label with an editable one (custom fields).
 */
@Composable
fun FormRow(
    label: String, value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    placeholder: String = "", secret: Boolean = false, multiline: Boolean = false, monospace: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text, labelEditor: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val p = Palette
    var reveal by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val style = MaterialTheme.typography.bodyLarge.copy(color = p.text, fontFamily = if (monospace || (secret && reveal)) FontFamily.Monospace else null)
    Row(modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = Space.md, bottom = Space.md), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        Column(Modifier.weight(1f)) {
            if (labelEditor != null) labelEditor()
            else Text(label, style = MaterialTheme.typography.labelMedium, color = if (focused) p.text else p.muted)
            Box(Modifier.padding(top = Space.xs)) {
                if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = style.copy(color = p.faint), maxLines = 1)
                BasicTextField(
                    value = value, onValueChange = onValueChange, textStyle = style, cursorBrush = SolidColor(p.accent),
                    singleLine = !multiline, minLines = if (multiline) 2 else 1,
                    visualTransformation = if (secret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(keyboardType = if (secret && !multiline) KeyboardType.Password else keyboard,
                                                      autoCorrectEnabled = !secret && keyboard == KeyboardType.Text && multiline,
                                                      imeAction = if (multiline) ImeAction.Default else ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                )
            }
        }
        if (secret) RoundAction(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "Hide" else "Show",
                                { reveal = !reveal })
        trailing()
    }
}

/** A row at the end of a card that adds something: a website, a field, a section. */
@Composable
fun AddRow(label: String, icon: ImageVector = Icons.Rounded.Add, onClick: () -> Unit) {
    val p = Palette
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Space.lg, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(p.accent), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = p.onAccent, modifier = Modifier.size(16.dp))
        }
        Text(label, style = MaterialTheme.typography.labelLarge, color = p.text)
    }
}

// ─── Buttons and feedback ────────────────────────────────────────────────────

/** The main action: an Ember gradient pill (or a solid [color], e.g. for destructive actions). */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, working: Boolean = false,
                  workingText: String? = null, enabled: Boolean = true, color: Color? = null) {
    val p = Palette
    val active = enabled && !working
    val content = if (color != null) Color.White else p.onAccent
    Row(modifier.fillMaxWidth().height(ControlSize.large).clip(Pill)
            .then(when {
                !(active || working) -> Modifier.background(p.raised)
                color != null -> Modifier.background(color)
                else -> Modifier.background(BrandGradient)
            })
            .clickable(enabled = active, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (working) {
            CircularProgressIndicator(Modifier.size(18.dp), color = content, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        }
        Text(if (working) workingText ?: text else text, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
             color = if (active || working) content else p.faint)
    }
}

/** A secondary action: a dark pill with a lit edge. */
@Composable
fun SecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null, tint: Color = Palette.text) {
    Row(modifier.fillMaxWidth().height(ControlSize.large).cardShape(Pill).clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        icon?.let { Icon(it, null, tint = tint, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(Space.sm)) }
        Text(text, style = MaterialTheme.typography.labelLarge, color = tint)
    }
}

/** A small pill for headers: solid accent when [primary], otherwise outlined. */
@Composable
fun CompactButton(text: String, onClick: () -> Unit, icon: ImageVector? = null, primary: Boolean = false, enabled: Boolean = true) {
    val p = Palette
    Row(Modifier.height(ControlSize.medium).clip(Pill)
            .then(when {
                primary && enabled -> Modifier.background(BrandGradient)
                primary -> Modifier.background(p.raised)
                else -> Modifier.border(1.dp, p.strong, Pill)
            })
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val color = when { primary && enabled -> p.onAccent; enabled -> p.text; else -> p.faint }
        icon?.let { Icon(it, null, tint = color, modifier = Modifier.size(16.dp)) }
        Text(text, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = color)
    }
}

/** A circle icon button: ghost on rows, outlined ([bordered]) in headers like the reference's menu button. */
@Composable
fun RoundAction(icon: ImageVector, description: String, onClick: () -> Unit, tint: Color = Palette.muted, bordered: Boolean = false) {
    val p = Palette
    val size = if (bordered) ControlSize.medium else 40.dp
    Box(Modifier.size(size).clip(CircleShape)
            .then(if (bordered) Modifier.border(1.dp, p.strong, CircleShape) else Modifier)
            .clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = if (bordered && tint == p.muted) p.text else tint, modifier = Modifier.size(20.dp))
    }
}

@Composable
fun ErrorText(message: String?) {
    if (message == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        Icon(Icons.Rounded.Warning, null, tint = Danger, modifier = Modifier.size(16.dp))
        Text(message, color = Danger, style = MaterialTheme.typography.bodySmall)
    }
}

/** Time left for a one-time code, as a small draining ring. */
@Composable
fun CountdownRing(remaining: Int, period: Int, size: Dp = 22.dp) {
    val color = if (remaining <= 5) Danger else Palette.accentText
    val track = Palette.strong
    Canvas(Modifier.size(size)) {
        val stroke = 2.dp.toPx()
        val inset = stroke / 2
        val arcSize = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
        drawArc(color, -90f, 360f * remaining / period, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

/** A one-time code: large and monospaced, with a pill draining toward the next code. */
@Composable
fun TotpBar(code: OneTimeCode, now: Long, modifier: Modifier = Modifier) {
    val p = Palette
    val remaining = code.secondsRemaining(now)
    val urgent = remaining <= 5
    val color = if (urgent) Danger else p.text
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(OneTimeCode.formatted(code.code(now)), style = MonoStyle.copy(fontSize = 28.sp, letterSpacing = 3.sp, fontWeight = FontWeight.Medium),
                 color = color, modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(Space.md))
            Text("${remaining}s", style = MaterialTheme.typography.labelMedium, color = if (urgent) color else p.muted,
                 modifier = Modifier.clip(Pill).background(p.raised).padding(horizontal = 8.dp, vertical = 2.dp))
        }
        Box(Modifier.width(160.dp).height(4.dp).clip(Pill).background(p.raised)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(remaining.toFloat() / code.period).clip(Pill).background(color))
        }
    }
}

/** A password with digits and symbols coloured, so look-alike characters are easy to tell apart. */
@Composable
fun passwordAnnotated(password: String): AnnotatedString {
    val digit = Color(0xFF6EA8FF)
    val symbol = Color(0xFFFFB020)
    return buildAnnotatedString {
        password.forEach { c ->
            when {
                c.isDigit() -> withStyle(SpanStyle(color = digit)) { append(c) }
                !c.isLetter() -> withStyle(SpanStyle(color = symbol)) { append(c) }
                else -> append(c)
            }
        }
    }
}

val MonoStyle: TextStyle @Composable get() = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)

// ─── Password strength and generator ─────────────────────────────────────────

enum class Strength(val label: String, val color: Color) {
    WEAK("Weak", Color(0xFFFF5A5F)), FAIR("Fair", Color(0xFFFFB020)), GOOD("Good", Color(0xFFA3E635)), STRONG("Strong", Color(0xFF34D399));

    companion object {
        fun of(password: String): Strength {
            var pool = 0
            if (password.any { it.isLowerCase() }) pool += 26
            if (password.any { it.isUpperCase() }) pool += 26
            if (password.any { it.isDigit() }) pool += 10
            if (password.any { !it.isLetterOrDigit() }) pool += 32
            val bits = VaultHealth.guessLength(password) * ln(maxOf(pool, 1).toDouble()) / ln(2.0)
            return when { bits < 45 -> WEAK; bits < 60 -> FAIR; bits < 80 -> GOOD; else -> STRONG }
        }
    }
}

@Composable
fun StrengthMeter(password: String, modifier: Modifier = Modifier) {
    val strength = Strength.of(password)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        repeat(4) { i ->
            Box(Modifier.weight(1f).height(4.dp).clip(Pill).background(
                if (password.isNotEmpty() && i <= strength.ordinal) strength.color else Palette.raised))
        }
        Text(if (password.isEmpty()) "" else strength.label, color = strength.color, style = MaterialTheme.typography.labelMedium,
             textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
    }
}

/** Random passwords from the system CSPRNG, with at least one character of each chosen kind. PINs: [PinGenerator]. */
data class PasswordGenerator(val length: Int = 20, val uppercase: Boolean = true, val digits: Boolean = true,
                             val symbols: Boolean = true, val avoidAmbiguous: Boolean = true) {
    private fun sets(): List<String> {
        val ambiguous = "0O1lI|"
        return listOfNotNull(
            "abcdefghijklmnopqrstuvwxyz", "ABCDEFGHIJKLMNOPQRSTUVWXYZ".takeIf { uppercase },
            "0123456789".takeIf { digits }, "!@#$%^&*()-_=+[]{};:,.?/".takeIf { symbols },
        ).map { set -> if (avoidAmbiguous) set.filter { it !in ambiguous } else set }
    }

    fun generate(): String {
        val random = SecureRandom()
        val sets = sets()
        val all = sets.joinToString("")
        val chars = sets.map { it[random.nextInt(it.length)] }.toMutableList()
        while (chars.size < maxOf(length, sets.size)) chars.add(all[random.nextInt(all.length)])
        chars.shuffle(random)
        return chars.joinToString("")
    }

    val entropy: Int get() = (length * ln(sets().joinToString("").length.toDouble()) / ln(2.0)).toInt()

    companion object {
        val passwordLengths = 8..64
    }
}

/** Seconds, if an organisation asks for less than a minute. */
var clipboardLimit: Int? = null

/** Copies to the clipboard, marked sensitive so it's hidden from previews, and clears it after 60 seconds. */
fun copySensitive(context: Context, scope: CoroutineScope, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text).apply {
        description.extras = PersistableBundle().apply {
            putBoolean(if (Build.VERSION.SDK_INT >= 33) android.content.ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE", true)
        }
    }
    clipboard.setPrimaryClip(clip)
    scope.launch {
        delay(OrgRules.within(60, clipboardLimit) * 1000L)
        if (clipboard.primaryClip?.getItemAt(0)?.text == text) {
            if (Build.VERSION.SDK_INT >= 28) clipboard.clearPrimaryClip() else clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
        }
    }
}

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance(); val lb = b.luminance()
    return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
}

/** [color] lifted toward white, keeping its hue, until it reaches [ratio] against [background]. */
private fun readableOn(color: Color, background: Color, ratio: Float = 3.5f): Color {
    if (contrast(color, background) >= ratio) return color
    var mixed = color
    for (step in 1..10) {
        mixed = lerp(color, Color.White, step / 10f)
        if (contrast(mixed, background) >= ratio) break
    }
    return mixed
}
