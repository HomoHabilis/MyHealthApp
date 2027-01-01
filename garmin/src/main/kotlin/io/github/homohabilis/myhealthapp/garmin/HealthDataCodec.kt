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
    private const val VERSION = 1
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
            }
            list(data.days) { day ->
                out.writeLong(day.date.toEpochDay())
                for (value in listOf(day.steps, day.restingHeartRate, day.averageStress, day.bodyBatteryHigh, day.bodyBatteryLow)) number(value)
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
                for (values in listOf(curve.heartRate, curve.stress, curve.bodyBattery)) values.forEach { out.writeByte(it ?: NO_SAMPLE) }
                curve.steps.forEach(out::writeInt)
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
        if (input.readByte().toInt() != VERSION) throw IOException("Unknown history format")
        // Arguments are read in the order they were written.
        HealthData(
            nights = list {
                Night(date(), time(), time(), seconds(), seconds(), seconds(), seconds(), number(), number(), number(), number(),
                    list { StageSpan(time(), time(), Stage.entries[input.readByte().toInt()]) })
            },
            days = list { Day(date(), number(), number(), number(), number(), number()) },
            activities = list {
                Activity(Instant.ofEpochMilli(input.readLong()), number(), input.readLong().takeIf { it >= 0 }?.let(Duration::ofMillis),
                    input.readDouble().takeUnless { it.isNaN() }, number(), number())
            },
            curves = list { DayCurve(date(), samples(), samples(), samples(), List(24) { input.readInt() }) },
        )
    }
}
