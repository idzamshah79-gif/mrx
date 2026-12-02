package com.mrx.music.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mrx.music.BuildConfig
import com.mrx.music.data.AppUpdateChecker
import com.mrx.music.data.StorageManager
import com.mrx.music.ui.icons.SfIcons
import kotlinx.coroutines.launch

@Composable
fun StorageManagementScreen(
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<StorageManager.StorageSummary?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmClearAll by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        summary = StorageManager.inspect(context)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        val current = summary

        item(key = "storage:overview") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "ON-DEVICE MRX FOOTPRINT",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val cacheTotal = current?.totalClearableCacheBytes ?: 0L
                val deviceTotal = (current?.deviceTotalBytes ?: 1L).coerceAtLeast(1L)
                val usedByMrx = cacheTotal + (current?.downloadedStorageBytes ?: 0L) + (current?.savedChordSheetsBytes ?: 0L)
                Text(
                    text = "${StorageManager.formatBytes(usedByMrx)} used by MRX Music",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (current != null) {
                    Text(
                        text = "${StorageManager.formatBytes(current.deviceFreeBytes)} free of ${StorageManager.formatBytes(current.deviceTotalBytes)} internal storage",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    LinearProgressIndicator(
                        progress = { ((deviceTotal - current.deviceFreeBytes).toFloat() / deviceTotal.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp)),
                    )
                }
            }
        }

        item(key = "storage:caches") {
            SettingsGroup(
                header = "Disposable Caches",
                footer = "Clearing temporary artwork, Canvas clips, or audio cache never removes Downloads, Playlists, Chords, or Listening Streaks.",
            ) {
                SettingsRow(
                    icon = SfIcons.GraphicEq,
                    title = "Streamed Audio Cache",
                    subtitle = "Speeds up instant replay & offline seek",
                    value = current?.let { StorageManager.formatBytes(it.audioCacheBytes) } ?: "...",
                )
                RowDivider()
                SettingsRow(
                    icon = SfIcons.Appearance,
                    title = "Artwork Image Cache",
                    value = current?.let { StorageManager.formatBytes(it.artworkCacheBytes) } ?: "...",
                )
                RowDivider()
                SettingsRow(
                    icon = SfIcons.Video,
                    title = "Canvas Motion Cache",
                    value = current?.let { StorageManager.formatBytes(it.canvasCacheBytes) } ?: "...",
                )
                RowDivider()
                SettingsRow(
                    icon = SfIcons.Apps,
                    title = "Shared Exports & Update APKs",
                    value = current?.let { StorageManager.formatBytes(it.shareAndUpdateCacheBytes) } ?: "...",
                )
            }
        }

        item(key = "storage:actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        busy = true
                        scope.launch {
                            summary = StorageManager.clearVisualAndTempCaches(context)
                            busy = false
                            Toast.makeText(context, "Temporary caches cleared", Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Text("Clear Safe Temp Cache")
                }
                OutlinedButton(
                    enabled = !busy,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    onClick = { confirmClearAll = true },
                ) {
                    Text("Clear All Caches")
                }
            }
        }

        item(key = "storage:protected") {
            SettingsGroup(
                header = "Protected Personal Data",
                footer = "Always preserved across cache sweeps and app updates.",
            ) {
                SettingsRow(
                    icon = SfIcons.Download,
                    title = "Offline Downloads",
                    subtitle = "${current?.downloadedTracksCount ?: 0} saved tracks",
                    value = current?.let { StorageManager.formatBytes(it.downloadedStorageBytes) } ?: "...",
                )
                RowDivider()
                SettingsRow(
                    icon = SfIcons.LibraryMusic,
                    title = "Playlists & Favorites",
                    value = "${current?.savedPlaylistsCount ?: 0} playlists",
                )
                RowDivider()
                SettingsRow(
                    icon = SfIcons.Draw,
                    title = "Saved Guitar ChordPro Sheets",
                    value = current?.let { StorageManager.formatBytes(it.savedChordSheetsBytes) } ?: "...",
                )
            }
        }

        item(key = "storage:updater") {
            SettingsGroup(
                header = "App Build & Updates",
                footer = "Official MRX Music signed builds check integrity before opening the Android package installer.",
            ) {
                SettingsRow(
                    icon = SfIcons.Upgrade,
                    title = "Installed Version",
                    subtitle = BuildConfig.APPLICATION_ID,
                    value = "v${BuildConfig.VERSION_NAME}",
                    onClick = {
                        scope.launch {
                            val hasUpdate = AppUpdateChecker.checkNow(context)
                            if (!hasUpdate) {
                                Toast.makeText(context, "MRX Music v${BuildConfig.VERSION_NAME} is up to date", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (confirmClearAll) {
        AlertDialog(
            onDismissRequest = { confirmClearAll = false },
            title = { Text("Clear all caches?") },
            text = {
                Text("This clears streamed audio cache, artwork, Canvas clips, and temporary APK files. Your Downloads, playlists, chords, and listening streaks stay safe.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        confirmClearAll = false
                        busy = true
                        scope.launch {
                            StorageManager.clearAllCaches(context) {
                                scope.launch {
                                    summary = StorageManager.inspect(context)
                                    busy = false
                                    Toast.makeText(context, "All caches cleared", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClearAll = false }) {
                    Text("Cancel")
                }
            },
        )
    }
}
