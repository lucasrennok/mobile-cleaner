package com.lucasrennok.cleaner

import android.app.Application
import android.content.Context
import com.lucasrennok.cleaner.core.apps.ApkInspector
import com.lucasrennok.cleaner.core.apps.AppCatalog
import com.lucasrennok.cleaner.core.files.Archives
import com.lucasrennok.cleaner.core.files.CleanupRunner
import com.lucasrennok.cleaner.core.files.FileBrowser
import com.lucasrennok.cleaner.core.files.PathGuard
import com.lucasrennok.cleaner.core.files.Shredder
import com.lucasrennok.cleaner.core.files.StorageReport
import com.lucasrennok.cleaner.core.files.StorageScanner
import com.lucasrennok.cleaner.core.files.TrashStore
import com.lucasrennok.cleaner.core.integrity.IntegrityMonitor
import com.lucasrennok.cleaner.core.logs.ErrorLogRepository
import com.lucasrennok.cleaner.core.media.Previews
import com.lucasrennok.cleaner.core.security.Finding
import com.lucasrennok.cleaner.core.settings.SettingsStore
import com.lucasrennok.cleaner.core.vault.DeviceKey
import com.lucasrennok.cleaner.core.vault.KdfCost
import com.lucasrennok.cleaner.core.vault.KeystoreDeviceKey
import com.lucasrennok.cleaner.core.vault.VaultRepository
import com.lucasrennok.cleaner.core.vigia.VigiaWorker
import com.lucasrennok.cleaner.data.db.AppDatabase
import com.lucasrennok.cleaner.data.db.CleanerDao
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Cria cada peça só quando alguém usa, para o app abrir rápido. */
class AppGraph(
    private val context: Context,
    deviceKey: DeviceKey = KeystoreDeviceKey(),
    kdfCost: KdfCost = KdfCost()
) {
    /** Para o que precisa terminar mesmo se a tela fechar, como apagar uma senha da área de transferência. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Avisos curtos mostrados no rodapé da tela. */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Últimas análises, reaproveitadas pelo relatório. Somem ao fechar o app. */
    val lastStorage = MutableStateFlow<StorageReport?>(null)
    /** Caminhos que saíram do lugar. Vazio quando algo foi criado. As listas abertas se atualizam por aqui. */
    val filesChanged = MutableSharedFlow<Set<String>>(extraBufferCapacity = 16)
    val previews by lazy { Previews(context) }

    /** Itens tirados de um zip só para ver. */
    val previewFolder by lazy { File(context.cacheDir, "previa") }
    val lastFindings = MutableStateFlow<List<Finding>?>(null)
    val guard by lazy { PathGuard(sharedVolumes(context)) }
    val trash by lazy { TrashStore(guard) }
    val shredder by lazy { Shredder(guard) }
    val browser by lazy { FileBrowser(guard) }
    val archives by lazy { Archives(guard) }
    val scanner by lazy { StorageScanner(guard) }
    val cleanup by lazy { CleanupRunner(guard, trash, shredder) }
    val apps by lazy { AppCatalog(context) }
    val apks by lazy { ApkInspector(context) }
    val dao: CleanerDao by lazy { AppDatabase.open(context).cleanerDao() }
    val integrity by lazy { IntegrityMonitor(dao) }
    val errors by lazy { ErrorLogRepository(dao, File(context.filesDir, "queda.txt")) }
    val settings by lazy { SettingsStore(context.getSharedPreferences("settings", Context.MODE_PRIVATE)) }
    val vault by lazy {
        VaultRepository(context.filesDir, context.getSharedPreferences("vault", Context.MODE_PRIVATE), deviceKey, cost = kdfCost)
    }

    /** Armazenamento interno e cartão SD: a parte antes de "/Android" da pasta que o app tem em cada um. */
    private fun sharedVolumes(context: Context): List<File> = context.getExternalFilesDirs(null)
        .filterNotNull()
        .map { File(it.path.substringBefore("/Android/")) }
}

open class CleanerApp : Application() {
    open val graph by lazy { AppGraph(this) }
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            graph.errors.saveCrash(error)
            previous?.uncaughtException(thread, error)
        }
        background.launch {
            val settings = graph.settings.current
            graph.errors.importPendingCrash()
            graph.previewFolder.deleteRecursively()
            VigiaWorker.schedule(this@CleanerApp, settings.vigiaEnabled, settings.vigiaHours)
        }
    }
}
