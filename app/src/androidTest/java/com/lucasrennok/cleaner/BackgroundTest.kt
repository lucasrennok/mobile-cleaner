package com.lucasrennok.cleaner

import android.app.NotificationManager
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import com.lucasrennok.cleaner.core.integrity.IntegrityStatus
import com.lucasrennok.cleaner.core.vigia.AlertPublisher
import com.lucasrennok.cleaner.core.vigia.VigiaAlert
import com.lucasrennok.cleaner.core.vigia.VigiaWorker
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackgroundTest {
    private val app: CleanerApp = ApplicationProvider.getApplicationContext()
    private val dao get() = app.graph.dao

    @Before fun clean() = runBlocking {
        dao.deleteErrorLogsOlderThan(Long.MAX_VALUE)
        dao.deleteNotificationsOlderThan(Long.MAX_VALUE)
        dao.selectIntegrityFiles().forEach { dao.deleteIntegrityFile(it.path) }
        app.getSharedPreferences("vigia", Context.MODE_PRIVATE).edit(commit = true) { clear() }
        app.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @Test fun alertaIgualNaoSeRepeteEmSeisHoras() = runBlocking {
        var now = 1_800_000_000_000L
        val publisher = AlertPublisher(app, dao) { now }
        val first = VigiaAlert("Sem bloqueio", "Crie um PIN", "security")
        assertTrue(publisher.publish(first))
        assertFalse(publisher.publish(first))
        assertTrue(publisher.publish(first.copy(title = "Depuração ligada")))
        now += TimeUnit.HOURS.toMillis(7)
        assertTrue(publisher.publish(first))
        assertEquals(3, dao.selectRecentNotifications().size)
    }

    @Test fun aSegundaVerificacaoAvisaDoQueMudou() = runBlocking {
        val watched = File(app.filesDir, "contrato.pdf").apply { writeText("original") }
        app.graph.integrity.watch(watched)
        assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<VigiaWorker>(app).build().doWork())
        assertTrue(dao.selectRecentNotifications().isEmpty())
        watched.writeText("alterado")
        assertEquals(ListenableWorker.Result.success(), TestListenableWorkerBuilder<VigiaWorker>(app).build().doWork())
        assertEquals("integrity", dao.selectRecentNotifications().single().targetRoute)
        assertEquals(IntegrityStatus.CHANGED.name, app.graph.integrity.list().single().status)
        // Continua mudado, mas já foi avisado.
        assertTrue(app.graph.integrity.check().isEmpty())
        watched.delete()
        assertEquals(IntegrityStatus.MISSING.name, app.graph.integrity.check().single().status)
    }

    @Test fun oErroQueDerrubaOAppApareceNaProximaAbertura() = runBlocking {
        app.graph.errors.saveCrash(IllegalStateException("quebrou"))
        app.graph.errors.importPendingCrash()
        app.graph.errors.importPendingCrash()
        assertTrue(dao.selectRecentErrorLogs().single().rawTrace.contains("quebrou"))
        assertFalse(File(app.filesDir, "queda.txt").exists())
    }
}
