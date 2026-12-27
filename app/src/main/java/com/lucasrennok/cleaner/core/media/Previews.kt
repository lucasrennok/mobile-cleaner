package com.lucasrennok.cleaner.core.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import com.lucasrennok.cleaner.core.files.FileKind
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Miniaturas feitas na hora, já no tamanho pequeno. Ficam só na memória e somem com o app. */
class Previews(private val context: Context) {
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 12).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /** Arquivos que não têm miniatura, para não tentar de novo a cada rolagem. */
    private val without = LruCache<String, Boolean>(2000)

    /** Vídeos grandes são pesados de abrir: poucos por vez deixam a rolagem leve. */
    private val turns = Semaphore(3)

    fun cached(path: String, modifiedAt: Long): Bitmap? = cache.get("$path:$modifiedAt")

    suspend fun load(path: String, modifiedAt: Long): Bitmap? {
        val key = "$path:$modifiedAt"
        cache.get(key)?.let { return it }
        if (without.get(key) != null) return null
        return turns.withPermit {
            withContext(Dispatchers.IO) {
                val bitmap = create(File(path))
                if (bitmap == null) without.put(key, true) else cache.put(key, bitmap)
                bitmap
            }
        }
    }

    private fun create(file: File): Bitmap? = try {
        when (FileKind.of(file.name)) {
            FileKind.IMAGE -> decodeImage(ImageDecoder.createSource(file), SIZE)
            FileKind.VIDEO -> withRetriever(file) { it.getScaledFrameAtTime(-1, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, SIZE, SIZE) }
            FileKind.AUDIO -> withRetriever(file) { audio -> audio.embeddedPicture?.let { decodeImage(ImageDecoder.createSource(ByteBuffer.wrap(it)), SIZE) } }
            FileKind.APK -> apkIcon(file)
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // O MediaMetadataRetriever usa RuntimeException para "não consegui ler". Sem miniatura, aparece o ícone.
        null
    }

    private fun <T> withRetriever(file: File, block: (MediaMetadataRetriever) -> T?): T? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            block(retriever)
        } finally {
            retriever.release()
        }
    }

    private fun apkIcon(file: File): Bitmap? {
        val packages = context.packageManager
        val app = packages.getPackageArchiveInfo(file.path, 0)?.applicationInfo ?: return null
        app.sourceDir = file.path
        app.publicSourceDir = file.path
        return app.loadIcon(packages).toBitmap(SIZE, SIZE)
    }

    companion object {
        private const val SIZE = 160

        /** Lê a imagem já reduzida: uma foto de 100 MP não chega inteira à memória. A rotação do EXIF é aplicada. */
        fun decodeImage(source: ImageDecoder.Source, maxSide: Int): Bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            limit(decoder, info, maxSide)
        }

        fun limit(decoder: ImageDecoder, info: ImageDecoder.ImageInfo, maxSide: Int) {
            val largest = max(info.size.width, info.size.height)
            if (largest > maxSide) {
                val scale = maxSide.toFloat() / largest
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
        }
    }
}
