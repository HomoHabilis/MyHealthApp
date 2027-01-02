/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.Crc16
import io.github.homohabilis.myhealthapp.garmin.Day
import io.github.homohabilis.myhealthapp.garmin.DayValue
import io.github.homohabilis.myhealthapp.garmin.GarminTime
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The layout follows what others found in real exports. All numbers are invented. */
class GarminExportTest {
    private val start = Instant.parse("2026-03-10T17:00:00Z")

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().also { bytes ->
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content)
            }
        }
    }.toByteArray()

    /** A run: the record that names the file type, then one session. */
    private fun run(): ByteArray {
        val body = ByteBuffer.allocate(100).order(ByteOrder.LITTLE_ENDIAN)
        fun define(message: Int, vararg fields: Int) {
            body.put(0x40).put(0).put(0).putShort(message.toShort()).put((fields.size / 3).toByte())
            fields.forEach { body.put(it.toByte()) }
        }
        define(0, 0, 1, 0)
        body.put(0).put(4)
        define(18, 2, 4, 0x86, 5, 1, 0)
        body.put(0).putInt(GarminTime.fromEpochSeconds(start.epochSecond).toInt()).put(1)
        val data = body.array().copyOf(body.position())
        val head = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).put(12).put(16).putShort(0).putInt(data.size).put(".FIT".toByteArray()).array()
        val crc = Crc16.compute(head + data)
        return head + data + byteArrayOf(crc.toByte(), (crc shr 8).toByte())
    }

    private val export = zip(
        "DI_CONNECT/DI-Connect-Wellness/2026_sleepData.json" to """[
            {"calendarDate":"2026-03-10","sleepStartTimestampGMT":"2026-03-09T22:00:00.0","sleepEndTimestampGMT":"2026-03-10T06:00:00.0",
             "deepSleepSeconds":3600,"lightSleepSeconds":18000,"remSleepSeconds":6000,"awakeSleepSeconds":1200,"sleepScores":{"overallScore":77}},
            {"calendarDate":"2026-03-11","sleepStartTimestampGMT":"2026-03-10T22:00:00.0","sleepEndTimestampGMT":"2026-03-11T06:00:00.0","sleepWindowConfirmationType":"OFF_WRIST"}]""".toByteArray(),
        "DI_CONNECT/DI-Connect-Wellness/1_healthStatusData.json" to """[{"calendarDate":"2026-03-10","metrics":[{"type":"HRV","value":48.0}]}]""".toByteArray(),
        "DI_CONNECT/DI-Connect-Aggregator/UDSFile_2026.json" to """[{"retro":false},
            {"calendarDate":"2026-03-10","totalSteps":8123,"restingHeartRate":51,"allDayStress":{"aggregatorList":[{"type":"AWAKE","averageStressLevel":40},{"type":"TOTAL","averageStressLevel":31}]},
             "bodyBattery":{"bodyBatteryStatList":[{"bodyBatteryStatType":"HIGHEST","statsValue":88},{"bodyBatteryStatType":"LOWEST","statsValue":12}]}},
            {"calendarDate":{"date":"2026-03-11"},"totalSteps":10,"allDayStress":{"aggregatorList":[{"type":"TOTAL","averageStressLevel":-2}]}}]""".toByteArray(),
        "DI_CONNECT/DI-Connect-Fitness/me_0_summarizedActivities.json" to """[{"summarizedActivitiesExport":[
            {"activityType":"running","startTimeGmt":${start.toEpochMilli() + 5000}.0,"duration":1800000.0,"distance":500000.0},
            {"activityType":"lap_swimming","startTimeGmt":1.7E12,"duration":1200000.0,"distance":100000.0,"avgHr":130.0}]}]""".toByteArray(),
        "DI_CONNECT/DI-Connect-User/broken_sleepData.json" to "[{".toByteArray(),
        "DI_CONNECT/DI-Connect-Uploaded-Files/UploadedFiles_0-_Part1.zip" to zip("me_1.fit" to run(), "me_2.fit" to byteArrayOf(1, 2), "me_3.tcx" to byteArrayOf()),
        "DI_CONNECT/after.txt" to byteArrayOf(1),
        "DI_CONNECT/98765432.json" to "[]".toByteArray(),
    )

    @Test
    fun `reads files and summaries from nested archives`() {
        val reader = GarminExport(ZoneId.of("Europe/Madrid")) {}
        reader.add(export.inputStream())
        val data = reader.result()
        val night = data.nights.single()
        assertEquals(LocalDate.of(2026, 3, 10), night.date)
        assertEquals(Duration.ofMinutes(460), night.asleep)
        assertEquals(Duration.ofMinutes(100), night.rem)
        assertEquals(listOf(77, 48), listOf(night.score, night.hrv))
        assertEquals(
            listOf(Day(LocalDate.of(2026, 3, 11), 10, null, null, null, null), Day(LocalDate.of(2026, 3, 10), 8123, 51, 31, 88, 12)),
            data.days,
        )
        assertEquals(listOf(1, 5), data.activities.map { it.sport }) // the run comes from its file, and only once
        assertEquals(listOf(start, Instant.ofEpochMilli(1_700_000_000_000)), data.activities.map { it.start })
        assertEquals(1000.0, data.activities[1].distanceMeters!!, 0.0)
        assertEquals(5, reader.used)
        assertEquals(2, reader.damaged)
        assertEquals(listOf("DI-Connect-User/broken_sleepData.json", "me_2.fit"), reader.damagedFiles.map { it.substringBefore(": ") })
        assertEquals(mapOf("*.tcx" to 1, "*.txt" to 1, "other.json" to 1), reader.unused)
    }

    private class Part(val name: String, val content: ByteArray, val method: Int = 8, val sizeBytes: Int = 4)

    /** An archive with the sizes after each file, as programs write it that send the file while they make it. */
    private fun streamed(vararg parts: Part) = ByteArrayOutputStream().also { out ->
        fun little(value: Long, bytes: Int) = repeat(bytes) { out.write((value shr (8 * it)).toInt()) }
        for (part in parts) {
            val packed = if (part.method == 0) part.content else Deflater(9, true).run {
                setInput(part.content)
                finish()
                ByteArray(part.content.size + 100).let { it.copyOf(deflate(it)) }
            }
            little(0x04034B50, 4); little(20, 2); little(8, 2); little(part.method.toLong(), 2); little(0, 16)
            little(part.name.length.toLong(), 2); little(0, 2)
            out.write(part.name.toByteArray())
            out.write(packed)
            little(0x08074B50, 4); little(CRC32().apply { update(part.content) }.value, 4)
            little(packed.size.toLong(), part.sizeBytes); little(part.content.size.toLong(), part.sizeBytes)
        }
        little(0x06054B50, 4); little(0, 18)
    }.toByteArray()

    private fun read(file: ByteArray) = GarminExport(ZoneId.of("Europe/Madrid")) {}.also { it.add(file.inputStream()) }

    @Test
    fun `reads archives that Java's own reader refuses`() {
        for (method in listOf(0, 8)) for (sizeBytes in listOf(4, 8)) {
            val inner = streamed(Part("me_1.fit", run(), method, 4))
            val file = streamed(Part("/a/readme.txt", ByteArray(9), method, 4), Part("/a/inner.zip", inner, method, sizeBytes), Part("../2_healthStatusData.json", "[]".toByteArray(), method))
            if (method == 0) assertThrows(ZipException::class.java) { ZipInputStream(file.inputStream()).use { while (it.nextEntry != null) Unit } }
            val result = read(file)
            assertEquals(1, result.result().activities.size)
            assertEquals(listOf(2, 0, false), listOf(result.used, result.damaged, result.cutOff))
            if (method == 0) assertTrue("uncompressed, with its size after it" in result.oddities)
        }
    }

    @Test
    fun `keeps what is readable in a damaged archive`() {
        val inner = zip("big.txt" to Random(1).nextBytes(200_000), "me_1.fit" to run())
        val broken = inner.clone().also { for (i in 1000..1400) it[i] = 0x55 }
        val outer = streamed(Part("x.zip", broken), Part("2_healthStatusData.json", "[]".toByteArray()))
        val result = read(outer)
        assertEquals(1, result.result().activities.size)
        assertEquals(2, result.used)
        assertFalse(result.cutOff)

        // The compressed bytes of the outer file itself are damaged, or end too early.
        val after = zip("y.zip" to inner, "2_healthStatusData.json" to "[]".toByteArray())
        val hurt = read(after.clone().also { it[30 + "y.zip".length] = -1 })
        assertEquals(1, hurt.used)
        // More than once, because the search for the next file also finds remains of the damaged one.
        assertEquals(setOf("Cannot unpack a file"), hurt.problems.keys.toSet())
        val whole = zip("me_1.fit" to run(), "big.txt" to Random(1).nextBytes(200_000))
        val cut = read(whole.copyOf(150_000))
        assertEquals(1, cut.result().activities.size)
        assertEquals(mapOf("The archive ends inside a file" to 1), cut.problems)
        val short = read(zip("z.zip" to zip("me_1.fit" to run()).let { it.copyOf(it.size - 80) }, "2_healthStatusData.json" to "[]".toByteArray()))
        assertTrue(short.problems.keys.single().startsWith("An inner archive has no end after 1 files and "))
        assertEquals(listOf(2, false), listOf(short.used, short.cutOff))
        val changed = read(zip("2_healthStatusData.json" to "[]".toByteArray()).also { file -> file[String(file, Charsets.ISO_8859_1).indexOf("PK\u0007\u0008") + 4]++ })
        assertEquals(listOf(1, 1), listOf(changed.used, changed.damaged))
        assertTrue(cut.cutOff)
    }

    @Test
    fun `reads Garmin's training files`() {
        val day = Instant.parse("2026-03-10T00:00:00Z").toEpochMilli()
        val result = read(zip(
            "MetricsMaxMetData_1.json" to """[{"calendarDate":"2026-03-10","updateTimestamp":"2026-03-10T09:00:00.0","sport":"RUNNING","vo2MaxValue":47.0},
                {"calendarDate":"2026-03-10","updateTimestamp":"2026-05-01T09:00:00.0","sport":"CYCLING","vo2MaxValue":39.0}]""".toByteArray(),
            "MetricsAcuteTrainingLoad_1.json" to """[{"calendarDate":$day,"timestamp":${day + 36_000_000},"dailyTrainingLoadAcute":300,"dailyTrainingLoadChronic":350},
                {"calendarDate":$day,"timestamp":${day + 72_000_000},"dailyTrainingLoadAcute":410,"dailyTrainingLoadChronic":355}]""".toByteArray(),
            "RunRacePredictions_1.json" to """[{"timestamp":"2026-03-10T08:00:00.0","raceTime5K":1500,"raceTimeMarathon":14400}]""".toByteArray(),
            "TrainingHistory_1.json" to """[{"timestamp":${day + 36_000_000},"trainingStatus":"PRODUCTIVE_2"}]""".toByteArray(),
            "RunRacePredictions_2.json" to """[{"someTime":5,"inner":{"a@b":1,"word":2}}]""".toByteArray(),
            "HydrationLogFile_1.json" to """[{"calendarDate":"2026-03-10","valueInML":500.0,"uuid":{"uuid":"a"}},{"calendarDate":"2026-03-10","valueInML":-250.0,"uuid":{"uuid":"b"}},
                {"calendarDate":"2026-03-10","valueInML":0,"activityId":1,"estimatedSweatLossInML":900}]""".toByteArray(),
            "HydrationLogFile_2.json" to """[{"calendarDate":"2026-03-10","valueInML":500.0,"uuid":{"uuid":"a"}}]""".toByteArray(),
            "9_AbnormalHrEvents.json" to """[{"abnormalHrEventGMT":"2026-03-10T11:00:00.0","abnormalHrThresholdValue":100,"abnormalHrValue":108,"calendarDate":"2026-03-10"},
                {"abnormalHrEventGMT":"2026-03-10T15:00:00.0","abnormalHrThresholdValue":100,"abnormalHrValue":103,"calendarDate":"2026-03-10"}]""".toByteArray(),
            "9_fitnessAgeData.json" to """[{"asOfDateGmt":"2026-03-10T00:00:00.0","chronologicalAge":39,"currentBioAge":33.52}]""".toByteArray(),
        ))
        val expected = mapOf(
            DayValue.VO2_MAX to 470, DayValue.LOAD to 410, DayValue.LOAD_USUAL to 355, DayValue.RACE_5K to 1500, DayValue.RACE_MARATHON to 14400, DayValue.TRAINING_STATUS to 4,
            DayValue.WATER to 250, DayValue.HEART_ALERTS to 2, DayValue.HEART_ALERT_HIGHEST to 108, DayValue.FITNESS_AGE to 335, DayValue.AGE to 390,
        )
        val day10 = result.result().days.single()
        assertEquals(LocalDate.of(2026, 3, 10), day10.date)
        assertEquals(expected, day10.values)
        assertEquals(mapOf("HydrationLogFile.json" to "calendarDate, valueInML, uuid(uuid)", "RunRacePredictions.json" to "someTime, inner(word)"), result.fieldNames)
    }

    @Test
    fun `names files without the account`() {
        assertEquals("Uploaded/(email)_…4321.fit", GarminExport.masked("DI_CONNECT/Uploaded/some.one+x@example.com_987654321.fit"))
        assertEquals("W/2026-01-01_2026-04-10_…4321_sleepData.json", GarminExport.masked("W/2026-01-01_2026-04-10_987654321_sleepData.json"))
    }

    @Test
    fun `finds nothing in another file`() {
        val reader = GarminExport(ZoneId.of("Europe/Madrid")) {}
        reader.add("hello".byteInputStream())
        assertEquals(0, reader.used)
        assertEquals(emptyList<Day>(), reader.result().days)
    }
}
