package com.torve.platform

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import com.torve.db.TorveDatabase
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSLog
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import platform.Foundation.NSUUID
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.OsFamily
import kotlin.native.Platform

private const val DATABASE_NAME = "torve.db"
private const val TV_DATABASE_MIGRATION_KEY = "Torve.TVDatabaseCachesInitialized"

@OptIn(ExperimentalNativeApi::class, ExperimentalForeignApi::class)
actual class DatabaseDriverFactory {
    actual fun createDriver(): SqlDriver {
        if (Platform.osFamily != OsFamily.TVOS) {
            return NativeSqliteDriver(TorveDatabase.Schema, DATABASE_NAME)
        }
        // Physical Apple TVs restrict writes outside Caches. SQLiter defaults to Application Support.
        val basePath = tvDatabaseDirectory()
        return NativeSqliteDriver(TorveDatabase.Schema, DATABASE_NAME, onConfiguration = { configuration ->
            configuration.copy(extendedConfig = configuration.extendedConfig.copy(basePath = basePath))
        })
    }

    private fun tvDatabaseDirectory(): String {
        val files = NSFileManager.defaultManager
        val caches = checkNotNull(files.URLForDirectory(NSCachesDirectory, NSUserDomainMask, null, true, null)?.path)
        val databaseDirectory = "$caches/TorveDatabase"
        val defaults = NSUserDefaults.standardUserDefaults
        val initializeCache = !defaults.boolForKey(TV_DATABASE_MIGRATION_KEY)
        if (initializeCache) {
            // Preserve a database from an earlier tvOS build if the legacy directory is readable.
            val support = files.URLForDirectory(NSApplicationSupportDirectory, NSUserDomainMask, null, false, null)?.path
            val legacy = support?.let { "$it/databases" }
            if (legacy != null && !files.fileExistsAtPath(databaseDirectory) && files.fileExistsAtPath("$legacy/$DATABASE_NAME")) {
                val staging = "$databaseDirectory-${NSUUID().UUIDString}"
                try {
                    if (!files.copyItemAtPath(legacy, staging, null) ||
                        !files.moveItemAtPath(staging, databaseDirectory, null)
                    ) {
                        NSLog("Torve could not migrate its previous tvOS database.")
                    }
                } finally {
                    files.removeItemAtPath(staging, null)
                }
            }
        }
        check(files.createDirectoryAtPath(databaseDirectory, true, null, null)) {
            "Could not create the Torve tvOS database directory"
        }
        // Cache eviction must never restore an older copy of account or preference data.
        if (initializeCache) defaults.setBool(true, TV_DATABASE_MIGRATION_KEY)
        return databaseDirectory
    }
}
