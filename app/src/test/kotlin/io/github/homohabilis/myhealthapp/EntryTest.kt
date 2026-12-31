/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class EntryTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val newYear = LocalDate.of(2027, 1, 1)
    private fun water(at: String) = Entry("id", Instant.parse(at), Entry.Water(250))

    @Test
    fun `entries survive storage`() {
        val values = listOf(
            Entry.Water(250), Entry.drink("Wine", 150, 12.5), Entry.BloodPressure(121, 79, 64), Entry.BloodPressure(121, 79, null),
        )
        for (value in values) {
            val entry = Entry("id", Instant.parse("2026-12-31T22:30:00Z"), value)
            assertEquals(entry, Entry.decode("id", entry.encode()))
        }
    }

    @Test
    fun `drinks before and after midnight belong to the same night`() {
        assertEquals(newYear, water("2026-12-31T21:00:00Z").night(madrid))
        assertEquals(newYear, water("2027-01-01T01:00:00Z").night(madrid))
        assertEquals(newYear.plusDays(1), water("2027-01-01T11:00:00Z").night(madrid)) // noon in Madrid
    }

    @Test
    fun `a clock time still to come means yesterday`() {
        val now = Instant.parse("2026-12-31T23:30:00Z") // 00:30 in Madrid
        val entry = water("2026-12-31T23:30:00Z")
        assertEquals(Instant.parse("2026-12-31T22:00:00Z"), entry.at(LocalTime.of(23, 0), now, madrid).time)
        assertEquals(Instant.parse("2026-12-31T23:10:00Z"), entry.at(LocalTime.of(0, 10), now, madrid).time)
    }

    @Test
    fun `computes alcohol and rejects impossible blood pressure`() {
        assertEquals(14.8, Entry.drink("Wine", 150, 12.5).grams, 0.05)
        assertNull(Entry.bloodPressure(80, 120, null))
        assertNull(Entry.bloodPressure(1200, 80, null))
        assertNull(Entry.bloodPressure(120, 80, 5))
        assertEquals(Entry.BloodPressure(120, 80, 60), Entry.bloodPressure(120, 80, 60))
    }
}
