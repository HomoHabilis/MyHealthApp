/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import io.github.homohabilis.myhealthapp.garmin.FitBuilder.Companion.ENUM
import io.github.homohabilis.myhealthapp.garmin.FitBuilder.Companion.SINT16
import io.github.homohabilis.myhealthapp.garmin.FitBuilder.Companion.SINT8
import io.github.homohabilis.myhealthapp.garmin.FitBuilder.Companion.UINT16
import io.github.homohabilis.myhealthapp.garmin.FitBuilder.Companion.UINT32
import io.github.homohabilis.myhealthapp.garmin.FitBuilder.Companion.UINT8
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthReaderTest {
    private fun at(text: String) = GarminTime.fromEpochSeconds(Instant.parse(text).epochSecond)
    private fun time(text: String) = Triple(253, UINT32, at(text))
    private fun read(vararg files: Pair<FileType, FitBuilder>) = HealthReader(ZoneId.of("Europe/Madrid"))
        .apply { for ((type, file) in files) add(type, FitFile.parse(file.build())) }
        .read()

    private fun stage(end: String, stage: Long) = arrayOf(Triple(0, ENUM, stage), time(end))
    private fun sleepEvent(type: Long, at: String) = arrayOf(Triple(0, ENUM, 74L), Triple(1, ENUM, type), time(at))

    private val night = FitBuilder()
        .record(21, *sleepEvent(0, "2026-12-30T23:00:00Z"))
        .record(275, *stage("2026-12-30T23:30:00Z", 2))
        .record(275, *stage("2026-12-31T00:30:00Z", 3))
        .record(275, *stage("2026-12-31T00:40:00Z", 1))
        .record(275, *stage("2026-12-31T02:00:00Z", 4))
        .record(21, *sleepEvent(1, "2026-12-31T02:00:00Z"))
        .record(346, Triple(6, UINT8, 81))

    @Test
    fun `reads a night with heart rate and HRV`() {
        val start = at("2026-12-30T23:00:00Z")
        val monitor = FitBuilder()
            .record(103, Triple(253, UINT32, start - 60))
            .record(55, Triple(26, UINT16, (start - 30) and 0xFFFF), Triple(27, UINT8, 90)) // before sleep
            .record(55, Triple(26, UINT16, (start + 600) and 0xFFFF), Triple(27, UINT8, 50))
            .record(55, Triple(26, UINT16, (start + 1200) and 0xFFFF), Triple(27, UINT8, 60))
            .record(55, Triple(26, UINT16, (start + 1260) and 0xFFFF), Triple(27, UINT8, 255)) // no reading
        val hrv = FitBuilder().record(370, Triple(1, UINT16, 128 * 47), time("2026-12-31T02:01:00Z"))
        val result = read(FileType.SLEEP to night, FileType.MONITOR to monitor, FileType.HRV_STATUS to hrv).nights.single()
        assertEquals(LocalDate.of(2026, 12, 31), result.date)
        assertEquals(Duration.ofMinutes(30), result.light)
        assertEquals(Duration.ofMinutes(60), result.deep)
        assertEquals(Duration.ofMinutes(10), result.awake)
        assertEquals(Duration.ofMinutes(80), result.rem)
        assertEquals(Duration.ofMinutes(170), result.asleep)
        assertEquals(81, result.score)
        assertEquals(55, result.averageHeartRate)
        assertEquals(50, result.lowestHeartRate)
        assertEquals(47, result.hrv)
        assertEquals(listOf(Stage.LIGHT, Stage.DEEP, Stage.AWAKE, Stage.REM), result.stages.map { it.stage })
        assertEquals(Instant.parse("2026-12-30T23:30:00Z"), result.stages[1].start)
    }

    @Test
    fun `reads breathing and blood oxygen during sleep`() {
        fun breath(at: String, value: Long) = arrayOf(Triple(0, SINT16, value), time(at))
        fun oxygen(at: String, value: Long) = arrayOf(Triple(0, UINT8, value), time(at))
        val monitor = FitBuilder()
            .record(297, *breath("2026-12-30T22:00:00Z", 2200)) // before sleep
            .record(297, *breath("2026-12-31T00:00:00Z", 1400))
            .record(297, *breath("2026-12-31T00:01:00Z", 1500))
            .record(297, *breath("2026-12-31T00:02:00Z", -100)) // could not measure
            .record(269, *oxygen("2026-12-31T00:00:00Z", 94))
            .record(269, *oxygen("2026-12-31T01:00:00Z", 96))
            .record(269, *oxygen("2026-12-31T01:30:00Z", 0))
        val result = read(FileType.SLEEP to night, FileType.MONITOR to monitor)
        assertEquals(mapOf(NightValue.BREATHING to 145, NightValue.OXYGEN to 95, NightValue.OXYGEN_LOWEST to 94), result.nights.single().values)
        val curve = result.curves.single { it.date == LocalDate.of(2026, 12, 31) }
        assertEquals(14.6, curve.breathing[12]!!.toDouble() / DayCurve.BREATHING_SCALE, 0.01)
        assertEquals(96, curve.oxygen[24])
        assertEquals(emptyMap<NightValue, Int>(), read(FileType.SLEEP to night).nights.single().values)
    }

    @Test
    fun `reads fitness values, the last of each day`() {
        val metrics = FitBuilder()
            .record(229, Triple(0, UINT32, at("2026-12-31T10:00:00Z")), Triple(2, UINT16, 472), Triple(8, ENUM, 0))
            .record(229, Triple(0, UINT32, at("2026-12-31T11:00:00Z")), Triple(2, UINT16, 390), Triple(8, ENUM, 1)) // cycling
            .record(369, Triple(0, UINT8, 55), time("2026-12-31T12:00:00Z"))
            .record(369, Triple(0, UINT8, 70), time("2026-12-31T06:00:00Z"))
            .record(284, Triple(0, UINT16, 90), Triple(1, UINT32, at("2026-12-31T11:30:00Z")))
            .record(339, Triple(1, UINT16, 1500), Triple(4, UINT16, 14400), time("2026-12-31T06:00:00Z"))
            .record(412, Triple(0, UINT32, at("2026-12-31T13:00:00Z")), Triple(2, UINT32, at("2026-12-31T13:20:00Z")), Triple(5, ENUM, 0))
            .record(412, Triple(0, UINT32, at("2026-12-31T15:00:00Z")), Triple(2, UINT32, at("2026-12-31T15:20:00Z")), Triple(5, ENUM, 1)) // deleted
            .record(378, Triple(3, UINT16, 410), Triple(4, UINT16, 380), time("2026-12-31T12:00:00Z"))
        val result = read(FileType.METRICS to metrics)
        val expected = mapOf(
            DayValue.VO2_MAX to 472, DayValue.READINESS to 55, DayValue.LOAD to 410, DayValue.LOAD_USUAL to 380, DayValue.RACE_5K to 1500,
            DayValue.RACE_MARATHON to 14400, DayValue.RECOVERED_AT to (Instant.parse("2026-12-31T13:00:00Z").epochSecond / 60).toInt(),
        )
        assertEquals(expected, result.days.single().values)
        assertEquals(listOf(Nap(Instant.parse("2026-12-31T13:00:00Z"), Instant.parse("2026-12-31T13:20:00Z"))), result.naps)
        assertEquals(result, HealthDataCodec.decode(HealthDataCodec.encode(result)))
    }

    @Test
    fun `joins a night that a sync split in two`() {
        val first = FitBuilder()
            .record(21, *sleepEvent(0, "2026-12-30T23:00:00Z"))
            .record(275, *stage("2026-12-30T23:30:00Z", 2))
            .record(275, *stage("2026-12-31T00:30:00Z", 3))
            .record(346, Triple(6, UINT8, 20))
        val second = FitBuilder()
            .record(275, *stage("2026-12-31T00:40:00Z", 2))
            .record(275, *stage("2026-12-31T06:00:00Z", 4))
            .record(21, *sleepEvent(1, "2026-12-31T06:00:00Z"))
            .record(346, Triple(4, UINT8, 88), Triple(6, UINT8, 81), Triple(11, UINT8, 2))
            .record(382, Triple(1, UINT8, 14))
        for (files in listOf(listOf(first, second), listOf(second, first, first))) {
            val result = read(*files.map { FileType.SLEEP to it }.toTypedArray()).nights.single()
            assertEquals(Duration.ofMinutes(60), result.deep)
            assertEquals(Duration.ofMinutes(10), result.awake) // between the files
            assertEquals(Duration.ofMinutes(350 + 60), result.asleep)
            assertEquals(81, result.score)
            assertEquals(mapOf(NightValue.SCORE_DURATION to 88, NightValue.AWAKENINGS to 2, NightValue.RESTLESS_MOMENTS to 14), result.values)
        }
    }

    @Test
    fun `counts active minutes and follows a clock that steps back`() {
        val start = at("2026-12-31T10:00:00Z")
        val monitor = FitBuilder()
            .record(103, Triple(253, UINT32, start))
            .record(55, Triple(26, UINT16, (start + 600) and 0xFFFF), Triple(33, UINT16, 3), Triple(34, UINT16, 2))
            .record(55, Triple(26, UINT16, (start + 540) and 0xFFFF), Triple(27, UINT8, 70))
            .record(55, Triple(26, UINT16, (start + 660) and 0xFFFF), Triple(33, UINT16, 4), Triple(34, UINT16, 0))
        val result = read(FileType.MONITOR to monitor, FileType.MONITOR to monitor)
        assertEquals(mapOf(DayValue.MODERATE_MINUTES to 7, DayValue.VIGOROUS_MINUTES to 2), result.days.single().values)
        assertEquals(70, result.curves.single().heartRate[11 * 12 + 1])
    }

    @Test
    fun `opens a history stored before these values existed`() {
        val bytes = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(java.util.zip.DeflaterOutputStream(bytes)).use { out ->
            out.writeByte(1)
            out.writeInt(0) // nights
            out.writeInt(1)
            out.writeLong(LocalDate.of(2026, 12, 31).toEpochDay())
            for (value in listOf(9000, 51, 30, 80, 20)) out.writeInt(value)
            out.writeInt(0) // activities
            out.writeInt(1)
            out.writeLong(LocalDate.of(2026, 12, 31).toEpochDay())
            repeat(3 * DayCurve.SLOTS) { out.writeByte(70) }
            repeat(24) { out.writeInt(it) }
        }
        val result = HealthDataCodec.decode(bytes.toByteArray())
        assertEquals(listOf(Day(LocalDate.of(2026, 12, 31), 9000, 51, 30, 80, 20)), result.days)
        assertEquals(List(24) { it }, result.curves.single().steps)
    }

    @Test
    fun `gives no stages when the watch sent only placeholders`() {
        val file = FitBuilder()
            .record(21, *sleepEvent(0, "2026-12-30T23:00:00Z"))
            .record(275, *stage("2026-12-31T01:00:00Z", 1))
            .record(21, *sleepEvent(1, "2026-12-31T06:00:00Z"))
        val result = read(FileType.SLEEP to file).nights.single()
        assertNull(result.deep)
        assertEquals(Duration.ofHours(7), result.asleep)
    }

    @Test
    fun `adds steps per kind of movement and splits days at local midnight`() {
        fun count(at: String, activity: Long, total: Long) =
            arrayOf(time(at), Triple(5, ENUM, activity), Triple(3, UINT32, total))
        val monitor = FitBuilder()
            .record(55, *count("2026-12-30T10:00:00Z", 6, 1000))
            .record(55, *count("2026-12-30T20:00:00Z", 6, 7000))
            .record(55, *count("2026-12-30T20:00:00Z", 1, 2000))
            .record(55, *count("2026-12-30T23:00:00Z", 6, 7100)) // midnight in Madrid
            .record(55, *count("2026-12-31T08:00:00Z", 6, 300))
        val days = read(FileType.MONITOR to monitor).days
        assertEquals(listOf(300, 9100), days.map { it.steps })
    }

    @Test
    fun `reads stress, body battery and resting heart rate`() {
        fun sample(at: String, stress: Long, battery: Long) =
            arrayOf(Triple(0, SINT16, stress), Triple(1, UINT32, at(at)), Triple(3, SINT8, battery))
        val monitor = FitBuilder()
            .record(227, *sample("2026-12-31T10:00:00Z", 20, 80))
            .record(227, *sample("2026-12-31T11:00:00Z", 40, 60))
            .record(227, *sample("2026-12-31T12:00:00Z", -1, 55)) // could not measure stress
            .record(211, Triple(0, UINT8, 52), Triple(1, UINT8, 50), time("2026-12-31T12:00:00Z"))
        val day = read(FileType.MONITOR to monitor).days.single()
        assertEquals(30, day.averageStress)
        assertEquals(80, day.bodyBatteryHigh)
        assertEquals(55, day.bodyBatteryLow)
        assertEquals(50, day.restingHeartRate)
        assertNull(day.steps)
    }

    @Test
    fun `draws the day by local time`() {
        fun count(at: String, total: Long) = arrayOf(time(at), Triple(5, ENUM, 6L), Triple(3, UINT32, total))
        fun heart(at: String, rate: Long) = arrayOf(time(at), Triple(27, UINT8, rate))
        val monitor = FitBuilder()
            .record(55, *count("2026-12-31T14:30:00Z", 5000)) // earlier files are missing
            .record(55, *count("2026-12-31T14:50:00Z", 5200))
            .record(55, *count("2026-12-31T15:30:00Z", 5500))
            .record(55, *heart("2026-12-31T11:01:00Z", 60))
            .record(55, *heart("2026-12-31T11:03:00Z", 70))
        val curve = read(FileType.MONITOR to monitor).curves.single()
        assertEquals(200, curve.steps[15])
        assertEquals(300, curve.steps[16])
        assertEquals(500, curve.steps.sum())
        assertEquals(65, curve.heartRate[12 * 12])
        assertEquals(1, curve.heartRate.count { it != null })
    }

    @Test
    fun `reads an activity`() {
        val file = FitBuilder().record(
            18, Triple(2, UINT32, at("2026-12-31T09:00:00Z")), Triple(5, ENUM, 1), Triple(8, UINT32, 1_800_000),
            Triple(9, UINT32, 500_000), Triple(16, UINT8, 150), Triple(11, UINT16, 400),
        )
        val expected = Activity(Instant.parse("2026-12-31T09:00:00Z"), 1, Duration.ofMinutes(30), 5000.0, 150, 400)
        assertEquals(listOf(expected), read(FileType.ACTIVITY to file).activities)
    }

    @Test
    fun `joins files with Garmin's summaries`() {
        val date = LocalDate.of(2026, 12, 31)
        val reader = HealthReader(ZoneId.of("Europe/Madrid"))
        reader.add(FileType.SLEEP, FitFile.parse(night.build(), HealthReader.MESSAGES))
        // The summary of the same night must not replace the stages, and its older night has no file.
        reader.addNight(Instant.parse("2026-12-30T22:50:00Z"), Instant.parse("2026-12-31T02:10:00Z"), Duration.ofMinutes(5), Duration.ofMinutes(5), null, null, 50)
        reader.addNight(Instant.parse("2026-12-29T22:00:00Z"), Instant.parse("2026-12-30T06:00:00Z"), Duration.ofMinutes(60), Duration.ofMinutes(300), null, Duration.ofMinutes(20), 70)
        reader.addHrv(date, 44)
        reader.add(Day(date, 9000, 51, 30, null, null))
        val result = reader.read()
        assertEquals(listOf(81, 70), result.nights.map { it.score })
        assertEquals(Duration.ofMinutes(60), result.nights[0].deep)
        assertEquals(44, result.nights[0].hrv)
        assertEquals(Duration.ofMinutes(460), result.nights[1].asleep)
        assertEquals(Day(date, 9000, 51, 30, null, null), result.days.single())
    }

    @Test
    fun `stores and joins a history`() {
        fun sample(at: String, stress: Long, battery: Long) =
            arrayOf(Triple(0, SINT16, stress), Triple(1, UINT32, at(at)), Triple(3, SINT8, battery))
        fun heart(at: String, rate: Long) = arrayOf(time(at), Triple(27, UINT8, rate))
        val morning = read(
            FileType.SLEEP to night,
            FileType.MONITOR to FitBuilder().record(227, *sample("2026-12-31T08:00:00Z", 20, 80)).record(55, *heart("2026-12-31T08:00:00Z", 60)),
            FileType.ACTIVITY to FitBuilder().record(18, Triple(2, UINT32, at("2026-12-31T09:00:00Z")), Triple(5, ENUM, 1)),
        )
        assertEquals(morning, HealthDataCodec.decode(HealthDataCodec.encode(morning)))
        val evening = read(FileType.MONITOR to FitBuilder().record(227, *sample("2026-12-31T20:00:00Z", 40, 30)))
        val both = evening.filledFrom(morning)
        assertEquals(Day(LocalDate.of(2026, 12, 31), null, null, 30, 80, 30), both.days.single())
        assertEquals(2, both.curves.single().stress.count { it != null })
        assertEquals(morning.nights, both.nights)
        assertEquals(morning.activities, both.activities)
    }

    @Test
    fun `follows compressed timestamps`() {
        val file = FitBuilder().record(20, Triple(253, UINT32, 1000)).record(20, Triple(3, UINT8, 99))
            // Two more records of the last definition, 8 seconds after 1000, then past the 32 second roll-over.
            .raw(byteArrayOf(0x90.toByte(), 100, 0x82.toByte(), 101))
            .build()
        assertEquals(listOf(1000L, null, 1008L, 1026L), FitFile.parse(file).map { it.timestamp })
    }

    @Test
    fun `rejects damaged files`() {
        val good = night.build()
        assertTrue(FitFile.isIntact(good))
        assertFalse(FitFile.isIntact(good.copyOf(good.size - 5)))
        assertFalse(FitFile.isIntact(good.clone().also { it[40] = (it[40] + 1).toByte() }))
        assertFalse(FitFile.isIntact(ByteArray(0)))
        assertFalse(FitFile.isIntact(FitBuilder().raw(byteArrayOf(3, 1)).build()))
    }
}
