package com.lucasrennok.cleaner.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4

/** O helper compara cada versão com o schema em app/schemas. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val name = "migracao.db"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java, emptyList(), FrameworkSQLiteOpenHelperFactory())

    @Test fun daVersao1AteAAtualSemPerderDados() {
        helper.createDatabase(name, 1).use { db ->
            db.execSQL("INSERT INTO error_logs (ptMessage, rawTrace, createdAt) VALUES ('Falha', 'trace', 1700000000000)")
            db.execSQL("INSERT INTO notifications (category, title, message, targetRoute, createdAt) VALUES ('VIGIA', 't', 'm', 'security', 1700000000000)")
        }
        helper.runMigrationsAndValidate(name, 2, true, AppDatabase.MIGRATION_1_2).use { db ->
            assertEquals(1, count(db, "error_logs"))
            assertTrue("index_notifications_category_targetRoute_createdAt" in indexes(db, "notifications"))
        }
        helper.runMigrationsAndValidate(name, 3, true, AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3).use { db ->
            assertEquals(1, count(db, "error_logs"))
            assertEquals(1, count(db, "notifications"))
            assertEquals(0, count(db, "integrity_files"))
        }
    }

    private fun count(db: SupportSQLiteDatabase, table: String): Int = db.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); it.getInt(0) }

    private fun indexes(db: SupportSQLiteDatabase, table: String): Set<String> = buildSet {
        db.query("PRAGMA index_list(`$table`)").use { while (it.moveToNext()) add(it.getString(it.getColumnIndexOrThrow("name"))) }
    }
}
