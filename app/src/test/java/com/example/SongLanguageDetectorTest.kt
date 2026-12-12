package com.example

import com.example.data.Track
import com.example.data.intelligence.DiscoverCategory
import com.example.data.intelligence.DiscoverFeedGenerator
import com.example.data.intelligence.MusicIntelligenceEngine
import com.example.data.intelligence.RecommendationCore
import com.example.data.intelligence.TimeOfDayCategory
import com.example.data.intelligence.TrackFeatureMatrix
import com.example.data.language.SongLanguageDetector
import com.example.data.library.LibraryRepository
import com.example.data.library.LibrarySearchEngine
import com.example.data.lyrics.EmbeddedLyricsExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

class SongLanguageDetectorTest {

    // --- Priority 1: Native Scripts & Unicode Block Disambiguation ---

    @Test
    fun `detects Arabic from native Arabic script and strips ELRC timestamps`() {
        val elrc = """
            [00:03.72] v1: <00:03.729>يا<00:04.525> تهبي <00:04.812>رياح<00:05.244> الحياة<>
            [00:08.10] <00:08.100>حبيبي<00:09.000> يا<00:09.500> نور<00:10.100> عيني<>
        """.trimIndent()
        val result = SongLanguageDetector.detect(
            title = "Track 01",
            artist = "Unknown Artist",
            lyricsText = elrc
        )
        assertEquals(SongLanguageDetector.LANGUAGE_ARABIC, result)
    }

    @Test
    fun `disambiguates Persian from Arabic using Persian-specific letters`() {
        val result = SongLanguageDetector.detect(
            title = "بارون پاییزی",
            artist = "چاوشی",
            lyricsText = "در چشم‌های گریان من عشق تو جاودانه است"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_PERSIAN, result)
    }

    @Test
    fun `disambiguates Urdu from Persian and Arabic using Urdu-specific letters`() {
        val result = SongLanguageDetector.detect(
            title = "تم بن جیا جائے کیسے",
            artist = "نصرت فتح علی خان",
            lyricsText = "دل کی دھڑکن رک سی گئی ہے، آنکھوں میں تیری یادیں ہیں"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_URDU, result)
    }

    @Test
    fun `detects Bengali from Bengali script`() {
        val result = SongLanguageDetector.detect(
            title = "আমার সোনার বাংলা",
            artist = "রবীন্দ্রনাথ"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_BENGALI, result)
    }

    @Test
    fun `detects Hindi from Devanagari script`() {
        val result = SongLanguageDetector.detect(
            title = "तुम ही हो",
            artist = "अरिजीत सिंह"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_HINDI, result)
    }

    @Test
    fun `detects Punjabi from Gurmukhi script`() {
        val result = SongLanguageDetector.detect(
            title = "ਸੋਹਣੇਆ ਤੇਰੇ ਨਾਲ",
            artist = "ਦਿਲਜੀਤ"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_PUNJABI, result)
    }

    @Test
    fun `disambiguates Tajik from Russian in Cyrillic script`() {
        val tajik = SongLanguageDetector.detect(
            title = "Баҳори Тоҷикистон",
            lyricsText = "Дилам ба ёди ту месӯзад, эй ёр баргард ба хонаи қалбам"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_TAJIK, tajik)

        val russian = SongLanguageDetector.detect(
            title = "Ночной город",
            lyricsText = "Когда погаснут огни и наступит тишина я снова вспомню тебя"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_RUSSIAN, russian)
    }

    @Test
    fun `detects Korean Japanese and Chinese scripts accurately`() {
        assertEquals(
            SongLanguageDetector.LANGUAGE_KOREAN,
            SongLanguageDetector.detect(title = "봄날의 기억", artist = "방탄")
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_JAPANESE,
            SongLanguageDetector.detect(title = "夜に駆ける", artist = "YOASOBI")
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_CHINESE,
            SongLanguageDetector.detect(title = "晴天", artist = "周杰伦")
        )
    }

    // --- Priority 2: Embedded Language Tags & Binary Extraction ---

    @Test
    fun `normalizes ISO-639-1 ISO-639-2 BCP-47 tags and ignores generic placeholders`() {
        assertEquals("English", SongLanguageDetector.normalizeIsoLanguageCode("eng"))
        assertEquals("English", SongLanguageDetector.normalizeIsoLanguageCode("en-US"))
        assertEquals("Arabic", SongLanguageDetector.normalizeIsoLanguageCode("ara"))
        assertEquals("Bengali", SongLanguageDetector.normalizeIsoLanguageCode("ben"))
        assertEquals("Hindi", SongLanguageDetector.normalizeIsoLanguageCode("hin"))
        assertEquals("Punjabi", SongLanguageDetector.normalizeIsoLanguageCode("pan"))
        assertEquals("Persian", SongLanguageDetector.normalizeIsoLanguageCode("fas"))
        assertEquals("Urdu", SongLanguageDetector.normalizeIsoLanguageCode("urd"))
        assertEquals("Tajik", SongLanguageDetector.normalizeIsoLanguageCode("tgk"))
        assertEquals("Turkish", SongLanguageDetector.normalizeIsoLanguageCode("tur"))
        assertEquals("Spanish", SongLanguageDetector.normalizeIsoLanguageCode("spa"))
        assertEquals("French", SongLanguageDetector.normalizeIsoLanguageCode("fra"))
        assertEquals("Korean", SongLanguageDetector.normalizeIsoLanguageCode("kor"))
        assertEquals("Japanese", SongLanguageDetector.normalizeIsoLanguageCode("jpn"))
        assertEquals("Instrumental", SongLanguageDetector.normalizeIsoLanguageCode("zxx"))

        assertNull(SongLanguageDetector.normalizeIsoLanguageCode("und"))
        assertNull(SongLanguageDetector.normalizeIsoLanguageCode("xxx"))
        assertNull(SongLanguageDetector.normalizeIsoLanguageCode("mul"))
        assertNull(SongLanguageDetector.normalizeIsoLanguageCode(""))
        assertNull(SongLanguageDetector.normalizeIsoLanguageCode(null))
    }

    @Test
    fun `embedded metadata language tag overrides ambiguous Latin title while script takes priority`() {
        val fromTag = SongLanguageDetector.detect(
            title = "Solstice",
            artist = "Nadia",
            embeddedLanguageTag = "tur"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_TURKISH, fromTag)

        // Native Arabic lyrics override an incorrect English tag
        val scriptBeatsTag = SongLanguageDetector.detect(
            title = "Track 04",
            lyricsText = "يا حبيبي يا نور عيني",
            embeddedLanguageTag = "eng"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_ARABIC, scriptBeatsTag)

        // Placeholder "und" is ignored and falls through to stop-word scoring
        val ignoresUnd = SongLanguageDetector.detect(
            title = "Never Without You Tonight",
            artist = "The Midnight",
            embeddedLanguageTag = "und"
        )
        assertEquals(SongLanguageDetector.LANGUAGE_ENGLISH, ignoresUnd)
    }

    @Test
    fun `extracts TLAN and USLT language tags from ID3v2 binary frames`() {
        val tlanId3 = buildId3v23Bytes(
            frameId = "TLAN",
            payload = byteArrayOf(0x00) + "ara".toByteArray(Charsets.ISO_8859_1)
        )
        assertEquals("ara", EmbeddedLyricsExtractor.extractLanguageTagFromBytes(tlanId3))

        val usltPayload = ByteArrayOutputStream().apply {
            write(0x03) // UTF-8
            write("ben".toByteArray(Charsets.ISO_8859_1))
            write(0x00) // empty descriptor
            write("আমার গানের কথা".toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val usltId3 = buildId3v23Bytes(frameId = "USLT", payload = usltPayload)
        assertEquals("ben", EmbeddedLyricsExtractor.extractLanguageTagFromBytes(usltId3))
        val extracted = EmbeddedLyricsExtractor.extractFromBytes(usltId3)
        assertEquals("ben", extracted?.embeddedLanguageTag)
    }

    @Test
    fun `extracts LANGUAGE tag from FLAC Vorbis comment metadata block`() {
        val flacBytes = buildFlacWithVorbisComments(
            "LANGUAGE=fas",
            "LYRICS=[00:05.00]بارون پاییزی"
        )
        assertEquals("fas", EmbeddedLyricsExtractor.extractLanguageTagFromBytes(flacBytes))
        val extracted = EmbeddedLyricsExtractor.extractFromBytes(flacBytes)
        assertEquals("fas", extracted?.embeddedLanguageTag)
    }

    // --- Priority 3: Romanized & Latin-Script Stop-Word Scoring ---

    @Test
    fun `detects Romanized Hindi Punjabi Arabic Bengali and Persian lyrics accurately`() {
        assertEquals(
            SongLanguageDetector.LANGUAGE_HINDI,
            SongLanguageDetector.detect(
                title = "Tum Hi Ho",
                lyricsText = "Hum tere bin ab reh nahi sakte tere bina kya wajood mera, mohabbat zindagi hai"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_PUNJABI,
            SongLanguageDetector.detect(
                title = "Sohneya",
                lyricsText = "Tenu mainu naal rakhna sohneya, akhiyan vich tera pyar hai jatt gabru"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_ARABIC,
            SongLanguageDetector.detect(
                title = "Habibi Ya Nour",
                lyricsText = "Habibi ana bahibak ya qalbi enta hayati wa omri wallah"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_BENGALI,
            SongLanguageDetector.detect(
                title = "Tomake Chai",
                lyricsText = "Ami tomake bhalobashi shudhu tomar kotha moner shopno bristi"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_PERSIAN,
            SongLanguageDetector.detect(
                title = "Delam Barat",
                lyricsText = "Delam barat tang shode eshgham bargard azizam asheghetam baroon"
            )
        )
    }

    @Test
    fun `detects English Spanish French and Turkish Latin-script tracks`() {
        assertEquals(
            SongLanguageDetector.LANGUAGE_ENGLISH,
            SongLanguageDetector.detect(
                title = "Shadows in the Rain",
                lyricsText = "I will never walk through the night without your love forever tonight"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_SPANISH,
            SongLanguageDetector.detect(
                title = "Corazón Sin Ti",
                lyricsText = "Siempre quiero estar contigo mi amor porque eres toda mi vida"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_FRENCH,
            SongLanguageDetector.detect(
                title = "Sous le Ciel",
                lyricsText = "Dans la nuit toujours avec toi je suis mon amour jamais sans toi"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_TURKISH,
            SongLanguageDetector.detect(
                title = "Seninle Bir Gece",
                lyricsText = "Seni çok seviyorum kalbim hep seninle aşkım benim güzel gözlerin"
            )
        )
    }

    // --- Priority 4: Instrumental & Safe Unknown Fallbacks ---

    @Test
    fun `classifies explicit instrumental tracks and safely falls back to Unknown for ambiguous titles`() {
        assertEquals(
            SongLanguageDetector.LANGUAGE_INSTRUMENTAL,
            SongLanguageDetector.detect(
                title = "Nocturne in E-flat (Instrumental)",
                artist = "Chopin",
                genre = "Classical"
            )
        )
        assertEquals(
            SongLanguageDetector.LANGUAGE_INSTRUMENTAL,
            SongLanguageDetector.detect(
                title = "Track 09 - Off Vocal",
                artist = "Studio Band"
            )
        )
        // Short opaque title with no script, no tag, no stop-words -> Unknown (never misclassified!)
        assertEquals(
            SongLanguageDetector.LANGUAGE_UNKNOWN,
            SongLanguageDetector.detect(
                title = "X-74B",
                artist = "Kiasmos"
            )
        )
    }

    @Test
    fun `shouldUpgradeLanguage upgrades Unknown or Instrumental to concrete detected language`() {
        assertTrue(SongLanguageDetector.shouldUpgradeLanguage(null, "Arabic"))
        assertTrue(SongLanguageDetector.shouldUpgradeLanguage("Unknown", "Hindi"))
        assertTrue(SongLanguageDetector.shouldUpgradeLanguage("Instrumental", "English"))
        assertFalse(SongLanguageDetector.shouldUpgradeLanguage("Arabic", "Unknown"))
        assertFalse(SongLanguageDetector.shouldUpgradeLanguage("Arabic", "Arabic"))
    }

    // --- Grouping, Search, and Soft Mix Affinity ---

    @Test
    fun `LibraryRepository groupLanguages sorts by count descending and places Unknown last`() {
        val tracks = listOf(
            sampleTrack("1", "Song A", language = "English"),
            sampleTrack("2", "Song B", language = "Arabic"),
            sampleTrack("3", "Song C", language = "Arabic"),
            sampleTrack("4", "Song D", language = "Arabic"),
            sampleTrack("5", "Song E", language = "Unknown"),
            sampleTrack("6", "Song F", language = "Unknown"),
            sampleTrack("7", "Song G", language = "Unknown"),
            sampleTrack("8", "Song H", language = "Unknown")
        )
        val grouped = LibraryRepository.groupLanguages(tracks)
        assertEquals(listOf("Arabic", "English", "Unknown"), grouped.map { it.language })
        assertEquals(3, grouped[0].trackCount)
        assertEquals(1, grouped[1].trackCount)
        assertEquals(4, grouped[2].trackCount)

        // Search engine indexes track language
        val arabicMatches = LibrarySearchEngine.searchTracks(tracks, "arabic")
        assertEquals(setOf("2", "3", "4"), arabicMatches.map { it.id }.toSet())
    }

    @Test
    fun `soft language affinity nudges Similar Vibe and seeded mixes toward matching language`() {
        val nowMs = 1_760_000_000_000L
        val seed = sampleTrack("seed", "Ya Habibi", artist = "Amr", bpm = 100, language = "Arabic", playCount = 5, lastPlayedAt = nowMs)
        val sameLang = sampleTrack("same_lang", "Nour El Ain", artist = "Tamer", bpm = 100, language = "Arabic")
        val diffLang = sampleTrack("diff_lang", "Blue Horizon", artist = "Coldplay", bpm = 100, language = "English")

        val matrix = TrackFeatureMatrix.fromTracks(listOf(seed, sameLang, diffLang))
        val rec = RecommendationCore.generateTunedPlaylist(
            matrix = matrix,
            targetSize = 3,
            nowMs = nowMs,
            timeOfDay = TimeOfDayCategory.EVENING,
            seedTrackId = seed.id
        )
        val scoreSame = rec.scoresByTrackId[sameLang.id] ?: 0f
        val scoreDiff = rec.scoresByTrackId[diffLang.id] ?: 0f
        assertTrue(
            "Expected same-language candidate ($scoreSame) to outscore different-language candidate ($scoreDiff)",
            scoreSame > scoreDiff
        )

        val discover = DiscoverFeedGenerator(MusicIntelligenceEngine()).generate(
            libraryTracks = listOf(seed, diffLang, sameLang),
            currentTrackId = seed.id,
            nowMs = nowMs,
            localHourOfDay = 20
        )
        val vibeSection = discover.sections.first { it.category == DiscoverCategory.CONTINUE_THE_VIBE }
        assertEquals(sameLang.id, vibeSection.tracks.first().id)
    }

    // --- Binary Tag Fixtures ---

    private fun sampleTrack(
        id: String,
        title: String,
        artist: String = "Artist",
        bpm: Int = 96,
        language: String? = null,
        playCount: Int = 0,
        lastPlayedAt: Long = 0L
    ) = Track(
        id = id,
        title = title,
        artist = artist,
        album = "Album",
        durationMs = 200_000L,
        bpm = bpm,
        language = language,
        playCount = playCount,
        lastPlayedAt = lastPlayedAt
    )

    private fun buildId3v23Bytes(frameId: String, payload: ByteArray): ByteArray {
        val frameSize = payload.size
        val tagSize = 10 + frameSize
        val out = ByteArrayOutputStream()
        out.write("ID3".toByteArray(Charsets.ISO_8859_1))
        out.write(3) // v2.3
        out.write(0)
        out.write(0)
        // syncsafe tag size
        out.write((tagSize ushr 21) and 0x7F)
        out.write((tagSize ushr 14) and 0x7F)
        out.write((tagSize ushr 7) and 0x7F)
        out.write(tagSize and 0x7F)
        // frame header
        out.write(frameId.toByteArray(Charsets.ISO_8859_1))
        out.write((frameSize ushr 24) and 0xFF)
        out.write((frameSize ushr 16) and 0xFF)
        out.write((frameSize ushr 8) and 0xFF)
        out.write(frameSize and 0xFF)
        out.write(0)
        out.write(0)
        out.write(payload)
        return out.toByteArray()
    }

    private fun buildFlacWithVorbisComments(vararg comments: String): ByteArray {
        val commentBody = ByteArrayOutputStream()
        fun writeLe32(v: Int) {
            val bb = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
            commentBody.write(bb)
        }
        val vendor = "CadenceTest".toByteArray(Charsets.UTF_8)
        writeLe32(vendor.size)
        commentBody.write(vendor)
        writeLe32(comments.size)
        for (c in comments) {
            val bytes = c.toByteArray(Charsets.UTF_8)
            writeLe32(bytes.size)
            commentBody.write(bytes)
        }
        val bodyBytes = commentBody.toByteArray()
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.ISO_8859_1))
        // Last metadata block (0x80) | VORBIS_COMMENT (4) = 0x84
        out.write(0x84)
        out.write((bodyBytes.size ushr 16) and 0xFF)
        out.write((bodyBytes.size ushr 8) and 0xFF)
        out.write(bodyBytes.size and 0xFF)
        out.write(bodyBytes)
        return out.toByteArray()
    }
}
