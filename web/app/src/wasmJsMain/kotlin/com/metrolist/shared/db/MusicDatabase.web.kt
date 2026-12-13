package com.metrolist.shared.db

import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.web.WebWorkerSQLiteDriver
import org.w3c.dom.Worker

// Webpack bundles the worker and sqlite3.wasm from this module URL.
private fun createSqliteWorker(): Worker =
    js("""new Worker(new URL("metrolist-sqlite-worker/worker.js", import.meta.url), { type: "module" })""")

actual fun getDatabaseBuilder(context: Any?): RoomDatabase.Builder<MusicDatabase> =
    Room
        .databaseBuilder<MusicDatabase>(name = context as? String ?: "metrolist.db")
        .setDriver(WebWorkerSQLiteDriver(createSqliteWorker()))
        .addCallback(LegacyUserLyricsRecovery)
        .addCallback(SongPlayTimeRecovery)
        .addMigrations(*DATABASE_MIGRATIONS)

// YouTube history dates are only read during history import, which needs the JVM or Foundation date parsers.
internal actual fun parseYouTubeHistoryDate(
    text: String,
    now: Long,
    language: String,
): RemoteHistoryDate? = null
