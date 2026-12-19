package com.bynapse.app.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import kotlin.math.sin

internal enum class Phase(val title: String, val hint: String) {
    Unavailable("Model unavailable", ""), Loading("Loading Buddy", ""), Idle("Tap to talk", ""),
    Listening("Listening", "Tap to finish"), Thinking("Thinking", "Tap to interrupt"),
    Speaking("Speaking", "Tap to interrupt")
}

internal fun phase(s: ScreenState) = when {
    !s.ready && s.status.startsWith("Loading") -> Phase.Loading
    !s.ready -> Phase.Unavailable
    s.listening -> Phase.Listening
    s.speaking -> Phase.Speaking
    s.busy -> Phase.Thinking
    else -> Phase.Idle
}

@Composable
internal fun Home(s: ScreenState, a: ScreenActions, type: () -> Unit) {
    val phase = phase(s)
    val handsFree = s.handsFreeAvailable && s.handsFree
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings) SpeechSettings(s, a) { settings = false }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val diameter = minOf(maxWidth * .70f, maxHeight * .42f).coerceIn(146.dp, 278.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            Lens(phase, diameter, a.talk)
            Spacer(Modifier.height(20.dp))
            Text(phase.title, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-.8).sp, fontWeight = FontWeight.Medium)
            val hint = when {
                !s.ready || phase == Phase.Idle && s.status != "Ready" -> s.status
                phase != Phase.Idle -> phase.hint
                s.hindi && s.voices.getOrDefault("hi-IN", 0) == 0 -> "Hindi replies use the offline English voice."
                handsFree -> if (s.hindi) "“Hey Buddy” कहें और बीप के बाद बोलें" else "Say “Hey Buddy”, then speak after the beep"
                s.hindi -> "“मेरी चाबी दराज़ में है”"
                else -> "Try “Remember my keys are in the drawer”"
            }
            Box(Modifier.padding(top = 8.dp).heightIn(min = 50.dp), contentAlignment = Alignment.TopCenter) {
                if (s.heard.isNotBlank()) Transcript(s)
                else Text(hint, color = Muted, fontSize = 16.sp, lineHeight = 23.sp, textAlign = TextAlign.Center)
            }
            s.modelInstall?.takeUnless { it.present }?.let { install ->
                var confirm by rememberSaveable { mutableStateOf(false) }
                if (install.message.isNotBlank()) Text(install.message, color = Steel, textAlign = TextAlign.Center)
                OutlinedButton(onClick = { if (install.running) install.pause() else confirm = true }) {
                    Text(when {
                        install.running -> "Pause download"
                        install.resumable -> "Resume Gemma download"
                        else -> "Add Gemma for chat · 2.48 GB"
                    })
                }
                if (confirm) AlertDialog(
                    onDismissRequest = { confirm = false },
                    title = { Text("Add offline chat?") },
                    text = { Text("Download Gemma 4 E2B from Hugging Face. Use Wi-Fi and keep Bynapse open. Meetings, packing and camera tools already work in quick mode.") },
                    dismissButton = { TextButton({ confirm = false }) { Text("Later") } },
                    confirmButton = { Button({ confirm = false; install.start() }) { Text("Download") } },
                )
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for ((mark, name) in listOf(Mark.Camera to "Read a sign", Mark.Keys to "Type instead")) {
                    Row(Modifier.weight(1f).tile().clickable(enabled = s.canAsk, role = Role.Button,
                        onClick = if (mark == Mark.Camera) a.camera else type)
                        .heightIn(min = 60.dp).padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        Glyph(mark, if (s.canAsk) Cyan else Muted, 21.dp)
                        Text(name, Modifier.padding(start = 9.dp), color = if (s.canAsk) Ice else Muted,
                            fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button) { settings = true }
                    .semantics { contentDescription = "Speech language" }.heightIn(min = 48.dp).padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.hindi) "हिन्दी" else "English", fontSize = 15.sp, color = Steel)
                    Spacer(Modifier.width(5.dp))
                    Glyph(Mark.Down, Steel, 17.dp)
                }
                Spacer(Modifier.weight(1f))
                if (s.handsFreeAvailable) {
                    Text("Hey Buddy", color = Steel, fontSize = 15.sp, modifier = Modifier.padding(end = 10.dp))
                    Switch(s.handsFree, a.setHandsFree, Modifier.semantics { contentDescription = "Hey Buddy" },
                        colors = SwitchDefaults.colors(checkedTrackColor = Cyan, checkedThumbColor = Navy,
                            uncheckedTrackColor = Panel, uncheckedThumbColor = Muted, uncheckedBorderColor = Rule))
                }
            }
        }
    }
}

@Composable
internal fun Chat(s: ScreenState, a: ScreenActions, typing: Boolean, openPacking: () -> Unit, type: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Conversation(s, Modifier.weight(1f).fillMaxWidth(), a, openPacking)
        val phase = phase(s)
        if (phase != Phase.Idle && !typing) {
            Text(if (s.ready) phase.title + " · " + phase.hint else s.status,
                Modifier.padding(horizontal = 16.dp).heightIn(max = 72.dp).verticalScroll(rememberScrollState())
                    .semantics { liveRegion = LiveRegionMode.Polite }, color = Cyan)
        }
        if (typing) Composer(s.canAsk, { type(false) }) { a.send(it); type(false) }
        else Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).tile(28.dp).padding(5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Tool(Mark.Camera, "Read a sign", s.canAsk, a.camera)
            Text("Ask Buddy", Modifier.weight(1f).clickable(enabled = s.canAsk) { type(true) }
                .heightIn(min = 48.dp).padding(vertical = 12.dp, horizontal = 6.dp), color = Muted)
            Lens(phase, 48.dp, a.talk)
        }
    }
}

@Composable
private fun Lens(phase: Phase, diameter: Dp, talk: () -> Unit) {
    val compact = diameter < 100.dp
    val active = phase == Phase.Listening || phase == Phase.Speaking
    val spinning = phase == Phase.Thinking || phase == Phase.Loading
    val motion = if ((active || spinning) && ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "Voice").animateFloat(
            0f, 1f, infiniteRepeatable(tween(if (active) 1150 else 1500, easing = LinearEasing)),
            label = "Voice activity",
        )
    } else null
    val heights = floatArrayOf(.18f, .43f, .72f, .42f, 1f, .58f, .80f, .36f, .17f)
    val enabled = phase != Phase.Loading && phase != Phase.Unavailable
    Canvas(Modifier.size(diameter).clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = talk)
        .semantics { contentDescription = listOf(phase.title, phase.hint).filter(String::isNotEmpty).joinToString(". ") }) {
        val t = motion?.value ?: 0f
        val radius = size.minDimension / 2f
        val disc = if (compact) radius else radius * .78f
        val accent = when {
            !enabled -> Muted
            phase == Phase.Listening -> Mint
            else -> Cyan
        }
        if (!compact) {
            drawCircle(accent.copy(.035f), radius)
            drawCircle(accent.copy(.12f), radius - 1.dp.toPx(), style = Stroke(1.dp.toPx()))
            drawCircle(accent.copy(.085f), radius * .89f)
            drawCircle(accent.copy(.22f), radius * .89f, style = Stroke(1.dp.toPx()))
            if (active) drawCircle(accent.copy(.58f * (1 - t)), disc + (radius - disc) * t, style = Stroke(2.dp.toPx()))
        }
        drawCircle(accent, disc)
        if (spinning) {
            val inset = radius - disc * .87f
            drawArc(Navy, t * 360f, 98f, false, Offset(inset, inset),
                androidx.compose.ui.geometry.Size(disc * 1.74f, disc * 1.74f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
        }
        if (phase == Phase.Speaking || phase == Phase.Thinking) {
            val side = disc * .58f
            drawRoundRect(Navy, Offset(radius - side / 2, radius - side / 2), androidx.compose.ui.geometry.Size(side, side),
                androidx.compose.ui.geometry.CornerRadius(side * .2f))
        } else {
            val bars = if (compact) 5 else heights.size
            for (i in 0 until bars) {
                val x = radius + (i - bars / 2) * disc * if (compact) .23f else .123f
                val wave = if (active) .9f + .35f * sin(t * 6.283f + i * 1.4f) else 1f
                val half = heights[if (compact) i * 2 else i] * wave * disc * .43f
                drawLine(Navy, Offset(x, radius - half), Offset(x, radius + half),
                    disc * if (compact) .115f else .064f, StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun Composer(enabled: Boolean, close: () -> Unit, send: (String) -> Unit) {
    var draft by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val submit = { if (enabled && draft.isNotBlank()) send(draft.trim()) }
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Tool(Mark.Close, "Close keyboard", click = close)
        OutlinedTextField(draft, { draft = it }, Modifier.weight(1f).focusRequester(focus),
            placeholder = { Text("Ask Buddy") }, shape = RoundedCornerShape(20.dp), maxLines = 3,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { submit() }))
        Tool(Mark.Send, "Send", enabled && draft.isNotBlank(), submit)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

@Composable
private fun SpeechSettings(s: ScreenState, a: ScreenActions, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("Speech language") },
        confirmButton = { TextButton(close) { Text("Done") } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Choose the language you’ll speak.", color = Muted)
                for ((tag, name) in listOf("en-IN" to "English", "hi-IN" to "हिन्दी")) {
                    val hindi = tag == "hi-IN"
                    Row(Modifier.fillMaxWidth().clickable { a.setHindi(hindi) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(s.hindi == hindi, null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(name, color = Ice, fontSize = 18.sp)
                            Text("Offline speech: ${s.languages[tag] ?: "checking"}")
                            Text("Offline voices: ${s.voices[tag] ?: 0}")
                        }
                    }
                }
            }
        })
}
