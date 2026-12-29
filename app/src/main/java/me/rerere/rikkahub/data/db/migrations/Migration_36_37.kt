package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

// 本地 v36 增加了共享存储和 Android 桥接，上游 v36 增加了云沙箱。按实际列补齐，保留已有配置。
val Migration_36_37 = object : Migration(36, 37) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val columns = db.query("PRAGMA table_info(`workspaces`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(nameIndex))
            }
        }
        if ("mount_sdcard" !in columns) {
            db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `mount_sdcard` INTEGER NOT NULL DEFAULT 0")
        }
        if ("android_bridge" !in columns) {
            db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `android_bridge` INTEGER NOT NULL DEFAULT 0")
        }
        if ("sandbox_config" !in columns) {
            db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `sandbox_config` TEXT")
        }
        if ("sandbox_id" !in columns) {
            db.execSQL("ALTER TABLE `workspaces` ADD COLUMN `sandbox_id` TEXT")
        }
    }
}
