package com.mrx.music

import com.mrx.music.playback.AudioOutputStatus
import com.mrx.music.ui.components.DynamicIslandMath
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Unit tests for [DynamicIslandMath] progress, timestamp formatting,
 * end-guard seek clamping, and output route formatting.
 */
class DynamicIslandMathTest {

    @Test
    fun `computeProgress clamps edge and zero duration bounds`() {
        assertEquals(0f, DynamicIslandMath.computeProgress(1000L, 0L), 0.0001f)
        assertEquals(0f, DynamicIslandMath.computeProgress(-50L, 200_000L), 0.0001f)
        assertEquals(0.5f, DynamicIslandMath.computeProgress(100_000L, 200_000L), 0.0001f)
        assertEquals(1f, DynamicIslandMath.computeProgress(250_000L, 200_000L), 0.0001f)
    }

    @Test
    fun `formatTimestamp formats short and long tracks accurately`() {
        assertEquals("0:00", DynamicIslandMath.formatTimestamp(-100L))
        assertEquals("0:09", DynamicIslandMath.formatTimestamp(9_500L))
        assertEquals("3:45", DynamicIslandMath.formatTimestamp(225_000L))
        assertEquals("1:02:05", DynamicIslandMath.formatTimestamp(3_725_000L))
    }

    @Test
    fun `seekTargetMs clamps short of track end to avoid accidental skip`() {
        assertEquals(0L, DynamicIslandMath.seekTargetMs(0.5f, 0L))
        assertEquals(15_000L, DynamicIslandMath.seekTargetMs(0.5f, 30_000L, endGuardMs = 500L))
        assertEquals(29_500L, DynamicIslandMath.seekTargetMs(1.0f, 30_000L, endGuardMs = 500L))
        assertEquals(0L, DynamicIslandMath.seekTargetMs(-0.2f, 30_000L))
    }

    @Test
    fun `formatRouteSummary prioritizes USB and Bluetooth codecs cleanly`() {
        val defaultSnap = AudioOutputStatus.Snapshot(deviceName = "")
        assertEquals("System default", DynamicIslandMath.formatRouteSummary(defaultSnap))

        val btSnap = AudioOutputStatus.Snapshot(
            deviceName = "WH-1000XM5",
            bluetoothProfile = "LDAC",
        )
        assertEquals("LDAC · WH-1000XM5", DynamicIslandMath.formatRouteSummary(btSnap))

        val usbSnap = AudioOutputStatus.Snapshot(
            deviceName = "Shanling UA3",
            isUsb = true,
        )
        assertEquals("USB DAC · Shanling UA3", DynamicIslandMath.formatRouteSummary(usbSnap))

        val directSnap = AudioOutputStatus.Snapshot(
            deviceName = "Built-in DAC",
            directPlaybackActual = true,
        )
        assertEquals("Direct · Built-in DAC", DynamicIslandMath.formatRouteSummary(directSnap))
    }
}
