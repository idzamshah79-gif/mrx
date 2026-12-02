package com.mrx.music.ui.replay

import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Redo
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.mrx.music.data.model.Song
import com.mrx.music.ui.haptics.Haptic
import com.mrx.music.ui.haptics.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun PosterStudioScreen(
    candidateSongs: List<Song>,
    currentSong: Song?,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()

    val pool = remember(candidateSongs, currentSong) {
        buildList {
            if (currentSong != null) add(currentSong)
            addAll(candidateSongs)
        }.distinctBy { it.videoId }
    }

    val undoStack = remember {
        PosterUndoStack(
            PosterPolicy.StudioState(
                songs = PosterPolicy.enforceMaxTracks(pool.take(3)),
            ),
        )
    }
    var state by remember { mutableStateOf(undoStack.current) }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var photoBitmap by remember { mutableStateOf<Bitmap?>(null) }
    val artworkBitmaps = remember { mutableStateMapOf<String, Bitmap>() }
    var previewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var exporting by remember { mutableStateOf(false) }

    fun updateState(next: PosterPolicy.StudioState) {
        undoStack.push(next)
        state = next
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) photoUri = uri
    }

    LaunchedEffect(photoUri) {
        val uri = photoUri ?: run {
            photoBitmap = null
            return@LaunchedEffect
        }
        val req = ImageRequest.Builder(context)
            .data(uri)
            .size(1600)
            .allowHardware(false)
            .build()
        photoBitmap = (SingletonImageLoader.get(context).execute(req) as? SuccessResult)?.image?.toBitmap()
    }

    LaunchedEffect(state.songs) {
        state.songs.forEach { song ->
            val url = song.thumbnailUrl ?: return@forEach
            if (!artworkBitmaps.containsKey(song.videoId)) {
                loadBitmap(context, url)?.let { bmp ->
                    artworkBitmaps[song.videoId] = bmp
                }
            }
        }
    }

    LaunchedEffect(state, photoBitmap, artworkBitmaps.size) {
        previewBitmap = withContext(Dispatchers.Default) {
            PosterBitmapRenderer.render(state, photoBitmap, artworkBitmaps.toMap())
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "poster:preview") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "LIVE STUDIO PREVIEW",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row {
                        IconButton(
                            enabled = undoStack.canUndo,
                            onClick = { undoStack.undo()?.let { state = it } },
                        ) {
                            Icon(Icons.Rounded.Undo, contentDescription = "Undo")
                        }
                        IconButton(
                            enabled = undoStack.canRedo,
                            onClick = { undoStack.redo()?.let { state = it } },
                        ) {
                            Icon(Icons.Rounded.Redo, contentDescription = "Redo")
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .aspectRatio(state.aspect.widthPx.toFloat() / state.aspect.heightPx.toFloat())
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black),
                    contentAlignment = Alignment.Center,
                ) {
                    previewBitmap?.let { bmp ->
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Poster Preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        item(key = "poster:photo") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = {
                            photoPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Rounded.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (photoUri == null) "Pick Gallery Photo" else "Replace Photo")
                    }
                    if (photoUri != null) {
                        OutlinedButton(onClick = { photoUri = null }) {
                            Text("Clear")
                        }
                    }
                }

                OutlinedTextField(
                    value = state.customHeadline,
                    onValueChange = { updateState(state.copy(customHeadline = it.take(40))) },
                    label = { Text("Poster Header (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("Zoom (${"%.2fx".format(state.zoom)})", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = state.zoom,
                    onValueChange = { updateState(state.copy(zoom = PosterPolicy.clampZoom(it))) },
                    valueRange = PosterPolicy.MIN_ZOOM..PosterPolicy.MAX_ZOOM,
                )

                Text("Horizontal Pan", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = state.panX,
                    onValueChange = { updateState(state.copy(panX = PosterPolicy.clampPan(it))) },
                    valueRange = -1f..1f,
                )

                Text("Vertical Pan", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = state.panY,
                    onValueChange = { updateState(state.copy(panY = PosterPolicy.clampPan(it))) },
                    valueRange = -1f..1f,
                )

                Text("Card Scale", style = MaterialTheme.typography.labelMedium)
                Slider(
                    value = state.cardScale,
                    onValueChange = { updateState(state.copy(cardScale = PosterPolicy.clampCardScale(it))) },
                    valueRange = PosterPolicy.MIN_SCALE..PosterPolicy.MAX_SCALE,
                )
            }
        }

        item(key = "poster:styles") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("ASPECT RATIO", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipRow(
                    items = PosterPolicy.Aspect.entries,
                    selected = state.aspect,
                    labelOf = { it.label },
                    onSelect = { haptics.play(Haptic.Select); updateState(state.copy(aspect = it)) },
                )

                Text("GLASS LAYOUT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipRow(
                    items = PosterPolicy.GlassLayout.entries,
                    selected = state.layout,
                    labelOf = { it.label },
                    onSelect = { haptics.play(Haptic.Select); updateState(state.copy(layout = it)) },
                )

                Text("GLASS BACKDROP", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipRow(
                    items = PosterPolicy.BackdropTone.entries,
                    selected = state.backdrop,
                    labelOf = { it.label },
                    onSelect = { haptics.play(Haptic.Select); updateState(state.copy(backdrop = it)) },
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Track Numbers", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.showIndexNumbers,
                        onCheckedChange = { updateState(state.copy(showIndexNumbers = it)) },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Show Artists", style = MaterialTheme.typography.bodyMedium)
                    Switch(
                        checked = state.showArtistLine,
                        onCheckedChange = { updateState(state.copy(showArtistLine = it)) },
                    )
                }
            }
        }

        item(key = "poster:songs") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "SONGS ON POSTER (${state.songs.size}/${PosterPolicy.MAX_TRACKS})",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (pool.isEmpty()) {
                    Text(
                        text = "Play songs or open a playlist first to pin up to 5 tracks on your poster.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    pool.take(25).forEach { song ->
                        val checked = state.songs.any { it.videoId == song.videoId }
                        val canAdd = checked || state.songs.size < PosterPolicy.MAX_TRACKS
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = canAdd) {
                                    haptics.play(Haptic.Select)
                                    val nextSongs = if (checked) {
                                        state.songs.filterNot { it.videoId == song.videoId }
                                    } else {
                                        PosterPolicy.enforceMaxTracks(state.songs + song)
                                    }
                                    updateState(state.copy(songs = nextSongs))
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                enabled = canAdd,
                                onCheckedChange = null,
                            )
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = song.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = song.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        item(key = "poster:export") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    enabled = !exporting && previewBitmap != null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        exporting = true
                        scope.launch {
                            val bmp = PosterBitmapRenderer.render(state, photoBitmap, artworkBitmaps.toMap())
                            val ok = saveToGallery(context, bmp, "studio-${System.currentTimeMillis()}", prefix = "mrx-music-poster")
                            exporting = false
                            Toast.makeText(
                                context,
                                if (ok) "Saved PNG to Pictures/MRX Music" else "Could not save PNG",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save PNG")
                }

                FilledTonalButton(
                    enabled = !exporting && previewBitmap != null,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        exporting = true
                        scope.launch {
                            val bmp = PosterBitmapRenderer.render(state, photoBitmap, artworkBitmaps.toMap())
                            val ok = PosterBitmapRenderer.saveJpegToGallery(context, bmp, "${System.currentTimeMillis()}")
                            exporting = false
                            Toast.makeText(
                                context,
                                if (ok) "Saved JPEG to Pictures/MRX Music" else "Could not save JPEG",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save JPG")
                }

                OutlinedButton(
                    enabled = !exporting && previewBitmap != null,
                    onClick = {
                        exporting = true
                        scope.launch {
                            val bmp = PosterBitmapRenderer.render(state, photoBitmap, artworkBitmaps.toMap())
                            val uri = cacheForSharing(context, bmp, "mrx-poster-share.png")
                            exporting = false
                            if (uri != null) {
                                context.startActivity(
                                    android.content.Intent.createChooser(sendIntent(uri), "Share MRX Poster"),
                                )
                            }
                        }
                    },
                ) {
                    Icon(Icons.Rounded.IosShare, contentDescription = "Share Poster")
                }
            }
        }
    }
}

@Composable
private fun <T> ChipRow(
    items: List<T>,
    selected: T,
    labelOf: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.forEach { item ->
            val isSelected = item == selected
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(
                        if (isSelected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
                    )
                    .border(
                        width = 1.dp,
                        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                        shape = RoundedCornerShape(999.dp),
                    )
                    .clickable { onSelect(item) }
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Text(
                    text = labelOf(item),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                )
            }
        }
    }
}
