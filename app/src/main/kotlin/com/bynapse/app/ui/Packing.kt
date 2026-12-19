package com.bynapse.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.*
import com.bynapse.core.Change
import com.bynapse.core.Event
import com.bynapse.core.Personal
import com.bynapse.core.VisualPacking

@Composable
internal fun PackProgress(items: Map<String, Boolean>) {
    val done = items.count { it.value }
    val fraction by animateFloatAsState(done.toFloat() / items.size.coerceAtLeast(1), label = "Packed")
    Row(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically) {
        Text(when {
            items.isEmpty() -> "Start a list"
            items.size == done -> "Ready to go"
            else -> "Packing list"
        }, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Text("$done/${items.size} packed", color = Mint, fontWeight = FontWeight.SemiBold)
    }
    Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(7.dp).clip(CircleShape).background(Rule)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).clip(CircleShape).background(Mint))
    }
}

@Composable
internal fun Packing(state: ScreenState, actions: ScreenActions) {
    val events = state.events
    val list = remember(events) { Personal.packing(events) }
    var editing by remember { mutableStateOf<String?>(null) }
    var reset by remember { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            if (list.isEmpty()) {
                Text("Start your list", fontSize = 24.sp, lineHeight = 31.sp, fontWeight = FontWeight.Medium)
                Text("Try “I need to pack my laptop and charger.”",
                    Modifier.padding(top = 6.dp), color = Muted, lineHeight = 23.sp)
            } else {
                PackProgress(list)
            }
            val available = state.canAsk && state.review == null
            Row(Modifier.padding(top = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ editing = "" }, Modifier.weight(1f).heightIn(min = 50.dp),
                    enabled = state.review == null, contentPadding = PaddingValues(8.dp)) {
                    Glyph(Mark.Plus, if (state.review == null) Navy else Muted, 19.dp)
                    Text("Add items", Modifier.padding(start = 6.dp))
                }
                OutlinedButton(actions.talk, Modifier.weight(1f).heightIn(min = 50.dp),
                    enabled = state.ready, contentPadding = PaddingValues(8.dp)) {
                    Glyph(Mark.Talk, Cyan, 18.dp)
                    Text(phase(state).title, Modifier.padding(start = 7.dp))
                }
            }
            Text("Find items with the camera", Modifier.padding(top = 22.dp), color = Steel,
                fontWeight = FontWeight.Medium, fontSize = 15.sp)
            Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for ((mark, kind) in listOf(Mark.Camera to "photo", Mark.Video to "video")) {
                    Row(Modifier.weight(1f).tile(16.dp).clickable(enabled = available, role = Role.Button) {
                        actions.packCapture(kind)
                    }.heightIn(min = 56.dp).padding(10.dp), horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically) {
                        Glyph(mark, if (available) Cyan else Muted, 21.dp)
                        Text(if (kind == "photo") "Take photo" else "Record 10s",
                            Modifier.padding(start = 8.dp), color = if (available) Ice else Muted, fontSize = 15.sp)
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(actions.scan, enabled = available) { Text("Scan a written list") }
                Spacer(Modifier.weight(1f))
                if (list.isNotEmpty()) TextButton({ reset = true }, enabled = state.review == null) { Text("New list") }
            }
            if (state.listening || state.heard.isNotBlank()) {
                if (state.heard.isNotBlank()) Transcript(state, Modifier.padding(top = 8.dp))
                else Text("Listening…", Modifier.padding(top = 8.dp), color = Mint)
            }
        }
        for (packed in listOf(false, true)) {
            val names = list.filterValues { it == packed }.keys.toList()
            if (names.isEmpty()) continue
            item {
                Text((if (packed) "Packed" else "Pending") + "  ·  " + names.size,
                    Modifier.padding(top = 8.dp), color = if (packed) Mint else Steel,
                    fontWeight = FontWeight.SemiBold)
            }
            items(names, key = { it }) { name ->
                PackRow(name, packed, events, actions, Modifier.animateItem()) { editing = name }
            }
        }
    }
    if (reset) ConfirmRemoval("Start a new list?", "Your previous list will stay in History.", "Start new",
        { reset = false }) { actions.change(listOf(Change("", "reset")), "Typed") }
    editing?.let { item ->
        ItemsEditor(item, list, { editing = null }) { actions.change(it, "Typed") }
    }
}

@Composable
private fun PackRow(name: String, packed: Boolean, events: List<Event>, actions: ScreenActions,
                    modifier: Modifier, edit: () -> Unit) {
    val latest = remember(events, name) {
        events.lastOrNull { it.kind == "packing" && it.changes.any { c -> c.item == name } }
    }
    val location = remember(events, name) {
        events.lastOrNull { it.kind == "object" && it.changes.any { c -> c.item == name } }
            ?.takeUnless { it.isPrivate }?.changes?.lastOrNull { it.item == name }
            ?.let { when (it.action) {
                "place" -> it.value
                "give" -> "With ${it.value}"
                else -> null
            } }
    }
    Row(modifier.fillMaxWidth().tile(16.dp).padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).toggleable(value = packed, role = Role.Checkbox) {
            actions.change(listOf(Change(name, if (it) "pack" else "unpack")), "Typed")
        }.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(packed, null, colors = CheckboxDefaults.colors(checkedColor = Mint, checkmarkColor = Navy))
            Column(Modifier.padding(start = 12.dp)) {
                Text(name.replaceFirstChar { it.titlecase() }, fontSize = 18.sp,
                    color = if (packed) Muted else Ice, textDecoration = if (packed) TextDecoration.LineThrough else null)
                if (!packed && !location.isNullOrBlank()) Text(location, color = Mint, fontSize = 15.sp)
                if (latest != null) Text(latest.stamp(), color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
            }
        }
        TextButton(edit, Modifier.widthIn(min = 48.dp), contentPadding = PaddingValues(6.dp)) { Text("Edit") }
        Tool(Mark.Delete, "Remove $name from packing list") {
            actions.change(listOf(Change(name, "remove")), "Typed")
        }
    }
}

// Eyes joins OCR lines with ". ". Strip numbering before splitting on those boundaries.
// Scanned lines are names only. None are passed into the voice command parser.
private val numbering = Regex("""(?m)(?:^\s*|(?<=\.)\s+)\d+[.)]\s*""")
private val separators = Regex("""[,;\n।]+|\.\s+|\s+(?i:and|aur|और)\s+""")
private val bullet = Regex("""^(?:[-•☑☐✓✔*□▪◦]+|\[\s*[xX]?\s*]|(?i:and|aur|और)\s+)\s*""")
private fun itemNames(raw: String) = raw.replace(numbering, "\n").split(separators)
    .map { it.trim().replaceFirst(bullet, "").trim().trimEnd('.') }
    .filter { it.isNotBlank() && it.lowercase().trimEnd(':') !in setOf("packing list", "checklist", "packing checklist") }
    .map { Personal.canonical(it) }.filter(String::isNotBlank).distinct()

@Composable
internal fun ScanReview(state: ScreenState, actions: ScreenActions) {
    val scan = state.scanText ?: return
    ItemsEditor("", Personal.packing(state.events), actions.dismissScan, scan) { actions.change(it, "OCR") }
}

@Composable
internal fun ItemsEditor(old: String, list: Map<String, Boolean>, close: () -> Unit, scan: String? = null,
                        fromCapture: Boolean = false,
                        save: (List<Change>) -> Unit) {
    var input by remember(old, scan) { mutableStateOf(scan?.let { itemNames(it).joinToString("\n") } ?: old) }
    val items = remember(input) { itemNames(input) }
    val names = items.filterNot { it in list }
    val adding = old.isEmpty()
    val valid = if (adding) names.isNotEmpty() else old in list && names.size == 1 && items.size == 1
    AlertDialog(onDismissRequest = close,
        title = { Text(when { fromCapture -> "Review packing items"; scan != null -> "Review scan"; adding -> "Add items"; else -> "Rename item" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (scan != null) Text(if (fromCapture) "Correct any mistakes or type missing items. Existing entries stay as they are."
                    else "Check the names below. Only the items you approve will be added as pending.",
                    Modifier.padding(bottom = 10.dp))
                OutlinedTextField(input, { input = it }, Modifier.fillMaxWidth(), singleLine = !adding,
                    minLines = if (adding) 3 else 1, maxLines = if (adding) 7 else 1, shape = RoundedCornerShape(14.dp),
                    label = { Text(if (adding) "One per line or comma" else "Item name") })
                if (input.isNotBlank()) Text(when {
                    names.isEmpty() -> "No new items"
                    !valid -> "Enter one new name"
                    else -> names.joinToString("  ·  ")
                }, Modifier.padding(top = 10.dp), color = Mint)
            }
        },
        confirmButton = { Button({
            val changes = buildList {
                if (!adding) add(Change(old, "remove"))
                for (name in names) add(Change(name, "add"))
                if (!adding && list[old] == true) add(Change(names.single(), "pack"))
            }
            save(changes)
            close()
        }, enabled = valid) { Text(if (fromCapture || adding) "Add ${names.size}" else "Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}

@Composable
internal fun CaptureReview(clip: Event, state: ScreenState, actions: ScreenActions, openPacking: () -> Unit) {
    val items = remember(clip) { VisualPacking.candidates(clip) }
    var editing by remember(clip.id) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp).fillMaxWidth().tile().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!clip.isPrivate) com.bynapse.app.MediaView(clip.media, clip.kind == "video", false)
            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                Text("${clip.source} saved · Packing suggestions", fontWeight = FontWeight.SemiBold)
                Text(when {
                    clip.isPrivate -> "Private text detected. Items hidden."
                    clip.labels.isEmpty() -> "No clear objects. Try a closer view or enter items."
                    items.isEmpty() -> "No packing items identified. Enter items or try a closer view."
                    else -> items.joinToString()
                }, Modifier.heightIn(max = 82.dp).verticalScroll(rememberScrollState()), color = Steel)
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ actions.pauseReview(); actions.decide(clip.id, false) }) { Text("Skip") }
            if (!clip.isPrivate) {
                TextButton({ actions.pauseReview(); editing = true }) { Text("Edit items") }
                Button({ actions.pauseReview(); actions.decide(clip.id, true) },
                    contentPadding = PaddingValues(10.dp)) { Text("Add items") }
            }
        }
    }
    if (editing) ItemsEditor("", Personal.packing(state.events), { editing = false }, items.joinToString("\n"), true) {
        actions.approveItems(clip.id, it.map(Change::item))
        openPacking()
    }
}
