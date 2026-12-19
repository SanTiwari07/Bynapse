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
import kotlinx.coroutines.delay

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
    val analysing: Boolean = false,
    val cameraMode: String = "sign",
    val recording: String? = null, val recordingSeconds: Int = 0, val recordingStart: Long = 0,
    val identifyingItems: Boolean = false, val savingRecording: Boolean = false, val player: Event? = null,
    val looking: Boolean = false, val reading: Boolean = false, val autoReadSign: Boolean = false,
    val modelInstall: com.bynapse.app.ModelInstall? = null,
) {
    val canAsk get() = ready && !busy && !listening
}

data class ScreenActions(
    val talk: () -> Unit, val send: (String) -> Unit, val newChat: () -> Unit,
    val setHindi: (Boolean) -> Unit, val setHandsFree: (Boolean) -> Unit,
    val forget: (Int) -> Unit, val camera: () -> Unit,
    val openPreview: (PreviewView) -> Unit, val releasePreview: () -> Unit,
    val stopRecording: () -> Unit = {}, val cancelRecording: () -> Unit = {},
    val play: (Event) -> Unit = {}, val closePlayer: () -> Unit = {},
    val scan: () -> Unit = {}, val dismissScan: () -> Unit = {},
    val change: (List<Change>, String) -> Unit = { _, _ -> },
    val addFromHistory: (List<Change>, Event) -> Unit = { _, _ -> },
    val editEvent: (Event, String) -> Unit = { _, _ -> },
    val deleteEvents: (Set<String>) -> Unit = {},
    val capture: (String, Int) -> Unit = { _, _ -> },
    val decide: (String, Boolean) -> Unit = { _, _ -> },
    val approveItems: (String, List<String>) -> Unit = { _, _ -> },
    val pauseReview: () -> Unit = {},
    val analysing: (Boolean) -> Unit = {},
    val packCapture: (String) -> Unit = {},
    val saveMedia: (String, List<String>, String) -> Unit = { _, _, _ -> },
    val closeCamera: () -> Unit, val read: () -> Unit,
)

internal val Navy = Color(0xFF0D131B)
internal val Ice = Color(0xFFF1F6FA)
internal val Steel = Color(0xFFC5D6E1)
internal val Cyan = Color(0xFFACE1F7)
internal val Muted = Color(0xFFA7B6C3)
internal val Rule = Color(0xFF293540)
internal val Panel = Color(0xFF19232E)
internal val Mint = Color(0xFF80D9B1)

private val Colors = darkColorScheme(
    background = Navy, surface = Navy, surfaceContainerHigh = Panel, surfaceContainer = Panel,
    primary = Cyan, onPrimary = Navy, secondary = Cyan, onSecondary = Navy,
    onSurface = Ice, onBackground = Ice, onSurfaceVariant = Muted, outline = Muted, outlineVariant = Rule,
    surfaceVariant = Panel, secondaryContainer = Rule, onSecondaryContainer = Ice,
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
    Back("M20 12H4M11 5l-7 7 7 7"),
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


internal fun Modifier.tile(radius: Dp = 16.dp): Modifier =
    clip(RoundedCornerShape(radius)).background(Panel)

private enum class Page(val title: String, val mark: Mark) {
    Home("Home", Mark.Home), Chat("Chat", Mark.Chat), Packing("Packing", Mark.Pack),
    History("History", Mark.History), Log("Cloud log", Mark.Cloud)
}

@Composable
fun BynapseScreen(state: ScreenState, actions: ScreenActions) {
    MaterialTheme(colorScheme = Colors) {
        Surface(Modifier.fillMaxSize(), color = Navy) {
            var page by rememberSaveable { mutableStateOf(if (state.lines.isEmpty()) Page.Home else Page.Chat) }
            var typing by rememberSaveable { mutableStateOf(false) }
            var returnPage by rememberSaveable { mutableStateOf(page) }
            var turns by rememberSaveable { mutableIntStateOf(state.lines.size) }
            LaunchedEffect(state.lines.size) {
                if (state.lines.size > turns && page == Page.Home) page = Page.Chat
                turns = state.lines.size
            }
            BackHandler(page != Page.Home || typing || state.looking) {
                when {
                    state.looking -> actions.closeCamera()
                    typing -> typing = false
                    page == Page.Log -> page = returnPage
                    else -> page = Page.Home
                }
            }
            Column(Modifier.safeDrawingPadding().imePadding()) {
                val openPacking = { page = Page.Packing; typing = false }
                if (state.recording != null) {
                    RecordingPanel(state, actions)
                    return@Column
                }
                state.player?.let { event ->
                    AlertDialog(onDismissRequest = actions.closePlayer,
                        title = { Text(event.text) },
                        text = {
                            com.bynapse.app.MediaView(event.media, event.kind == "screen", true,
                                audio = event.kind == "voice", autoPlay = true, onComplete = actions.closePlayer)
                        },
                        confirmButton = { TextButton(actions.closePlayer) { Text("Close") } })
                }
                if (state.scanText != null) ScanReview(state, actions)
                if (state.looking && state.cameraMode in setOf("photo", "video")) {
                    Capture(state.cameraMode == "video", state.duration, actions.closeCamera, actions.saveMedia, actions.analysing)
                    return@Column
                }
                if (state.looking) {
                    Camera(state, actions)
                    return@Column
                }
                if (state.analysing) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text("Looking for items on this phone…", Modifier.padding(16.dp), color = Mint)
                }
                state.review?.let { CaptureReview(it, state, actions, openPacking) }
                if (!typing) Header(
                    state, page, actions.talk,
                    openLog = { returnPage = page; page = Page.Log },
                    closeLog = { page = returnPage },
                    newChat = { actions.newChat(); page = Page.Home },
                )
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when (page) {
                        Page.Home -> Home(state, actions) { page = Page.Chat; typing = true }
                        Page.Chat -> Chat(state, actions, typing, openPacking) { typing = it }
                        Page.Log -> CloudLog(state)
                        Page.History -> Timeline(state, actions, openPacking)
                        Page.Packing -> Packing(state, actions)
                    }
                }
                if (!typing) Navigation(if (page == Page.Log) returnPage else page) { page = it }
            }
        }
    }
}

@Composable
private fun RecordingPanel(state: ScreenState, actions: ScreenActions) {
    val voice = state.recording == "voice"
    val started = state.recordingStart
    var elapsed by remember(started) { mutableLongStateOf(0L) }
    LaunchedEffect(started) {
        if (started > 0) while (true) {
            elapsed = android.os.SystemClock.elapsedRealtime() - started
            kotlinx.coroutines.delay(100)
        }
    }
    BackHandler {
        if (started > 0) actions.stopRecording()
        else if (!state.savingRecording) actions.cancelRecording()
    }
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        Glyph(if (voice) Mark.Talk else Mark.Phone, Mint, 44.dp)
        Spacer(Modifier.height(16.dp))
        Text(if (voice) "Voice recording" else "Screen recording", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))
        if (started > 0) {
            Text("●  REC   ${(state.recordingSeconds - elapsed / 1000).coerceAtLeast(0)}s",
                color = Color(0xffff8d91), style = MaterialTheme.typography.headlineMedium)
            LinearProgressIndicator(progress = { (elapsed / (state.recordingSeconds * 1000f)).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp))
            Text(if (voice) "Speak now. Keep Buddy open." else "Silent video · Switch apps to show your screen.", color = Steel)
            Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(actions.cancelRecording) { Text("Discard") }
                Button(actions.stopRecording, enabled = elapsed >= 750) { Text("Stop and save") }
            }
        } else Text(when {
            state.savingRecording && state.identifyingItems -> "Identifying items on this phone…"
            state.savingRecording -> "Saving on this phone…"
            voice -> "Getting the microphone ready…"
            else -> "Waiting for screen sharing…"
        }, color = Steel)
        if (started == 0L && !state.savingRecording) {
            OutlinedButton(actions.cancelRecording, Modifier.padding(top = 24.dp)) { Text("Cancel") }
        }
    }
}

@Composable
private fun Navigation(page: Page, select: (Page) -> Unit) {
    HorizontalDivider(color = Rule)
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        for (item in Page.entries.filterNot { it == Page.Log }) {
            val active = item == page
            val tint = if (active) Cyan else Muted
            Column(Modifier.weight(1f).clickable(role = Role.Tab) { select(item) }
                .semantics { selected = active }.padding(bottom = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.width(28.dp).height(2.dp).background(if (active) Cyan else Color.Transparent, CircleShape))
                Spacer(Modifier.height(11.dp))
                Glyph(item.mark, tint, 23.dp)
                Text(item.title, Modifier.padding(top = 4.dp), color = tint, fontSize = 12.sp,
                    lineHeight = 16.sp, textAlign = TextAlign.Center,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

@Composable
private fun Header(state: ScreenState, page: Page, talk: () -> Unit, openLog: () -> Unit,
                   closeLog: () -> Unit, newChat: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = if (page == Page.Log) 6.dp else 18.dp, end = 14.dp)
        .heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
        if (page == Page.Log) Tool(Mark.Back, "Back", click = closeLog)
        if (page == Page.Home) {
            Image(painterResource(R.drawable.ic_bynapse), null, Modifier.size(40.dp))
            Spacer(Modifier.width(7.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(if (page == Page.Home) "Bynapse" else page.title, color = Ice, fontSize = 22.sp,
                lineHeight = 27.sp, letterSpacing = (-.5).sp, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(6.dp).background(if (state.online) Mint else Color(0xFFFFC888), CircleShape))
                Text(if (state.online) "Online" else "Offline", Modifier.padding(start = 6.dp),
                    fontSize = 12.sp, lineHeight = 17.sp, color = Muted)
            }
        }
        if (page in listOf(Page.History, Page.Log) && (state.listening || state.speaking || state.busy)) {
            Tool(Mark.Talk, phase(state).hint, state.ready, talk)
        }
        if (page != Page.Log) {
            val amount = if (state.spentInr == 0.0) "₹0.00" else "₹%.3f".format(Locale.US, state.spentInr)
            Row(Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = openLog)
                .semantics { contentDescription = "Cloud log, $amount spent" }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Cloud, Steel, 20.dp)
                Text(amount, Modifier.padding(start = 6.dp), color = Steel, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
        if (page == Page.Chat && state.lines.isNotEmpty()) Tool(Mark.Plus, "New chat", state.canAsk, newChat)
    }
}

@Composable
internal fun Meter(state: ScreenState) {
    val done = state.lines.count { it.reply != null }
    val local = state.lines.count { it.reply?.usedCloud == false }
    Column(Modifier.fillMaxWidth().tile().padding(18.dp)) {
        Text("Cloud spend this chat", color = Muted, fontSize = 14.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("₹%.3f".format(Locale.US, state.spentInr), fontSize = 30.sp, fontWeight = FontWeight.Medium)
            Text(" / ₹1.00", color = Muted, fontSize = 16.sp)
        }
        Box(Modifier.padding(vertical = 12.dp).fillMaxWidth().height(5.dp).clip(CircleShape).background(Rule)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(state.spentInr.toFloat().coerceIn(0f, 1f)).background(Cyan))
        }
        Text(if (done == 0) "No questions yet" else "$local of $done turns answered on this phone", color = Steel, fontSize = 14.sp)
    }
}

@Composable
private fun ColumnScope.Camera(state: ScreenState, actions: ScreenActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(if (state.cameraMode == "scan") "Scan packing list" else "Read a sign", Modifier.weight(1f).padding(start = 20.dp), style = MaterialTheme.typography.titleLarge)
        Tool(Mark.Close, "Close camera", click = actions.closeCamera)
    }
    DisposableEffect(Unit) { onDispose(actions.releasePreview) }
    var preview by remember { mutableStateOf<PreviewView?>(null) }
    AndroidView({ PreviewView(it).also { view -> preview = view; actions.openPreview(view) } },
        Modifier.fillMaxWidth().weight(1f))
    // A spoken sign request should work without finding a button. A manual scan
    // still waits for a tap so the user can line up a document.
    LaunchedEffect(preview, state.autoReadSign, state.reading) {
        val view = preview ?: return@LaunchedEffect
        if (!state.autoReadSign || state.reading) return@LaunchedEffect
        while (view.previewStreamState.value != PreviewView.StreamState.STREAMING) delay(100)
        delay(1_500)
        if (view.isShown && view.previewStreamState.value == PreviewView.StreamState.STREAMING) actions.read()
    }
    Button(actions.read, Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 58.dp), enabled = !state.reading,
        colors = ButtonDefaults.buttonColors(disabledContainerColor = Panel, disabledContentColor = Ice)) {
        Text(if (state.reading) "Reading…" else if (state.cameraMode == "scan") "Review items" else if (state.autoReadSign) "Aim at the sign · Read now" else "Read this", fontSize = 19.sp)
    }
}
