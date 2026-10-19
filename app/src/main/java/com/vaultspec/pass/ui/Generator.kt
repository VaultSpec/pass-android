package com.vaultspec.pass.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The password generator: a tab of its own, or a picker for a field when [onUse] is set. */
@Composable
fun GeneratorScreen(onClose: (() -> Unit)?, onUse: ((String) -> Unit)?) {
    var config by remember { mutableStateOf(PasswordGenerator()) }
    var password by remember { mutableStateOf(config.generate()) }
    var copied by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = Palette
    val scroll = rememberScrollState()
    val lengths = if (config.pin) PasswordGenerator.pinLengths else PasswordGenerator.passwordLengths
    onClose?.let { BackHandler(onBack = it) }
    LaunchedEffect(config) { password = config.generate() }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }

    Column(Modifier.fillMaxSize().then(if (onClose != null) Modifier.spotlight().safeDrawingPadding() else Modifier)) {
        TopBar("Generator", eyebrow = if (onUse != null) "Fill a field" else "Strong, unique secrets", divider = scroll.value > 0) {
            onClose?.let { RoundAction(Icons.Rounded.Close, "Close", it, bordered = true) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(top = Space.xs, bottom = LocalNavClearance.current + Space.xxl),
                   verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                SegmentedControl(listOf(false to "Password", true to "PIN"), config.pin, { pin ->
                    config = config.copy(pin = pin, length = if (pin) 6 else 20)
                })

                Column(Modifier.fillMaxWidth().card(Radius.large), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Text(if (config.pin) AnnotatedString(password) else passwordAnnotated(password),
                         style = MonoStyle.copy(fontSize = if (config.pin) 34.sp else 22.sp, lineHeight = 34.sp, letterSpacing = if (config.pin) 8.sp else 0.5.sp),
                         color = colors.text, modifier = Modifier.fillMaxWidth().padding(start = Space.xl, end = Space.xl, top = Space.xl))
                    Column(Modifier.padding(horizontal = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        if (!config.pin) StrengthMeter(password)
                        Text("${config.entropy} bits of entropy" + if (config.pin) "" else " · digits and symbols are coloured",
                             style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                    Row(Modifier.fillMaxWidth().padding(start = Space.md, end = Space.md, bottom = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        SecondaryButton("Regenerate", { password = config.generate() }, Modifier.weight(1f), icon = Icons.Rounded.Refresh)
                        SecondaryButton(if (copied) "Copied" else "Copy", {
                            copySensitive(context, scope, if (config.pin) "PIN" else "Password", password); copied = true
                        }, Modifier.weight(1f), icon = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy)
                    }
                }
                onUse?.let { use -> PrimaryButton(if (config.pin) "Use This PIN" else "Use This Password", { use(password) }) }

                RowGroup(title = "Options") {
                    Column(Modifier.padding(horizontal = Space.lg, vertical = Space.md)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Length", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            RoundAction(Icons.Rounded.Remove, "Shorter", {
                                if (config.length > lengths.first) config = config.copy(length = config.length - 1)
                            }, bordered = true)
                            Text("${config.length}", style = MaterialTheme.typography.titleLarge, color = Accent,
                                 modifier = Modifier.width(36.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            RoundAction(Icons.Rounded.Add, "Longer", {
                                if (config.length < lengths.last) config = config.copy(length = config.length + 1)
                            }, bordered = true)
                        }
                        Slider(config.length.toFloat(), { config = config.copy(length = it.toInt()) },
                               valueRange = lengths.first.toFloat()..lengths.last.toFloat(),
                               colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = colors.strong,
                                                              activeTickColor = Accent, inactiveTickColor = colors.strong))
                    }
                    if (!config.pin) {
                        RowDivider()
                        Toggle("Uppercase (A–Z)", config.uppercase) { config = config.copy(uppercase = it) }
                        RowDivider()
                        Toggle("Numbers (0–9)", config.digits) { config = config.copy(digits = it) }
                        RowDivider()
                        Toggle("Symbols (!@#…)", config.symbols) { config = config.copy(symbols = it) }
                        RowDivider()
                        Toggle("Avoid look-alikes (0 O 1 l I)", config.avoidAmbiguous) { config = config.copy(avoidAmbiguous = it) }
                    }
                }
            }
        }
    }
}
