/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.Crc16
import io.github.homohabilis.myhealthapp.garmin.Day
import io.github.homohabilis.myhealthapp.garmin.GarminTime
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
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
    }

    @Test
    fun `finds nothing in another file`() {
        val reader = GarminExport(ZoneId.of("Europe/Madrid")) {}
        reader.add("hello".byteInputStream())
        assertEquals(0, reader.used)
        assertEquals(emptyList<Day>(), reader.result().days)
    }
}
