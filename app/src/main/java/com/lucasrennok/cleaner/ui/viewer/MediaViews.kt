package com.lucasrennok.cleaner.ui.viewer

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.ViewGroup
import android.widget.ImageView as AndroidImageView
import androidx.annotation.OptIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.lucasrennok.cleaner.CleanerApp
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.media.Previews
import com.lucasrennok.cleaner.ui.components.AppIcon
import com.lucasrennok.cleaner.ui.components.Working
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MAX_IMAGE_SIDE = 3000

/** Imagem com zoom de pinça e toque duplo. GIF e WebP animados também se movem. */
@Composable
fun ImageView(file: File, onFail: () -> Unit) {
    val fail by rememberUpdatedState(onFail)
    val image by produceState<Drawable?>(null, file) {
        val decoded = withContext(Dispatchers.IO) {
            try {
                ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    Previews.limit(decoder, info, MAX_IMAGE_SIDE)
                }
            } catch (_: IOException) {
                null
            }
        }
        if (decoded == null) fail() else value = decoded
    }
    when (val shown = image) {
        null -> Column(Modifier.padding(16.dp)) { Working("Abrindo a imagem") }
        is BitmapDrawable -> ZoomableImage(shown.bitmap)
        else -> AndroidView(
            factory = { context -> AndroidImageView(context).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) } },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                view.setImageDrawable(shown)
                (shown as? Animatable)?.start()
            }
        )
    }
}

@Composable
private fun ZoomableImage(bitmap: Bitmap) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        fun move(to: Offset, zoom: Float) {
            scale = zoom
            // A imagem não pode ser arrastada para fora da tela.
            val limitX = width * (zoom - 1) / 2
            val limitY = height * (zoom - 1) / 2
            offset = Offset(to.x.coerceIn(-limitX, limitX), to.y.coerceIn(-limitY, limitY))
        }
        Image(
            bitmap.asImageBitmap(), "Imagem aberta", contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
                .pointerInput(bitmap, width, height) { detectTapGestures(onDoubleTap = { if (scale > 1f) move(Offset.Zero, 1f) else move((Offset(width / 2, height / 2) - it) * 2f, 3f) }) }
                .pointerInput(bitmap, width, height) {
                    detectTransformGestures { center, pan, zoom, _ ->
                        val next = (scale * zoom).coerceIn(1f, 8f)
                        val fromCenter = center - Offset(width / 2, height / 2)
                        move((offset - fromCenter) * (next / scale) + fromCenter + pan, next)
                    }
                }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y }
        )
    }
}

/** Player de vídeo e de áudio. Pausa ao sair do app e devolve o som para quem estava tocando antes. */
@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerView(file: File, hasVideo: Boolean, onFail: () -> Unit) {
    val context = LocalContext.current
    val fail by rememberUpdatedState(onFail)
    var position by rememberSaveable { mutableLongStateOf(0L) }
    val player = remember(file) {
        ExoPlayer.Builder(context.applicationContext).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(if (hasVideo) C.AUDIO_CONTENT_TYPE_MOVIE else C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setHandleAudioBecomingNoisy(true)
            setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
            seekTo(position)
            playWhenReady = true
            prepare()
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = fail()
        }
        player.addListener(listener)
        onDispose {
            position = player.currentPosition
            player.release()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { player.pause() }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = {
                PlayerView(it).apply {
                    this.player = player
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    // No áudio não há imagem para cobrir, então os controles ficam sempre à vista.
                    if (!hasVideo) {
                        controllerShowTimeoutMs = 0
                        controllerHideOnTouch = false
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
            onRelease = { it.player = null }
        )
        if (!hasVideo) AppIcon(R.drawable.ic_audio, modifier = Modifier.padding(bottom = 180.dp).size(64.dp), tint = Color.White)
    }
}

private class PdfDocument(file: File) {
    private val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = try {
        PdfRenderer(descriptor)
    } catch (error: Exception) {
        descriptor.close()
        throw error
    }
    private val mutex = Mutex()
    private var closed = false
    val pages: Int = renderer.pageCount

    /** O PdfRenderer só aceita uma página aberta por vez. */
    suspend fun page(index: Int, width: Int): Bitmap? = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (closed) return@withLock null
            renderer.openPage(index).use { page ->
                val height = (width.toLong() * page.height / page.width.coerceAtLeast(1)).toInt().coerceIn(1, width * 4)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(android.graphics.Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    /** Espera a página que estiver sendo desenhada. */
    suspend fun close() = mutex.withLock {
        closed = true
        renderer.close()
        descriptor.close()
    }
}

@Composable
fun PdfView(file: File, onFail: () -> Unit) {
    val fail by rememberUpdatedState(onFail)
    val scope = (LocalContext.current.applicationContext as CleanerApp).graph.scope
    var document by remember { mutableStateOf<PdfDocument?>(null) }
    LaunchedEffect(file) {
        val opened = withContext(Dispatchers.IO) {
            try {
                PdfDocument(file)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null // PDF com senha.
            }
        }
        if (opened == null) fail() else document = opened
    }
    DisposableEffect(document) {
        val opened = document
        onDispose { if (opened != null) scope.launch { opened.close() } }
    }
    val opened = document
    if (opened == null) {
        Column(Modifier.padding(16.dp)) { Working("Abrindo o PDF") }
    } else {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val width = constraints.maxWidth.coerceIn(1, 1600)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(opened.pages) { index ->
                    val page by produceState<Bitmap?>(null, opened, index) { value = opened.page(index, width) }
                    val shown = page
                    if (shown == null) Surface(Modifier.fillMaxWidth().aspectRatio(0.7f), color = MaterialTheme.colorScheme.surfaceContainer) {}
                    else Image(shown.asImageBitmap(), "Página ${index + 1} de ${opened.pages}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                }
            }
        }
    }
}
