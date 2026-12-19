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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MediaView(media: String, video: Boolean, expanded: Boolean, audio: Boolean = false,
              autoPlay: Boolean = false, onComplete: () -> Unit = {}) {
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
            (video || audio) && expanded -> key(media) { Player(data, audio, autoPlay, onComplete) }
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

private class ClipData(private val bytes: ByteArray) : MediaDataSource() {
    override fun getSize() = bytes.size.toLong()
    override fun close() = Unit
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position < 0 || position >= bytes.size) return -1
        val n = minOf(size, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + n)
        return n
    }
}

@Composable
private fun Player(data: ByteArray, audio: Boolean, autoPlay: Boolean, onComplete: () -> Unit) {
    val player = remember { MediaPlayer() }
    var playing by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var ratio by remember { mutableFloatStateOf(9f / 16) }
    DisposableEffect(player) {
        player.setOnErrorListener { _, _, _ -> failed = true; true }
        player.setOnCompletionListener { playing = false; onComplete() }
        player.setOnPreparedListener {
            if (it.videoHeight > 0) ratio = it.videoWidth.toFloat() / it.videoHeight
            ready = true
            if (autoPlay) {
                it.start()
                playing = true
            } else it.seekTo(0)
        }
        runCatching {
            player.setDataSource(ClipData(data))
            player.prepareAsync()
        }.onFailure { failed = true }
        onDispose { player.release() }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        if (!audio) AndroidView({ context ->
            SurfaceView(context).apply {
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: SurfaceHolder) { runCatching { player.setDisplay(holder) } }
                    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                    override fun surfaceDestroyed(holder: SurfaceHolder) { runCatching { player.setDisplay(null) } }
                })
            }
        }, Modifier.heightIn(max = 360.dp).aspectRatio(ratio))
        if (failed) Text("Couldn’t play this recording")
        else TextButton(enabled = ready, onClick = {
            if (playing) player.pause() else player.start()
            playing = !playing
        }) { Text(if (playing) "Pause" else "Play recording") }
    }
}
