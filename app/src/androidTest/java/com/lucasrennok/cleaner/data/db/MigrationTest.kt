package com.lucasrennok.cleaner.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val dbName = "migration-test.db"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun migrate1To2_preservesDataAndCreatesExpectedIndexes() {
        helper.createDatabase(dbName, 1).apply {
            execSQL("INSERT INTO error_logs (ptMessage, rawTrace, createdAt) VALUES ('Falha teste', 'RuntimeException', 1700000000000)")
            execSQL("INSERT INTO notifications (category, title, message, targetRoute, createdAt) VALUES ('VIGIA', 'Alerta teste', 'Corrigir permissao', 'security', 1700000000000)")
            close()
        }
        val db = helper.runMigrationsAndValidate(dbName, 2, true, AppDatabase.MIGRATION_1_2)
        db.query("SELECT COUNT(*) FROM error_logs").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM notifications").use { c -> assertTrue(c.moveToFirst()); assertEquals(1, c.getInt(0)) }
        assertTrue(listIndexes(db, "error_logs").contains("index_error_logs_createdAt"))
        assertTrue(listIndexes(db, "notifications").contains("index_notifications_createdAt"))
        assertTrue(listIndexes(db, "notifications").contains("index_notifications_category_targetRoute_createdAt"))
        db.close()
    }

    private fun listIndexes(db: SupportSQLiteDatabase, table: String): Set<String> =
        buildSet {
            db.query("PRAGMA index_list(`$table`)").use { c ->
                val idx = c.getColumnIndexOrThrow("name")
                while (c.moveToNext()) add(c.getString(idx))
            }
        }
}
