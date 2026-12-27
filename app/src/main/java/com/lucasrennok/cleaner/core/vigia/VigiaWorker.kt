package com.lucasrennok.cleaner.core.vigia

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.lucasrennok.cleaner.CleanerApp
import com.lucasrennok.cleaner.MainActivity
import com.lucasrennok.cleaner.R
import com.lucasrennok.cleaner.core.security.DeviceAudit
import com.lucasrennok.cleaner.core.security.DeviceFactsReader
import com.lucasrennok.cleaner.data.db.CleanerDao
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.io.File
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object VigiaNotifier {
    const val CHANNEL_ID = "vigia_alerts"
    const val EXTRA_TARGET_ROUTE = "extra_target_route"

    fun ensureChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL_ID, "Alertas do Vigia", NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun showAlert(context: Context, id: Int, title: String, message: String, targetRoute: String) {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }
        ensureChannel(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_TARGET_ROUTE, targetRoute)
        }
        val pendingIntent = PendingIntent.getActivity(
            context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(message)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }
}

/** Guarda o alerta e mostra a notificação, sem repetir um igual em poucas horas. */
class AlertPublisher(private val context: Context, private val dao: CleanerDao, private val clock: () -> Long = System::currentTimeMillis) {
    suspend fun publish(alert: VigiaAlert): Boolean {
        val now = clock()
        val since = now - TimeUnit.HOURS.toMillis(REPEAT_HOURS)
        if (dao.countRecentDuplicateNotifications(CATEGORY, alert.route, alert.title, alert.message, since) > 0) return false
        val id = dao.insertNotification(NotificationEntity(0, CATEGORY, alert.title, alert.message, alert.route, now))
        VigiaNotifier.showAlert(context, id.toInt(), alert.title, alert.message, alert.route)
        return true
    }

    private companion object {
        const val CATEGORY = "VIGIA"
        const val REPEAT_HOURS = 6L
    }
}

class VigiaWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val graph = (applicationContext as CleanerApp).graph
        try {
            val apps = graph.apps.load { !isStopped }
            if (isStopped) return@withContext Result.success()
            val findings = DeviceAudit.evaluate(DeviceFactsReader(applicationContext).read(apps, graph.settings.current.trustedApps), LocalDate.now())
            val volume = graph.guard.volumes.firstOrNull()
            val apks = File(volume, "Download").listFiles { file -> file.name.endsWith(".apk", ignoreCase = true) }.orEmpty().mapTo(HashSet()) { it.name }
            val lowSpace = volume != null && VigiaRules.isLowSpace(volume.usableSpace, volume.totalSpace)
            val now = VigiaRules.snapshot(apps, findings, apks, lowSpace)
            val alerts = VigiaRules.alerts(readSnapshot(), now, apps, findings, graph.integrity.check())
            val publisher = AlertPublisher(applicationContext, graph.dao)
            alerts.forEach { publisher.publish(it) }
            saveSnapshot(now)
            Result.success()
        } catch (error: java.io.IOException) {
            graph.errors.record("O Vigia não conseguiu terminar a verificação.", error)
            Result.retry()
        }
    }

    private val preferences get() = applicationContext.getSharedPreferences("vigia", Context.MODE_PRIVATE)

    private fun readSnapshot(): VigiaSnapshot? {
        val saved = preferences
        if (!saved.contains("packages")) return null
        return VigiaSnapshot(
            saved.getStringSet("packages", null).orEmpty(), saved.getStringSet("problems", null).orEmpty(),
            saved.getStringSet("apks", null).orEmpty(), saved.getBoolean("low_space", false)
        )
    }

    private fun saveSnapshot(snapshot: VigiaSnapshot) = preferences.edit {
        putStringSet("packages", snapshot.packages)
        putStringSet("problems", snapshot.problems)
        putStringSet("apks", snapshot.downloadedApks)
        putBoolean("low_space", snapshot.lowSpace)
    }

    companion object {
        private const val NAME = "vigia"

        /** Chamado ao abrir o app e ao mudar as configurações. Não reinicia a contagem se nada mudou. */
        fun schedule(context: Context, enabled: Boolean, hours: Int) {
            val manager = WorkManager.getInstance(context)
            if (!enabled) {
                manager.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<VigiaWorker>(hours.toLong(), TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .build()
            manager.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
