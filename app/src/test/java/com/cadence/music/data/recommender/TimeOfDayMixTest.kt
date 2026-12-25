package com.cadence.music.data.recommender

import com.cadence.music.data.local.PlayHistoryEntity
import com.cadence.music.data.model.TimeOfDayBucket
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class TimeOfDayMixTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun entry(
        trackId: String,
        hourUtc: Int,
        completion: Float = 1.0f,
        skippedEarly: Boolean = false
    ): PlayHistoryEntity {
        val cal = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 20, hourUtc, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }
        return PlayHistoryEntity(
            trackId = trackId,
            title = "Track $trackId",
            artist = "Artist",
            artworkUrl = "",
            streamPageUrl = "https://www.youtube.com/watch?v=$trackId",
            durationMs = 180_000L,
            listenedMs = (180_000L * completion).toLong(),
            completionRatio = completion,
            wasSkippedEarly = skippedEarly,
            timestamp = cal.timeInMillis,
            timeOfDayBucket = TimeOfDayBucket.fromHour(hourUtc).name,
            source = "home"
        )
    }

    @Test
    fun groupsHistoryByHourBucketAndRanksNonSkippedCompletionsFirst() {
        val history = listOf(
            entry("morning_skip", hourUtc = 8, completion = 0.1f, skippedEarly = true),
            entry("morning_full", hourUtc = 9, completion = 1.0f, skippedEarly = false),
            entry("morning_partial", hourUtc = 10, completion = 0.7f, skippedEarly = false),
            entry("afternoon_1", hourUtc = 14, completion = 0.9f),
            entry("evening_1", hourUtc = 19, completion = 1.0f),
            entry("late_1", hourUtc = 23, completion = 1.0f),
            entry("late_2", hourUtc = 2, completion = 0.8f)
        )

        val grouped = groupHistoryByLocalHourBucket(history, utc)
        assertEquals(3, grouped[TimeOfDayBucket.MORNING]?.size)
        assertEquals(1, grouped[TimeOfDayBucket.AFTERNOON]?.size)
        assertEquals(1, grouped[TimeOfDayBucket.EVENING]?.size)
        assertEquals(2, grouped[TimeOfDayBucket.LATE_NIGHT]?.size)

        val morningMix = rankTimeOfDayMix(history, TimeOfDayBucket.MORNING, timeZone = utc)
        assertEquals(listOf("morning_full", "morning_partial", "morning_skip"), morningMix.map { it.id })
    }

    @Test
    fun excludesDislikedTrackIdsAndHandlesEmptyHistory() {
        val history = listOf(
            entry("morning_keep", hourUtc = 8, completion = 0.9f),
            entry("morning_disliked", hourUtc = 9, completion = 1.0f)
        )

        val filtered = rankTimeOfDayMix(
            history = history,
            bucket = TimeOfDayBucket.MORNING,
            timeZone = utc,
            excludedIds = setOf("morning_disliked")
        )
        assertEquals(listOf("morning_keep"), filtered.map { it.id })

        val empty = rankTimeOfDayMix(
            history = emptyList(),
            bucket = TimeOfDayBucket.EVENING,
            timeZone = utc,
            excludedIds = setOf("any")
        )
        assertEquals(emptyList<String>(), empty.map { it.id })
    }
}
