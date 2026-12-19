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
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val India = ZoneId.of("Asia/Kolkata")
private val Date = DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.ENGLISH)

@Composable
private fun PrivateText(value: String) {
    var shown by remember(value) { mutableStateOf(false) }
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(focused) { if (!focused) shown = false }
    Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { shown = !shown }
        .heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(Mark.Lock, Cyan, 19.dp)
        Text(if (shown && focused) "$value\nTap to hide" else "Tap to show", Modifier.padding(start = 8.dp),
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
internal fun Conversation(s: ScreenState, modifier: Modifier) {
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
        itemsIndexed(s.lines) { index, line -> Exchange(line, hidden[index]) }
        if (s.heard.isNotEmpty()) item { Transcript(s) }
    }
}

@Composable
private fun Exchange(line: Line, hidden: Boolean) {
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
        Text(reply.text, Modifier.padding(top = 14.dp), fontSize = 19.sp, lineHeight = 29.sp)
        reply.onScreenOnly?.let { PrivateText(it) }
        val tint = if (reply.usedCloud) Cyan else Mint
        Row(Modifier.padding(top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (reply.usedCloud) Mark.Cloud else Mark.Phone, tint, 18.dp)
            val source = if (reply.usedCloud) "Cloud" else "On phone"
            val time = line.firstSoundMs?.let { "%.2f s".format(Locale.US, it / 1000.0) } ?: "—"
            Text("$source  ·  first word $time", Modifier.padding(start = 6.dp), color = tint, fontSize = 15.sp,
                fontWeight = FontWeight.Medium)
        }
        reply.note?.let { Text(it, Modifier.padding(top = 6.dp), color = Muted, fontSize = 15.sp) }
    }
}

@Composable
internal fun CloudLog(s: ScreenState) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text("Cloud log", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text(when (s.cloudLog.size) {
                0 -> "No cloud calls this chat"
                1 -> "1 call this chat"
                else -> "${s.cloudLog.size} calls this chat"
            }, Modifier.padding(top = 4.dp), color = Muted)
            Text("₹%.3f / ₹1.00".format(Locale.US, s.spentInr), Modifier.padding(top = 6.dp),
                fontSize = 25.sp, lineHeight = 32.sp, color = Cyan, fontWeight = FontWeight.Medium)
            val kept = privacy(s).dropLast(1).count { it }
            if (kept > 0) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Lock, Mint, 20.dp)
                Text(if (kept == 1) "1 private turn stayed on this phone" else "$kept private turns stayed on this phone",
                    Modifier.padding(start = 8.dp), color = Mint, fontSize = 18.sp, fontWeight = FontWeight.Medium)
            }
        }
        items(s.cloudLog.asReversed()) { call ->
            Column(Modifier.fillMaxWidth().tile().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(call.kind.name.lowercase().replaceFirstChar { it.titlecase() },
                        Modifier.weight(1f), color = Cyan, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    Text("₹%.3f".format(Locale.US, call.costInr), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(call.modelVersion, color = Muted)
                HorizontalDivider(Modifier.padding(vertical = 12.dp))
                Text("Sent", color = Muted, fontSize = 14.sp)
                Text(call.payloadSent.substringAfterLast('\n'), Modifier.padding(top = 3.dp, bottom = 10.dp), fontSize = 21.sp, lineHeight = 30.sp)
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

@Composable
internal fun History(facts: List<Fact>, forget: (Int) -> Unit) {
    var lockedOnly by remember { mutableStateOf(false) }
    val visible = if (lockedOnly) facts.filter { it.isPrivate } else facts
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("History", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Saved on this phone", Modifier.padding(vertical = 6.dp), color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (onlyPrivate in listOf(false, true)) {
                    FilterChip(lockedOnly == onlyPrivate, { lockedOnly = onlyPrivate },
                        label = { Text(if (onlyPrivate) "Private" else "All", fontSize = 16.sp) },
                        shape = RoundedCornerShape(24.dp),
                        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Cyan, selectedLabelColor = Navy))
                }
            }
            if (visible.isEmpty()) Text(if (lockedOnly) "No private facts" else "Nothing saved yet",
                Modifier.padding(top = 24.dp), color = Muted)
        }
        for ((date, group) in visible.asReversed().groupBy { it.date(India) }) {
            item { Text(date.format(Date), Modifier.padding(top = 12.dp), color = Steel,
                fontWeight = FontWeight.Medium) }
            items(group, key = Fact::id) { fact ->
                Row(Modifier.fillMaxWidth().tile(16.dp).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        if (fact.isPrivate) PrivateText(fact.text)
                        else Text(fact.text, fontSize = 18.sp, lineHeight = 27.sp)
                    }
                    Tool(Mark.Delete, "Delete saved fact") { forget(fact.id) }
                }
            }
        }
    }
}
