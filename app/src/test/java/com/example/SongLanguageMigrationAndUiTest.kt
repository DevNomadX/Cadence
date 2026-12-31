package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.LibraryCategory
import com.example.data.PreferencesRepository
import com.example.data.Track
import com.example.data.db.CadenceDatabase
import com.example.data.db.TrackEntity
import com.example.data.language.SongLanguageDetector
import com.example.data.library.ArtworkCacheManager
import com.example.data.library.AudioMetadataEnricher
import com.example.data.library.LibraryRepository
import com.example.data.toStableList
import com.example.ui.player.LibraryDrillDown
import com.example.ui.player.LibraryUiState
import com.example.ui.screens.LibraryScreen
import com.example.ui.theme.AppearanceMode
import com.example.ui.theme.CadenceTheme
import com.example.ui.theme.ExpressiveArtworkShape
import com.example.ui.theme.ExpressivePalette
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h800dp-xhdpi")
class SongLanguageMigrationAndUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `Room MIGRATION_5_6 preserves existing tracks playlists favorites and enables language queries`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "cadence_migration_5_6_test_${System.nanoTime()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // 1. Create a genuine v5 SQLite database matching Cadence v1.0.0 schema (no language column)
        val legacyDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            legacyDb.execSQL(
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
                    `codec` TEXT NOT NULL,
                    `bitrateKbps` INTEGER NOT NULL,
                    `sampleRateHz` INTEGER NOT NULL,
                    `bitDepth` INTEGER NOT NULL,
                    `fileSizeBytes` INTEGER NOT NULL,
                    `dateAdded` INTEGER NOT NULL,
                    `playCount` INTEGER NOT NULL,
                    `completedPlayCount` INTEGER NOT NULL,
                    `skipCount` INTEGER NOT NULL,
                    `lastPlayedAt` INTEGER NOT NULL,
                    `isFavorite` INTEGER NOT NULL,
                    `synthProfileName` TEXT,
                    `suggestedPaletteId` TEXT NOT NULL,
                    `isUserImported` INTEGER NOT NULL,
                    `dedupeKey` TEXT NOT NULL,
                    `affinityScore` REAL NOT NULL,
                    `moodTags` TEXT NOT NULL,
                    `artworkColorArgb` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            listOf(
                "CREATE INDEX IF NOT EXISTS `index_tracks_title` ON `tracks` (`title`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_artist` ON `tracks` (`artist`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_album` ON `tracks` (`album`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_folderPath` ON `tracks` (`folderPath`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_genre` ON `tracks` (`genre`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_dedupeKey` ON `tracks` (`dedupeKey`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_dateAdded` ON `tracks` (`dateAdded`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_playCount` ON `tracks` (`playCount`)",
                "CREATE INDEX IF NOT EXISTS `index_tracks_lastPlayedAt` ON `tracks` (`lastPlayedAt`)"
            ).forEach { legacyDb.execSQL(it) }

            legacyDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `playlists` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `name` TEXT NOT NULL,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            legacyDb.execSQL(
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
            legacyDb.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_playlistId` ON `playlist_tracks` (`playlistId`)")
            legacyDb.execSQL("CREATE INDEX IF NOT EXISTS `index_playlist_tracks_trackId` ON `playlist_tracks` (`trackId`)")

            legacyDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `queue_items` (
                    `position` INTEGER NOT NULL,
                    `trackId` TEXT NOT NULL,
                    PRIMARY KEY(`position`)
                )
                """.trimIndent()
            )
            legacyDb.execSQL("CREATE INDEX IF NOT EXISTS `index_queue_items_trackId` ON `queue_items` (`trackId`)")

            legacyDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `saved_folders` (
                    `treeUri` TEXT NOT NULL,
                    `displayName` TEXT NOT NULL,
                    `lastScannedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`treeUri`)
                )
                """.trimIndent()
            )
            legacyDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `daily_picks_snapshots` (
                    `dateKey` TEXT NOT NULL,
                    `createdAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`dateKey`)
                )
                """.trimIndent()
            )
            legacyDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `daily_picks_snapshot_items` (
                    `dateKey` TEXT NOT NULL,
                    `position` INTEGER NOT NULL,
                    `trackId` TEXT NOT NULL,
                    PRIMARY KEY(`dateKey`, `position`),
                    FOREIGN KEY(`dateKey`) REFERENCES `daily_picks_snapshots`(`dateKey`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            legacyDb.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_picks_snapshot_items_dateKey` ON `daily_picks_snapshot_items` (`dateKey`)")
            legacyDb.execSQL("CREATE INDEX IF NOT EXISTS `index_daily_picks_snapshot_items_trackId` ON `daily_picks_snapshot_items` (`trackId`)")

            legacyDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `session_snapshots` (
                    `sessionId` TEXT NOT NULL,
                    `contextKey` TEXT NOT NULL,
                    `createdAtMs` INTEGER NOT NULL,
                    PRIMARY KEY(`sessionId`)
                )
                """.trimIndent()
            )
            legacyDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `session_snapshot_items` (
                    `sessionId` TEXT NOT NULL,
                    `position` INTEGER NOT NULL,
                    `trackId` TEXT NOT NULL,
                    PRIMARY KEY(`sessionId`, `position`),
                    FOREIGN KEY(`sessionId`) REFERENCES `session_snapshots`(`sessionId`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            legacyDb.execSQL("CREATE INDEX IF NOT EXISTS `index_session_snapshot_items_sessionId` ON `session_snapshot_items` (`sessionId`)")
            legacyDb.execSQL("CREATE INDEX IF NOT EXISTS `index_session_snapshot_items_trackId` ON `session_snapshot_items` (`trackId`)")

            // Seed legacy v5 user data: tracks, favorite flag, playCount, and a user playlist
            legacyDb.execSQL(
                """
                INSERT INTO tracks VALUES (
                    'legacy_ar', 'يا حبيبي', 'عمرو دياب', 'ليالي', 'Pop',
                    240000, 102, NULL, '/art/ar.jpg', NULL, 'Music', '/Music', 'audio/flac', 'FLAC',
                    1411, 44100, 16, 25000000, 1750000000000, 14, 12, 0, 1759000000000, 1,
                    NULL, 'default', 1, 'ar|amr|120', 0.85, 'soulful', 0
                )
                """.trimIndent()
            )
            legacyDb.execSQL(
                """
                INSERT INTO tracks VALUES (
                    'legacy_en', 'Never Without You Tonight', 'The Midnight', 'Nocturnal', 'Synthwave',
                    210000, 118, NULL, NULL, NULL, 'Music', '/Music', 'audio/mpeg', 'MP3',
                    320, 44100, 0, 8000000, 1750000001000, 7, 6, 1, 1759000001000, 0,
                    NULL, 'default', 1, 'en|mid|105', 0.72, 'late_night', 0
                )
                """.trimIndent()
            )
            legacyDb.execSQL("INSERT INTO playlists (id, name, createdAt, updatedAt) VALUES (1, 'Late Night Drive', 1750000000000, 1750000000000)")
            legacyDb.execSQL("INSERT INTO playlist_tracks (playlistId, trackId, position, addedAt) VALUES (1, 'legacy_ar', 0, 1750000000000)")
            legacyDb.version = 5
        } finally {
            legacyDb.close()
        }

        // 2. Open via Room with MIGRATION_5_6 -> MIGRATION_7_8 (non-destructive upgrade!)
        val migratedDb = Room.databaseBuilder(context, CadenceDatabase::class.java, dbName)
            .addMigrations(
                CadenceDatabase.MIGRATION_5_6,
                CadenceDatabase.MIGRATION_6_7,
                CadenceDatabase.MIGRATION_7_8,
                CadenceDatabase.MIGRATION_8_9
            )
            .allowMainThreadQueries()
            .build()

        try {
            val trackDao = migratedDb.trackDao()
            val playlistDao = migratedDb.playlistDao()

            // Verify all existing tracks, favorites, play history, and playlists survived
            val tracks = trackDao.getAllTracksOnce()
            assertEquals(2, tracks.size)
            val arTrack = tracks.first { it.id == "legacy_ar" }
            assertTrue(arTrack.isFavorite)
            assertEquals(14, arTrack.playCount)
            assertNull(arTrack.language)

            val playlistTracks = playlistDao.getPlaylistTracksOnce(1L)
            assertEquals(1, playlistTracks.size)
            assertEquals("legacy_ar", playlistTracks[0].id)

            // 3. Run background backfill for tracks where language IS NULL
            val missingBefore = trackDao.getTracksMissingLanguage()
            assertEquals(2, missingBefore.size)

            val enricher = AudioMetadataEnricher(context, trackDao, ArtworkCacheManager(context))
            val backfilled = enricher.backfillMissingLanguages()
            assertEquals(2, backfilled)
            assertEquals(0, trackDao.getTracksMissingLanguage().size)

            // Verify observeLanguagesWithCounts() and observeTracksByLanguage()
            val categories = trackDao.observeLanguagesWithCounts().first()
            assertEquals(setOf("Arabic", "English"), categories.map { it.language }.toSet())
            assertEquals("/art/ar.jpg", categories.first { it.language == "Arabic" }.sampleArtworkUri)

            val arabicOnly = trackDao.observeTracksByLanguage("Arabic").first()
            assertEquals(listOf("legacy_ar"), arabicOnly.map { it.id })

            // 4. Verify lyrics refinement upgrades an Unknown track in Room
            trackDao.upsertTracks(
                listOf(
                    TrackEntity.fromDomain(
                        Track(
                            id = "unknown_1",
                            title = "X-99",
                            artist = "Mystery",
                            album = "Vault",
                            durationMs = 190_000L,
                            language = SongLanguageDetector.LANGUAGE_UNKNOWN
                        )
                    )
                )
            )
            val repo = LibraryRepository(context, PreferencesRepository(context), injectedDatabase = migratedDb)
            val upgraded = repo.refineTrackLanguageFromLyrics(
                track = trackDao.getTrackById("unknown_1")!!.toDomain(),
                lyricsText = "আমার সোনার বাংলা আমি তোমায় ভালোবাসি"
            )
            assertEquals(SongLanguageDetector.LANGUAGE_BENGALI, upgraded)
            assertEquals(SongLanguageDetector.LANGUAGE_BENGALI, trackDao.getTrackById("unknown_1")?.language)
        } finally {
            migratedDb.close()
            dbFile.delete()
        }
    }

    @Test
    fun `LibraryScreen Languages Bento card opens Languages view and Language Detail with Play All and Shuffle`() {
        val arabic1 = Track(
            id = "ui_ar_1",
            title = "يا حبيبي",
            artist = "Amr Diab",
            album = "Layali",
            durationMs = 210_000L,
            language = "Arabic"
        )
        val arabic2 = Track(
            id = "ui_ar_2",
            title = "نور العين",
            artist = "Amr Diab",
            album = "Nour",
            durationMs = 195_000L,
            language = "Arabic"
        )
        val english1 = Track(
            id = "ui_en_1",
            title = "Midnight Rain",
            artist = "The Midnight",
            album = "Nocturnal",
            durationMs = 240_000L,
            language = "English"
        )
        val allTracks = listOf(arabic1, arabic2, english1)
        val languageItems = LibraryRepository.groupLanguages(allTracks).toStableList()

        var category by mutableStateOf(LibraryCategory.OVERVIEW)
        var drillDown by mutableStateOf<LibraryDrillDown?>(null)
        var playedTracks by mutableStateOf<List<Track>>(emptyList())
        var playedShuffled by mutableStateOf(false)

        composeRule.setContent {
            val drillTracks = when (val d = drillDown) {
                is LibraryDrillDown.Language -> allTracks.filter { it.language == d.languageName }.toStableList()
                else -> emptyList<Track>().toStableList()
            }
            CadenceTheme(
                palette = ExpressivePalette.DEFAULT,
                appearanceMode = AppearanceMode.DARK
            ) {
                LibraryScreen(
                    uiState = LibraryUiState(
                        allTracks = allTracks.toStableList(),
                        displayedTracks = allTracks.toStableList(),
                        languages = languageItems,
                        category = category,
                        drillDown = drillDown,
                        drillDownTracks = drillTracks,
                        isInitialLibraryLoaded = true
                    ),
                    currentTrackId = null,
                    isPlaying = false,
                    artworkShape = ExpressiveArtworkShape.SQUIRCLE,
                    onSelectTrack = { _, _ -> },
                    onPlayTracks = { list, shuffled ->
                        playedTracks = list
                        playedShuffled = shuffled
                    },
                    onToggleFavorite = {},
                    onSearchChange = {},
                    onCategoryChange = { category = it },
                    onSortChange = {},
                    onOpenDrillDown = { drillDown = it },
                    onCloseDrillDown = { drillDown = null },
                    onImportFiles = {},
                    onAddFolder = {},
                    onScanDevice = {},
                    onRescanFolders = {},
                    onPlayNext = {},
                    onAddToQueue = {},
                    onAddTrackToPlaylist = { _, _ -> },
                    onRemoveTrackFromPlaylist = { _, _ -> },
                    onCreatePlaylist = { _, _ -> },
                    onRenamePlaylist = { _, _ -> },
                    onDeletePlaylist = {},
                    onPlayPlaylist = { _, _ -> },
                    onRemoveTrack = {}
                )
            }
        }

        // Step 1: Hub displays Languages Bento card with language count and top names
        composeRule.onNodeWithTag("library_bento_languages").assertIsDisplayed()
        composeRule.onNodeWithTag("library_bento_subtitle_languages", useUnmergedTree = true)
            .assertTextContains("2 languages", substring = true)

        // Step 2: Tapping Languages Bento card opens Languages sub-view
        composeRule.onNodeWithTag("library_bento_languages").performClick()
        composeRule.waitForIdle()
        assertEquals(LibraryCategory.LANGUAGES, category)
        composeRule.onNodeWithTag("language_card_Arabic").assertIsDisplayed()
        composeRule.onNodeWithTag("language_card_English").assertIsDisplayed()

        // Step 3: Tapping Arabic opens Language Detail with Play All, Shuffle, and Arabic tracks
        composeRule.onNodeWithTag("language_card_Arabic").performClick()
        composeRule.waitForIdle()
        assertEquals(LibraryDrillDown.Language("Arabic"), drillDown)
        composeRule.onNodeWithText("يا حبيبي").assertIsDisplayed()
        composeRule.onNodeWithText("نور العين").assertIsDisplayed()
        composeRule.onNodeWithText("Play All").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("ui_ar_1", "ui_ar_2"), playedTracks.map { it.id })
        assertEquals(false, playedShuffled)
    }
}
