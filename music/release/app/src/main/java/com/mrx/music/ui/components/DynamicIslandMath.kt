package com.mrx.music.ui.components

import com.mrx.music.playback.AudioOutputStatus
import java.util.Locale

/**
 * Pure formatting and seek-clamping helpers for [DynamicIslandOverlay].
 * Kept framework-free so edge cases can be verified directly under JVM unit tests.
 */
object DynamicIslandMath {
    private const val DEFAULT_END_GUARD_MS = 500L

    /** Returns normalized playback progress in `[0f, 1f]`. */
    fun computeProgress(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L || positionMs <= 0L) return 0f
        if (positionMs >= durationMs) return 1f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    /** Formats a millisecond timestamp as `m:ss` (or `h:mm:ss` when 1 hour or longer). */
    fun formatTimestamp(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    /**
     * Converts a normalized `[0f, 1f]` scrubber fraction to a clamped seek position
     * that stops [endGuardMs] short of track end so scrubbing near 100% does not accidentally skip.
     */
    fun seekTargetMs(
        fraction: Float,
        durationMs: Long,
        endGuardMs: Long = DEFAULT_END_GUARD_MS,
    ): Long {
        if (durationMs <= 0L) return 0L
        val maxTarget = (durationMs - endGuardMs).coerceAtLeast(0L)
        return (fraction.coerceIn(0f, 1f) * durationMs).toLong().coerceIn(0L, maxTarget)
    }

    /** Builds a compact, icon-free summary of the active Android audio output route. */
    fun formatRouteSummary(snapshot: AudioOutputStatus.Snapshot): String {
        val device = snapshot.deviceName.trim().ifEmpty { "System default" }
        return when {
            snapshot.isUsb -> "USB DAC · $device"
            snapshot.bluetoothProfile != null -> "${snapshot.bluetoothProfile} · $device"
            snapshot.directPlaybackActual -> "Direct · $device"
            else -> device
        }
    }
}
