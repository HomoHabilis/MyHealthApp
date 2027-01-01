/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.Day
import io.github.homohabilis.myhealthapp.garmin.DayCurve
import io.github.homohabilis.myhealthapp.garmin.HealthData
import io.github.homohabilis.myhealthapp.garmin.Night
import io.github.homohabilis.myhealthapp.garmin.NightValue
import io.github.homohabilis.myhealthapp.garmin.Stage
import io.github.homohabilis.myhealthapp.garmin.StageSpan
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthJsonTest {
    private val date = LocalDate.of(2026, 12, 31)
    private val start = Instant.parse("2026-12-30T23:00:00Z")

    @Test
    fun `writes what the screens read`() {
        val end = start.plusSeconds(3600)
        val night = Night(date, start, end, Duration.ofMinutes(60), null, null, null, 81, 55, 50, null, listOf(StageSpan(start, end, Stage.DEEP)), mapOf(NightValue.BREATHING to 145))
        val curve = DayCurve(date, listOf(60, null), listOf(null, 20), listOf(80, 79), List(24) { it }, listOf(73, null), listOf(96, null))
        val data = HealthData(listOf(night), listOf(Day(date, 5722, 74, null, 15, 9)), emptyList(), listOf(curve))
        val json = JSONObject(HealthJson.write(data, listOf(Entry("a", start, Entry.Water(250)))).toString())

        val first = json.getJSONArray("nights").getJSONObject(0)
        assertEquals("2026-12-31", first.getString("date"))
        assertEquals(60, first.getInt("asleep"))
        assertFalse(first.has("hrv"))
        assertEquals(14.5, first.getDouble("breathing"), 0.0)
        assertEquals(5722, json.getJSONArray("days").getJSONObject(0).getInt("steps"))
        assertEquals(79, json.getJSONArray("days").getJSONObject(0).getJSONObject("bb").getInt("low"))
        val details = HealthJson.details(data, date)
        assertEquals("deep", details.getJSONArray("stages").getJSONArray(0).getString(2))
        val hr = details.getJSONObject("curve").getJSONArray("hr")
        assertEquals(60, hr.getInt(0))
        assertTrue(hr.isNull(1))
        assertEquals(14.6, details.getJSONObject("curve").getJSONArray("breathing").getDouble(0), 0.001)
        assertEquals(250, json.getJSONArray("entries").getJSONObject(0).getInt("ml"))
    }

    @Test
    fun `reads what the screens send`() {
        assertEquals(Entry.Alcohol("Wine", 14.8), HealthJson.readEntry(JSONObject("""{"kind":"alcohol","name":"Wine","grams":14.8}""")))
        assertEquals(Entry.BloodPressure(120, 80, null), HealthJson.readEntry(JSONObject("""{"kind":"pressure","sys":120,"dia":80,"pulse":null}""")))
        assertThrows(IllegalArgumentException::class.java) { HealthJson.readEntry(JSONObject("""{"kind":"pressure","sys":80,"dia":120}""")) }
    }
}
