package com.lucasrennok.cleaner.ui

import android.net.Uri
import com.lucasrennok.cleaner.ExportKind
import com.lucasrennok.cleaner.core.files.CleanupPlan
import com.lucasrennok.cleaner.core.files.CleanupResult
import com.lucasrennok.cleaner.core.logs.ErrorLogRetentionStore
import com.lucasrennok.cleaner.data.db.CleanerDao
import com.lucasrennok.cleaner.data.db.ErrorLogEntity
import com.lucasrennok.cleaner.data.db.NotificationEntity
import java.io.IOException
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CleanerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val now = 1_700_000_000_000L

    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test
    fun exportOldLogs_handlesNullStreamAndIoExceptionGracefully() = runTest {
        val errors = mutableListOf(ErrorLogEntity(1, "Antigo", "trace-old", now - TimeUnit.DAYS.toMillis(10)))
        val vm = buildVm(errors, mutableListOf())

        vm.beginOldLogsRetention(7)
        vm.exportOldLogs(Uri.EMPTY, ExportKind.RAW_LOG) { null }
        advanceUntilIdle()
        assertEquals("Não foi possível abrir o destino no SAF.", vm.state.value.statusMessage)
        assertNull(vm.state.value.lastExportedCutoffMillis)

        vm.exportOldLogs(Uri.EMPTY, ExportKind.RAW_LOG) { throw IOException("SAF denied") }
        advanceUntilIdle()
        assertEquals("Falha ao exportar logs via SAF.", vm.state.value.statusMessage)
        assertEquals(1, vm.state.value.errors.size)
    }

    @Test
    fun confirmCleanup_rejectsWrongTokenAndExecutesMatchingToken() = runTest {
        var executed = 0
        val vm = buildVm(mutableListOf(), mutableListOf()) { _, _ ->
            executed++
            CleanupResult(deletedCount = 3, freedBytes = 4096L, failedCount = 1)
        }
        vm.setPendingCleanupPlan(CleanupPlan("tok-ok", listOf("/cache/a"), 4096L))

        vm.confirmCleanup("tok-errado", useShredder = false)
        advanceUntilIdle()
        assertEquals(0, executed)

        vm.confirmCleanup("tok-ok", useShredder = true)
        advanceUntilIdle()
        assertEquals(1, executed)
        assertEquals(1, vm.state.value.lastCleanupResult?.failedCount)
        assertNull(vm.state.value.pendingCleanupPlan)
    }

    @Test
    fun selectRoute_togglesFlagSecureOnlyForVault() {
        val vm = buildVm(mutableListOf(), mutableListOf())
        vm.selectRoute("vault")
        assertTrue(vm.state.value.flagSecureEnabled)
        vm.selectRoute("logs")
        assertFalse(vm.state.value.flagSecureEnabled)
    }

    private fun buildVm(
        errors: MutableList<ErrorLogEntity>,
        notifications: MutableList<NotificationEntity>,
        onExecuteCleanup: suspend (CleanupPlan, Boolean) -> CleanupResult = { _, _ -> CleanupResult(0, 0L, 0) }
    ): CleanerViewModel {
        val store = object : ErrorLogRetentionStore {
            override suspend fun listRecentAll() = errors.toList()
            override suspend fun clearOlderThan(cutoffMillis: Long): Int {
                val before = errors.size
                errors.removeAll { it.createdAt < cutoffMillis }
                return before - errors.size
            }
        }
        return CleanerViewModel(
            dao = proxyDao(errors, notifications),
            errorStore = store,
            notificationReader = object : NotificationReader { override suspend fun listRecent(limit: Int) = notifications.toList() },
            cleanupExecutor = object : CleanupExecutor { override suspend fun execute(plan: CleanupPlan, useShredder: Boolean) = onExecuteCleanup(plan, useShredder) },
            logExporter = object : LogExporter { override fun writeRawLog(items: List<ErrorLogEntity>, output: OutputStream) { output.write(items.joinToString("\n") { it.rawTrace }.toByteArray()) } },
            ioDispatcher = dispatcher,
            clockMillis = { now }
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun proxyDao(errors: MutableList<ErrorLogEntity>, notifications: MutableList<NotificationEntity>): CleanerDao =
        Proxy.newProxyInstance(CleanerDao::class.java.classLoader, arrayOf(CleanerDao::class.java)) { _, method, args ->
            val cutoff = args?.firstOrNull() as? Long ?: 0L
            when (method.name) {
                "selectErrorLogsOlderThan" -> errors.filter { it.createdAt < cutoff }
                "selectNotificationsOlderThan" -> notifications.filter { it.createdAt < cutoff }
                "deleteErrorLogsOlderThan" -> errors.removeAll { it.createdAt < cutoff }.let { 1 }
                "deleteNotificationsOlderThan" -> notifications.removeAll { it.createdAt < cutoff }.let { 1 }
                "toString" -> "ProxyCleanerDao"
                "hashCode" -> System.identityHashCode(errors)
                "equals" -> false
                else -> throw UnsupportedOperationException("Não stubado: ${method.name}")
            }
        } as CleanerDao
}
