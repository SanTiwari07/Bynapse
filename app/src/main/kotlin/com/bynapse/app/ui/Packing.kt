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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Packing", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold)
                if (list.isNotEmpty()) TextButton({ reset = true }) { Text("New list") }
            }
            Column(Modifier.padding(top = 10.dp).fillMaxWidth().tile().padding(16.dp)) {
                PackProgress(list)
                if (list.isEmpty()) Text("Try saying “I need to pack my laptop and charger.”",
                    Modifier.padding(top = 12.dp), color = Muted)
                Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button({ editing = "" }, Modifier.weight(1f), contentPadding = PaddingValues(10.dp)) {
                        Glyph(Mark.Plus, Navy, 18.dp)
                        Text("Add items", Modifier.padding(start = 6.dp))
                    }
                    OutlinedButton(actions.scan, Modifier.weight(1f), enabled = state.canAsk,
                        contentPadding = PaddingValues(10.dp)) {
                        Glyph(Mark.Camera, Cyan, 18.dp)
                        Text("Scan list", Modifier.padding(start = 6.dp))
                    }
                }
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
private fun ItemsEditor(old: String, list: Map<String, Boolean>, close: () -> Unit, scan: String? = null,
                        save: (List<Change>) -> Unit) {
    var input by remember(old, scan) { mutableStateOf(scan?.let { itemNames(it).joinToString("\n") } ?: old) }
    val items = remember(input) { itemNames(input) }
    val names = items.filterNot { it in list }
    val adding = old.isEmpty()
    val valid = if (adding) names.isNotEmpty() else old in list && names.size == 1 && items.size == 1
    AlertDialog(onDismissRequest = close,
        title = { Text(when { scan != null -> "Review scan"; adding -> "Add items"; else -> "Rename item" }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (scan != null) Text("Check the names below. Only the items you approve will be added as pending.",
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
        }, enabled = valid) { Text(if (adding) "Add ${names.size}" else "Save") } },
        dismissButton = { TextButton(close) { Text("Cancel") } })
}
