/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Stores years of health data in one small file, which opens far faster than thousands of original files. */
object HealthDataCodec {
    /** Version 1 had no [NightValue], [DayValue], breathing, blood oxygen or naps. */
    private const val VERSION = 2
    private const val NONE = Int.MIN_VALUE
    private const val NO_SAMPLE = 0xFF

    fun encode(data: HealthData): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(DeflaterOutputStream(bytes).buffered()).use { out ->
            fun number(value: Int?) = out.writeInt(value ?: NONE)
            fun seconds(value: Duration?) = number(value?.seconds?.toInt())
            fun <T> list(items: List<T>, write: (T) -> Unit) {
                out.writeInt(items.size)
                items.forEach(write)
            }
            fun values(values: Map<out Enum<*>, Int>) {
                out.writeByte(values.size)
                for ((kind, value) in values) {
                    out.writeByte(kind.ordinal)
                    out.writeInt(value)
                }
            }
            out.writeByte(VERSION)
            list(data.nights) { night ->
                out.writeLong(night.date.toEpochDay())
                out.writeLong(night.start.epochSecond)
                out.writeLong(night.end.epochSecond)
                for (time in listOf(night.deep, night.light, night.rem, night.awake)) seconds(time)
                for (value in listOf(night.score, night.averageHeartRate, night.lowestHeartRate, night.hrv)) number(value)
                list(night.stages) { span ->
                    out.writeLong(span.start.epochSecond)
                    out.writeLong(span.end.epochSecond)
                    out.writeByte(span.stage.ordinal)
                }
                values(night.values)
            }
            list(data.days) { day ->
                out.writeLong(day.date.toEpochDay())
                for (value in listOf(day.steps, day.restingHeartRate, day.averageStress, day.bodyBatteryHigh, day.bodyBatteryLow)) number(value)
                values(day.values)
            }
            list(data.activities) { activity ->
                out.writeLong(activity.start.toEpochMilli())
                number(activity.sport)
                out.writeLong(activity.duration?.toMillis() ?: -1)
                out.writeDouble(activity.distanceMeters ?: Double.NaN)
                number(activity.averageHeartRate)
                number(activity.calories)
            }
            list(data.curves) { curve ->
                out.writeLong(curve.date.toEpochDay())
                for (values in listOf(curve.heartRate, curve.stress, curve.bodyBattery, curve.breathing, curve.oxygen)) values.forEach { out.writeByte(it ?: NO_SAMPLE) }
                curve.steps.forEach(out::writeInt)
            }
            list(data.naps) { nap ->
                out.writeLong(nap.start.epochSecond)
                out.writeLong(nap.end.epochSecond)
            }
        }
        return bytes.toByteArray()
    }

    fun decode(content: ByteArray): HealthData = DataInputStream(InflaterInputStream(content.inputStream()).buffered()).use { input ->
        fun number() = input.readInt().takeIf { it != NONE }
        fun seconds() = number()?.let { Duration.ofSeconds(it.toLong()) }
        fun date() = LocalDate.ofEpochDay(input.readLong())
        fun time() = Instant.ofEpochSecond(input.readLong())
        fun samples() = List(DayCurve.SLOTS) { input.readUnsignedByte().takeIf { it != NO_SAMPLE } }
        fun <T> list(read: () -> T) = List(input.readInt()) { read() }
        val version = input.readByte().toInt()
        if (version !in 1..VERSION) throw IOException("Unknown history format")
        fun <K> values(kinds: List<K>): Map<K, Int> = if (version < 2) emptyMap() else List(input.readByte().toInt()) { kinds[input.readByte().toInt()] to input.readInt() }.toMap()
        // Arguments are read in the order they were written.
        HealthData(
            nights = list {
                Night(date(), time(), time(), seconds(), seconds(), seconds(), seconds(), number(), number(), number(), number(),
                    list { StageSpan(time(), time(), Stage.entries[input.readByte().toInt()]) }, values(NightValue.entries))
            },
            days = list { Day(date(), number(), number(), number(), number(), number(), values(DayValue.entries)) },
            activities = list {
                Activity(Instant.ofEpochMilli(input.readLong()), number(), input.readLong().takeIf { it >= 0 }?.let(Duration::ofMillis),
                    input.readDouble().takeUnless { it.isNaN() }, number(), number())
            },
            curves = list {
                val date = date()
                val (heartRate, stress, bodyBattery) = List(3) { samples() }
                val (breathing, oxygen) = List(2) { if (version < 2) DayCurve.NO_VALUES else samples() }
                DayCurve(date, heartRate, stress, bodyBattery, List(24) { input.readInt() }, breathing, oxygen)
            },
            naps = if (version < 2) emptyList() else list { Nap(time(), time()) },
        )
    }
}
