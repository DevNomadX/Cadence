package com.example.data.language

import androidx.annotation.Keep
import java.util.Locale

/**
 * Inputs for deterministic, zero-network offline song language classification.
 */
@Keep
data class LanguageDetectionInput(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val lyricsText: String? = null,
    val embeddedLanguageTag: String? = null,
    val genre: String = "",
    val folderName: String = ""
)

/**
 * Ultra-fast, 100% offline pure-Kotlin song language classifier (microseconds per track).
 *
 * Multi-signal classification priority:
 * 1. **Script & Unicode Block Analysis** (highest precision for non-Latin scripts: Bengali,
 *    Hindi/Devanagari, Punjabi/Gurmukhi, Urdu vs Persian vs Arabic, Tajik vs Russian Cyrillic,
 *    Korean Hangul, Japanese Kana, Chinese CJK).
 * 2. **Embedded Metadata Language Tag** (ID3v2 `TLAN`, `USLT` ISO-639-2 language code, Vorbis
 *    `LANGUAGE` comment, excluding generic placeholders like `und`, `xxx`, `mul`).
 * 3. **Lightweight Stop-Word & Romanized Vocabulary Scoring** (for Latin-script lyrics/titles:
 *    English, Hindi, Punjabi, Arabic, Bengali, Persian, Spanish, French, Turkish) with a minimum
 *    confidence threshold so short or ambiguous titles aren't misclassified.
 * 4. **Safe Fallback**: `"Instrumental"` when explicit instrumental markers/tags appear without
 *    vocal lyrics, or `"Unknown"` when indeterminate.
 */
@Keep
object SongLanguageDetector {

    const val LANGUAGE_ENGLISH = "English"
    const val LANGUAGE_ARABIC = "Arabic"
    const val LANGUAGE_PERSIAN = "Persian"
    const val LANGUAGE_URDU = "Urdu"
    const val LANGUAGE_BENGALI = "Bengali"
    const val LANGUAGE_HINDI = "Hindi"
    const val LANGUAGE_PUNJABI = "Punjabi"
    const val LANGUAGE_TAJIK = "Tajik"
    const val LANGUAGE_RUSSIAN = "Russian"
    const val LANGUAGE_TURKISH = "Turkish"
    const val LANGUAGE_SPANISH = "Spanish"
    const val LANGUAGE_FRENCH = "French"
    const val LANGUAGE_KOREAN = "Korean"
    const val LANGUAGE_JAPANESE = "Japanese"
    const val LANGUAGE_CHINESE = "Chinese"
    const val LANGUAGE_GERMAN = "German"
    const val LANGUAGE_ITALIAN = "Italian"
    const val LANGUAGE_PORTUGUESE = "Portuguese"
    const val LANGUAGE_INDONESIAN = "Indonesian"
    const val LANGUAGE_MALAY = "Malay"
    const val LANGUAGE_TAMIL = "Tamil"
    const val LANGUAGE_TELUGU = "Telugu"
    const val LANGUAGE_MARATHI = "Marathi"
    const val LANGUAGE_GUJARATI = "Gujarati"
    const val LANGUAGE_INSTRUMENTAL = "Instrumental"
    const val LANGUAGE_UNKNOWN = "Unknown"

    private val LRC_META_LINE_REGEX = Regex(
        """^\[(ti|ar|al|au|by|offset|re|ve|length|tool|la|id|lr|sign)\s*:.*?]\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val LRC_LINE_TS_REGEX = Regex("""\[(?:\d{1,2}:)?\d{1,3}:\d{2}(?:[.:]\d{1,3})?]""")
    private val ELRC_WORD_TS_REGEX = Regex("""<(?:(?:\d{1,2}:)?\d{1,3}:\d{2}(?:[.:]\d{1,3})?)?>""")
    private val VOCAL_PREFIX_REGEX = Regex("""(?m)^\s*(?:v\d+|bg)\s*:\s*""", RegexOption.IGNORE_CASE)
    private val BRACKETED_BG_OPEN_REGEX = Regex("""\[bg\s*:\s*""", RegexOption.IGNORE_CASE)
    private val LEADING_TRACK_NO_REGEX = Regex("""^\s*\d{1,3}\s*[-._)]\s*""")
    private val BRACKET_NOISE_REGEX = Regex(
        """[\[(][^)\]]*(?:official|audio|video|lyric|remaster|mix|remix|version|edit|feat\.?|ft\.?|flac|mp3|wav|hq|hd|kbps|320|24bit|live|radio|clean|explicit|deluxe|bonus)[^)\]]*[\])]""",
        RegexOption.IGNORE_CASE
    )
    private val INSTRUMENTAL_MARKER_REGEX = Regex(
        """\b(?:instrumental|karaoke|off\s*vocal|no\s*vocals?|backing\s*track|minus\s*one|piano\s*solo|orchestral\s*score)\b""",
        RegexOption.IGNORE_CASE
    )
    private val INSTRUMENTAL_LYRICS_ONLY_REGEX = Regex(
        """^[\s\[\]()♪♫🎵🎶•\-–—.]*(?:instrumental|music|interlude|intro|outro)?[\s\[\]()♪♫🎵🎶•\-–—.]*$""",
        RegexOption.IGNORE_CASE
    )
    private val WORD_TOKEN_REGEX = Regex("""[\p{L}']+""")

    private val GENERIC_PLACEHOLDER_CODES = setOf(
        "und", "xxx", "mul", "mis", "qaa", "unk", "unknown", "none", "n/a", "na", "000", "null"
    )

    private val ISO_LANGUAGE_MAP: Map<String, String> = mapOf(
        // English
        "en" to LANGUAGE_ENGLISH, "eng" to LANGUAGE_ENGLISH, "english" to LANGUAGE_ENGLISH,
        // Arabic
        "ar" to LANGUAGE_ARABIC, "ara" to LANGUAGE_ARABIC, "arabic" to LANGUAGE_ARABIC,
        // Bengali
        "bn" to LANGUAGE_BENGALI, "ben" to LANGUAGE_BENGALI, "bengali" to LANGUAGE_BENGALI, "bangla" to LANGUAGE_BENGALI,
        // Hindi
        "hi" to LANGUAGE_HINDI, "hin" to LANGUAGE_HINDI, "hindi" to LANGUAGE_HINDI,
        // Punjabi
        "pa" to LANGUAGE_PUNJABI, "pan" to LANGUAGE_PUNJABI, "punjabi" to LANGUAGE_PUNJABI, "panjabi" to LANGUAGE_PUNJABI,
        // Persian / Farsi
        "fa" to LANGUAGE_PERSIAN, "fas" to LANGUAGE_PERSIAN, "per" to LANGUAGE_PERSIAN,
        "persian" to LANGUAGE_PERSIAN, "farsi" to LANGUAGE_PERSIAN,
        // Urdu
        "ur" to LANGUAGE_URDU, "urd" to LANGUAGE_URDU, "urdu" to LANGUAGE_URDU,
        // Tajik
        "tg" to LANGUAGE_TAJIK, "tgk" to LANGUAGE_TAJIK, "tajik" to LANGUAGE_TAJIK,
        // Russian
        "ru" to LANGUAGE_RUSSIAN, "rus" to LANGUAGE_RUSSIAN, "russian" to LANGUAGE_RUSSIAN,
        // Turkish
        "tr" to LANGUAGE_TURKISH, "tur" to LANGUAGE_TURKISH, "turkish" to LANGUAGE_TURKISH,
        // Spanish
        "es" to LANGUAGE_SPANISH, "spa" to LANGUAGE_SPANISH, "spanish" to LANGUAGE_SPANISH, "espanol" to LANGUAGE_SPANISH,
        // French
        "fr" to LANGUAGE_FRENCH, "fra" to LANGUAGE_FRENCH, "fre" to LANGUAGE_FRENCH, "french" to LANGUAGE_FRENCH,
        // Korean
        "ko" to LANGUAGE_KOREAN, "kor" to LANGUAGE_KOREAN, "korean" to LANGUAGE_KOREAN,
        // Japanese
        "ja" to LANGUAGE_JAPANESE, "jpn" to LANGUAGE_JAPANESE, "japanese" to LANGUAGE_JAPANESE,
        // Chinese
        "zh" to LANGUAGE_CHINESE, "zho" to LANGUAGE_CHINESE, "chi" to LANGUAGE_CHINESE,
        "chinese" to LANGUAGE_CHINESE, "mandarin" to LANGUAGE_CHINESE, "cantonese" to LANGUAGE_CHINESE,
        // German / Italian / Portuguese / SE Asian / South Asian
        "de" to LANGUAGE_GERMAN, "deu" to LANGUAGE_GERMAN, "ger" to LANGUAGE_GERMAN, "german" to LANGUAGE_GERMAN,
        "it" to LANGUAGE_ITALIAN, "ita" to LANGUAGE_ITALIAN, "italian" to LANGUAGE_ITALIAN,
        "pt" to LANGUAGE_PORTUGUESE, "por" to LANGUAGE_PORTUGUESE, "portuguese" to LANGUAGE_PORTUGUESE,
        "id" to LANGUAGE_INDONESIAN, "ind" to LANGUAGE_INDONESIAN, "indonesian" to LANGUAGE_INDONESIAN,
        "ms" to LANGUAGE_MALAY, "msa" to LANGUAGE_MALAY, "may" to LANGUAGE_MALAY, "malay" to LANGUAGE_MALAY,
        "ta" to LANGUAGE_TAMIL, "tam" to LANGUAGE_TAMIL, "tamil" to LANGUAGE_TAMIL,
        "te" to LANGUAGE_TELUGU, "tel" to LANGUAGE_TELUGU, "telugu" to LANGUAGE_TELUGU,
        "mr" to LANGUAGE_MARATHI, "mar" to LANGUAGE_MARATHI, "marathi" to LANGUAGE_MARATHI,
        "gu" to LANGUAGE_GUJARATI, "guj" to LANGUAGE_GUJARATI, "gujarati" to LANGUAGE_GUJARATI,
        // Instrumental ISO-639-2 code ("No linguistic content")
        "zxx" to LANGUAGE_INSTRUMENTAL, "instrumental" to LANGUAGE_INSTRUMENTAL
    )

    // Urdu-distinctive Arabic-script characters (rare/absent in standard Arabic & Persian)
    private val URDU_SPECIFIC_CHARS = setOf(
        '\u0679', // ٹ
        '\u0688', // ڈ
        '\u0691', // ڑ
        '\u06BA', // ں
        '\u06D2', // ے
        '\u06D3', // ۓ
        '\u06C1', // ہ
        '\u06C2', // ۂ
        '\u06BE'  // ھ
    )

    // Persian-distinctive Arabic-script characters (distinct from standard Arabic ك/ي)
    private val PERSIAN_SPECIFIC_CHARS = setOf(
        '\u067E', // پ
        '\u0686', // چ
        '\u0698', // ژ
        '\u06AF', // گ
        '\u06CC', // ی (Farsi yeh)
        '\u06A9'  // ک (Keheh)
    )

    // Tajik-distinctive Cyrillic letters (lowercase + uppercase)
    private val TAJIK_SPECIFIC_CHARS = setOf(
        '\u0493', '\u0492', // ғ / Ғ
        '\u04E3', '\u04E2', // ӣ / Ӣ
        '\u049B', '\u049A', // қ / Қ
        '\u04EF', '\u04EE', // ӯ / Ӯ
        '\u04B3', '\u04B2', // ҳ / Ҳ
        '\u04B7', '\u04B6'  // ҷ / Ҷ
    )

    // --- Compact Curated Stop-Word & Romanized Vocabulary Sets ---
    // Each language has core words (weight 1) and high-specificity signature words (weight 2)

    private val ENGLISH_CORE = setOf(
        "the", "you", "and", "for", "that", "with", "this", "from", "love", "heart",
        "night", "away", "when", "never", "your", "are", "was", "were", "have", "been",
        "will", "into", "down", "through", "without", "always", "forever", "tonight",
        "dreams", "eyes", "world", "light", "feel", "know", "just", "like", "what",
        "there", "where", "about", "could", "would", "should", "dont", "don't",
        "cant", "can't", "wont", "won't", "i'm", "you're", "we're", "they", "them",
        "she", "her", "his", "our", "out", "over", "back", "time", "life", "only"
    )
    private val ENGLISH_STRONG = setOf(
        "the", "with", "that", "from", "never", "through", "without", "forever",
        "tonight", "you're", "don't", "can't", "won't", "always", "everything", "nothing"
    )

    private val HINDI_CORE = setOf(
        "tum", "mera", "meri", "mere", "tere", "teri", "dil", "ishq", "pyar", "pyaar",
        "kya", "hai", "hain", "nahi", "nahin", "mohabbat", "zindagi", "aankhon", "yaad",
        "hum", "tumhe", "tumhare", "mujhe", "mujhko", "tujhe", "tujhse", "chahun",
        "khuda", "sanam", "baatein", "lamhe", "saath", "raat", "duniya", "khwab",
        "dard", "wafa", "kyun", "kuch", "kaise", "abhi", "yahan", "wahan", "mein",
        "tera", "jeena", "marna", "chaahat", "saanson", "humdum", "aashiqi", "deewana"
    )
    private val HINDI_STRONG = setOf(
        "mohabbat", "zindagi", "aankhon", "tumhe", "tumhare", "mujhe", "mujhko",
        "tujhe", "tujhse", "chahun", "baatein", "humdum", "aashiqi", "deewana",
        "nahi", "nahin", "mera", "meri", "tere", "teri", "ishq", "pyaar", "yaad", "kya", "hain"
    )

    private val PUNJABI_CORE = setOf(
        "tenu", "mainu", "vich", "naal", "kudi", "munda", "sohneya", "sohniye", "jatt",
        "jatti", "akhiyan", "dil", "pyar", "chan", "ve", "ni", "pind", "yaar", "yaari",
        "sajna", "mahia", "mahiya", "gabru", "patola", "karda", "kardi", "tethon",
        "kol", "hor", "rabba", "dholna", "mutiyare", "heeriye", "rabb", "tu", "menu",
        "tusi", "asi", "sada", "sadi", "gall", "gallan", "soniye", "mitran", "channa",
        "kalla", "kalli", "nakhra", "nakhre", "dildaara", "viah", "jind", "jinde"
    )
    private val PUNJABI_STRONG = setOf(
        "tenu", "mainu", "menu", "vich", "naal", "kudi", "munda", "sohneya", "sohniye",
        "jatt", "jatti", "akhiyan", "pind", "sajna", "mahiya", "gabru", "patola",
        "karda", "kardi", "tethon", "dholna", "mutiyare", "heeriye", "mitran", "channa", "nakhre"
    )

    private val ARABIC_CORE = setOf(
        "habibi", "habibti", "albi", "qalbi", "ana", "enta", "enti", "inta", "inti",
        "ya", "leila", "layla", "rouhi", "rohi", "hobi", "hobbi", "layali", "el", "al",
        "shouk", "qamar", "noor", "nour", "hayati", "omri", "gharam", "wallah", "yalla",
        "ayni", "eini", "bhebak", "bahibak", "bahebak", "maak", "baed", "kol", "kull",
        "hawa", "sahr", "amar", "galbi", "shouq", "walah", "malak", "salam", "mahboubi"
    )
    private val ARABIC_STRONG = setOf(
        "habibi", "habibti", "qalbi", "albi", "galbi", "rouhi", "hobbi", "layali",
        "hayati", "omri", "wallah", "yalla", "bhebak", "bahibak", "bahebak", "enta", "enti", "mahboubi"
    )

    private val BENGALI_CORE = setOf(
        "tumi", "ami", "tomar", "amar", "tomake", "amake", "bhalobasha", "valobasha",
        "bhalobashi", "valobashi", "mon", "kotha", "ekta", "shudhu", "sudhu", "chena",
        "bhul", "shopno", "bristi", "chokhe", "hawa", "gaan", "akash", "megh", "ei",
        "keno", "toke", "aaj", "prithibi", "bondhu", "bhalo", "valo", "chole", "thako",
        "jodi", "amiyo", "tomay", "amay", "moner", "chokher", "hoye", "geche", "kache"
    )
    private val BENGALI_STRONG = setOf(
        "tumi", "tomar", "amar", "tomake", "amake", "bhalobasha", "valobasha",
        "bhalobashi", "valobashi", "shudhu", "sudhu", "kotha", "ekta", "chena",
        "shopno", "bristi", "chokhe", "prithibi", "bondhu", "tomay", "amay", "moner"
    )

    private val PERSIAN_CORE = setOf(
        "delam", "eshgh", "eshgham", "to", "man", "khoshhalam", "divoonatam", "divoone",
        "ghalb", "ghalbam", "ashegh", "asheghetam", "cheshm", "cheshmat", "shab",
        "bargard", "bia", "hame", "donya", "tanha", "baroon", "setareh", "nafas",
        "janam", "joonam", "roya", "khoda", "dastam", "mikham", "dooset", "daram",
        "harf", "zendegi", "boodi", "hastam", "rafti", "bemoon", "azizam", "goli"
    )
    private val PERSIAN_STRONG = setOf(
        "delam", "eshgh", "eshgham", "khoshhalam", "divoonatam", "divoone", "ghalbam",
        "ashegh", "asheghetam", "cheshmat", "bargard", "mikham", "dooset", "bemoon", "azizam", "baroon"
    )

    private val SPANISH_CORE = setOf(
        "que", "por", "para", "con", "una", "como", "pero", "todo", "nada", "amor",
        "corazon", "corazón", "noche", "siempre", "nunca", "quiero", "contigo", "vida",
        "cuando", "donde", "estas", "estás", "eres", "mio", "mío", "solo", "sólo",
        "los", "las", "del", "sin", "mas", "más", "aqui", "aquí", "cielo", "beso", "alma", "te"
    )
    private val SPANISH_STRONG = setOf(
        "quiero", "contigo", "siempre", "corazon", "corazón", "cuando", "donde",
        "estás", "para", "noche", "nunca", "eres", "nada", "aquí"
    )

    private val FRENCH_CORE = setOf(
        "les", "des", "une", "dans", "pour", "avec", "tout", "plus", "mais", "vous",
        "nous", "moi", "toi", "mon", "ton", "son", "c'est", "cest", "suis", "etre",
        "être", "coeur", "cœur", "amour", "nuit", "toujours", "jamais", "sans", "comme",
        "bien", "rien", "je", "est", "pas", "qui", "elle", "aux", "mes", "tes", "nos", "vie"
    )
    private val FRENCH_STRONG = setOf(
        "dans", "pour", "avec", "vous", "nous", "toujours", "jamais", "c'est", "suis",
        "coeur", "cœur", "amour", "nuit", "rien", "mais", "être"
    )

    private val TURKISH_CORE = setOf(
        "ben", "sen", "bir", "ve", "bu", "icin", "için", "ama", "gibi", "degil", "değil",
        "cok", "çok", "her", "ask", "aşk", "kalbim", "gece", "seni", "beni", "bana",
        "sana", "yok", "var", "sevgi", "seviyorum", "hayat", "gozlerin", "gözlerin",
        "sensiz", "zaman", "oyle", "öyle", "neden", "kadar", "sanki", "ozledim", "özledim"
    )
    private val TURKISH_STRONG = setOf(
        "seviyorum", "kalbim", "gozlerin", "gözlerin", "sensiz", "seni", "bana", "sana",
        "degil", "değil", "için", "icin", "çok", "aşk", "ozledim", "özledim", "gibi"
    )

    fun detect(
        title: String = "",
        artist: String = "",
        album: String = "",
        lyricsText: String? = null,
        embeddedLanguageTag: String? = null,
        genre: String = "",
        folderName: String = ""
    ): String = detect(
        LanguageDetectionInput(
            title = title,
            artist = artist,
            album = album,
            lyricsText = lyricsText,
            embeddedLanguageTag = embeddedLanguageTag,
            genre = genre,
            folderName = folderName
        )
    )

    fun detect(input: LanguageDetectionInput): String {
        val cleanedLyrics = input.lyricsText?.let { cleanLyricsForDetection(it) }.orEmpty()
        val hasSubstantialLyrics = countLetters(cleanedLyrics) >= 4
        val cleanedTitle = cleanMetadataText(input.title)
        val cleanedArtist = cleanMetadataText(input.artist)
        val cleanedAlbum = cleanMetadataText(input.album)
        val combinedMeta = "$cleanedTitle $cleanedArtist $cleanedAlbum".trim()

        // Explicit ISO-639-2 "zxx" or instrumental-only lyrics check
        val normalizedTag = normalizeIsoLanguageCode(input.embeddedLanguageTag)
        if (normalizedTag == LANGUAGE_INSTRUMENTAL && !hasSubstantialLyrics) {
            return LANGUAGE_INSTRUMENTAL
        }
        if (!hasSubstantialLyrics && isInstrumentalMetadata(input, cleanedLyrics)) {
            return LANGUAGE_INSTRUMENTAL
        }

        // Priority 1: Script & Unicode Block Analysis (lyrics first, then metadata)
        if (hasSubstantialLyrics) {
            detectByUnicodeScript(cleanedLyrics, isLyrics = true)?.let { return it }
        }
        detectByUnicodeScript(combinedMeta, isLyrics = false)?.let { return it }

        // Priority 2: Embedded Metadata Language Tag (TLAN / USLT lang / Vorbis LANGUAGE)
        if (normalizedTag != null) {
            return normalizedTag
        }

        // Priority 3: Lightweight Stop-Word & Romanized Vocabulary Scoring (Latin script)
        if (hasSubstantialLyrics) {
            detectLatinByStopWords(cleanedLyrics, isLyrics = true)?.let { return it }
        }
        val titleArtist = "$cleanedTitle $cleanedArtist".trim()
        if (titleArtist.isNotEmpty()) {
            detectLatinByStopWords(titleArtist, isLyrics = false)?.let { return it }
        }
        if (cleanedAlbum.isNotEmpty()) {
            detectLatinByStopWords("$titleArtist $cleanedAlbum", isLyrics = false)?.let { return it }
        }

        // Priority 4: Safe Fallback
        if (!hasSubstantialLyrics && countLetters(combinedMeta) == 0) {
            return LANGUAGE_INSTRUMENTAL
        }
        return LANGUAGE_UNKNOWN
    }

    /**
     * Maps ISO-639-1 (2-letter), ISO-639-2 (3-letter), BCP-47 (`en-US`, `ar-EG`), or full
     * language names into Cadence's canonical human-readable language labels.
     * Returns `null` for blank or generic placeholder codes (`und`, `xxx`, `mul`, etc.).
     */
    fun normalizeIsoLanguageCode(rawCode: String?): String? {
        if (rawCode.isNullOrBlank()) return null
        val cleaned = rawCode
            .trim()
            .trim('\u0000')
            .lowercase(Locale.ROOT)
        if (cleaned.isEmpty() || cleaned in GENERIC_PLACEHOLDER_CODES) return null

        // Handle multi-value tags like "eng/ara" or BCP-47 tags like "en-US" / "fa_IR"
        val primary = cleaned
            .substringBefore('/')
            .substringBefore(',')
            .substringBefore(';')
            .trim()
        if (primary.isEmpty() || primary in GENERIC_PLACEHOLDER_CODES) return null

        ISO_LANGUAGE_MAP[primary]?.let { return it }
        val baseSubtag = primary.substringBefore('-').substringBefore('_').trim()
        if (baseSubtag.isEmpty() || baseSubtag in GENERIC_PLACEHOLDER_CODES) return null
        return ISO_LANGUAGE_MAP[baseSubtag]
    }

    /**
     * Returns true when [language] is a concrete, user-facing spoken/sung language
     * (i.e. non-blank and not `"Unknown"`).
     */
    fun isConcreteLanguage(language: String?): Boolean {
        val clean = language?.trim() ?: return false
        return clean.isNotEmpty() && !clean.equals(LANGUAGE_UNKNOWN, ignoreCase = true)
    }

    /**
     * Returns true when [newLanguage] should replace [currentLanguage] during lyrics refinement.
     */
    fun shouldUpgradeLanguage(currentLanguage: String?, newLanguage: String): Boolean {
        if (newLanguage.isBlank()) return false
        if (currentLanguage.isNullOrBlank() || currentLanguage.equals(LANGUAGE_UNKNOWN, ignoreCase = true)) {
            return !newLanguage.equals(LANGUAGE_UNKNOWN, ignoreCase = true)
        }
        if (currentLanguage.equals(LANGUAGE_INSTRUMENTAL, ignoreCase = true) &&
            !newLanguage.equals(LANGUAGE_UNKNOWN, ignoreCase = true)
        ) {
            return true
        }
        return !newLanguage.equals(LANGUAGE_UNKNOWN, ignoreCase = true) &&
            !newLanguage.equals(LANGUAGE_INSTRUMENTAL, ignoreCase = true) &&
            !newLanguage.equals(currentLanguage, ignoreCase = true)
    }

    internal fun cleanLyricsForDetection(rawLyrics: String): String {
        if (rawLyrics.isBlank()) return ""
        val sb = StringBuilder(minOf(rawLyrics.length, 4096))
        rawLyrics
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lineSequence()
            .forEach { rawLine ->
                if (sb.length >= 4096) return@forEach
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty() || LRC_META_LINE_REGEX.matches(trimmed)) return@forEach
                var cleaned = LRC_LINE_TS_REGEX.replace(trimmed, " ")
                cleaned = ELRC_WORD_TS_REGEX.replace(cleaned, " ")
                cleaned = VOCAL_PREFIX_REGEX.replace(cleaned, "")
                if (BRACKETED_BG_OPEN_REGEX.containsMatchIn(cleaned)) {
                    cleaned = BRACKETED_BG_OPEN_REGEX.replace(cleaned, "").replace("]", "")
                }
                val finalLine = cleaned.trim()
                if (finalLine.isNotEmpty()) {
                    if (sb.isNotEmpty()) sb.append('\n')
                    sb.append(finalLine)
                }
            }
        return sb.toString()
    }

    internal fun cleanMetadataText(raw: String): String {
        if (raw.isBlank()) return ""
        var text = LEADING_TRACK_NO_REGEX.replace(raw.trim(), "")
        text = BRACKET_NOISE_REGEX.replace(text, " ")
        text = text.replace('_', ' ')
        return text.trim()
    }

    private fun isInstrumentalMetadata(input: LanguageDetectionInput, cleanedLyrics: String): Boolean {
        if (!input.lyricsText.isNullOrBlank() && INSTRUMENTAL_LYRICS_ONLY_REGEX.matches(cleanedLyrics)) {
            if (cleanedLyrics.contains("instrumental", ignoreCase = true) ||
                input.lyricsText.contains("♪") ||
                input.lyricsText.contains("🎵")
            ) {
                return true
            }
        }
        val probe = "${input.title} ${input.album} ${input.genre}".trim()
        return INSTRUMENTAL_MARKER_REGEX.containsMatchIn(probe)
    }

    private fun detectByUnicodeScript(text: String, isLyrics: Boolean): String? {
        if (text.isEmpty()) return null

        var totalLetters = 0
        var bengaliCount = 0
        var devanagariCount = 0
        var gurmukhiCount = 0
        var arabicScriptCount = 0
        var persianSpecificCount = 0
        var urduSpecificCount = 0
        var cyrillicCount = 0
        var tajikSpecificCount = 0
        var hangulCount = 0
        var kanaCount = 0
        var cjkCount = 0

        for (i in text.indices) {
            val ch = text[i]
            val code = ch.code
            when {
                code in 0x0980..0x09FF -> {
                    bengaliCount++
                    totalLetters++
                }

                code in 0x0900..0x097F -> {
                    devanagariCount++
                    totalLetters++
                }

                code in 0x0A00..0x0A7F -> {
                    gurmukhiCount++
                    totalLetters++
                }

                code in 0x0600..0x06FF || code in 0x0750..0x077F ||
                    code in 0xFB50..0xFDFF || code in 0xFE70..0xFEFF -> {
                    if (Character.isLetter(ch)) {
                        arabicScriptCount++
                        totalLetters++
                        if (ch in URDU_SPECIFIC_CHARS) urduSpecificCount++
                        if (ch in PERSIAN_SPECIFIC_CHARS) persianSpecificCount++
                    }
                }

                code in 0x0400..0x04FF -> {
                    if (Character.isLetter(ch)) {
                        cyrillicCount++
                        totalLetters++
                        if (ch in TAJIK_SPECIFIC_CHARS) tajikSpecificCount++
                    }
                }

                code in 0xAC00..0xD7AF || code in 0x1100..0x11FF || code in 0x3130..0x318F -> {
                    hangulCount++
                    totalLetters++
                }

                code in 0x3040..0x30FF -> {
                    kanaCount++
                    totalLetters++
                }

                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> {
                    cjkCount++
                    totalLetters++
                }

                Character.isLetter(ch) -> {
                    totalLetters++
                }
            }
        }

        if (totalLetters == 0) return null

        val minThreshold = if (isLyrics) maxOf(3, (totalLetters * 0.18f).toInt()) else 2

        // Japanese takes precedence over raw CJK when Hiragana/Katakana appear
        if (kanaCount >= 2 || (kanaCount >= 1 && kanaCount + cjkCount >= 2)) {
            return LANGUAGE_JAPANESE
        }
        if (hangulCount >= 2 || (hangulCount >= 1 && !isLyrics)) {
            return LANGUAGE_KOREAN
        }
        if (cjkCount >= 2 && kanaCount == 0 && hangulCount == 0) {
            return LANGUAGE_CHINESE
        }

        // Pick dominant non-Latin alphabetic script
        val bestScript = listOf(
            LANGUAGE_BENGALI to bengaliCount,
            LANGUAGE_HINDI to devanagariCount,
            LANGUAGE_PUNJABI to gurmukhiCount,
            "ARABIC_FAMILY" to arabicScriptCount,
            "CYRILLIC_FAMILY" to cyrillicCount
        ).maxByOrNull { it.second } ?: return null

        if (bestScript.second < minThreshold) return null

        return when (bestScript.first) {
            LANGUAGE_BENGALI -> LANGUAGE_BENGALI
            LANGUAGE_HINDI -> LANGUAGE_HINDI
            LANGUAGE_PUNJABI -> LANGUAGE_PUNJABI
            "ARABIC_FAMILY" -> when {
                urduSpecificCount >= 1 -> LANGUAGE_URDU
                persianSpecificCount >= 1 -> LANGUAGE_PERSIAN
                else -> LANGUAGE_ARABIC
            }

            "CYRILLIC_FAMILY" -> if (tajikSpecificCount >= 1) LANGUAGE_TAJIK else LANGUAGE_RUSSIAN
            else -> null
        }
    }

    private fun detectLatinByStopWords(text: String, isLyrics: Boolean): String? {
        val tokens = ArrayList<String>(64)
        for (match in WORD_TOKEN_REGEX.findAll(text)) {
            val token = match.value.lowercase(Locale.ROOT).trim('\'')
            if (token.length >= 2) {
                tokens += token
                if (tokens.size >= 400) break
            }
        }
        if (tokens.isEmpty()) return null

        var englishScore = 0
        var hindiScore = 0
        var punjabiScore = 0
        var arabicScore = 0
        var bengaliScore = 0
        var persianScore = 0
        var spanishScore = 0
        var frenchScore = 0
        var turkishScore = 0

        var strongNonEnglishMatches = 0

        for (i in tokens.indices) {
            val w = tokens[i]
            if (w in ENGLISH_CORE) {
                englishScore += if (w in ENGLISH_STRONG) 2 else 1
            }
            if (w in HINDI_CORE) {
                val pts = if (w in HINDI_STRONG) 3 else 1
                hindiScore += pts
                if (pts >= 3) strongNonEnglishMatches++
            }
            if (w in PUNJABI_CORE) {
                val pts = if (w in PUNJABI_STRONG) 3 else 1
                punjabiScore += pts
                if (pts >= 3) strongNonEnglishMatches++
            }
            if (w in ARABIC_CORE) {
                val pts = if (w in ARABIC_STRONG) 3 else 1
                arabicScore += pts
                if (pts >= 3) strongNonEnglishMatches++
            }
            if (w in BENGALI_CORE) {
                val pts = if (w in BENGALI_STRONG) 3 else 1
                bengaliScore += pts
                if (pts >= 3) strongNonEnglishMatches++
            }
            if (w in PERSIAN_CORE) {
                val pts = if (w in PERSIAN_STRONG) 3 else 1
                persianScore += pts
                if (pts >= 3) strongNonEnglishMatches++
            }
            if (w in SPANISH_CORE) {
                val pts = if (w in SPANISH_STRONG) 2 else 1
                spanishScore += pts
                if (pts >= 2) strongNonEnglishMatches++
            }
            if (w in FRENCH_CORE) {
                val pts = if (w in FRENCH_STRONG) 2 else 1
                frenchScore += pts
                if (pts >= 2) strongNonEnglishMatches++
            }
            if (w in TURKISH_CORE) {
                val pts = if (w in TURKISH_STRONG) 3 else 1
                turkishScore += pts
                if (pts >= 3) strongNonEnglishMatches++
            }
        }

        val ranked = listOf(
            LANGUAGE_ENGLISH to englishScore,
            LANGUAGE_HINDI to hindiScore,
            LANGUAGE_PUNJABI to punjabiScore,
            LANGUAGE_ARABIC to arabicScore,
            LANGUAGE_BENGALI to bengaliScore,
            LANGUAGE_PERSIAN to persianScore,
            LANGUAGE_SPANISH to spanishScore,
            LANGUAGE_FRENCH to frenchScore,
            LANGUAGE_TURKISH to turkishScore
        ).sortedByDescending { it.second }

        val top = ranked[0]
        val runnerUp = ranked[1]

        val minRequiredScore = when {
            isLyrics && tokens.size >= 8 -> 4
            isLyrics -> 3
            top.first == LANGUAGE_ENGLISH -> 3 // Avoid false positives on short 1-word English-looking titles
            strongNonEnglishMatches >= 1 -> 3  // Single high-specificity Romanized signature word (e.g. "Habibi", "Bhalobasha", "Sohneya")
            else -> 2
        }

        if (top.second < minRequiredScore) return null

        // Avoid ambiguous ties when top and runner-up are identical on very low scores
        if (top.second == runnerUp.second && top.second < 4) {
            return null
        }

        return top.first
    }

    private fun countLetters(text: String): Int {
        var count = 0
        for (i in text.indices) {
            if (Character.isLetter(text[i])) count++
        }
        return count
    }
}
