package com.vaultspec.pass.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.vaultspec.pass.data.Item
import com.vaultspec.pass.data.PassStore
import com.vaultspec.pass.data.VaultHealth
import com.vaultspec.pass.data.checkBreaches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Password health: a score, what to change first, and a breach check people start themselves (protocol §10). */
@Composable
fun HealthScreen(store: PassStore, onOpen: (Item) -> Unit, onChange: (Item) -> Unit) {
    val items by store.items.collectAsState()
    val vaults by store.vaults.collectAsState()
    val check by store.breachCheck.collectAsState()
    val health = remember(items) { VaultHealth(items) }
    val breached = remember(items, check) { check?.current(items) }
    val problems = remember(health, breached) { health.problems(breached.orEmpty()) }
    val byId = remember(items) { items.associateBy { it.id } }
    var progress by remember { mutableStateOf<Float?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    val p = Palette
    // The bright red is too light to read on white
    val alert = if (p.dark) Danger else Color(0xFFC9252B)

    fun why(problem: VaultHealth.Problem) = listOfNotNull(
        if (problem.breached > 0) "Found in a data breach" else null,
        problem.reusedWith.firstOrNull()?.let(byId::get)?.let {
            "Same password as ${it.payload.displayTitle}" + if (problem.reusedWith.size > 1) " and ${problem.reusedWith.size - 1} more" else ""
        },
        if (problem.weak) "Easy to guess" else null,
    ).joinToString(" · ")

    Column(Modifier.fillMaxSize()) {
        TopBar("Password Health", eyebrow = "Checked on this device", divider = scroll.value > 0)
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(top = Space.sm, bottom = LocalNavClearance.current + Space.xxl),
                   verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                val score = health.score(problems)
                if (score != null) {
                    Column(Modifier.fillMaxWidth().card().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                            ScoreRing(score)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(VaultHealth.word(score), style = MaterialTheme.typography.headlineSmall)
                                Text(if (problems.isEmpty()) "All ${health.checked} passwords are strong and used only once."
                                     else "${problems.size} of your ${health.checked} passwords should be changed.",
                                     style = MaterialTheme.typography.bodyMedium, color = p.muted)
                            }
                        }
                        Row {
                            Count(problems.count { it.weak }, "Weak", Modifier.weight(1f))
                            Count(problems.count { it.reusedWith.isNotEmpty() }, "Reused", Modifier.weight(1f))
                            Count(breached?.let { problems.count { it.breached > 0 } }, "In breaches", Modifier.weight(1f))
                        }
                    }
                    Column(Modifier.fillMaxWidth().card().padding(Space.lg), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                            val seen = problems.count { it.breached > 0 }
                            Text(when { breached == null -> "Check for data breaches"; seen == 0 -> "None found in known data breaches"; else -> "$seen found in known data breaches" },
                                 style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            CompactButton(progress?.let { "${(it * 100).toInt()}%" } ?: if (breached == null) "Check" else "Again", {
                                progress = 0f; error = null
                                scope.launch {
                                    try { store.checkBreaches { progress = it } } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message }
                                    progress = null
                                }
                            }, enabled = progress == null)
                        }
                        Text("Uses Have I Been Pwned. Passwords never leave this device; only the first 5 characters of a hash are sent.",
                             style = MaterialTheme.typography.bodySmall, color = p.muted)
                        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = alert) }
                    }
                    if (problems.isNotEmpty()) Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        RowGroup(title = "Change these first") {
                            problems.forEachIndexed { i, problem ->
                                val item = byId[problem.id] ?: return@forEachIndexed
                                if (i > 0) RowDivider(66.dp)
                                GroupRow(item.payload.displayTitle, listOf(why(problem)), { onOpen(item) }, if (problem.breached > 0) alert else p.muted, trailing = {
                                    if (vaults.firstOrNull { it.id == item.vaultId }?.canEdit == true)
                                        Box(Modifier.semantics { contentDescription = "Change the password of ${item.payload.displayTitle}" }) {
                                            CompactButton("Change", { onChange(item) })
                                        }
                                }) { ItemIcon(item.payload, 40.dp) }
                            }
                        }
                        Text("Set the new password on the site first, then save it here.", style = MaterialTheme.typography.bodySmall, color = p.muted,
                             modifier = Modifier.padding(horizontal = 6.dp))
                    }
                } else if (health.expiring.isEmpty()) EmptyState(Icons.Rounded.Favorite, "No passwords yet",
                    "Add logins, and weak or reused passwords show up here.", Modifier.fillMaxWidth().padding(top = 60.dp))
                if (health.expiring.isNotEmpty()) RowGroup(Modifier.padding(top = Space.sm), title = "Expiring soon") {
                    health.expiring.forEachIndexed { i, (item, date) ->
                        if (i > 0) RowDivider(66.dp)
                        GroupRow(item.payload.displayTitle, listOf((if (date < LocalDate.now()) "Expired " else "Expires ") +
                            date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))), { onOpen(item) }) { ItemIcon(item.payload, 40.dp) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScoreRing(score: Int) {
    val p = Palette
    val sweep by animateFloatAsState(score * 3.6f, tween(600), label = "score")
    val color = when { score >= 80 -> Success; score >= 50 -> Warning; else -> Danger }
    Box(Modifier.size(92.dp).clearAndSetSemantics { contentDescription = "Score $score out of 100" }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize().padding(5.dp)) {
            drawArc(p.raised, 0f, 360f, false, style = Stroke(9.dp.toPx()))
            if (sweep > 0) drawArc(color, -90f, sweep, false, style = Stroke(9.dp.toPx(), cap = StrokeCap.Round))
        }
        Text("$score", style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun Count(n: Int?, label: String, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(n?.toString() ?: "–", style = MaterialTheme.typography.titleLarge)
        Text(label, style = MaterialTheme.typography.bodySmall, color = Palette.muted, textAlign = TextAlign.Center)
    }
}
