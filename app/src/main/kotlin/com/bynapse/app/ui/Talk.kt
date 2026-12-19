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
import kotlin.math.sin

private enum class Phase(val title: String, val hint: String) {
    Loading("Loading Buddy", ""), Idle("Tap to talk", "Ask Buddy anything"),
    Listening("Listening", "Tap to finish"), Thinking("Thinking", "Tap to interrupt"),
    Speaking("Speaking", "Tap to interrupt")
}

@Composable
internal fun Talk(s: ScreenState, a: ScreenActions, typing: Boolean, type: (Boolean) -> Unit) {
    val phase = when {
        !s.ready -> Phase.Loading
        s.listening -> Phase.Listening
        s.speaking -> Phase.Speaking
        s.busy -> Phase.Thinking
        else -> Phase.Idle
    }
    var settings by rememberSaveable { mutableStateOf(false) }
    if (settings) SpeechSettings(s, a) { settings = false }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = s.lines.isNotEmpty() || maxHeight < 340.dp
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (typing || compact) {
                Conversation(s, Modifier.weight(1f).fillMaxWidth())
            } else {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Lens(phase, (this@BoxWithConstraints.maxHeight - 174.dp).coerceIn(150.dp, 288.dp), a.talk)
                    Text(phase.title, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.8).sp,
                        modifier = Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    Text(if (phase == Phase.Idle && s.status != "Ready" || !s.ready) s.status else phase.hint, Modifier.padding(vertical = 6.dp),
                        color = Muted, fontSize = 17.sp, textAlign = TextAlign.Center)
                    if (s.heard.isNotBlank()) Transcript(s, Modifier.padding(vertical = 8.dp))
                }
            }
            if (compact && !typing && phase != Phase.Idle) {
                val hint = if (s.ready) phase.title + " · " + phase.hint else s.status
                Text(hint, Modifier.padding(horizontal = 16.dp).heightIn(max = 72.dp)
                    .verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite },
                    color = Ice, fontSize = 16.sp, textAlign = TextAlign.Center)
            }
            when {
                typing -> Composer(s.canAsk, { type(false) }) { a.send(it); type(false) }
                else -> Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Tool(Mark.Camera, "Open camera", s.canAsk, a.camera)
                    Row(Modifier.clip(CircleShape).background(Panel).clickable { settings = true }
                        .heightIn(min = 48.dp).padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (s.hindi) "हिन्दी" else "English", fontSize = 16.sp, color = Ice)
                        Glyph(Mark.Down, Steel, 19.dp)
                    }
                    if (compact) Lens(phase, 76.dp, a.talk)
                    Tool(Mark.Keys, "Type a message", s.canAsk) { type(true) }
                }
            }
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
        .clickable(enabled = phase != Phase.Loading, role = Role.Button, onClick = talk)
        .semantics { contentDescription = phase.title + ". " + phase.hint }) {
        val t = motion?.value ?: 0f
        val r = size.minDimension / 2
        val pulse = sin(t * 6.283f) * .5f + .5f
        val lens = if (compact) .86f else .69f
        drawCircle(Brush.radialGradient(listOf(Cyan.copy(.22f + .1f * pulse), Cyan.copy(0f)), radius = r))
        if (!compact) {
            repeat(120) { i ->
                rotate(i * 3f) {
                    val major = i % 10 == 0
                    drawLine(if (major) Ice else Steel.copy(.48f), Offset(r, r * .055f),
                        Offset(r, r * (if (major) .126f else .088f)), 1.dp.toPx())
                }
            }
            drawCircle(Cyan.copy(.18f + pulse * .25f), r * (.77f + pulse * .045f), style = Stroke(1.dp.toPx()))
        }
        drawCircle(Brush.linearGradient(if (active) listOf(Ice, Cyan) else listOf(Color(0xFF205775), Navy, Color(0xFF10364A))),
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
            drawLine(if (active) Navy else Cyan, Offset(x, r - half), Offset(x, r + half), r * lens * .078f, StrokeCap.Round)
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
                if (s.handsFreeAvailable) {
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Hey Buddy", Modifier.weight(1f))
                        Switch(s.handsFree, a.setHandsFree)
                    }
                }
            }
        })
}