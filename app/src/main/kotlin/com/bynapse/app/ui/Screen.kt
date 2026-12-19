package com.bynapse.app.ui

import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.viewinterop.AndroidView
import com.bynapse.app.Line
import com.bynapse.app.R
import com.bynapse.core.CloudLogEntry
import com.bynapse.core.Fact
import com.bynapse.core.Event
import com.bynapse.core.Change
import com.bynapse.app.Capture
import java.util.Locale

data class ScreenState(
    val ready: Boolean, val status: String, val online: Boolean,
    val busy: Boolean = false, val listening: Boolean = false, val speaking: Boolean = false,
    val heard: String = "", val hindi: Boolean = false,
    val handsFree: Boolean = false, val handsFreeAvailable: Boolean = false,
    val languages: Map<String, String> = emptyMap(), val voices: Map<String, Int> = emptyMap(),
    val lines: List<Line> = emptyList(), val spentInr: Double = 0.0,
    val cloudLog: List<CloudLogEntry> = emptyList(), val facts: List<Fact> = emptyList(),
    val events: List<Event> = emptyList(), val scanText: String? = null,
    val review: Event? = null, val duration: Int = 10,
    val cameraMode: String = "sign",
    val looking: Boolean = false, val reading: Boolean = false,
) {
    val canAsk get() = ready && !busy && !listening
}

data class ScreenActions(
    val talk: () -> Unit, val send: (String) -> Unit, val newChat: () -> Unit,
    val setHindi: (Boolean) -> Unit, val setHandsFree: (Boolean) -> Unit,
    val forget: (Int) -> Unit, val camera: () -> Unit,
    val openPreview: (PreviewView) -> Unit, val releasePreview: () -> Unit,
    val scan: () -> Unit = {}, val dismissScan: () -> Unit = {},
    val change: (List<Change>, String) -> Unit = { _, _ -> },
    val editEvent: (Event, String) -> Unit = { _, _ -> },
    val deleteEvents: (Set<String>) -> Unit = {},
    val capture: (String, Int) -> Unit = { _, _ -> },
    val decide: (Boolean) -> Unit = {},
    val saveMedia: (String, List<String>, String) -> Unit = { _, _, _ -> },
    val closeCamera: () -> Unit, val read: () -> Unit,
)

internal val Navy = Color(0xFF0D0D11)
internal val Ice = Color(0xFFF5F5FA)
internal val Steel = Color(0xFFC6CBFA)
internal val Cyan = Color(0xFFAAB9FF)
internal val Muted = Color(0xFFB9B9C6)
internal val Rule = Color(0xFF404049)
internal val Panel = Color(0xFF24242C)
private val Colors = darkColorScheme(
    background = Navy, surface = Navy, surfaceContainerHigh = Panel,
    primary = Cyan, onPrimary = Navy, onSurface = Color(0xFFF1F8FF),
    onSurfaceVariant = Muted, outline = Steel, outlineVariant = Rule,
)

internal enum class Mark(val path: String) {
    Pack("M5 6h14q2 0 2 2v11H3V8q0-2 2-2ZM9 6V3h6v3M8 12l3 3 5-5"),
    Video("M3 6h12v12H3ZM15 10l6-4v12l-6-4"),
    Bookmark("M6 3h12v18l-6-4-6 4Z"),
    Home("M3 10L12 3L21 10V21H15V14H9V21H3Z"),
    Chat("M3 5Q3 3 5 3H19Q21 3 21 5V15Q21 17 19 17H10L4 21V17H3ZM8 9H16M8 13H13"),
    Talk("M3 10v4M7.5 6v12M12 2v20M16.5 8v8M21 10v4"),
    Cloud("M7 19h11a4.5 4.5 0 0 0 0-9A7 7 0 0 0 4.5 9.5A5 5 0 0 0 7 19Z"),
    History("M3 5v5h5M3 10a9 9 0 1 1 1 7M12 7v5l3 2"),
    Plus("M5 12h14M12 5v14"),
    Camera("M4 7h3l2-3h6l2 3h3q2 0 2 2v9q0 2-2 2H4q-2 0-2-2V9q0-2 2-2ZM16 13a4 4 0 1 1-8 0a4 4 0 1 1 8 0"),
    Keys("M4 5h16q2 0 2 2v10q0 2-2 2H4q-2 0-2-2V7q0-2 2-2ZM6 9h.2M10 9h.2M14 9h.2M18 9h.2M6 12h.2M10 12h.2M14 12h.2M18 12h.2M9 15.5h6"),
    Down("M6 9l6 6 6-6"),
    Close("M5 5l14 14M5 19L19 5"),
    Phone("M7 2h10q2 0 2 2v16q0 2-2 2H7q-2 0-2-2V4q0-2 2-2ZM11 18.5h2"),
    Lock("M7 10V7a5 5 0 1 1 10 0v3M5 10h14v11H5ZM12 14v3"),
    Delete("M3 6h18M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7M14 10v7"),
    Send("M5 11l7-7 7 7M12 4v16"),
}

@Composable
internal fun Glyph(mark: Mark, tint: Color = Ice, size: Dp = 24.dp) {
    val path = remember(mark) { PathParser().parsePathString(mark.path).toPath() }
    Canvas(Modifier.size(size)) {
        scale(this.size.width / 24f, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(path, tint, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun Tool(mark: Mark, label: String, enabled: Boolean = true, click: () -> Unit) {
    IconButton(click, Modifier.size(48.dp).semantics { contentDescription = label }, enabled) {
        Glyph(mark, if (enabled) Ice else Muted.copy(alpha = .45f))
    }
}


internal val Mint = Color(0xFF92E7CD)

internal fun Modifier.tile(radius: Dp = 20.dp): Modifier {
    val shape = RoundedCornerShape(radius)
    return clip(shape).background(Brush.linearGradient(listOf(Panel, Color(0xFF19191F))))
        .border(1.dp, Color.White.copy(.095f), shape)
}

private enum class Page(val title: String, val mark: Mark) {
    Home("Home", Mark.Home), Chat("Chat", Mark.Chat), Log("Cloud log", Mark.Cloud), History("History", Mark.History), Packing("Packing", Mark.Pack)
}

@Composable
fun BynapseScreen(state: ScreenState, actions: ScreenActions) {
    MaterialTheme(colorScheme = Colors) {
        Surface(Modifier.fillMaxSize(), color = Navy) {
            var page by rememberSaveable { mutableStateOf(if (state.lines.isEmpty()) Page.Home else Page.Chat) }
            var typing by rememberSaveable { mutableStateOf(false) }
            var turns by rememberSaveable { mutableIntStateOf(state.lines.size) }
            LaunchedEffect(state.lines.size) {
                if (state.lines.size > turns && page == Page.Home) page = Page.Chat
                turns = state.lines.size
            }
            BackHandler(page != Page.Home || typing || state.looking) {
                when {
                    state.looking -> actions.closeCamera()
                    typing -> typing = false
                    else -> page = Page.Home
                }
            }
            Column(Modifier.background(Brush.verticalGradient(
                0f to Color(0xFF302B50), .27f to Navy
            )).safeDrawingPadding().imePadding()) {
                val openPacking = { page = Page.Packing; typing = false }
                if (state.scanText != null) ScanReview(state, actions)
                if (state.looking && state.cameraMode in setOf("photo", "video")) {
                    Capture(state.cameraMode == "video", state.duration, actions.closeCamera, actions.saveMedia)
                    return@Column
                }
                if (state.looking) {
                    Camera(state, actions)
                    return@Column
                }
                state.review?.let { video ->
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 4.dp).fillMaxWidth().tile().padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (!video.isPrivate) com.bynapse.app.MediaView(video.media, true, false)
                            Column(Modifier.padding(start = 10.dp).weight(1f)) {
                                Text("Keep this video?", fontWeight = FontWeight.SemiBold)
                                Text(when {
                                    video.isPrivate -> "Private text detected"
                                    video.labels.isEmpty() -> "No confident detections"
                                    else -> video.labels.joinToString()
                                }, color = Muted, maxLines = 2)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            TextButton({ actions.decide(false) }) { Text("Discard") }
                            Button({ actions.decide(true) }) { Text("Keep video") }
                        }
                    }
                }
                if (!typing) Header(state, page) { actions.newChat(); page = Page.Home }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        Page.Home -> Home(state, actions, openPacking) { page = Page.Chat; typing = true }
                        Page.Chat -> Chat(state, actions, typing, openPacking) { typing = it }
                        Page.Log -> CloudLog(state)
                        Page.History -> Timeline(state, actions, openPacking)
                        Page.Packing -> Packing(state, actions)
                    }
                }
                if (!typing) Navigation(page, { page = it }, state.ready, {
                    if (page != Page.Chat && page != Page.Packing) page = Page.Home
                    actions.talk()
                }, phase(state).let { it.title + ". " + it.hint })
            }
        }
    }
}

@Composable
private fun Navigation(page: Page, select: (Page) -> Unit, ready: Boolean, talk: () -> Unit, label: String) {
    Box(Modifier.padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 10.dp),
        contentAlignment = Alignment.TopCenter) {
        Row(Modifier.padding(top = 12.dp).fillMaxWidth().tile(36.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            for (item in Page.entries.filterNot { it == Page.Packing }) {
                if (item == Page.Log) Spacer(Modifier.width(60.dp))
                val tint = if (item == page) Cyan else Muted
                Column(Modifier.weight(1f).clickable(role = Role.Tab) { select(item) }
                    .semantics { selected = item == page }.padding(vertical = 9.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Glyph(item.mark, tint, 22.dp)
                    Text(item.title, color = tint, fontSize = 11.sp, lineHeight = 15.sp,
                        textAlign = TextAlign.Center, fontWeight = FontWeight.Medium)
                }
            }
        }
        Image(painterResource(R.drawable.ic_bynapse), label, Modifier.size(62.dp)
            .border(4.dp, Navy, CircleShape).padding(4.dp).clip(CircleShape)
            .border(1.dp, Cyan, CircleShape).clickable(enabled = ready, role = Role.Button, onClick = talk))
    }
}

@Composable
private fun Header(state: ScreenState, page: Page, newChat: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 6.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).wrapContentWidth(Alignment.Start).tile(28.dp).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(if (state.online) Mint else Color(0xFFFFC888), CircleShape))
            val connection = if (state.online) "Online" else "Offline"
            val model = when {
                state.ready -> "Model ready"
                phase(state) == Phase.Loading -> "Model loading"
                else -> "Model unavailable"
            }
            Text("$connection  ·  $model",
                Modifier.padding(start = 7.dp), color = Ice, fontSize = 13.sp, lineHeight = 18.sp)
        }

        if (state.lines.isNotEmpty() || state.cloudLog.isNotEmpty()) {
            Tool(Mark.Plus, "New chat", state.canAsk, newChat)
        } else if (page == Page.Home) {
            Text("Bynapse", Modifier.padding(end = 10.dp),
                color = Ice, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
internal fun Meter(state: ScreenState) {
    val done = state.lines.count { it.reply != null }
    val local = state.lines.count { it.reply?.usedCloud == false }
    Column(Modifier.fillMaxWidth().tile().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("This chat", Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Text(if (done == 0) "0 turns on phone" else "$local of $done on phone", Modifier.weight(1.4f), color = Mint, fontSize = 14.sp,
                textAlign = TextAlign.End)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("₹%.2f".format(Locale.US, state.spentInr), fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
            Text(" / ₹1.00", color = Muted, fontSize = 15.sp)
        }
        Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(Rule)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(state.spentInr.toFloat().coerceIn(0f, 1f)).background(Cyan))
        }
    }
}

@Composable
private fun ColumnScope.Camera(state: ScreenState, actions: ScreenActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (state.cameraMode == "scan") "Scan packing list" else "Read a sign", Modifier.weight(1f).padding(start = 20.dp), style = MaterialTheme.typography.titleLarge)
        Tool(Mark.Close, "Close camera", click = actions.closeCamera)
    }
    DisposableEffect(Unit) { onDispose(actions.releasePreview) }
    AndroidView({ PreviewView(it).also(actions.openPreview) }, Modifier.fillMaxWidth().weight(1f))
    Button(actions.read, Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 58.dp), enabled = !state.reading,
        colors = ButtonDefaults.buttonColors(disabledContainerColor = Panel, disabledContentColor = Ice)) {
        Text(if (state.reading) "Reading…" else if (state.cameraMode == "scan") "Review items" else "Read this", fontSize = 19.sp)
    }
}