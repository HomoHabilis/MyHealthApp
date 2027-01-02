/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Something the person logged by hand. */
data class Entry(val id: String, val time: Instant, val value: Value) {
    sealed interface Value
    data class Water(val milliliters: Int) : Value
    data class Alcohol(val name: String, val grams: Double) : Value
    data class BloodPressure(val systolic: Int, val diastolic: Int, val pulse: Int?) : Value

    /**
     * The date of the night this entry can affect, which is the date that night ends. Everything from noon to
     * noon counts, so a drink after midnight belongs to the same night as one before it.
     */
    fun night(zone: ZoneId): LocalDate = time.atZone(zone).toLocalDateTime().plusHours(12).toLocalDate()

    /** The same entry at the last moment before [now] when the clock showed [clock]. */
    fun at(clock: LocalTime, now: Instant, zone: ZoneId): Entry {
        val today = now.atZone(zone).toLocalDate()
        val candidate = today.atTime(clock).atZone(zone).toInstant()
        return copy(time = if (candidate <= now) candidate else today.minusDays(1).atTime(clock).atZone(zone).toInstant())
    }

    fun encode(): ByteArray = when (value) {
        is Water -> listOf("water", value.milliliters)
        is Alcohol -> listOf("alcohol", value.grams, value.name)
        is BloodPressure -> listOf("pressure", value.systolic, value.diastolic, value.pulse ?: "")
    }.let { fields -> (listOf(VERSION, time.toEpochMilli()) + fields).joinToString("\t").toByteArray() }

    companion object {
        private const val VERSION = 1

        fun decode(id: String, content: ByteArray): Entry {
            val fields = String(content).split("\t")
            require(fields[0].toInt() == VERSION) { "Entry from a newer version" }
            val value = when (val kind = fields[2]) {
                "water" -> Water(fields[3].toInt())
                "alcohol" -> Alcohol(name = fields[4], grams = fields[3].toDouble())
                "pressure" -> BloodPressure(fields[3].toInt(), fields[4].toInt(), fields[5].toIntOrNull())
                else -> throw IllegalArgumentException("Unknown entry $kind")
            }
            return Entry(id, Instant.ofEpochMilli(fields[1].toLong()), value)
        }

        /** Returns null when the numbers cannot be a real measurement, which usually means a typing mistake. */
        fun bloodPressure(systolic: Int?, diastolic: Int?, pulse: Int?): BloodPressure? {
            if (systolic == null || diastolic == null) return null
            if (systolic !in 50..280 || diastolic !in 30..180 || diastolic >= systolic) return null
            if (pulse != null && pulse !in 25..250) return null
            return BloodPressure(systolic, diastolic, pulse)
        }

        /** Grams of pure alcohol: volume times strength times the density of alcohol. */
        fun drink(name: String, milliliters: Int, percent: Double) = Alcohol(name, milliliters * percent / 100 * 0.789)
    }
}
