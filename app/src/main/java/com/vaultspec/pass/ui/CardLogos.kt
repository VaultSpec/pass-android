package com.vaultspec.pass.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultspec.pass.data.CardNetwork
import com.vaultspec.pass.data.IndianBank
import com.vaultspec.pass.data.ItemPayload
import com.vaultspec.pass.data.ItemType
import com.vaultspec.pass.data.cardNetwork
import com.vaultspec.pass.data.indianBank
import com.vaultspec.pass.data.isVaultSpecItem
import kotlin.math.min

// Card network and bank marks: Simple Icons (CC0) from the bundled brand pack, a RuPay wordmark and bank monograms
// where nothing can be bundled (ICONS.md). Same layout and colours as the Apple and web apps.

/** Simple Icons slug for the network in assets/brand_icons, if it has one. */
val CardNetwork.brandSlug: String?
    get() = when (this) {
        CardNetwork.VISA -> "visa"
        CardNetwork.MASTERCARD -> "mastercard"
        CardNetwork.AMEX -> "americanexpress"
        CardNetwork.DISCOVER -> "discover"
        CardNetwork.DINERS -> "dinersclub"
        CardNetwork.JCB -> "jcb"
        CardNetwork.RUPAY -> null
    }

val CardNetwork.color: Color
    get() = when (this) {
        CardNetwork.VISA -> Color(0xFF1A1F71)
        CardNetwork.MASTERCARD -> Color(0xFFEB001B)
        CardNetwork.RUPAY -> Color(0xFFF37021)
        CardNetwork.AMEX -> Color(0xFF2E77BC)
        CardNetwork.DISCOVER -> Color(0xFFFF6000)
        CardNetwork.DINERS -> Color(0xFF004C97)
        CardNetwork.JCB -> Color(0xFF0B4EA2)
    }

val IndianBank.brandSlug: String?
    get() = when (this) {
        IndianBank.HDFC -> "hdfcbank"
        IndianBank.ICICI -> "icicibank"
        IndianBank.AXIS -> "axisbank"
        else -> null
    }

val IndianBank.color: Color
    get() = when (this) {
        IndianBank.SBI -> Color(0xFF22409A)
        IndianBank.HDFC -> Color(0xFF004B8D)
        IndianBank.ICICI -> Color(0xFFAE282E)
        IndianBank.AXIS -> Color(0xFF971A4D)
        IndianBank.KOTAK -> Color(0xFFED1C24)
        IndianBank.PNB -> Color(0xFFA6192E)
        IndianBank.BANK_OF_BARODA -> Color(0xFFF15A22)
        IndianBank.CANARA -> Color(0xFF0091D5)
        IndianBank.UNION -> Color(0xFF1C4DA1)
        IndianBank.IDFC_FIRST -> Color(0xFF9C1D26)
        IndianBank.YES -> Color(0xFF0047BA)
        IndianBank.INDUSIND -> Color(0xFF8B1D41)
        IndianBank.FEDERAL -> Color(0xFF0B3C7D)
    }

/** VaultSpec's own items show the Pass icon; logins their service's logo; cards their bank and network; the rest their type. */
@Composable
fun ItemIcon(payload: ItemPayload, size: Dp = 48.dp) {
    when {
        payload.isVaultSpecItem -> LogoCircle(size)
        payload.type == ItemType.LOGIN -> ServiceIcon(payload.urls + payload.title, size) { Monogram(payload.displayTitle, size) }
        payload.type == ItemType.CARD -> CardIcon(payload.cardNetwork, payload.indianBank, size)
        payload.type == ItemType.BANK_ACCOUNT -> payload.indianBank?.let { BankLogo(it, size) } ?: TypeTile(payload.type, size)
        else -> TypeTile(payload.type, size)
    }
}

/** A card: its bank's logo with the network on a small card in the corner, or the network alone, or the card icon. */
@Composable
fun CardIcon(network: CardNetwork?, bank: IndianBank?, size: Dp = 48.dp) {
    when {
        bank != null -> Box(Modifier.size(size)) {
            BankLogo(bank, size)
            if (network != null) {
                Box(Modifier.align(Alignment.BottomEnd).offset(x = size * 0.08f, y = size * 0.04f)) { NetworkChip(network, size * 0.36f) }
            }
        }
        network != null -> NetworkLogo(network, size)
        else -> TypeTile(ItemType.CARD, size)
    }
}

/** A card network's mark in its colours on a white disc, as printed on the card (the wordmark when none is bundled). */
@Composable
fun NetworkLogo(network: CardNetwork, size: Dp = 48.dp) {
    val p = Palette
    Box(Modifier.size(size).clip(CircleShape).background(Color.White)
            .then(if (p.dark) Modifier else Modifier.border(edgeLight(), CircleShape))
            .semantics { contentDescription = network.label },
        contentAlignment = Alignment.Center) {
        val slug = network.brandSlug
        if (slug != null) BrandMark(slug, network.color, size * 0.54f, size * 0.42f)
        else NetworkWordmark(network, size * 0.26f)
    }
}

/** The network on a small white card, for the corner of a bank logo. */
@Composable
fun NetworkChip(network: CardNetwork, height: Dp) {
    val shape = RoundedCornerShape(height * 0.22f)
    Box(Modifier.size(height * 1.6f, height).shadow(1.5.dp, shape).clip(shape).background(Color.White)
            .border(0.5.dp, Color.Black.copy(alpha = 0.12f), shape),
        contentAlignment = Alignment.Center) {
        val slug = network.brandSlug
        if (slug != null) BrandMark(slug, network.color, height * 1.12f, height * 0.5f)
        else NetworkWordmark(network, height * 0.4f, padding = height * 0.08f)
    }
}

/** The network's name set in its colours, for networks without a bundled mark (RuPay). */
@Composable
private fun NetworkWordmark(network: CardNetwork, height: Dp, padding: Dp = height * 0.2f) {
    val fontSize = (height.value * 0.95f).sp
    Row(Modifier.padding(horizontal = padding)) {
        if (network == CardNetwork.RUPAY) {
            Text("Ru", color = Color(0xFF1B3F8F), fontSize = fontSize, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, maxLines = 1)
            Text("Pay", color = network.color, fontSize = fontSize, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic, maxLines = 1)
        } else {
            Text(network.shortName, color = network.color, fontSize = fontSize, fontWeight = FontWeight.Black, fontStyle = FontStyle.Italic,
                 maxLines = 1)
        }
    }
}

/** A bank's mark (or monogram) in white on its brand colour. */
@Composable
fun BankLogo(bank: IndianBank, size: Dp = 48.dp) {
    val top = lerp(bank.color, Color.White, 0.12f)
    Box(Modifier.size(size).clip(CircleShape).background(Brush.verticalGradient(listOf(top, bank.color)))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .semantics { contentDescription = bank.label },
        contentAlignment = Alignment.Center) {
        val slug = bank.brandSlug
        if (slug != null) BrandMark(slug, Color.White, size * 0.5f, size * 0.5f)
        else Text(bank.monogram, color = Color.White, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                  fontSize = (size.value * if (bank.monogram.length <= 3) 0.32f else 0.25f).sp)
    }
}

/**
 * A bundled brand path in one colour, its drawn shape fitted and centred in [width]×[height] (wordmarks such as Visa use
 * the full width). Reads the path from the brand pack, which is CC0 Simple Icons.
 */
@Composable
fun BrandMark(slug: String, color: Color, width: Dp, height: Dp) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val path = remember(slug) { BrandMarks.path(context, slug) } ?: return
    val bounds = remember(path) { path.getBounds() }
    if (bounds.width <= 0f || bounds.height <= 0f) return
    Canvas(Modifier.size(width, height)) {
        val s = min(this.size.width / bounds.width, this.size.height / bounds.height)
        translate((this.size.width - bounds.width * s) / 2, (this.size.height - bounds.height * s) / 2) {
            scale(s, pivot = Offset.Zero) {
                translate(-bounds.left, -bounds.top) { drawPath(path, color) }
            }
        }
    }
}

/** Card and bank marks read straight from the brand pack (a handful of small files, cached). */
private object BrandMarks {
    private val cache = HashMap<String, Path?>()

    fun path(context: android.content.Context, slug: String): Path? = synchronized(cache) {
        cache.getOrPut(slug) {
            runCatching {
                val data = context.assets.open("brand_icons/p/$slug").bufferedReader().use { it.readText() }
                PathParser().parsePathString(spacedArcFlags(data)).toPath()
            }.getOrNull()
        }
    }
}

object CardChoices {
    /** Whether a field gets the network or bank list: a card's `card_type`, a card's or bank account's `bank_name`. */
    fun applies(key: String, type: ItemType) =
        (type == ItemType.CARD && key == "card_type") || ((type == ItemType.CARD || type == ItemType.BANK_ACCOUNT) && key == "bank_name")
}

/** Pick a card network or Indian bank for `card_type` or `bank_name`; typing anything else still works. */
@Composable
fun CardChoiceMenu(key: String, value: String, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundAction(Icons.Rounded.UnfoldMore, if (key == "card_type") "Choose Card Type" else "Choose Bank", { open = true })
        DropdownMenu(open, { open = false }) {
            if (key == "card_type") CardNetwork.entries.forEach { network ->
                DropdownMenuItem({ Text(network.label) }, { onPick(network.label); open = false },
                                 leadingIcon = { NetworkLogo(network, 28.dp) })
            } else IndianBank.entries.forEach { bank ->
                DropdownMenuItem({ Text(bank.label) }, { onPick(bank.label); open = false }, leadingIcon = { BankLogo(bank, 28.dp) })
            }
            if (value.isNotEmpty()) {
                HorizontalDivider()
                DropdownMenuItem({ Text("Clear", color = MaterialTheme.colorScheme.error) }, { onPick(""); open = false })
            }
        }
    }
}
