package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import me.rerere.rikkahub.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_36_37_Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun keepsLocalBridgeAndMountSettings() {
        val name = "migration-36-37-local"
        helper.createDatabase(name, 36).use { db ->
            db.execSQL(
                "INSERT INTO workspaces (id, name, root, shell_status, created_at, updated_at, mount_sdcard, android_bridge) " +
                    "VALUES ('local', 'Local', 'local', 'READY', 1, 2, 1, 1)"
            )
        }
        helper.runMigrationsAndValidate(name, 37, true, Migration_36_37).use { db ->
            db.query("SELECT mount_sdcard, android_bridge, sandbox_config, sandbox_id FROM workspaces WHERE id = 'local'").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
                assertEquals(1, it.getInt(1))
                assertTrue(it.isNull(2))
                assertTrue(it.isNull(3))
            }
        }
    }

    @Test
    fun keepsUpstreamSandboxAndDefaultsLocalPermissionsToOff() {
        val name = "migration-36-37-sandbox"
        // 从共同的 v35 重建上游 v36，避免依赖本地的 36.json。
        helper.createDatabase(name, 35).use { db ->
            db.execSQL("ALTER TABLE workspaces ADD COLUMN sandbox_config TEXT")
            db.execSQL("ALTER TABLE workspaces ADD COLUMN sandbox_id TEXT")
            db.version = 36
            db.execSQL(
                "INSERT INTO workspaces (id, name, root, shell_status, created_at, updated_at, type, sandbox_config, sandbox_id) " +
                    "VALUES ('cloud', 'Cloud', 'cloud', 'READY', 1, 2, 'SANDBOX', '{}', 'existing')"
            )
        }
        helper.runMigrationsAndValidate(name, 37, true, Migration_36_37).use { db ->
            db.query("SELECT mount_sdcard, android_bridge, sandbox_config, sandbox_id FROM workspaces WHERE id = 'cloud'").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
                assertEquals(0, it.getInt(1))
                assertEquals("{}", it.getString(2))
                assertEquals("existing", it.getString(3))
            }
        }
    }
}
