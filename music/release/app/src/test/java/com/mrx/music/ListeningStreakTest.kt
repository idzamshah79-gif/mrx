package com.mrx.music

import com.mrx.music.data.stats.ListeningStreakStore
import com.mrx.music.data.stats.StreakPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ListeningStreakTest {

    @Test
    fun `days under 60 seconds never count toward streak`() {
        val today = LocalDate.of(2026, 12, 2)
        val snap = StreakPolicy.compute(
            dayMsByIso = mapOf(
                today.minusDays(2).toString() to 90_000L,
                today.minusDays(1).toString() to 59_999L,
                today.toString() to 45_000L,
            ),
            today = today,
        )
        assertEquals(0, snap.currentStreakDays)
        assertEquals(1, snap.longestStreakDays)
        assertEquals(1, snap.totalQualifyingDays)
        assertFalse(snap.todayQualified)
    }

    @Test
    fun `consecutive qualifying days through yesterday keep streak alive`() {
        val today = LocalDate.of(2026, 12, 2)
        val snap = StreakPolicy.compute(
            dayMsByIso = mapOf(
                today.minusDays(4).toString() to 120_000L,
                today.minusDays(3).toString() to 180_000L,
                today.minusDays(2).toString() to 60_000L,
                today.minusDays(1).toString() to 900_000L,
                today.toString() to 15_000L,
            ),
            today = today,
            dailyGoalMinutes = 15,
        )
        assertEquals(4, snap.currentStreakDays)
        assertEquals(4, snap.longestStreakDays)
        assertEquals(7, snap.last7Days.size)
        assertTrue(snap.last7Days[5].goalReached) // yesterday had 15 min
        assertFalse(snap.todayGoalReached)
    }

    @Test
    fun `gap breaks current streak while preserving historical longest streak`() {
        val today = LocalDate.of(2026, 12, 2)
        val snap = StreakPolicy.compute(
            dayMsByIso = mapOf(
                today.minusDays(8).toString() to 100_000L,
                today.minusDays(7).toString() to 100_000L,
                today.minusDays(6).toString() to 100_000L,
                today.minusDays(5).toString() to 100_000L,
                today.minusDays(1).toString() to 100_000L,
                today.toString() to 950_000L,
            ),
            today = today,
            dailyGoalMinutes = 15,
        )
        assertEquals(2, snap.currentStreakDays)
        assertEquals(4, snap.longestStreakDays)
        assertTrue(snap.todayQualified)
        assertTrue(snap.todayGoalReached)
    }

    @Test
    fun `check-in JSON payload matches Go backend v1 contract`() {
        val item = ListeningStreakStore.PendingCheckIn(
            sessionId = "sess-42",
            listenedMs = 75_000L,
            dateIso = "2026-12-02",
            tzOffsetMin = 480,
        )
        val raw = ListeningStreakStore.buildCheckInPayloadJson("android-client-9", item)
        val obj = Json.parseToJsonElement(raw).jsonObject
        assertEquals("android-client-9", obj["clientId"]?.jsonPrimitive?.content)
        assertEquals("sess-42", obj["sessionId"]?.jsonPrimitive?.content)
        assertEquals(75, obj["listenedSeconds"]?.jsonPrimitive?.int)
        assertEquals("2026-12-02", obj["localDate"]?.jsonPrimitive?.content)
        assertEquals(480, obj["timezoneOffsetMinutes"]?.jsonPrimitive?.int)
    }
}
