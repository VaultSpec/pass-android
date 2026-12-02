package com.vaultspec.pass.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The generator: passwords, usernames and PINs as a tab of its own, or a password picker for a field when [onUse] is set.
 * [onSaveAsLogin] opens a new login with the generated password or username filled in.
 */
@Composable
fun GeneratorScreen(onClose: (() -> Unit)?, onUse: ((String) -> Unit)?, onSaveAsLogin: ((Map<String, String>) -> Unit)? = null) {
    val context = LocalContext.current
    val prefs = remember { GeneratorPrefs(context) }
    var storedMode by remember { mutableStateOf(prefs.mode) }
    // A field's picker only fills passwords
    val mode = if (onUse != null) GeneratorMode.PASSWORD else storedMode
    var password by remember { mutableStateOf(prefs.password) }
    var username by remember { mutableStateOf(prefs.username) }
    var pinLength by remember { mutableIntStateOf(prefs.pinLength) }
    var value by remember { mutableStateOf("") }
    var round by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val colors = Palette
    val scroll = rememberScrollState()
    onClose?.let { BackHandler(onBack = it) }

    fun regenerate() {
        value = when (mode) {
            GeneratorMode.PASSWORD -> password.generate()
            GeneratorMode.USERNAME -> username.generate()
            GeneratorMode.PIN -> PinGenerator.generate(pinLength)
        }
        round++
        copied = false
    }
    LaunchedEffect(mode, password, username, pinLength) {
        prefs.password = password; prefs.username = username; prefs.pinLength = pinLength
        regenerate()
    }
    LaunchedEffect(copied) { if (copied) { kotlinx.coroutines.delay(1500); copied = false } }
    val noun = mode.label

    Column(Modifier.fillMaxSize().then(if (onClose != null) Modifier.spotlight().safeDrawingPadding() else Modifier)) {
        TopBar("Generator", eyebrow = if (onUse != null) "Fill a field" else "Passwords, usernames and PINs", divider = scroll.value > 0) {
            onClose?.let { RoundAction(Icons.Rounded.Close, "Close", it, bordered = true) }
        }
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = Space.lg), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(top = Space.xs, bottom = LocalNavClearance.current + Space.xxl),
                   verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                if (onUse == null) {
                    SegmentedControl(GeneratorMode.entries.map { it to it.label }, storedMode, { m ->
                        if (m != storedMode) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        storedMode = m; prefs.mode = m
                    })
                }

                Column(Modifier.fillMaxWidth().card(Radius.large), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                    AnimatedContent(round to mode, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "generated",
                                    modifier = Modifier.fillMaxWidth().padding(start = Space.xl, end = Space.xl, top = Space.xl)) { (_, shown) ->
                        when (shown) {
                            GeneratorMode.PIN -> PinTiles(value)
                            GeneratorMode.USERNAME -> Text(value, style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
                                                           color = colors.text, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                            GeneratorMode.PASSWORD -> Text(passwordAnnotated(value),
                                                           style = MonoStyle.copy(fontSize = 22.sp, lineHeight = 34.sp, letterSpacing = 0.5.sp),
                                                           color = colors.text, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    Column(Modifier.padding(horizontal = Space.xl), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                        if (mode == GeneratorMode.PASSWORD) StrengthMeter(value)
                        Text(when (mode) {
                            GeneratorMode.PASSWORD -> "${password.entropy} bits of entropy · digits and symbols are coloured"
                            GeneratorMode.USERNAME -> "${value.length} characters · easy to say, hard to link to you"
                            GeneratorMode.PIN -> "${value.length} digits · skips easy guesses like 1234 or 0000"
                        }, style = MaterialTheme.typography.bodySmall, color = colors.muted)
                    }
                    Row(Modifier.fillMaxWidth().padding(start = Space.md, end = Space.md, bottom = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        SecondaryButton("Regenerate", { regenerate() }, Modifier.weight(1f), icon = Icons.Rounded.Refresh)
                        SecondaryButton(if (copied) "Copied" else "Copy", {
                            copySensitive(context, scope, noun, value); copied = true
                        }, Modifier.weight(1f), icon = if (copied) Icons.Rounded.Check else Icons.Outlined.ContentCopy)
                    }
                }
                if (onUse != null) {
                    PrimaryButton("Use This Password", { onUse(value) })
                } else if (onSaveAsLogin != null && mode != GeneratorMode.PIN) {
                    SecondaryButton("Save as Login", {
                        onSaveAsLogin(mapOf((if (mode == GeneratorMode.USERNAME) "username" else "password") to value))
                    }, icon = Icons.Rounded.Add)
                }

                RowGroup(title = "Options") {
                    when (mode) {
                        GeneratorMode.PASSWORD -> {
                            LengthStepper("Length", password.length, PasswordGenerator.passwordLengths) { password = password.copy(length = it) }
                            RowDivider()
                            Toggle("Uppercase (A–Z)", password.uppercase) { password = password.copy(uppercase = it) }
                            RowDivider()
                            Toggle("Numbers (0–9)", password.digits) { password = password.copy(digits = it) }
                            RowDivider()
                            Toggle("Symbols (!@#…)", password.symbols) { password = password.copy(symbols = it) }
                            RowDivider()
                            Toggle("Avoid look-alikes (0 O 1 l I)", password.avoidAmbiguous) { password = password.copy(avoidAmbiguous = it) }
                        }
                        GeneratorMode.USERNAME -> {
                            OptionRow("Words") {
                                SegmentedControl(listOf(2 to "Two", 3 to "Three"), username.words, { username = username.copy(words = it) },
                                                 Modifier.width(160.dp))
                            }
                            RowDivider()
                            OptionRow("Separator") {
                                SegmentedControl(UsernameGenerator.separators, username.separator, { username = username.copy(separator = it) },
                                                 Modifier.width(210.dp))
                            }
                            RowDivider()
                            Toggle("Capitalize", username.capitalize) { username = username.copy(capitalize = it) }
                            RowDivider()
                            Toggle("Add numbers", username.digits) { username = username.copy(digits = it) }
                        }
                        GeneratorMode.PIN -> {
                            val preset = if (pinLength == 4 || pinLength == 6) pinLength else 0
                            OptionRow("Digits") {
                                SegmentedControl(listOf(4 to "4", 6 to "6", 0 to "Custom"), preset, { n ->
                                    pinLength = if (n != 0) n else if (preset != 0) 8 else pinLength
                                }, Modifier.width(210.dp))
                            }
                            if (preset == 0) {
                                RowDivider()
                                LengthStepper("Custom length", pinLength, PinGenerator.lengths) { pinLength = it }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One tile per digit, up to eight to a row. */
@Composable
private fun PinTiles(pin: String) {
    val p = Palette
    val shape = RoundedCornerShape(Radius.small)
    Column(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = pin.toList().joinToString(" ") },
           verticalArrangement = Arrangement.spacedBy(Space.sm), horizontalAlignment = Alignment.CenterHorizontally) {
        pin.chunked(8).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm, Alignment.CenterHorizontally)) {
                row.forEach { digit ->
                    Box(Modifier.weight(1f, fill = false).widthIn(min = 28.dp, max = 52.dp).fillMaxWidth().height(60.dp)
                            .background(p.raised, shape).border(1.dp, p.outline, shape), contentAlignment = Alignment.Center) {
                        Text(digit.toString(), style = MonoStyle.copy(fontSize = 28.sp, fontWeight = FontWeight.SemiBold), color = p.text)
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionRow(label: String, control: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        control()
    }
}

@Composable
private fun LengthStepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    val colors = Palette
    Column(Modifier.padding(horizontal = Space.lg, vertical = Space.md)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            RoundAction(Icons.Rounded.Remove, "Fewer", { if (value > range.first) onChange(value - 1) }, bordered = true)
            Text("$value", style = MaterialTheme.typography.titleLarge, color = Accent,
                 modifier = Modifier.width(36.dp), textAlign = TextAlign.Center)
            RoundAction(Icons.Rounded.Add, "More", { if (value < range.last) onChange(value + 1) }, bordered = true)
        }
        Slider(value.toFloat(), { onChange(it.toInt()) }, valueRange = range.first.toFloat()..range.last.toFloat(),
               colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent, inactiveTrackColor = colors.strong,
                                              activeTickColor = Accent, inactiveTickColor = colors.strong))
    }
}
