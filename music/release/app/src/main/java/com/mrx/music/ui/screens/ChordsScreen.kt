package com.mrx.music.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mrx.music.chords.ChordEngine
import com.mrx.music.chords.ChordSheetStore
import com.mrx.music.data.lyrics.LyricsRepository
import com.mrx.music.data.model.Song
import com.mrx.music.ui.components.isGlassSupported
import com.mrx.music.ui.components.liquidGlass
import com.mrx.music.ui.haptics.Haptic
import com.mrx.music.ui.haptics.rememberHaptics
import com.mrx.music.ui.icons.SfIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChordsScreen(
    song: Song?,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val savedSheets by ChordSheetStore.sheets.collectAsStateWithLifecycle()

    val trackKey = song?.videoId?.takeIf { it.isNotBlank() } ?: "reference"
    val rawSheet = savedSheets[trackKey]

    var transpose by remember(trackKey) { mutableIntStateOf(0) }
    var capo by remember(trackKey) { mutableIntStateOf(0) }
    var tuning by remember { mutableStateOf(ChordEngine.GuitarTuning.STANDARD) }
    var manualAutoScroll by remember { mutableStateOf(false) }
    var selectedChord by remember(trackKey) { mutableStateOf("C") }
    var editorOpen by remember { mutableStateOf(false) }
    var editorDraft by remember(rawSheet, trackKey) { mutableStateOf(rawSheet.orEmpty()) }
    var fetchingLyrics by remember { mutableStateOf(false) }

    val parsed = remember(rawSheet, song?.title, song?.artist) {
        rawSheet?.takeIf { it.isNotBlank() }?.let {
            ChordEngine.parseChordPro(
                raw = it,
                fallbackTitle = song?.title.orEmpty(),
                fallbackArtist = song?.artist.orEmpty(),
            )
        }
    }

    LaunchedEffect(parsed?.capo) {
        if (parsed != null && capo == 0 && parsed.capo > 0) {
            capo = parsed.capo
        }
        val firstChord = parsed?.uniqueChords?.firstOrNull()
        if (firstChord != null) selectedChord = firstChord
    }

    val sheetListState = rememberLazyListState()
    val activeTimestampedIdx = remember(parsed, positionMs) {
        parsed?.let { ChordEngine.activeLineIndex(it, positionMs) } ?: -1
    }

    LaunchedEffect(activeTimestampedIdx) {
        if (activeTimestampedIdx >= 0) {
            sheetListState.animateScrollToItem(activeTimestampedIdx)
        }
    }

    LaunchedEffect(manualAutoScroll, isPlaying, parsed?.syncMode) {
        if (!manualAutoScroll || parsed == null) return@LaunchedEffect
        if (parsed.syncMode == ChordEngine.ChordSyncMode.TIMESTAMPED) return@LaunchedEffect
        while (manualAutoScroll) {
            delay(2_200L)
            if (isPlaying || song == null) {
                val next = (sheetListState.firstVisibleItemIndex + 1).coerceAtMost(
                    (parsed.lines.size - 1).coerceAtLeast(0),
                )
                sheetListState.animateScrollToItem(next)
            }
        }
    }

    val paletteChords = remember(parsed) {
        val fromSheet = parsed?.uniqueChords.orEmpty()
        (fromSheet + ChordEngine.corePaletteChords).distinct()
    }

    val cardShape = RoundedCornerShape(22.dp)
    val glassSurfaceModifier = if (isGlassSupported()) {
        Modifier.liquidGlass(shape = cardShape)
    } else {
        Modifier
            .clip(cardShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), cardShape)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "chords:header") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .then(glassSurfaceModifier)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = song?.title ?: "Guitar Chords Studio",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = song?.artist?.takeIf { it.isNotBlank() } ?: "ChordPro Charts & Fretboard Reference",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val syncBadgeText = when {
                        parsed == null -> "Reference Library"
                        parsed.syncMode == ChordEngine.ChordSyncMode.TIMESTAMPED -> "Synchronized"
                        else -> "Manual Scroll"
                    }
                    val syncColor = if (parsed?.syncMode == ChordEngine.ChordSyncMode.TIMESTAMPED) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(syncColor.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = syncBadgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = syncColor,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // Transpose & Capo controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StepperChip(
                        label = "Transpose",
                        valueText = if (transpose >= 0) "+$transpose" else "$transpose",
                        onMinus = { haptics.play(Haptic.Select); transpose = (transpose - 1).coerceAtLeast(-6) },
                        onPlus = { haptics.play(Haptic.Select); transpose = (transpose + 1).coerceAtMost(6) },
                        modifier = Modifier.weight(1f),
                    )
                    StepperChip(
                        label = "Capo",
                        valueText = if (capo == 0) "Off" else "Fret $capo",
                        onMinus = { haptics.play(Haptic.Select); capo = (capo - 1).coerceAtLeast(0) },
                        onPlus = { haptics.play(Haptic.Select); capo = (capo + 1).coerceAtMost(7) },
                        modifier = Modifier.weight(1f),
                    )
                }

                // Tuning selector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ChordEngine.GuitarTuning.entries.forEach { option ->
                        val active = tuning == option
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
                                    else MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                    shape = RoundedCornerShape(999.dp),
                                )
                                .clickable {
                                    haptics.play(Haptic.Select)
                                    tuning = option
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = option.label.substringBefore(" ("),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            editorDraft = rawSheet ?: buildBlankTemplate(song)
                            editorOpen = true
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(SfIcons.Pencil, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (rawSheet == null) "Add ChordPro Sheet" else "Edit Sheet")
                    }
                    if (parsed != null && parsed.syncMode == ChordEngine.ChordSyncMode.MANUAL_UNSYNCED) {
                        OutlinedButton(
                            onClick = { manualAutoScroll = !manualAutoScroll },
                        ) {
                            Text(if (manualAutoScroll) "Stop Scroll" else "Auto Scroll")
                        }
                    }
                }
            }
        }

        // Featured Interactive Diagram + Core 14+ Chord Switcher
        item(key = "chords:diagram") {
            val activeVoicing = remember(selectedChord, transpose, capo, tuning) {
                ChordEngine.lookupVoicing(selectedChord, transpose, capo, tuning)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "FRETBOARD DIAGRAM",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
                if (activeVoicing != null) {
                    FretboardCard(voicing = activeVoicing, tuning = tuning)
                }

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(paletteChords, key = { it }) { chordName ->
                        val transposedLabel = ChordEngine.transposeChord(chordName, transpose)
                        val isSelected = selectedChord == chordName
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                )
                                .clickable {
                                    haptics.play(Haptic.Select)
                                    selectedChord = chordName
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(
                                text = transposedLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }

        // Chord Sheet Body (or honest empty notice prompting user to paste/edit real ChordPro)
        if (parsed == null) {
            item(key = "chords:empty") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(cardShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "No ChordPro sheet saved for this track yet",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "MRX Music never fabricates or guesses chord progressions. Import your ChordPro chart or pull real lyrics lines to annotate chords yourself — every fretboard diagram above works offline right away.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (song != null) {
                        Button(
                            enabled = !fetchingLyrics,
                            onClick = {
                                fetchingLyrics = true
                                scope.launch {
                                    val found = runCatching {
                                        LyricsRepository.lyrics(
                                            videoId = song.videoId,
                                            title = song.title,
                                            artist = song.artist,
                                            durationMs = durationMs.coerceAtLeast(180_000L),
                                            album = song.albumName,
                                        )
                                    }.getOrNull()
                                    fetchingLyrics = false
                                    val lines = found?.lines.orEmpty()
                                    editorDraft = buildString {
                                        appendLine("{title:${song.title}}")
                                        appendLine("{artist:${song.artist}}")
                                        appendLine()
                                        if (lines.isEmpty()) {
                                            appendLine("# Paste ChordPro markers like [Am]Words [G]here")
                                        } else {
                                            lines.take(40).forEach { line ->
                                                if (line.timeMs > 0L) {
                                                    val mins = line.timeMs / 60_000L
                                                    val secs = (line.timeMs % 60_000L) / 1000.0
                                                    append("[%02d:%05.2f]".format(java.util.Locale.US, mins, secs))
                                                }
                                                appendLine(line.text)
                                            }
                                        }
                                    }
                                    editorOpen = true
                                }
                            },
                        ) {
                            Text(if (fetchingLyrics) "Loading Lyrics..." else "Start Template from Lyrics")
                        }
                    }
                }
            }
        } else {
            item(key = "chords:sheet") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(cardShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    parsed.lines.forEachIndexed { idx, line ->
                        if (line.sectionHeader != null) {
                            Text(
                                text = line.sectionHeader.uppercase(java.util.Locale.ROOT),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        } else if (line.tokens.isEmpty()) {
                            Spacer(Modifier.height(6.dp))
                        } else {
                            val isActive = idx == activeTimestampedIdx
                            FlowRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isActive) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                        else Color.Transparent,
                                    )
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                line.tokens.forEach { token ->
                                    Column {
                                        if (token.chord != null) {
                                            val displayed = ChordEngine.transposeChord(token.chord, transpose)
                                            Text(
                                                text = displayed,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(6.dp))
                                                    .clickable {
                                                        haptics.play(Haptic.Select)
                                                        selectedChord = token.chord
                                                    }
                                                    .padding(end = 4.dp),
                                            )
                                        } else {
                                            Text(
                                                text = " ",
                                                style = MaterialTheme.typography.labelMedium,
                                            )
                                        }
                                        if (token.lyric.isNotEmpty()) {
                                            Text(
                                                text = token.lyric,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (isActive) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editorOpen) {
        AlertDialog(
            onDismissRequest = { editorOpen = false },
            title = { Text("ChordPro Chart") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Use [Am], [C], [G/B] inline chords and optional [mm:ss.xx] line timestamps.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = editorDraft,
                        onValueChange = { editorDraft = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                        textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (editorDraft.isBlank()) {
                            ChordSheetStore.delete(trackKey)
                        } else {
                            ChordSheetStore.save(trackKey, editorDraft)
                        }
                        editorOpen = false
                    },
                ) {
                    Text("Save Chart")
                }
            },
            dismissButton = {
                Row {
                    if (rawSheet != null) {
                        TextButton(onClick = { ChordSheetStore.delete(trackKey); editorOpen = false }) {
                            Text("Delete")
                        }
                    }
                    TextButton(onClick = { editorOpen = false }) {
                        Text("Cancel")
                    }
                }
            },
        )
    }
}

@Composable
private fun StepperChip(
    label: String,
    valueText: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.5f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        IconButton(onClick = onMinus, modifier = Modifier.size(32.dp)) {
            Text("-", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(valueText, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        }
        IconButton(onClick = onPlus, modifier = Modifier.size(32.dp)) {
            Text("+", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun FretboardCard(
    voicing: ChordEngine.ChordVoicing,
    tuning: ChordEngine.GuitarTuning,
) {
    val accent = MaterialTheme.colorScheme.primary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val mutedColor = MaterialTheme.colorScheme.onSurfaceVariant

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Column(
            modifier = Modifier.width(156.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Open/muted markers row above nut
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                voicing.frets.forEach { fret ->
                    val symbol = when {
                        fret < 0 -> "×"
                        fret == 0 -> "○"
                        else -> " "
                    }
                    Text(
                        text = symbol,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (fret < 0) mutedColor else accent,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                val strings = 6
                val fretRows = 5
                val colW = size.width / (strings - 1)
                val rowH = size.height / fretRows

                // Strings
                for (s in 0 until strings) {
                    val x = s * colW
                    drawLine(
                        color = mutedColor.copy(alpha = 0.55f),
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = 2.2f,
                    )
                }
                // Nut + Frets
                for (f in 0..fretRows) {
                    val y = f * rowH
                    drawLine(
                        color = if (f == 0 && voicing.baseFret == 1) onSurface else mutedColor.copy(alpha = 0.45f),
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = if (f == 0 && voicing.baseFret == 1) 7f else 2f,
                    )
                }
                // Barre indicator
                val barre = voicing.barreFret
                if (barre != null) {
                    val rel = barre - voicing.baseFret + 1
                    if (rel in 1..fretRows) {
                        val firstIdx = voicing.frets.indexOfFirst { it == barre }
                        val lastIdx = voicing.frets.indexOfLast { it == barre }
                        if (firstIdx >= 0 && lastIdx > firstIdx) {
                            val leftX = firstIdx * colW
                            val rightX = lastIdx * colW
                            val cy = (rel - 0.5f) * rowH
                            drawRoundRect(
                                color = accent.copy(alpha = 0.28f),
                                topLeft = Offset(leftX - 8f, cy - 11f),
                                size = Size((rightX - leftX) + 16f, 22f),
                                cornerRadius = CornerRadius(12f, 12f),
                            )
                        }
                    }
                }
                // Finger dots
                voicing.frets.forEachIndexed { stringIdx, fret ->
                    if (fret > 0) {
                        val rel = fret - voicing.baseFret + 1
                        if (rel in 1..fretRows) {
                            val cx = stringIdx * colW
                            val cy = (rel - 0.5f) * rowH
                            drawCircle(
                                color = accent,
                                radius = 12f,
                                center = Offset(cx, cy),
                            )
                        }
                    }
                }
            }
            Text(
                text = tuning.openNotes.joinToString(" "),
                style = MaterialTheme.typography.labelSmall,
                color = mutedColor,
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = voicing.name,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            if (voicing.baseFret > 1) {
                Text(
                    text = "Position: Fret ${voicing.baseFret}",
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Text(
                text = "Frets: " + voicing.frets.joinToString(" ") { if (it < 0) "x" else it.toString() },
                style = MaterialTheme.typography.bodySmall,
                color = mutedColor,
            )
            Text(
                text = "Fingers: " + voicing.fingers.joinToString(" ") { if (it == 0) "-" else it.toString() },
                style = MaterialTheme.typography.bodySmall,
                color = mutedColor,
            )
        }
    }
}

private fun buildBlankTemplate(song: Song?): String = buildString {
    if (song != null) {
        appendLine("{title:${song.title}}")
        if (song.artist.isNotBlank()) appendLine("{artist:${song.artist}}")
    } else {
        appendLine("{title:Custom Song}")
    }
    appendLine("{tempo:100}")
    appendLine("{soc}")
    appendLine("[C]Write lyrics with [G]inline chords [Am]above any [F]syllable")
}
