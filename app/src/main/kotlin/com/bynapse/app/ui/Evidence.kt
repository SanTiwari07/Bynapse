package com.bynapse.app.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import com.bynapse.app.MediaView
import com.bynapse.core.Event
import com.bynapse.core.Personal

private val Event.title get() = when (kind) {
    "object" -> "Object location"
    "packing" -> "Packing"
    "photo" -> "Photo"
    "video" -> "Video"
    "voice" -> "Voice recording"
    "screen" -> "Screen recording"
    else -> "Note"
}

@Composable
private fun Chevron(open: Boolean) {
    val angle by animateFloatAsState(if (open) 180f else 0f, label = "Details")
    Box(Modifier.rotate(angle)) { Glyph(Mark.Down, Cyan, 18.dp) }
}

@Composable
internal fun Evidence(state: ScreenState, actions: ScreenActions, ids: List<String>, expanded: Boolean,
                      openPacking: () -> Unit) {
    val evidence = remember(ids, state.events) {
        val byId = state.events.associateBy(Event::id)
        ids.distinct().mapNotNull(byId::get)
    }
    val first = evidence.firstOrNull() ?: return
    if (first.isRecording && evidence.size == 1) {
        Button({ actions.play(first) }, enabled = state.canAsk) { Text("Play ${first.kind} recording") }
        return
    }
    var open by remember(ids, expanded) { mutableStateOf(expanded) }
    val plain = first.kind == "note" && !open
    val surface = if (plain) Modifier else Modifier.tile().padding(14.dp)
    Column(Modifier.padding(top = 4.dp).fillMaxWidth().animateContentSize().then(surface)) {
        if (first.kind == "packing" && !first.isPrivate) {
            Column(Modifier.clickable(role = Role.Button, onClick = openPacking).padding(bottom = 8.dp)) {
                PackProgress(remember(state.events) { Personal.packing(state.events) })
            }
        } else if (!open && !plain) {
            if (!first.isPrivate && first.media.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MediaView(first.media, first.kind == "video", false)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(first.title, color = Mint, fontWeight = FontWeight.Medium)
                        Labels(first.labels)
                    }
                }
            } else Text(if (first.isPrivate) "Private memory" else first.title, color = Mint,
                fontWeight = FontWeight.Medium)
        }
        Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Glyph(Mark.History, Cyan, 18.dp)
            Text("How do you know?", Modifier.weight(1f).padding(start = 8.dp), color = Cyan,
                fontWeight = FontWeight.Medium)
            Chevron(open)
        }
        if (open) {
            evidence.forEachIndexed { index, event ->
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                key(event.id) { MemoryCard(event, state.events, actions, openPacking, inline = true) }
            }
        }
    }
}

private fun Event.links(): Set<String> = (changes.map { it.item } + labels.map { Personal.canonical(it) })
    .filter(String::isNotBlank).toSet()

@Composable
internal fun MemoryCard(event: Event, events: List<Event>, actions: ScreenActions, openPacking: () -> Unit,
                        inline: Boolean = false) {
    var editing by remember(event) { mutableStateOf(false) }
    var deleting by remember(event) { mutableStateOf(false) }
    var viewing by remember(event) { mutableStateOf(false) }
    var packing by remember(event) { mutableStateOf(false) }
    var open by remember(event) { mutableStateOf(inline) }
    val focus = LocalWindowInfo.current.isWindowFocused
    var revealed by remember(event) { mutableStateOf(false) }
    LaunchedEffect(focus) { if (!focus) revealed = false }
    val masked = event.isPrivate && !(revealed && focus)
    val visual = event.media.isNotBlank() && !event.isRecording
    val related = remember(events, event) {
        val links = event.links()
        if (event.isPrivate || links.isEmpty()) emptyList()
        else events.asReversed().filter { row ->
            row.id != event.id && !row.isPrivate && row.links().any { it in links }
        }
    }
    val earlier = if (event.kind == "object") related.firstOrNull { it.kind == "object" && it.at <= event.at } else null
    val corrected = event.previous.isNotEmpty() || earlier != null
    val updated = event.kind == "packing" && event.changes.any { it.action !in listOf("add", "reset") }
    Column(if (inline) Modifier.fillMaxWidth() else Modifier.fillMaxWidth().tile(16.dp).animateContentSize().padding(14.dp)) {
        Row(Modifier.fillMaxWidth().clickable(enabled = !inline, role = Role.Button) { open = !open },
            verticalAlignment = Alignment.CenterVertically) {
            if (!masked && visual) {
                Box(Modifier.padding(end = 10.dp).clickable(role = Role.Button) { viewing = true }) {
                    MediaView(event.media, event.kind == "video", false)
                }
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (event.isPrivate && !event.isRecording) "Private" else event.title, color = Mint, fontSize = 14.sp,
                        fontWeight = FontWeight.Medium)
                    if (!masked && (corrected || updated)) {
                        Text(if (corrected) "Corrected" else "Updated",
                            Modifier.padding(start = 8.dp).background(Cyan.copy(.14f), CircleShape)
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                            color = Steel, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
                Text(event.stamp(), color = Muted, fontSize = 13.sp)
                if (!open && !masked) Text(event.text, fontSize = 17.sp, lineHeight = 24.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (!inline) Chevron(open)
        }
        if (event.isPrivate) TextButton({ revealed = !revealed; open = true }) {
            Glyph(Mark.Lock, Cyan, 18.dp)
            Text(if (masked) "Tap to show" else "Tap to hide", Modifier.padding(start = 8.dp))
        }
        if (!masked && (visual || event.kind == "screen")) Labels(event.labels)
        if (open) {
            if (!masked) {
                Text(event.text, Modifier.padding(vertical = 6.dp), fontSize = 17.sp, lineHeight = 25.sp)
                if (event.previous.isNotBlank()) Text("Previously · ${event.previous}", color = Muted)
                if (earlier != null) {
                    Text("Previously · ${earlier.stamp()}", color = Steel, fontSize = 13.sp)
                    Text(earlier.text, color = Muted)
                }
                if (visual && !event.isPrivate) {
                    TextButton({ packing = true }) { Text("Add to packing list") }
                }
                if (event.ocr.isNotBlank()) {
                    Text("Text in image", Modifier.padding(top = 8.dp), color = Steel, fontSize = 14.sp)
                    Text(event.ocr, Modifier.heightIn(max = 140.dp).verticalScroll(rememberScrollState()), color = Ice)
                }
                val others = related.filterNot { it == earlier }
                if (others.isNotEmpty()) {
                    Text("Related memories", Modifier.padding(top = 10.dp), color = Steel, fontSize = 14.sp)
                    for (row in others.take(3)) {
                        Text(row.stamp(), Modifier.padding(top = 6.dp), color = Muted, fontSize = 12.sp)
                        Text(row.text, fontSize = 15.sp, lineHeight = 21.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (!masked) {
                    if (visual) TextButton({ viewing = true }) { Text("View evidence") }
                    if (event.isRecording) TextButton({ actions.play(event) }) { Text("Play recording") }
                    else if (event.kind == "packing") TextButton(openPacking) { Text("Edit list") }
                    else TextButton({ editing = true }) { Text(if (visual) "Edit labels" else "Edit") }
                }
                Spacer(Modifier.weight(1f))
                Tool(Mark.Delete, "Delete memory") { deleting = true }
            }
        }
    }
    if (packing && !event.isPrivate) {
        val names = com.bynapse.core.VisualPacking.candidates(event)
        ItemsEditor("", Personal.packing(events), { packing = false }, names.joinToString("\n")) {
            actions.addFromHistory(it, event)
            openPacking()
        }
    }
    if (viewing) Dialog(onDismissRequest = { viewing = false }) {
        Column(Modifier.fillMaxWidth().tile().padding(12.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(event.stamp(), Modifier.weight(1f), color = Steel, fontSize = 14.sp)
                Tool(Mark.Close, "Close evidence") { viewing = false }
            }
            MediaView(event.media, event.kind == "video", true)
            Labels(event.labels)
        }
    }
    if (deleting) ConfirmRemoval("Delete this memory?", "The entry and its evidence will be removed from this phone.",
        "Delete", { deleting = false }) { actions.deleteEvents(setOf(event.id)) }
    if (editing) {
        var text by remember(event) { mutableStateOf(if (visual) event.labels.joinToString() else event.text) }
        AlertDialog(onDismissRequest = { editing = false },
            title = { Text(if (visual) "Edit labels" else "Edit memory") },
            text = {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), maxLines = 6,
                    shape = RoundedCornerShape(12.dp),
                    label = { Text(if (visual) "Separate labels with commas" else "Statement") })
            },
            confirmButton = { TextButton({
                actions.editEvent(event, text.trim())
                editing = false
            }, enabled = text.isNotBlank() || visual) { Text("Save") } },
            dismissButton = { TextButton({ editing = false }) { Text("Cancel") } })
    }
}

@Composable
private fun Labels(labels: List<String>) {
    if (labels.isEmpty()) return
    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (label in labels.distinct()) Text(label,
            Modifier.clip(CircleShape).background(Mint.copy(.12f)).padding(horizontal = 10.dp, vertical = 5.dp),
            color = Mint, fontSize = 13.sp, lineHeight = 17.sp)
    }
}
