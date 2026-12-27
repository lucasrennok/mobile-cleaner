package com.lucasrennok.cleaner.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PersistableBundle
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.ui.components.EmptyState
import com.lucasrennok.cleaner.ui.components.PrimaryButton
import java.io.File

object StorageAccess {
    fun isGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

/** Mostra o conteúdo só quando o app pode ver os arquivos. Confere de novo ao voltar das configurações. */
@Composable
fun NeedsStorage(content: @Composable () -> Unit) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(StorageAccess.isGranted(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = StorageAccess.isGranted(context) }
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted = StorageAccess.isGranted(context) }
    if (granted) {
        content()
    } else {
        EmptyState(R.drawable.ic_folder, "Falta o acesso aos arquivos", "O app precisa ver suas pastas para explorar e limpar. Nada sai do celular e nada é apagado sem você confirmar.") {
            PrimaryButton("Permitir acesso") {
                if (Build.VERSION.SDK_INT >= 30) {
                    context.openSettings(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, forThisApp = true)
                } else {
                    legacy.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
                }
            }
        }
    }
}

/** Alguns fabricantes tiram telas do Android. Nesse caso, abre as Configurações normais. */
fun Context.openSettings(action: String, forThisApp: Boolean = false) {
    val intent = Intent(action)
    if (forThisApp) intent.data = "package:$packageName".toUri()
    if (!tryStart(intent)) tryStart(Intent(Settings.ACTION_SETTINGS))
}

fun Context.tryStart(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: ActivityNotFoundException) {
    false
} catch (_: SecurityException) {
    false
}

private fun Context.uriOf(file: File): Uri? = try {
    FileProvider.getUriForFile(this, "$packageName.files", file)
} catch (_: IllegalArgumentException) {
    null
}

fun mimeOf(file: File) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"

fun Context.openFile(file: File): Boolean {
    val uri = uriOf(file) ?: return false
    return tryStart(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

/** Sempre pergunta em qual app, mesmo que já exista um padrão. */
fun Context.openWith(file: File): Boolean {
    val uri = uriOf(file) ?: return false
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeOf(file)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return tryStart(Intent.createChooser(intent, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

fun Context.shareFiles(files: List<File>): Boolean {
    val uris = files.mapNotNull { uriOf(it) }
    if (uris.isEmpty()) return false
    val clip = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).setType(mimeOf(files.first())).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }
    intent.clipData = clip
    return tryStart(Intent.createChooser(intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))
}

fun Context.copyText(label: String, text: String, sensitive: Boolean = false) {
    val clip = ClipData.newPlainText(label, text)
    if (sensitive) {
        // O Android 13+ esconde a prévia; os teclados respeitam a mesma marca nas versões anteriores.
        clip.description.extras = PersistableBundle().apply { putBoolean(EXTRA_IS_SENSITIVE, true) }
    }
    getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

private val EXTRA_IS_SENSITIVE = if (Build.VERSION.SDK_INT >= 33) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE"

tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
