package com.lucasrennok.cleaner.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.lucasrennok.cleaner.CleanerApp
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.files.FileKind

private val WITH_PREVIEW = setOf(FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO, FileKind.APK)

/** Miniatura do arquivo. Enquanto carrega, ou quando não dá para gerar, mostra o ícone do tipo. */
@Composable
fun FileThumb(path: String, modifiedAt: Long, size: Dp = 44.dp) {
    val previews = (LocalContext.current.applicationContext as CleanerApp).graph.previews
    val kind = FileKind.of(path.substringAfterLast('/'))
    val bitmap by produceState(previews.cached(path, modifiedAt), path, modifiedAt) {
        if (value == null && kind in WITH_PREVIEW) value = previews.load(path, modifiedAt)
    }
    val shown: Bitmap? = bitmap
    Box(
        Modifier.size(size).clip(RoundedCornerShape(8.dp)).background(if (shown == null) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        if (shown == null) {
            AppIcon(iconOf(kind), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Image(shown.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = if (kind == FileKind.APK) ContentScale.Fit else ContentScale.Crop)
            if (kind == FileKind.VIDEO) {
                AppIcon(R.drawable.ic_play, modifier = Modifier.size(22.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(2.dp), tint = Color.White)
            }
        }
    }
}
