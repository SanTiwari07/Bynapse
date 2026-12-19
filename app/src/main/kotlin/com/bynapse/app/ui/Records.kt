package com.bynapse.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.bynapse.app.Line
import com.bynapse.core.*
import java.util.Locale

@Composable
internal fun PrivateText(value: String, label: String = "Show message") {
    var shown by remember(value) { mutableStateOf(false) }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (!focused) shown = false }
    Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { shown = !shown }
        .heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(Mark.Lock, Cyan, 19.dp)
        Text(if (shown && focused) "$value\nTap to hide" else label, Modifier.padding(start = 8.dp),
            color = Cyan, fontSize = 17.sp, lineHeight = 25.sp)
    }
}

// Reuse the guard with a separate vault so partial speech never mutates the assistant's guard.
@Composable
private fun privacy(s: ScreenState): List<Boolean> = remember(s.lines, s.facts, s.heard) {
    val guard = EgressGuard(SecretVault())
    guard.restore(s.facts.filter { it.isPrivate })
    s.lines.map { it.user != "📷" && guard.inspect(it.user).holdsSecret } +
        (s.heard.isNotEmpty() && guard.inspect(s.heard).holdsSecret)
}

@Composable
internal fun Transcript(s: ScreenState, modifier: Modifier = Modifier) {
    Box(modifier) {
        if (privacy(s).last()) PrivateText(s.heard)
        else Text(s.heard, fontSize = 20.sp, lineHeight = 30.sp, color = Ice)
    }
}

@Composable
internal fun Conversation(s: ScreenState, modifier: Modifier, actions: ScreenActions, openPacking: () -> Unit) {
    val list = rememberLazyListState()
    val hidden = privacy(s)
    var height by remember { mutableIntStateOf(0) }
    LaunchedEffect(height, s.lines, s.heard, s.listening, s.speaking, s.busy) {
        list.scrollToItem(if (s.heard.isNotEmpty()) s.lines.size else s.lines.lastIndex.coerceAtLeast(0))
    }
    LazyColumn(modifier.onSizeChanged { height = it.height }, state = list, contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)) {
        if (s.lines.isEmpty() && s.heard.isEmpty()) {
            item { Text("Start with your voice or keyboard.", color = Muted) }
        }
        itemsIndexed(s.lines) { index, line -> Exchange(line, hidden[index], s, actions, openPacking) }
        if (s.heard.isNotEmpty()) item { Transcript(s) }
    }
}

@Composable
private fun Exchange(line: Line, hidden: Boolean, state: ScreenState, actions: ScreenActions, openPacking: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.align(Alignment.End).padding(start = 24.dp).clip(RoundedCornerShape(18.dp, 18.dp, 4.dp, 18.dp))
            .background(Panel).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                line.user == "📷" -> {
                    Glyph(Mark.Camera, Ice, 20.dp)
                    Text("Read this", Modifier.padding(10.dp), color = Ice)
                }
                hidden || line.reply?.route == Route.SAVE_PRIVATE -> PrivateText(line.user)
                else -> Text(line.user, Modifier.padding(vertical = 10.dp), color = Ice, fontSize = 17.sp, lineHeight = 25.sp)
            }
        }
        val reply = line.reply ?: return@Column
        Text(reply.text, Modifier.padding(top = 14.dp), fontSize = 17.sp, lineHeight = 26.sp)
        reply.onScreenOnly?.let { PrivateText(it, "Show answer") }
        val tint = Muted
        Row(Modifier.padding(top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (reply.usedCloud) Mark.Cloud else Mark.Phone, tint, 15.dp)
            val source = if (reply.usedCloud) "Cloud" else "On phone"
            val time = line.firstSoundMs?.let { "%.2f s".format(Locale.US, it / 1000.0) } ?: "—"
            Text("$source  ·  first audio $time", Modifier.padding(start = 6.dp), color = tint, fontSize = 13.sp,
                fontWeight = FontWeight.Medium)
        }
        if (reply.evidence.isNotEmpty()) Evidence(state, actions, reply.evidence, reply.expanded, openPacking)
        reply.note?.let { Text(it, Modifier.padding(top = 6.dp), color = Muted, fontSize = 15.sp) }
    }
}

@Composable
internal fun CloudLog(s: ScreenState) {
    var showTurns by remember { mutableStateOf(false) }
    val traced = s.lines.filter { it.trace != null && it.reply != null }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Meter(s)
            Text(when (s.cloudLog.size) {
                0 -> "No cloud calls this chat"
                1 -> "1 call this chat"
                else -> "${s.cloudLog.size} calls this chat"
            }, Modifier.padding(top = 4.dp), color = Muted)
            val kept = privacy(s).dropLast(1).count { it }
            if (kept > 0) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Lock, Mint, 20.dp)
                Text(if (kept == 1) "1 private turn stayed on this phone" else "$kept private turns stayed on this phone",
                    Modifier.padding(start = 8.dp), color = Mint, fontSize = 15.sp)
            }
            if (traced.isNotEmpty()) {
                TextButton({ showTurns = !showTurns }, contentPadding = PaddingValues(vertical = 8.dp)) {
                    Text(if (showTurns) "Hide turn details" else "See turn details (${traced.size})")
                }
            }
        }
        if (showTurns) {
            itemsIndexed(traced.asReversed()) { index, line ->
                TurnDetails(traced.size - index, line)
            }
        }
        items(s.cloudLog.asReversed()) { call ->
            Column(Modifier.fillMaxWidth().tile().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(call.kind.name.lowercase().replaceFirstChar { it.titlecase() },
                        Modifier.weight(1f), color = Cyan, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    Text("₹%.3f".format(Locale.US, call.costInr), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                }
                if (call.modelVersion != "none") Text(call.modelVersion, color = Muted)
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                if (call.payloadSent.isEmpty()) {
                    Text("No prompt sent", Modifier.padding(bottom = 8.dp), color = Muted)
                } else {
                    Text("Sent", color = Muted, fontSize = 14.sp)
                    Text(call.payloadSent.substringAfterLast('\n'), Modifier.padding(top = 3.dp, bottom = 10.dp),
                        fontSize = 17.sp, lineHeight = 25.sp)
                }
                if ('\n' in call.payloadSent) {
                    Text("Sent as context", color = Muted, fontSize = 14.sp)
                    Text(call.payloadSent.substringBeforeLast('\n'), Modifier.padding(top = 3.dp, bottom = 10.dp), color = Muted, fontSize = 15.sp, lineHeight = 22.sp)
                }
                if (call.privateRemoved) Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Glyph(Mark.Lock, Mint, 18.dp)
                    Text("Private words removed before sending", Modifier.padding(start = 8.dp), color = Mint, fontSize = 16.sp)
                }
                Text("${call.outcome}  ·  ${call.latencyMs} ms", color = if (call.outcome.equals("ok", true)) Mint else Ice,
                    fontSize = 17.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** No prompts, model candidates, names, media or private values in this view. */
@Composable
private fun TurnDetails(number: Int, line: Line) {
    val trace = line.trace ?: return
    val reply = line.reply ?: return
    val decision = when (reply.verification) {
        null -> null
        "verified" -> "Answer checked against memory"
        "no_evidence" -> "No supporting memory"
        "evidence_fallback" -> "Answered from a saved fact"
        else -> "Answer withheld · " + reply.verification.orEmpty().replace('_', ' ')
    }
    val action = when (trace.action) {
        null -> null
        "direct_allowed" -> "Direct update checked"
        "reviewed_allowed" -> "Reviewed update checked"
        "detected_allowed" -> "Confirmed items matched the capture"
        "blocked_approval" -> "No update · confirmation required"
        else -> "No update · " + trace.action.removePrefix("blocked_").replace('_', ' ')
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        HorizontalDivider(color = Rule)
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val route = reply.route.name.lowercase().replace('_', ' ')
            Text("$number  ·  $route", Modifier.weight(1f), color = Ice, fontWeight = FontWeight.Medium)
            Text(if (trace.calls == 0) "On phone" else "${trace.calls} calls  ·  ₹%.3f".format(Locale.US, trace.costInr), color = Steel)
        }
        val connection = if (trace.online) "Online" else "Offline"
        val audio = line.firstSoundMs?.let { "first audio $it ms" } ?: "no audio start"
        Text("${trace.source}  ·  $connection  ·  $audio", color = Muted, fontSize = 14.sp)
        if (decision != null) Text(decision, color = Steel, fontSize = 14.sp)
        if (action != null) Text(action, color = Steel, fontSize = 14.sp)
        if (!trace.saved) Text("Journal save failed", color = MaterialTheme.colorScheme.error)
    }
}
