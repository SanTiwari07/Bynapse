package com.bynapse.app

import android.graphics.BitmapFactory
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun MediaView(media: String, video: Boolean, expanded: Boolean, audio: Boolean = false,
              autoPlay: Boolean = false, onComplete: () -> Unit = {}) = key(media, expanded) {
    val context = LocalContext.current
    val result by produceState<Result<ByteArray>?>(null, media, expanded) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { requireNotNull(mediaFile(context, media, !expanded).readBytes()) } }
    }
    val data = result?.getOrNull()
    Box((if (expanded) Modifier.fillMaxWidth() else Modifier.size(76.dp)).clip(RoundedCornerShape(16.dp)),
        contentAlignment = Alignment.Center) {
        when {
            result == null -> CircularProgressIndicator(Modifier.size(24.dp))
            data == null -> Text("Unavailable")
            (video || audio) && expanded -> Player(data, audio, autoPlay, onComplete)
            else -> {
                val image by produceState<android.graphics.Bitmap?>(null, data) {
                    value = withContext(Dispatchers.IO) { BitmapFactory.decodeByteArray(data, 0, data.size) }
                }
                image?.let { Image(it.asImageBitmap(), if (video) "Video" else "Photo",
                    if (expanded) Modifier.fillMaxWidth().heightIn(max = 450.dp) else Modifier.fillMaxSize(),
                    contentScale = if (expanded) ContentScale.Fit else ContentScale.Crop) }
            }
        }
    }
}

internal class ClipData(private val bytes: ByteArray) : MediaDataSource() {
    override fun getSize() = bytes.size.toLong()
    override fun close() = Unit
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (size == 0) return 0
        if (position < 0 || position >= bytes.size) return -1
        val n = minOf(size, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
        return n
    }
}

@Composable
private fun Player(data: ByteArray, audio: Boolean, autoPlay: Boolean, onComplete: () -> Unit) {
    val player = remember { runCatching { MediaPlayer() }.getOrNull() }
    if (player == null) {
        Text("Couldn’t open the player")
        return
    }
    val completed by rememberUpdatedState(onComplete)
    var requested by rememberSaveable { mutableStateOf(autoPlay) }
    var position by rememberSaveable { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var hasDisplay by remember { mutableStateOf(audio) }
    var failed by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(9f / 16) }
    DisposableEffect(player) {
        player.setOnErrorListener { _, _, _ -> playing = false; failed = true; true }
        player.setOnCompletionListener {
            requested = false
            playing = false
            position = 0
            completed()
        }
        player.setOnPreparedListener { engine ->
            runCatching {
                if (engine.videoWidth > 0 && engine.videoHeight > 0)
                    ratio = engine.videoWidth.toFloat() / engine.videoHeight
                if (position > 0 || !requested) engine.seekTo(position.toLong(), MediaPlayer.SEEK_CLOSEST)
                ready = true
            }.onFailure { failed = true }
        }
        runCatching {
            player.setDataSource(ClipData(data))
            player.prepareAsync()
        }.onFailure { failed = true }
        onDispose {
            player.setOnPreparedListener(null)
            player.setOnCompletionListener(null)
            player.setOnErrorListener(null)
            player.release()
        }
    }
    // A short or static screen clip can finish before its SurfaceView is attached.
    // Wait for both the decoder and the display. Audio has no display dependency.
    LaunchedEffect(ready, hasDisplay, requested, failed) {
        if (!ready || failed) return@LaunchedEffect
        runCatching {
            if (requested && hasDisplay && !playing) {
                player.start()
                playing = true
            } else if ((!requested || !hasDisplay) && playing) {
                player.pause()
                position = player.currentPosition
                playing = false
            }
        }.onFailure { playing = false; failed = true }
    }
    LaunchedEffect(playing) {
        while (playing) {
            delay(250)
            if (playing) runCatching { position = player.currentPosition }
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (!audio) AndroidView({ context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) {
                        runCatching { player.setDisplay(holder); hasDisplay = true }.onFailure { failed = true }
                    }
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) {
                        hasDisplay = false
                        runCatching { player.setDisplay(null) }
                    }
                })
            }
        }, Modifier.heightIn(max = 360.dp).aspectRatio(ratio))
        if (failed) Text("Couldn’t play this recording")
        else TextButton(enabled = ready && hasDisplay, onClick = { requested = !requested }) {
            Text(if (playing) "Pause" else "Play recording")
        }
    }
}
