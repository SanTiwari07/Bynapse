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
    Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { shown = !shown }
        .heightIn(min = 48.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(Mark.Lock, Cyan, 19.dp)
        Text(if (shown) "$value\nTap to hide" else "Tap to show", Modifier.padding(start = 8.dp),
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
        if (s.listening && privacy(s).last()) PrivateText(s.heard)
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
        val tint = if (reply.usedCloud) Ice else Cyan
        Row(Modifier.padding(top = 16.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(if (reply.usedCloud) Mark.Cloud else Mark.Phone, tint, 18.dp)
            val source = if (reply.usedCloud) "Cloud" else "On phone"
            val time = line.firstSoundMs?.let { "%.2f s".format(Locale.US, it / 1000.0) } ?: "—"
            Text("$source  ·  First word $time", Modifier.padding(start = 6.dp), color = tint, fontSize = 15.sp,
                fontWeight = FontWeight.Medium)
        }
        Text(reply.text, fontSize = 20.sp, lineHeight = 30.sp)
        reply.onScreenOnly?.let { PrivateText(it) }
        reply.note?.let { Text(it, Modifier.padding(top = 6.dp), color = Muted, fontSize = 15.sp) }
    }
}

@Composable
internal fun CloudLog(s: ScreenState) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(22.dp)) {
        item {
            Text("Cloud log", style = MaterialTheme.typography.headlineMedium)
            Text(if (s.cloudLog.isEmpty()) "No cloud calls yet. Anything Buddy sends will appear here."
                else "%d calls  ·  ₹%.3f spent".format(Locale.US, s.cloudLog.size, s.spentInr),
                Modifier.padding(vertical = 10.dp), color = Muted)
        }
        items(s.cloudLog.asReversed()) { call ->
            HorizontalDivider(Modifier.padding(vertical = 16.dp))
            Text("${call.kind.name.lowercase().replaceFirstChar { it.titlecase() }}  ·  ₹%.3f  ·  ${call.latencyMs} ms"
                .format(Locale.US, call.costInr), color = Cyan, fontSize = 18.sp, fontWeight = FontWeight.Medium)
            Text("${call.modelVersion}  ·  ${call.outcome}", Modifier.padding(top = 5.dp), color = Muted)
            Text("Exact words sent", Modifier.padding(top = 16.dp, bottom = 5.dp), color = Ice, fontSize = 14.sp)
            Text(call.payloadSent, fontSize = 18.sp, lineHeight = 27.sp)
        }
    }
}

@Composable
internal fun History(facts: List<Fact>, forget: (Int) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(22.dp)) {
        item {
            Text("History", style = MaterialTheme.typography.headlineMedium)
            Text(if (facts.isEmpty()) "Nothing saved yet. Try saying “Buddy, remember I parked on level two.”"
                else "Facts saved on this phone", Modifier.padding(vertical = 10.dp), color = Muted)
        }
        for ((date, group) in facts.asReversed().groupBy { it.date(India) }) {
            item { Text(date.format(Date), Modifier.padding(top = 24.dp, bottom = 10.dp), color = Steel,
                fontWeight = FontWeight.SemiBold) }
            items(group, key = Fact::id) { fact ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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