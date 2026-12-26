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
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.lucasrennok.cleaner.MainActivity
import com.lucasrennok.cleaner.data.db.AppDatabase
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object VigiaNotifier {
    const val CHANNEL_ID = "vigia_alerts"
    const val EXTRA_TARGET_ROUTE = "extra_target_route"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Alertas do Vigia", NotificationManager.IMPORTANCE_DEFAULT)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    fun showAlert(context: Context, id: Int, title: String, message: String, targetRoute: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle(title)
            .setContentText(message)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(id, notification)
    }
}

class VigiaWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val dao = AppDatabase.getInstance(applicationContext).cleanerDao()
        val now = System.currentTimeMillis()
        val dedupWindow = now - TimeUnit.HOURS.toMillis(6)
        if (dao.countRecentDuplicateNotifications("VIGIA", "security", dedupWindow) > 0) {
            return@withContext Result.success()
        }
        val title = "Auditoria periódica do Vigia"
        val message = "Verifique permissões e resíduos pendentes."
        val rowId = dao.insertNotification(
            NotificationEntity(0, "VIGIA", title, message, "security", now)
        )
        VigiaNotifier.showAlert(applicationContext, rowId.toInt().coerceAtLeast(1001), title, message, "security")
        Result.success()
    }
}
