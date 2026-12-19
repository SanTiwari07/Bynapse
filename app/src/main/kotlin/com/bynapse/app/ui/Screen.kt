package com.bynapse.app.ui

import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.viewinterop.AndroidView
import com.bynapse.app.Line
import com.bynapse.app.R
import com.bynapse.core.CloudLogEntry
import com.bynapse.core.Fact
import java.util.Locale

data class ScreenState(
    val ready: Boolean, val status: String, val online: Boolean,
    val busy: Boolean = false, val listening: Boolean = false, val speaking: Boolean = false,
    val heard: String = "", val hindi: Boolean = false,
    val handsFree: Boolean = false, val handsFreeAvailable: Boolean = false,
    val languages: Map<String, String> = emptyMap(), val voices: Map<String, Int> = emptyMap(),
    val lines: List<Line> = emptyList(), val spentInr: Double = 0.0,
    val cloudLog: List<CloudLogEntry> = emptyList(), val facts: List<Fact> = emptyList(),
    val looking: Boolean = false, val reading: Boolean = false,
) {
    val canAsk get() = ready && !busy && !listening
}

data class ScreenActions(
    val talk: () -> Unit, val send: (String) -> Unit, val newChat: () -> Unit,
    val setHindi: (Boolean) -> Unit, val setHandsFree: (Boolean) -> Unit,
    val forget: (Int) -> Unit, val camera: () -> Unit,
    val openPreview: (PreviewView) -> Unit, val releasePreview: () -> Unit,
    val closeCamera: () -> Unit, val read: () -> Unit,
)

internal val Navy = Color(0xFF0B1324)
internal val Ice = Color(0xFFBCE5F5)
internal val Steel = Color(0xFF81B5D1)
internal val Cyan = Color(0xFF39D8FF)
internal val Muted = Color(0xFFA8BDCF)
internal val Rule = Color(0xFF26374D)
internal val Panel = Color(0xFF16263D)
private val Colors = darkColorScheme(
    background = Navy, surface = Navy, surfaceContainerHigh = Panel,
    primary = Cyan, onPrimary = Navy, onSurface = Color(0xFFF1F8FF),
    onSurfaceVariant = Muted, outline = Steel, outlineVariant = Rule,
)

internal enum class Mark(val path: String) {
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

private enum class Page(val title: String, val mark: Mark) {
    Talk("Talk", Mark.Talk), Log("Cloud log", Mark.Cloud), History("History", Mark.History)
}

@Composable
fun BynapseScreen(state: ScreenState, actions: ScreenActions) {
    MaterialTheme(colorScheme = Colors) {
        Surface(Modifier.fillMaxSize(), color = Navy) {
            var page by rememberSaveable { mutableStateOf(Page.Talk) }
            var typing by rememberSaveable { mutableStateOf(false) }
            BackHandler(page != Page.Talk || typing || state.looking) {
                when {
                    state.looking -> actions.closeCamera()
                    typing -> typing = false
                    else -> page = Page.Talk
                }
            }
            Column(Modifier.safeDrawingPadding().imePadding()) {
                if (state.looking) {
                    Camera(state, actions)
                    return@Column
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val short = maxHeight < 480.dp
                    Column(Modifier.fillMaxSize()) {
                        if (!typing && (!short || this@BoxWithConstraints.maxHeight >= 320.dp)) {
                            Header(state) { actions.newChat(); page = Page.Talk }
                        }
                        if (!typing && !short && page != Page.History) Meter(state)
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            when (page) {
                                Page.Talk -> Talk(state, actions, typing, { typing = it })
                                Page.Log -> CloudLog(state)
                                Page.History -> History(state.facts, actions.forget)
                            }
                        }
                        if (!typing) {
                            HorizontalDivider()
                            Row(Modifier.fillMaxWidth()) {
                                for (item in Page.entries) {
                                    val tint = if (item == page) Cyan else Muted
                                    Column(
                                        Modifier.weight(1f).clickable(role = Role.Tab) { page = item }
                                            .semantics { selected = item == page }
                                            .heightIn(min = 48.dp).padding(vertical = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        if (!short) Glyph(item.mark, tint, 22.dp)
                                        Text(item.title, color = tint, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(state: ScreenState, newChat: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Image(painterResource(R.drawable.ic_bynapse), null, Modifier.size(56.dp))
        Text("Bynapse", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.6).sp)
        Box(Modifier.size(9.dp).background(if (state.online) Cyan else Color(0xFFFFC888), CircleShape))
        Text(if (state.online) "Online" else "Offline", Modifier.padding(horizontal = 8.dp), color = Ice, fontSize = 15.sp)
        Tool(Mark.Plus, "New chat", state.canAsk, newChat)
    }
}

@Composable
private fun Meter(state: ScreenState) {
    val done = state.lines.count { it.reply != null }
    val local = state.lines.count { it.reply?.usedCloud == false }
    Column(Modifier.padding(horizontal = 22.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("₹%.2f".format(Locale.US, state.spentInr), fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
            Text(" / ₹1.00", color = Muted, fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            Text(if (done == 0) "0 turns on phone" else "$local of $done on phone", color = Ice, fontSize = 15.sp)
        }
        Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(Rule)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(state.spentInr.toFloat().coerceIn(0f, 1f)).background(Cyan))
        }
    }
}

@Composable
private fun ColumnScope.Camera(state: ScreenState, actions: ScreenActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Read text", Modifier.weight(1f).padding(start = 20.dp), style = MaterialTheme.typography.titleLarge)
        Tool(Mark.Close, "Close camera", click = actions.closeCamera)
    }
    DisposableEffect(Unit) { onDispose(actions.releasePreview) }
    AndroidView({ PreviewView(it).also(actions.openPreview) }, Modifier.fillMaxWidth().weight(1f))
    Button(actions.read, Modifier.padding(16.dp).fillMaxWidth().heightIn(min = 58.dp), enabled = !state.reading,
        colors = ButtonDefaults.buttonColors(disabledContainerColor = Panel, disabledContentColor = Ice)) {
        Text(if (state.reading) "Reading…" else "Read this", fontSize = 19.sp)
    }
}