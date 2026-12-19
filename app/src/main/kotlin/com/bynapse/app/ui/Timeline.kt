package com.bynapse.app.ui

import android.app.DatePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.bynapse.core.Event
import com.bynapse.core.Personal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val india = ZoneId.of("Asia/Kolkata")
private val fullDay = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
private val shortDay = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val stamp = DateTimeFormatter.ofPattern("d MMM · h:mm a", Locale.ENGLISH).withZone(india)

internal fun Event.stamp() = "$source  ·  ${stamp.format(Instant.ofEpochMilli(at))}"

private val categories = mapOf("All" to "", "Notes" to "note", "Objects" to "object",
    "Packing" to "packing", "Photos" to "photo", "Videos" to "video", "Private" to "private")

private fun Event.matches(category: String, query: String): Boolean {
    if (category != "" && kind != category && !(category == "private" && isPrivate)) return false
    if (query.isEmpty()) return true
    if (isPrivate) return false // A search must not reveal whether a hidden value matches.
    if (listOf(text, ocr, previous, source).any { it.contains(query, ignoreCase = true) }) return true
    val item = Personal.canonical(query)
    return changes.any { it.item == item || it.item.contains(query, true) || it.value.contains(query, true) } ||
        labels.any { it.contains(query, true) || Personal.canonical(it) == item }
}

@Composable
private fun Filters(values: List<String>, value: String, choose: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach {
            FilterChip(value == it, { choose(it) }, label = { Text(it) }, shape = CircleShape,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = Cyan, selectedLabelColor = Navy))
        }
    }
}

@Composable
internal fun Timeline(state: ScreenState, actions: ScreenActions, openPacking: () -> Unit = {}) {
    val today = LocalDate.now(india)
    val yesterday = today.minusDays(1)
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    var period by remember { mutableStateOf("All dates") }
    var picked by remember { mutableStateOf(today) }
    var picking by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<LocalDate?>(null) }
    val groups = remember(state.events, filter, query, today, period, picked) {
        state.events.asReversed().filter { it.matches(categories.getValue(filter), query.trim()) }
            .groupBy { it.date(india) }.filterKeys { day ->
                when (period) {
                    "All dates" -> true
                    "Today" -> day == today
                    "Yesterday" -> day == yesterday
                    "This Week" -> day in today.minusDays(6)..today
                    else -> day == picked
                }
            }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Text("History", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(query, { query = it }, Modifier.padding(vertical = 8.dp).fillMaxWidth(),
                placeholder = { Text("Search memories") }, singleLine = true, shape = RoundedCornerShape(18.dp),
                trailingIcon = { if (query.isNotEmpty()) Tool(Mark.Close, "Clear search") { query = "" } })
            val dateChoice = if (period == "Picked") picked.format(shortDay) else "Pick date"
            Filters(listOf("All dates", "Today", "Yesterday", "This Week", dateChoice),
                if (period == "Picked") dateChoice else period) {
                if (it == dateChoice) picking = true else period = it
            }
            Filters(categories.keys.toList(), filter) { filter = it }
            when {
                query.isNotBlank() -> Text("Private memories are hidden from search.", color = Muted, fontSize = 13.sp)
                state.events.isEmpty() -> Text("Saved memories will appear here.", color = Muted)
            }
            if (groups.isEmpty() && state.events.isNotEmpty()) Text("No matching memories",
                Modifier.padding(top = 18.dp), color = Steel)
        }
        for ((day, entries) in groups) {
            item(key = "day-$day") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when (day) {
                        today -> "Today"
                        yesterday -> "Yesterday"
                        else -> day.format(fullDay)
                    }, Modifier.weight(1f), color = Steel, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    TextButton({ removing = day }) { Text("Delete day", color = Muted) }
                }
            }
            items(entries, key = Event::id) {
                MemoryCard(it, state.events, actions, openPacking)
            }
        }
    }
    if (picking) {
        val context = LocalContext.current
        DisposableEffect(context) {
            val dialog = DatePickerDialog(context, { _, year, month, day ->
                picked = LocalDate.of(year, month + 1, day)
                period = "Picked"
            }, picked.year, picked.monthValue - 1, picked.dayOfMonth)
            dialog.setOnDismissListener { picking = false }
            dialog.show()
            onDispose { dialog.dismiss() }
        }
    }
    removing?.let { day ->
        val ids = state.events.filter { it.date(india) == day }.map { it.id }.toSet()
        ConfirmRemoval("Delete ${day.format(fullDay)}?",
            "All ${ids.size} entries from this day will be deleted, including hidden memories and media. This cannot be undone.",
            "Delete day", { removing = null }) { actions.deleteEvents(ids) }
    }
}

@Composable
internal fun ConfirmRemoval(title: String, message: String, action: String, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(message) },
        confirmButton = {
            TextButton({ confirm(); close() }) { Text(action, color = MaterialTheme.colorScheme.error) }
        }, dismissButton = { TextButton(close) { Text("Cancel") } })
}
