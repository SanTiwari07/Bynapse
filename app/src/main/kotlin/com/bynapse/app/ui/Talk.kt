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
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import java.util.Locale
import kotlin.math.sin
import androidx.compose.ui.platform.LocalDensity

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
internal fun Home(s: ScreenState, a: ScreenActions, openPacking: () -> Unit, type: () -> Unit) {
    val phase = phase(s)
    var settings by rememberSaveable { mutableStateOf(false) }
    var record by rememberSaveable { mutableStateOf(false) }
    if (record) {
        var seconds by rememberSaveable { mutableIntStateOf(10) }
        AlertDialog(onDismissRequest = { record = false }, title = { Text("Record a video") },
            text = { Column {
                Text("$seconds seconds", style = MaterialTheme.typography.headlineMedium, color = Mint)
                Slider(seconds.toFloat(), { seconds = kotlin.math.round(it).toInt() },
                    valueRange = 1f..com.bynapse.core.VideoCommand.MAX.toFloat(), steps = com.bynapse.core.VideoCommand.MAX - 2)
                Text("Or say “Hey Buddy, record for eight seconds.” Review the silent clip before saving it.")
            } },
            dismissButton = { TextButton({ record = false }) { Text("Cancel") } },
            confirmButton = { Button({ record = false; a.capture("video", seconds) }) { Text("Record ${seconds}s") } })
    }
    var note by rememberSaveable { mutableStateOf(false) }
    if (note) {
        var draft by rememberSaveable { mutableStateOf("") }
        AlertDialog(onDismissRequest = { note = false }, title = { Text("Remember") },
            text = { OutlinedTextField(draft, { draft = it }, minLines = 2,
                placeholder = { Text("My phone is under the table") }) },
            confirmButton = { Button({
                note = false
                a.send("Remember " + draft.trim().removePrefix("Remember ").removePrefix("remember "))
            }, enabled = draft.isNotBlank() && s.canAsk) { Text("Save") } },
            dismissButton = { TextButton({ note = false; a.talk() }) { Text("Use voice") } })
    }
    if (settings) SpeechSettings(s, a) { settings = false }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val extraText = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
        val reserve = if (phase == Phase.Idle && s.heard.isEmpty()) 0.dp else 60.dp
        val diameter = (maxHeight - 450.dp - reserve - 75.dp * extraText +
            (if (s.handsFreeAvailable) 0.dp else 48.dp)).coerceIn(128.dp, 225.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
            Text(if (s.hindi) "नमस्ते!" else "Hi there!", Modifier.align(Alignment.Start),
                fontSize = 27.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Lens(phase, diameter, a.talk)
                Text(phase.title, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Medium)
                val hint = when {
                    phase == Phase.Unavailable || phase == Phase.Idle && s.status != "Ready" -> s.status
                    else -> phase.hint
                }
                if (hint.isNotBlank()) Text(hint, color = Muted, textAlign = TextAlign.Center)
                if (s.heard.isNotBlank()) Transcript(s)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for ((icon, title) in listOf(Mark.Bookmark to "Remember", Mark.Pack to "Packing",
                    Mark.Camera to "Photo", Mark.Video to "Record")) {
                    Column(Modifier.weight(1f).tile(16.dp).clickable(enabled = s.canAsk, role = Role.Button) {
                        when (icon) {
                            Mark.Pack -> openPacking()
                            Mark.Bookmark -> note = true
                            Mark.Camera -> a.capture("photo", 0)
                            else -> record = true
                        }
                    }.padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Glyph(icon, if (s.canAsk) Cyan else Muted, 21.dp)
                        Text(title, Modifier.padding(top = 4.dp), fontSize = 12.sp, lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((mark, name) in listOf(Mark.Camera to "Read a sign", Mark.Keys to "Keyboard")) {
                    Row(Modifier.weight(1f).clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Mint.copy(.035f), Mint.copy(.14f))))
                        .border(1.dp, Mint.copy(.52f), CircleShape)
                        .clickable(enabled = s.canAsk, role = Role.Button, onClick = if (mark == Mark.Camera) a.camera else type)
                        .heightIn(min = 50.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        val tint = if (s.canAsk) Ice else Muted
                        Glyph(mark, tint, 20.dp)
                        Text(name, Modifier.padding(start = 7.dp), color = tint, fontSize = 14.sp, lineHeight = 19.sp)
                    }
                }
            }
            Meter(s)
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().tile().padding(horizontal = 14.dp, vertical = 6.dp)) {
                if (s.handsFreeAvailable) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("“Hey Buddy”", Modifier.weight(1f))
                        Switch(s.handsFree, a.setHandsFree, Modifier.semantics { contentDescription = "Hey Buddy" })
                    }
                    HorizontalDivider()
                }
                Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).heightIn(min = 48.dp).clickable { settings = true },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Language", color = Cyan, fontSize = 15.sp)
                        Glyph(Mark.Down, Cyan, 16.dp)
                    }
                    Row(Modifier.weight(1.6f).clip(CircleShape).background(Navy)) {
                        for (hi in listOf(false, true)) {
                            val selected = hi == s.hindi
                            Box(Modifier.weight(1f).clip(CircleShape).background(if (selected) Color(0xFF393F62) else Navy)
                                .clickable(role = Role.RadioButton) { a.setHindi(hi) }.semantics { this.selected = selected }
                                .heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                                Text(if (hi) "हिन्दी" else "English", fontSize = 15.sp, color = if (selected) Ice else Muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun Chat(s: ScreenState, a: ScreenActions, typing: Boolean, openPacking: () -> Unit, type: (Boolean) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        if (!typing) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Bynapse", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold)
                Text("₹%.2f / ₹1.00".format(Locale.US, s.spentInr), color = Steel, fontSize = 15.sp)
            }
        }
        Conversation(s, Modifier.weight(1f).fillMaxWidth(), a, openPacking)
        val phase = phase(s)
        if (phase != Phase.Idle && !typing) {
            Text(if (s.ready) phase.title + " · " + phase.hint else s.status,
                Modifier.padding(horizontal = 16.dp).heightIn(max = 72.dp).verticalScroll(rememberScrollState())
                    .semantics { liveRegion = LiveRegionMode.Polite }, color = Cyan)
        }
        if (typing) Composer(s.canAsk, { type(false) }) { a.send(it); type(false) }
        else Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).tile(28.dp).padding(4.dp),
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
    val motion = if (ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "Voice").animateFloat(
            0f, 1f, infiniteRepeatable(tween(if (active) 1100 else if (spinning) 1800 else 4800, easing = LinearEasing)),
            label = "Breath",
        )
    } else null
    val heights = floatArrayOf(.10f, .26f, .48f, .32f, .67f, .44f, .20f, .36f, .12f)
    Canvas(Modifier.size(diameter).clip(CircleShape)
        .clickable(enabled = phase != Phase.Loading && phase != Phase.Unavailable, role = Role.Button, onClick = talk)
        .semantics { contentDescription = phase.title + ". " + phase.hint }) {
        val t = motion?.value ?: 0f
        val r = size.minDimension / 2
        val pulse = sin(t * 6.283f) * .5f + .5f
        val lens = if (compact) .86f else .69f
        drawCircle(Brush.radialGradient(listOf(Cyan.copy(.22f + .1f * pulse), Cyan.copy(0f)), radius = r))
        if (!compact) {
            repeat(72) { i ->
                rotate(i * 5f) {
                    val major = i % 6 == 0
                    drawLine(if (major) Ice else Steel.copy(.48f), Offset(r, r * .055f),
                        Offset(r, r * (if (major) .126f else .088f)), 1.dp.toPx())
                }
            }
            drawCircle(Cyan.copy(.18f + pulse * .25f), r * (.77f + pulse * .045f), style = Stroke(1.dp.toPx()))
        }
        drawCircle(Brush.linearGradient(if (active) listOf(Ice, if (phase == Phase.Speaking) Mint else Cyan) else listOf(Color(0xFF6866B4), Navy, Color(0xFF26504C))),
            radius = r * lens)
        drawCircle(if (spinning) Steel else Cyan, r * lens, style = Stroke(1.6.dp.toPx()))
        if (spinning) {
            val inset = r * (1 - lens)
            drawArc(Ice, t * 360f, 94f, false, Offset(inset, inset),
                androidx.compose.ui.geometry.Size(r * lens * 2, r * lens * 2), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
        }
        heights.forEachIndexed { i, h ->
            val x = r + (i - 4) * r * lens * .14f
            val wave = if (active) .78f + .38f * sin(t * 6.283f + i * 1.4f) else .91f + pulse * .15f
            val half = h * wave * r * lens * .77f
            drawLine(if (active) Navy else Ice, Offset(x, r - half), Offset(x, r + half), r * lens * .078f, StrokeCap.Round)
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
