package com.vaultspec.pass.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.OneTimeCode

/** A live one-time code in the list: tap to copy, or its icon to open the item. */
@Composable
fun CodeRow(item: Item, label: String?, code: OneTimeCode, now: Long, selected: Boolean, onOpen: () -> Unit, onCopy: () -> Unit) {
    val p = Palette
    val remaining = code.secondsRemaining(now)
    Row(Modifier.widthIn(max = 680.dp).fillMaxWidth().card(selected = selected).clickable(onClickLabel = "Copy code", onClick = onCopy).padding(Space.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
        Box(Modifier.clip(CircleShape).clickable(onClickLabel = "Open item", onClick = onOpen)) { ItemIcon(item.payload, 44.dp) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(listOfNotNull(item.payload.displayTitle, label).joinToString(" · "), style = MaterialTheme.typography.titleMedium, maxLines = 1)
            item.payload.subtitle.takeIf { it.isNotBlank() && it != item.payload.displayTitle }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = p.muted, maxLines = 1)
            }
            Text(OneTimeCode.formatted(code.code(now)), style = MonoStyle.copy(fontSize = 24.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Medium),
                 color = if (remaining <= 5) Danger else p.text)
        }
        CountdownRing(remaining, code.period, 26.dp)
    }
}
