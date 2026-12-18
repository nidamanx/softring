// SPDX-License-Identifier: AGPL-3.0-or-later

package io.github.nidamanx.softring

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** "Skip this time": when a skip ends, and its effect on the volume and on the alarms. */
class SkipTest {

    private val overnight = NightWindow(LocalTime.of(22, 0), LocalTime.of(7, 0))
    private val office = NightWindow(LocalTime.of(10, 0), LocalTime.of(17, 0))
    private val rome = ZoneId.of("Europe/Rome")

    private fun at(mo: Int, d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(2026, mo, d, h, mi, 0, 0, rome)

    @Test
    fun skipDuringTheEveningEndsAtTheNextStart() {
        assertEquals(at(10, 31, 22), overnight.skipEnd(at(10, 30, 23)))
    }

    @Test
    fun skipAfterMidnightEndsTheSameEvening() {
        assertEquals(at(10, 31, 22), overnight.skipEnd(at(10, 31, 1)))
    }

    @Test
    fun skipAtTheStartSkipsThisTime() {
        assertEquals(at(10, 31, 22), overnight.skipEnd(at(10, 30, 22)))
    }

    @Test
    fun skipBeforeTheHoursSkipsTheNextTime() {
        assertEquals(at(10, 31, 22), overnight.skipEnd(at(10, 30, 15)))
    }

    @Test
    fun skipOfSameDayHoursAfterTheEndSkipsTomorrow() {
        assertEquals(at(11, 1, 10), office.skipEnd(at(10, 30, 18)))
    }

    @Test
    fun skipOfSameDayHoursDuringThemEndsTomorrow() {
        assertEquals(at(10, 31, 10), office.skipEnd(at(10, 30, 12)))
    }

    @Test
    fun skipEndFollowsDaylightSavingTime() {
        // Rome, 2027-03-28: 02:00 → 03:00. A start at 02:30 falls in the gap and moves to 03:30
        val gap = NightWindow(LocalTime.of(2, 30), LocalTime.of(6, 0))
        val now = ZonedDateTime.of(2027, 3, 27, 3, 0, 0, 0, rome)
        assertEquals(ZonedDateTime.of(2027, 3, 28, 3, 30, 0, 0, rome), gap.skipEnd(now))
    }

    @Test
    fun invalidWindowCannotBeSkipped() {
        assertNull(NightWindow(LocalTime.of(8, 0), LocalTime.of(8, 0)).skipEnd(at(10, 30, 8)))
    }

    @Test
    fun skipKeepsTheVolumeUpUntilItEnds() {
        val until = at(10, 31, 22).toInstant()
        assertFalse(overnight.shouldBeLowered(at(10, 30, 23), enabled = true, always = false, skippedUntil = until))
        assertFalse(overnight.shouldBeLowered(at(10, 31, 21, 59), enabled = true, always = false, skippedUntil = until))
        assertTrue(overnight.shouldBeLowered(at(10, 31, 22), enabled = true, always = false, skippedUntil = until))
    }

    @Test
    fun expiredSkipChangesNothing() {
        val until = at(10, 29, 22).toInstant()
        assertTrue(overnight.shouldBeLowered(at(10, 30, 23), enabled = true, always = false, skippedUntil = until))
    }

    @Test
    fun skipDoesNotApplyToAlways() {
        val until = at(10, 31, 22).toInstant()
        assertTrue(overnight.shouldBeLowered(at(10, 30, 15), enabled = true, always = true, skippedUntil = until))
    }

    @Test
    fun skipDuringTheNightRetriesARestoreThatFailed() {
        val until = at(10, 31, 22).toInstant()
        val alarm = nextAlarm(at(10, 30, 23), overnight, enabled = true, nightActive = true, skippedUntil = until)!!
        assertEquals(at(10, 30, 23).plus(RESTORE_RETRY), alarm.at)
    }

    @Test
    fun skipEndsWithTheAlarmOfTheNextStart() {
        val until = at(10, 31, 22).toInstant()
        val alarm = nextAlarm(at(10, 31, 7), overnight, enabled = true, nightActive = false, skippedUntil = until)!!
        assertEquals(at(10, 31, 22), alarm.at)
        assertTrue(alarm.exact)
    }
}
