package com.mrx.music.chords

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.Locale
import kotlin.math.max

/**
 * Guitar chords music theory, ChordPro parser, transposition, capo compensation,
 * and persistent on-device chord-sheet store.
 *
 * Sincerity contract: timestamps are honored ONLY when present in the sheet;
 * MRX never fabricates chord progressions or fake synchronization points.
 */
object ChordEngine {

    enum class GuitarTuning(
        val label: String,
        val openNotes: List<String>,
        val semitoneOffsetFromStandard: List<Int>,
    ) {
        STANDARD("Standard (E A D G B E)", listOf("E", "A", "D", "G", "B", "E"), listOf(0, 0, 0, 0, 0, 0)),
        DROP_D("Drop D (D A D G B E)", listOf("D", "A", "D", "G", "B", "E"), listOf(-2, 0, 0, 0, 0, 0)),
        HALF_STEP_DOWN("Eb Standard (Eb Ab Db Gb Bb Eb)", listOf("Eb", "Ab", "Db", "Gb", "Bb", "Eb"), listOf(-1, -1, -1, -1, -1, -1)),
        OPEN_G("Open G (D G D G B D)", listOf("D", "G", "D", "G", "B", "D"), listOf(-2, -2, 0, 0, 0, -2)),
    }

    data class ChordVoicing(
        val name: String,
        /** 6 strings low-E -> high-E; `-1` muted (x), `0` open (o), `>= 1` absolute fret. */
        val frets: List<Int>,
        /** Finger number 1..4 per string (`0` for open/muted). */
        val fingers: List<Int>,
        val baseFret: Int = 1,
        val barreFret: Int? = null,
    )

    data class ParsedChordToken(
        val chord: String?,
        val lyric: String,
    )

    data class ChordSheetLine(
        val timeMs: Long?,
        val tokens: List<ParsedChordToken>,
        val sectionHeader: String? = null,
    )

    enum class ChordSyncMode {
        TIMESTAMPED,
        MANUAL_UNSYNCED,
    }

    data class ParsedChordSheet(
        val title: String,
        val artist: String,
        val key: String?,
        val tempoBpm: Int?,
        val capo: Int,
        val lines: List<ChordSheetLine>,
        val syncMode: ChordSyncMode,
        val uniqueChords: List<String>,
    )

    private val chromaticSharps = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
    private val noteToSemitone = mapOf(
        "C" to 0, "B#" to 0,
        "C#" to 1, "DB" to 1,
        "D" to 2,
        "D#" to 3, "EB" to 3,
        "E" to 4, "FB" to 4,
        "F" to 5, "E#" to 5,
        "F#" to 6, "GB" to 6,
        "G" to 7,
        "G#" to 8, "AB" to 8,
        "A" to 9,
        "A#" to 10, "BB" to 10,
        "B" to 11, "CB" to 11,
    )

    /** Open/barre canonical fingerings across all core 14 chords + common extensions. */
    private val openVoicings: Map<String, ChordVoicing> = mapOf(
        "C" to ChordVoicing("C", listOf(-1, 3, 2, 0, 1, 0), listOf(0, 3, 2, 0, 1, 0)),
        "Cm" to ChordVoicing("Cm", listOf(-1, 3, 5, 5, 4, 3), listOf(0, 1, 3, 4, 2, 1), baseFret = 3, barreFret = 3),
        "C7" to ChordVoicing("C7", listOf(-1, 3, 2, 3, 1, 0), listOf(0, 3, 2, 4, 1, 0)),
        "Cmaj7" to ChordVoicing("Cmaj7", listOf(-1, 3, 2, 0, 0, 0), listOf(0, 3, 2, 0, 0, 0)),
        "D" to ChordVoicing("D", listOf(-1, -1, 0, 2, 3, 2), listOf(0, 0, 0, 1, 3, 2)),
        "Dm" to ChordVoicing("Dm", listOf(-1, -1, 0, 2, 3, 1), listOf(0, 0, 0, 2, 3, 1)),
        "D7" to ChordVoicing("D7", listOf(-1, -1, 0, 2, 1, 2), listOf(0, 0, 0, 2, 1, 3)),
        "Dmaj7" to ChordVoicing("Dmaj7", listOf(-1, -1, 0, 2, 2, 2), listOf(0, 0, 0, 1, 1, 1)),
        "Dsus4" to ChordVoicing("Dsus4", listOf(-1, -1, 0, 2, 3, 3), listOf(0, 0, 0, 1, 2, 3)),
        "E" to ChordVoicing("E", listOf(0, 2, 2, 1, 0, 0), listOf(0, 2, 3, 1, 0, 0)),
        "Em" to ChordVoicing("Em", listOf(0, 2, 2, 0, 0, 0), listOf(0, 2, 3, 0, 0, 0)),
        "E7" to ChordVoicing("E7", listOf(0, 2, 0, 1, 0, 0), listOf(0, 2, 0, 1, 0, 0)),
        "Em7" to ChordVoicing("Em7", listOf(0, 2, 2, 0, 3, 0), listOf(0, 1, 2, 0, 3, 0)),
        "Esus4" to ChordVoicing("Esus4", listOf(0, 2, 2, 2, 0, 0), listOf(0, 2, 3, 4, 0, 0)),
        "F" to ChordVoicing("F", listOf(1, 3, 3, 2, 1, 1), listOf(1, 3, 4, 2, 1, 1), baseFret = 1, barreFret = 1),
        "Fm" to ChordVoicing("Fm", listOf(1, 3, 3, 1, 1, 1), listOf(1, 3, 4, 1, 1, 1), baseFret = 1, barreFret = 1),
        "Fmaj7" to ChordVoicing("Fmaj7", listOf(-1, -1, 3, 2, 1, 0), listOf(0, 0, 3, 2, 1, 0)),
        "G" to ChordVoicing("G", listOf(3, 2, 0, 0, 0, 3), listOf(2, 1, 0, 0, 0, 3)),
        "Gm" to ChordVoicing("Gm", listOf(3, 5, 5, 3, 3, 3), listOf(1, 3, 4, 1, 1, 1), baseFret = 3, barreFret = 3),
        "G7" to ChordVoicing("G7", listOf(3, 2, 0, 0, 0, 1), listOf(3, 2, 0, 0, 0, 1)),
        "A" to ChordVoicing("A", listOf(-1, 0, 2, 2, 2, 0), listOf(0, 0, 1, 2, 3, 0)),
        "Am" to ChordVoicing("Am", listOf(-1, 0, 2, 2, 1, 0), listOf(0, 0, 2, 3, 1, 0)),
        "A7" to ChordVoicing("A7", listOf(-1, 0, 2, 0, 2, 0), listOf(0, 0, 2, 0, 3, 0)),
        "Am7" to ChordVoicing("Am7", listOf(-1, 0, 2, 0, 1, 0), listOf(0, 0, 2, 0, 1, 0)),
        "Asus2" to ChordVoicing("Asus2", listOf(-1, 0, 2, 2, 0, 0), listOf(0, 0, 1, 2, 0, 0)),
        "B" to ChordVoicing("B", listOf(-1, 2, 4, 4, 4, 2), listOf(0, 1, 2, 3, 4, 1), baseFret = 2, barreFret = 2),
        "Bm" to ChordVoicing("Bm", listOf(-1, 2, 4, 4, 3, 2), listOf(0, 1, 3, 4, 2, 1), baseFret = 2, barreFret = 2),
        "B7" to ChordVoicing("B7", listOf(-1, 2, 1, 2, 0, 2), listOf(0, 2, 1, 3, 0, 4)),
        "Bm7" to ChordVoicing("Bm7", listOf(-1, 2, 4, 2, 3, 2), listOf(0, 1, 3, 1, 2, 1), baseFret = 2, barreFret = 2),
        "F#" to ChordVoicing("F#", listOf(2, 4, 4, 3, 2, 2), listOf(1, 3, 4, 2, 1, 1), baseFret = 2, barreFret = 2),
        "F#m" to ChordVoicing("F#m", listOf(2, 4, 4, 2, 2, 2), listOf(1, 3, 4, 1, 1, 1), baseFret = 2, barreFret = 2),
        "Bb" to ChordVoicing("Bb", listOf(-1, 1, 3, 3, 3, 1), listOf(0, 1, 2, 3, 4, 1), baseFret = 1, barreFret = 1),
    )

    val corePaletteChords: List<String> = listOf(
        "C", "Cm", "D", "Dm", "E", "Em", "F", "Fm", "G", "Gm", "A", "Am", "B", "Bm",
        "Cmaj7", "D7", "Em7", "Fmaj7", "G7", "Am7", "Bm7",
    )

    fun normalizeChordSymbol(raw: String): String {
        val cleaned = raw.trim().replace('♯', '#').replace('♭', 'b')
        if (cleaned.isEmpty()) return cleaned
        val root = cleaned.take(1).uppercase(Locale.ROOT)
        val accidental = cleaned.getOrNull(1)?.takeIf { it == '#' || it == 'b' }?.toString().orEmpty()
        val tailStart = 1 + accidental.length
        val main = root + accidental + cleaned.substring(tailStart).substringBefore('/')
        val bassPart = if ('/' in cleaned) {
            val bass = cleaned.substringAfter('/')
            "/" + normalizeRoot(bass)
        } else {
            ""
        }
        return main + bassPart
    }

    private fun normalizeRoot(token: String): String {
        val trimmed = token.trim().replace('♯', '#').replace('♭', 'b')
        if (trimmed.isEmpty()) return trimmed
        val first = trimmed[0].uppercaseChar()
        val acc = trimmed.getOrNull(1)?.takeIf { it == '#' || it == 'b' }?.toString().orEmpty()
        return "$first$acc"
    }

    /**
     * Transposes a chord symbol by [semitones] (positive up, negative down),
     * preserving chord qualities and slash bass notes (`C/G` -> `D/A` for +2).
     */
    fun transposeChord(chord: String, semitones: Int): String {
        val normalized = normalizeChordSymbol(chord)
        if (normalized.isEmpty()) return normalized
        val shift = ((semitones % 12) + 12) % 12
        if (shift == 0) return normalized

        val slashParts = normalized.split('/', limit = 2)
        val transposedMain = transposeSingleRoot(slashParts[0], shift)
        return if (slashParts.size == 2 && slashParts[1].isNotBlank()) {
            "$transposedMain/${transposeSingleRoot(slashParts[1], shift)}"
        } else {
            transposedMain
        }
    }

    private fun transposeSingleRoot(part: String, shift: Int): String {
        val (root, suffix) = splitRootAndSuffix(part) ?: return part
        val idx = noteToSemitone[root.uppercase(Locale.ROOT)] ?: return part
        val next = chromaticSharps[(idx + shift) % 12]
        return next + suffix
    }

    private fun splitRootAndSuffix(chord: String): Pair<String, String>? {
        val trimmed = chord.trim()
        if (trimmed.isEmpty()) return null
        val letter = trimmed[0].uppercaseChar()
        if (letter !in 'A'..'G') return null
        val hasAccidental = trimmed.getOrNull(1) == '#' || trimmed.getOrNull(1) == 'b'
        val rootLen = if (hasAccidental) 2 else 1
        return trimmed.substring(0, rootLen) to trimmed.substring(rootLen)
    }

    /**
     * Computes a playable guitar [ChordVoicing] for [chord] after applying
     * [transposeSemitones] and [capo] under [tuning].
     */
    fun lookupVoicing(
        chord: String,
        transposeSemitones: Int = 0,
        capo: Int = 0,
        tuning: GuitarTuning = GuitarTuning.STANDARD,
    ): ChordVoicing? {
        val soundingChord = transposeChord(chord, transposeSemitones)
        val shapeChord = if (capo > 0) transposeChord(soundingChord, -capo) else soundingChord
        val keyNoBass = shapeChord.substringBefore('/')
        val canonicalKey = normalizeCanonicalAlias(keyNoBass)

        val base = openVoicings[canonicalKey]
            ?: buildMovableVoicing(canonicalKey, soundingChord)
            ?: return null

        val shiftedFrets = base.frets.mapIndexed { idx, fret ->
            if (fret < 0) -1 else max(0, fret - tuning.semitoneOffsetFromStandard[idx])
        }
        val minPositive = shiftedFrets.filter { it > 0 }.minOrNull() ?: 1
        val adjustedBaseFret = if (shiftedFrets.any { it > 4 }) minPositive else 1

        return base.copy(
            name = soundingChord,
            frets = shiftedFrets,
            baseFret = adjustedBaseFret,
        )
    }

    private fun normalizeCanonicalAlias(chord: String): String {
        val (root, suffix) = splitRootAndSuffix(chord) ?: return chord
        val semi = noteToSemitone[root.uppercase(Locale.ROOT)] ?: return chord
        val preferred = when (semi) {
            10 -> "Bb"
            else -> chromaticSharps[semi]
        }
        return preferred + suffix
    }

    private fun buildMovableVoicing(canonicalKey: String, displayName: String): ChordVoicing? {
        val (root, suffix) = splitRootAndSuffix(canonicalKey) ?: return null
        val targetSemi = noteToSemitone[root.uppercase(Locale.ROOT)] ?: return null
        val isMinor = suffix.startsWith("m", ignoreCase = false) && !suffix.startsWith("maj", ignoreCase = true)
        val isDom7 = suffix.endsWith("7") && !suffix.endsWith("maj7")

        val eBasedOffset = (targetSemi - 4 + 12) % 12
        val aBasedOffset = (targetSemi - 9 + 12) % 12

        return if (aBasedOffset in 1..6) {
            val baseFret = aBasedOffset
            val frets = when {
                isMinor && isDom7 -> listOf(-1, baseFret, baseFret + 2, baseFret, baseFret + 1, baseFret)
                isMinor -> listOf(-1, baseFret, baseFret + 2, baseFret + 2, baseFret + 1, baseFret)
                isDom7 -> listOf(-1, baseFret, baseFret + 2, baseFret, baseFret + 2, baseFret)
                else -> listOf(-1, baseFret, baseFret + 2, baseFret + 2, baseFret + 2, baseFret)
            }
            val fingers = when {
                isMinor -> listOf(0, 1, 3, 4, 2, 1)
                else -> listOf(0, 1, 2, 3, 4, 1)
            }
            ChordVoicing(displayName, frets, fingers, baseFret = baseFret, barreFret = baseFret)
        } else {
            val baseFret = if (eBasedOffset == 0) 12 else eBasedOffset
            val frets = when {
                isMinor && isDom7 -> listOf(baseFret, baseFret + 2, baseFret, baseFret, baseFret, baseFret)
                isMinor -> listOf(baseFret, baseFret + 2, baseFret + 2, baseFret, baseFret, baseFret)
                isDom7 -> listOf(baseFret, baseFret + 2, baseFret, baseFret + 1, baseFret, baseFret)
                else -> listOf(baseFret, baseFret + 2, baseFret + 2, baseFret + 1, baseFret, baseFret)
            }
            val fingers = when {
                isMinor -> listOf(1, 3, 4, 1, 1, 1)
                else -> listOf(1, 3, 4, 2, 1, 1)
            }
            ChordVoicing(displayName, frets, fingers, baseFret = baseFret, barreFret = baseFret)
        }
    }

    /**
     * Parses ChordPro markup including metadata directives (`{title:...}`, `{artist:...}`,
     * `{key:...}`, `{capo:...}`, `{tempo:...}`), optional LRC-style line timestamps `[00:24.50]`,
     * and inline chord markers `[Am]`.
     */
    fun parseChordPro(
        raw: String,
        fallbackTitle: String = "",
        fallbackArtist: String = "",
    ): ParsedChordSheet {
        var title = fallbackTitle
        var artist = fallbackArtist
        var key: String? = null
        var tempoBpm: Int? = null
        var capo = 0
        var hasTimestamp = false
        val unique = LinkedHashSet<String>()
        val lines = mutableListOf<ChordSheetLine>()

        for (rawLine in raw.lineSequence()) {
            var line = rawLine.trimEnd()
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                lines += ChordSheetLine(timeMs = null, tokens = emptyList())
                continue
            }
            if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
                val directive = trimmed.substring(1, trimmed.length - 1)
                val name = directive.substringBefore(':').lowercase(Locale.ROOT).trim()
                val value = directive.substringAfter(':', "").trim()
                when (name) {
                    "t", "title" -> if (value.isNotEmpty()) title = value
                    "st", "subtitle", "artist", "a" -> if (value.isNotEmpty()) artist = value
                    "key" -> if (value.isNotEmpty()) key = value
                    "tempo", "bpm" -> tempoBpm = value.toIntOrNull()
                    "capo" -> capo = value.toIntOrNull()?.coerceIn(0, 11) ?: capo
                    "soc", "start_of_chorus" -> lines += ChordSheetLine(null, emptyList(), sectionHeader = "Chorus")
                    "sov", "start_of_verse" -> lines += ChordSheetLine(null, emptyList(), sectionHeader = value.ifEmpty { "Verse" })
                    "sob", "start_of_bridge" -> lines += ChordSheetLine(null, emptyList(), sectionHeader = "Bridge")
                    "c", "comment" -> if (value.isNotEmpty()) lines += ChordSheetLine(null, emptyList(), sectionHeader = value)
                }
                continue
            }

            if (trimmed.startsWith("[") && trimmed.endsWith("]") && !trimmed.contains("][") && isSectionLabel(trimmed)) {
                lines += ChordSheetLine(null, emptyList(), sectionHeader = trimmed.substring(1, trimmed.length - 1))
                continue
            }

            var lineTimeMs: Long? = null
            val tsMatch = LINE_TIMESTAMP_REGEX.find(trimmed)
            if (tsMatch != null) {
                val mins = tsMatch.groupValues[1].toLongOrNull() ?: 0L
                val secs = tsMatch.groupValues[2].toLongOrNull() ?: 0L
                val millisPart = tsMatch.groupValues[3]
                val millis = when (millisPart.length) {
                    0 -> 0L
                    1 -> millisPart.toLong() * 100L
                    2 -> millisPart.toLong() * 10L
                    else -> millisPart.take(3).toLong()
                }
                lineTimeMs = mins * 60_000L + secs * 1_000L + millis
                hasTimestamp = true
                line = trimmed.substring(tsMatch.range.last + 1)
            }

            val tokens = parseInlineTokens(line)
            tokens.mapNotNull { it.chord }.forEach { unique += it }
            lines += ChordSheetLine(timeMs = lineTimeMs, tokens = tokens)
        }

        return ParsedChordSheet(
            title = title,
            artist = artist,
            key = key,
            tempoBpm = tempoBpm,
            capo = capo,
            lines = lines,
            syncMode = if (hasTimestamp) ChordSyncMode.TIMESTAMPED else ChordSyncMode.MANUAL_UNSYNCED,
            uniqueChords = unique.toList(),
        )
    }

    /** Returns the index of the active timestamped line for [positionMs], or `-1` if unsynced/before first timestamp. */
    fun activeLineIndex(sheet: ParsedChordSheet, positionMs: Long): Int {
        if (sheet.syncMode != ChordSyncMode.TIMESTAMPED || positionMs < 0L) return -1
        var active = -1
        for (i in sheet.lines.indices) {
            val t = sheet.lines[i].timeMs ?: continue
            if (t <= positionMs) active = i else break
        }
        return active
    }

    private fun isSectionLabel(bracketed: String): Boolean {
        val inner = bracketed.substring(1, bracketed.length - 1).trim().lowercase(Locale.ROOT)
        return inner.startsWith("verse") || inner.startsWith("chorus") ||
            inner.startsWith("bridge") || inner.startsWith("intro") ||
            inner.startsWith("outro") || inner.startsWith("pre-chorus")
    }

    private fun parseInlineTokens(line: String): List<ParsedChordToken> {
        val result = mutableListOf<ParsedChordToken>()
        var cursor = 0
        for (match in INLINE_CHORD_REGEX.findAll(line)) {
            if (match.range.first > cursor) {
                val preceding = line.substring(cursor, match.range.first)
                if (preceding.isNotEmpty()) {
                    result += ParsedChordToken(chord = null, lyric = preceding)
                }
            }
            val chord = normalizeChordSymbol(match.groupValues[1])
            val afterStart = match.range.last + 1
            val nextBracket = line.indexOf('[', afterStart)
            val lyricSlice = if (nextBracket >= 0) {
                line.substring(afterStart, nextBracket)
            } else {
                line.substring(afterStart)
            }
            result += ParsedChordToken(chord = chord, lyric = lyricSlice)
            cursor = if (nextBracket >= 0) nextBracket else line.length
        }
        if (cursor < line.length) {
            result += ParsedChordToken(chord = null, lyric = line.substring(cursor))
        }
        return result
    }

    private val LINE_TIMESTAMP_REGEX = Regex("^\\[(\\d{1,2}):(\\d{2})(?:\\.(\\d{1,3}))?]\\s*")
    private val INLINE_CHORD_REGEX = Regex("\\[([A-G][#b♯♭]?[^\\]]{0,10})]")
}

/**
 * Stores user-created/edited ChordPro sheets permanently in `filesDir/chords/`.
 * Separated cleanly from disposable caches so Cache Cleanup never deletes saved chord charts.
 */
object ChordSheetStore {
    private lateinit var rootDir: File
    private val _sheets = MutableStateFlow<Map<String, String>>(emptyMap())
    val sheets: StateFlow<Map<String, String>> = _sheets.asStateFlow()

    fun init(context: Context) {
        rootDir = File(context.filesDir, "chords").apply { mkdirs() }
        val loaded = LinkedHashMap<String, String>()
        rootDir.listFiles { file -> file.isFile && file.extension == "cho" }?.forEach { file ->
            runCatching { loaded[file.nameWithoutExtension] = file.readText() }
        }
        _sheets.value = loaded
    }

    fun get(trackKey: String): String? = _sheets.value[safeKey(trackKey)]

    fun save(trackKey: String, chordProText: String) {
        val key = safeKey(trackKey)
        if (this::rootDir.isInitialized) {
            rootDir.mkdirs()
            File(rootDir, "$key.cho").writeText(chordProText)
        }
        _sheets.value = _sheets.value + (key to chordProText)
    }

    fun delete(trackKey: String) {
        val key = safeKey(trackKey)
        if (this::rootDir.isInitialized) {
            File(rootDir, "$key.cho").delete()
        }
        _sheets.value = _sheets.value - key
    }

    fun directorySizeBytes(): Long {
        if (!this::rootDir.isInitialized || !rootDir.isDirectory) return 0L
        return rootDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    private fun safeKey(trackKey: String): String =
        trackKey.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "untitled" }
}
