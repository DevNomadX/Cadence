package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.db.CadenceDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class CadenceDatabaseMigrationTest {

    private lateinit var context: Context
    private val dbFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        dbFiles.forEach { file ->
            file.delete()
            File("${file.path}-wal").delete()
            File("${file.path}-shm").delete()
        }
        dbFiles.clear()
    }

    private fun newDbFile(name: String): File {
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        file.delete()
        File("${file.path}-wal").delete()
        File("${file.path}-shm").delete()
        dbFiles.add(file)
        return file
    }

    private fun createV1SchemaAndSeed(dbFile: File) {
        val sqlDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        sqlDb.use { db ->
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `tracks` (
                    `id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `artist` TEXT NOT NULL,
                    `album` TEXT NOT NULL,
                    `genre` TEXT NOT NULL,
                    `durationMs` INTEGER NOT NULL,
                    `bpm` INTEGER NOT NULL,
                    `artworkResId` INTEGER,
                    `artworkPath` TEXT,
                    `localUriString` TEXT,
                    `folderName` TEXT NOT NULL,
                    `folderPath` TEXT NOT NULL,
                    `mimeType` TEXT NOT NULL,
                    `bitrateKbps` INTEGER NOT NULL,
                    `sampleRateHz` INTEGER NOT NULL,
                    `fileSizeBytes` INTEGER NOT NULL,
                    `dateAdded` INTEGER NOT NULL,
                    `playCount` INTEGER NOT NULL,
                    `lastPlayedAt` INTEGER NOT NULL,
                    `isFavorite` INTEGER NOT NULL,
                    `synthProfileName` TEXT,
                    `suggestedPaletteId` TEXT NOT NULL,
                    `isUserImported` INTEGER NOT NULL,
                    `dedupeKey` TEXT NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            listOf("title", "artist", "album", "folderPath", "genre", "dedupeKey", "dateAdded", "playCount", "lastPlayedAt")
                .forEach { col ->
                    db.execSQL("CREATE INDEX IF NOT EXISTS `index_tracks_$col` ON `tracks` (`$col`)")
                }

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlists` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlist_tracks` (
                    `playlistId` INTEGER NOT NULL,
                    `trackId` TEXT NOT NULL,
                    `position` INTEGER NOT NULL,
                    `addedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`playlistId`, `position`),
                    FOREIGN KEY(`playlistId`) REFERENCES `playlists`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                    FOREIGN KEY(`trackId`) REFERENCES `tracks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_playlistId` ON `playlist_tracks` (`playlistId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackId` ON `playlist_tracks` (`trackId`)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `queue_items` (
                    `position` INTEGER NOT NULL,
                    `trackId` TEXT NOT NULL,
                    PRIMARY KEY(`position`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_queue_items_trackId` ON `queue_items` (`trackId`)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `saved_folders` (
                    `treeUri` TEXT NOT NULL,
                    `displayName` TEXT NOT NULL,
                    `lastScannedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`treeUri`)
                )
                """.trimIndent()
            )

            // Seed user data from v1
            db.execSQL(
                """
                INSERT INTO tracks (
                    id, title, artist, album, genre, durationMs, bpm, artworkResId, artworkPath,
                    localUriString, folderName, folderPath, mimeType, bitrateKbps, sampleRateHz,
                    fileSizeBytes, dateAdded, playCount, lastPlayedAt, isFavorite, synthProfileName,
                    suggestedPaletteId, isUserImported, dedupeKey
                ) VALUES (
                    't-v1', 'Aurora', 'Nordic', 'Skies', 'Ambient', 210000, 96, NULL, NULL,
                    'file:///music/aurora.flac', 'Music', '/music', 'audio/flac', 900, 44100,
                    12345678, 1700000000, 7, 1700005000, 1, NULL, 'velvet_rose', 1, 'aurora|nordic|105'
                )
                """.trimIndent()
            )
            db.execSQL(
                "INSERT INTO playlists (id, name, createdAt, updatedAt) VALUES (1, 'Favorites Mix', 1700000000, 1700000100)"
            )
            db.execSQL(
                "INSERT INTO playlist_tracks (playlistId, trackId, position, addedAt) VALUES (1, 't-v1', 0, 1700000200)"
            )
            db.execSQL("INSERT INTO queue_items (position, trackId) VALUES (0, 't-v1')")
            db.execSQL(
                "INSERT INTO saved_folders (treeUri, displayName, lastScannedAt) VALUES ('content://tree/music', 'Music', 1700000300)"
            )
            db.version = 1
        }
    }

    private fun runMigrationsDirectly(dbFile: File, vararg migrations: Migration, targetVersion: Int) {
        val currentVersion = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { it.version }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.name)
            .callback(object : SupportSQLiteOpenHelper.Callback(currentVersion) {
                override fun onCreate(db: SupportSQLiteDatabase) = Unit
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(config)
        try {
            val db = helper.writableDatabase
            for (migration in migrations) {
                migration.migrate(db)
            }
            db.version = targetVersion
        } finally {
            helper.close()
        }
    }

    private fun queryColumnNames(db: SQLiteDatabase, table: String): Set<String> {
        val cols = mutableSetOf<String>()
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                cols.add(cursor.getString(nameIdx))
            }
        }
        return cols
    }

    private fun queryTableNames(db: SQLiteDatabase): Set<String> {
        val tables = mutableSetOf<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { cursor ->
            while (cursor.moveToNext()) {
                tables.add(cursor.getString(0))
            }
        }
        return tables
    }

    private fun queryIndexNames(db: SQLiteDatabase, table: String): Set<String> {
        val indices = mutableSetOf<String>()
        db.rawQuery("PRAGMA index_list(`$table`)", null).use { cursor ->
            val nameIdx = cursor.getColumnIndexOrThrow("name")
            while (cursor.moveToNext()) {
                indices.add(cursor.getString(nameIdx))
            }
        }
        return indices
    }

    @Test
    fun `stepwise migrations 1 through 6 add expected schema and preserve all rows`(): Unit = runBlocking {
        val dbFile = newDbFile("cadence_stepwise_1_6.db")
        createV1SchemaAndSeed(dbFile)

        runMigrationsDirectly(dbFile, CadenceDatabase.MIGRATION_1_2, targetVersion = 2)
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val cols = queryColumnNames(db, "tracks")
            assertTrue(cols.containsAll(listOf("codec", "bitDepth")))
        }

        runMigrationsDirectly(dbFile, CadenceDatabase.MIGRATION_2_3, targetVersion = 3)
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val cols = queryColumnNames(db, "tracks")
            assertTrue(cols.containsAll(listOf("completedPlayCount", "skipCount")))
        }

        runMigrationsDirectly(dbFile, CadenceDatabase.MIGRATION_3_4, targetVersion = 4)
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val cols = queryColumnNames(db, "tracks")
            assertTrue(cols.containsAll(listOf("affinityScore", "moodTags", "artworkColorArgb")))
        }

        runMigrationsDirectly(dbFile, CadenceDatabase.MIGRATION_4_5, targetVersion = 5)
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val tables = queryTableNames(db)
            assertTrue(
                tables.containsAll(
                    listOf(
                        "daily_picks_snapshots",
                        "daily_picks_snapshot_items",
                        "session_snapshots",
                        "session_snapshot_items"
                    )
                )
            )
            assertTrue(
                queryIndexNames(db, "daily_picks_snapshot_items").containsAll(
                    listOf(
                        "index_daily_picks_snapshot_items_dateKey",
                        "index_daily_picks_snapshot_items_trackId"
                    )
                )
            )
            assertTrue(
                queryIndexNames(db, "session_snapshot_items").containsAll(
                    listOf(
                        "index_session_snapshot_items_sessionId",
                        "index_session_snapshot_items_trackId"
                    )
                )
            )
        }

        runMigrationsDirectly(dbFile, CadenceDatabase.MIGRATION_5_6, targetVersion = 6)
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            assertTrue(queryColumnNames(db, "tracks").contains("language"))
            assertTrue(queryIndexNames(db, "tracks").contains("index_tracks_language"))
        }

        // Open with Room WITHOUT fallbackToDestructiveMigration so Room validates full schema
        val roomDb = Room.databaseBuilder(context, CadenceDatabase::class.java, dbFile.name)
            .addMigrations(
                CadenceDatabase.MIGRATION_1_2,
                CadenceDatabase.MIGRATION_2_3,
                CadenceDatabase.MIGRATION_3_4,
                CadenceDatabase.MIGRATION_4_5,
                CadenceDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        try {
            val track = roomDb.trackDao().getTrackById("t-v1")
            assertNotNull(track)
            assertEquals("Aurora", track!!.title)
            assertEquals(7, track.playCount)
            assertEquals(true, track.isFavorite)
            assertEquals("", track.codec)
            assertEquals(0, track.bitDepth)
            assertEquals(0, track.completedPlayCount)
            assertEquals(0, track.skipCount)
            assertEquals(0f, track.affinityScore, 0.0001f)
            assertEquals("", track.moodTags)
            assertEquals(0, track.artworkColorArgb)
            assertNull(track.language)

            val playlists = roomDb.playlistDao().observePlaylistsWithCounts().first()
            assertEquals(1, playlists.size)
            assertEquals("Favorites Mix", playlists.first().name)
            assertEquals(listOf("t-v1"), roomDb.playlistDao().getPlaylistTrackIdsOrdered(1L))
            assertEquals(listOf("t-v1"), roomDb.queueDao().getQueueTrackIdsOnce())
            val folders = roomDb.folderDao().getSavedFoldersOnce()
            assertEquals(1, folders.size)
            assertEquals("Music", folders.first().displayName)
        } finally {
            roomDb.close()
        }
    }

    @Test
    fun `room upgrades v1 database directly to v6 without destructive fallback`(): Unit = runBlocking {
        val dbFile = newDbFile("cadence_direct_1_6.db")
        createV1SchemaAndSeed(dbFile)

        val roomDb = Room.databaseBuilder(context, CadenceDatabase::class.java, dbFile.name)
            .addMigrations(
                CadenceDatabase.MIGRATION_1_2,
                CadenceDatabase.MIGRATION_2_3,
                CadenceDatabase.MIGRATION_3_4,
                CadenceDatabase.MIGRATION_4_5,
                CadenceDatabase.MIGRATION_5_6
            )
            .allowMainThreadQueries()
            .build()
        try {
            val track = roomDb.trackDao().getTrackById("t-v1")
            assertNotNull(track)
            assertEquals("Nordic", track!!.artist)
            assertEquals(96, track.bpm)
            assertEquals(listOf("t-v1"), roomDb.queueDao().getQueueTrackIdsOnce())
            assertEquals(1, roomDb.playlistDao().observePlaylistsWithCounts().first().size)
        } finally {
            roomDb.close()
        }
    }

    @Test
    fun `room upgrades v5 database with existing snapshots to v6 preserving data`(): Unit = runBlocking {
        val dbFile = newDbFile("cadence_direct_5_6.db")
        createV1SchemaAndSeed(dbFile)
        runMigrationsDirectly(
            dbFile,
            CadenceDatabase.MIGRATION_1_2,
            CadenceDatabase.MIGRATION_2_3,
            CadenceDatabase.MIGRATION_3_4,
            CadenceDatabase.MIGRATION_4_5,
            targetVersion = 5
        )
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("INSERT INTO daily_picks_snapshots (dateKey, createdAtMs) VALUES ('2026-12-29', 1700009000)")
            db.execSQL("INSERT INTO daily_picks_snapshot_items (dateKey, position, trackId) VALUES ('2026-12-29', 0, 't-v1')")
            db.execSQL("INSERT INTO session_snapshots (sessionId, contextKey, createdAtMs) VALUES ('sess-1', 'evening', 1700009100)")
            db.execSQL("INSERT INTO session_snapshot_items (sessionId, position, trackId) VALUES ('sess-1', 0, 't-v1')")
        }

        val roomDb = Room.databaseBuilder(context, CadenceDatabase::class.java, dbFile.name)
            .addMigrations(CadenceDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()
        try {
            val track = roomDb.trackDao().getTrackById("t-v1")
            assertNotNull(track)
            assertNull(track!!.language)
            val dailyItems = roomDb.recommendationSnapshotDao().getRawDailyPicksTrackIds("2026-12-29")
            assertEquals(listOf("t-v1"), dailyItems)
            val sessionItems = roomDb.recommendationSnapshotDao().getRawSessionTrackIds("sess-1")
            assertEquals(listOf("t-v1"), sessionItems)
        } finally {
            roomDb.close()
        }
    }
}
