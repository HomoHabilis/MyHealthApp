/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 * Adapted from the Garmin support in Gadgetbridge (https://gadgetbridge.org), see NOTICE.md.
 */
package io.github.homohabilis.myhealthapp.garmin

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class Stage { AWAKE, LIGHT, DEEP, REM }

data class StageSpan(val start: Instant, val end: Instant, val stage: Stage)

/** One night, filed under the date it ended. Null means that the watch did not record the value. */
data class Night(
    val date: LocalDate,
    val start: Instant,
    val end: Instant,
    val deep: Duration?,
    val light: Duration?,
    val rem: Duration?,
    val awake: Duration?,
    val score: Int?,
    val averageHeartRate: Int?,
    val lowestHeartRate: Int?,
    /** Overnight HRV in milliseconds. */
    val hrv: Int?,
    /** In order of time, and empty when the watch gave no stages. */
    val stages: List<StageSpan> = emptyList(),
) {
    /** Time asleep, or time in bed when the watch gave no stages. */
    val asleep: Duration get() = Duration.between(start, end).minus(awake ?: Duration.ZERO)
}

data class Day(
    val date: LocalDate,
    val steps: Int?,
    val restingHeartRate: Int?,
    val averageStress: Int?,
    val bodyBatteryHigh: Int?,
    val bodyBatteryLow: Int?,
)

data class Activity(
    val start: Instant,
    /** Garmin's sport number, for example 1 for running and 2 for cycling. */
    val sport: Int?,
    val duration: Duration?,
    val distanceMeters: Double?,
    val averageHeartRate: Int?,
    val calories: Int?,
)

/**
 * How a day went, by local clock time. The first three lists hold one average per five minutes, and null where
 * the watch has no value.
 */
data class DayCurve(
    val date: LocalDate,
    val heartRate: List<Int?>,
    val stress: List<Int?>,
    val bodyBattery: List<Int?>,
    /** Steps in each hour. Steps from before the first file of the day cannot be placed and are left out. */
    val steps: List<Int>,
) {
    companion object {
        const val SLOTS = 24 * 12
    }
}

data class HealthData(
    val nights: List<Night>,
    val days: List<Day>,
    val activities: List<Activity>,
    val curves: List<DayCurve> = emptyList(),
)

/** Turns the files from the watch into nights, days and activities, newest first. */
class HealthReader(private val zone: ZoneId) {
    private data class Sleep(val start: Long, val end: Long, val stages: List<Pair<Long, Int>>, val score: Int?)
    private data class Steps(val time: Long, val activity: Int, val total: Long)

    private val sleeps = mutableListOf<Sleep>()
    private val heartRates = sortedMapOf<Long, Int>()
    private val hrvByDate = mutableMapOf<LocalDate, Int>()
    private val restingByDate = mutableMapOf<LocalDate, Int>()
    private val stress = sortedMapOf<Long, Int>()
    private val bodyBattery = sortedMapOf<Long, Int>()
    private val steps = mutableListOf<Steps>()
    private val activities = sortedMapOf<Instant, Activity>()

    fun add(type: FileType, records: List<FitRecord>) = when (type) {
        FileType.SLEEP -> addSleep(records)
        FileType.MONITOR -> addMonitoring(records)
        FileType.HRV_STATUS -> addHrv(records)
        FileType.ACTIVITY -> addActivity(records)
        FileType.METRICS -> Unit // kept for later use
    }

    fun read(): HealthData {
        val nights = sleeps.map(::toNight)
            .groupBy { it.date }
            .map { (_, sameDate) -> sameDate.maxBy { Duration.between(it.start, it.end) } }
        val stressByDate = stress.entries.groupBy({ dateOf(it.key) }, { it.value })
        val batteryByDate = bodyBattery.entries.groupBy({ dateOf(it.key) }, { it.value })
        val stepsByDate = stepsByDate()
        val dates = stressByDate.keys + batteryByDate.keys + stepsByDate.keys + restingByDate.keys
        val days = dates.map { date ->
            Day(
                date = date,
                steps = stepsByDate[date],
                restingHeartRate = restingByDate[date],
                averageStress = stressByDate[date]?.average()?.let { Math.round(it).toInt() },
                bodyBatteryHigh = batteryByDate[date]?.max(),
                bodyBatteryLow = batteryByDate[date]?.min(),
            )
        }
        return HealthData(
            nights.sortedByDescending { it.date },
            days.sortedByDescending { it.date },
            activities.values.sortedByDescending { it.start },
            curves().sortedByDescending { it.date },
        )
    }

    private fun curves(): List<DayCurve> {
        val hearts = slots(heartRates)
        val stresses = slots(stress)
        val batteries = slots(bodyBattery)
        val hourly = stepsByHour()
        val empty = List<Int?>(DayCurve.SLOTS) { null }
        return (hearts.keys + stresses.keys + batteries.keys + hourly.keys).map { date ->
            DayCurve(
                date, hearts[date] ?: empty, stresses[date] ?: empty, batteries[date] ?: empty,
                hourly[date]?.toList() ?: List(24) { 0 },
            )
        }
    }

    private fun slots(samples: Map<Long, Int>): Map<LocalDate, List<Int?>> = samples.entries
        .groupBy { dateOf(it.key) }
        .mapValues { (_, ofDay) ->
            val bySlot = ofDay.groupBy({ localTime(it.key).toSecondOfDay() / (24 * 3600 / DayCurve.SLOTS) }, { it.value })
            List(DayCurve.SLOTS) { slot -> bySlot[slot]?.average()?.let { Math.round(it).toInt() } }
        }

    private fun stepsByHour(): Map<LocalDate, IntArray> = steps
        .groupBy { dateOf(it.time - 1) }
        .mapValues { (_, ofDay) ->
            val hours = IntArray(24)
            for (counts in ofDay.groupBy { it.activity }.values) {
                var before: Steps? = null
                for (count in counts.sortedBy { it.time }) {
                    val last = before
                    val added = count.total - (last?.total ?: 0)
                    val hour = localTime(count.time - 1).hour
                    // A large first count means that an earlier file with the details is missing.
                    if (added > 0 && (last != null || added <= MAX_FIRST_STEPS || hour == 0)) hours[hour] += added.toInt()
                    if (last == null || count.total > last.total) before = count
                }
            }
            hours
        }

    private fun addSleep(records: List<FitRecord>) {
        val stages = records.filter { it.message == SLEEP_STAGE }
            .mapNotNull { record -> record.timestamp?.let { time -> record.int(0)?.let { time to it } } }
            .sortedBy { it.first }
        val events = records.filter { it.message == EVENT && it.int(0) == SLEEP_EVENT }
        val start = events.firstOrNull { it.int(1) == 0 }?.timestamp ?: stages.firstOrNull()?.first ?: return
        val end = events.lastOrNull { it.int(1) == 1 }?.timestamp ?: stages.lastOrNull()?.first ?: return
        if (end <= start) return
        val score = records.lastOrNull { it.message == SLEEP_STATS }?.int(6)
        // Some watches send only "awake" placeholders when they cannot work out stages.
        val usable = stages.takeIf { list -> list.any { it.second > AWAKE } }.orEmpty()
        sleeps += Sleep(start, end, usable, score)
    }

    private fun toNight(sleep: Sleep): Night {
        val seconds = LongArray(5)
        val spans = mutableListOf<StageSpan>()
        var from = sleep.start
        // Each stage record marks the end of its stage.
        for ((time, stage) in sleep.stages) {
            val until = time.coerceIn(sleep.start, sleep.end)
            if (stage in seconds.indices) seconds[stage] += maxOf(0, until - from)
            STAGES[stage]?.takeIf { until > from }?.let { spans += StageSpan(GarminTime.toInstant(from), GarminTime.toInstant(until), it) }
            from = maxOf(from, until)
        }
        fun total(stage: Int) = if (sleep.stages.isEmpty()) null else Duration.ofSeconds(seconds[stage])
        val overnight = heartRates.subMap(sleep.start, sleep.end + 1).values
        val date = dateOf(sleep.end)
        return Night(
            date = date,
            start = GarminTime.toInstant(sleep.start),
            end = GarminTime.toInstant(sleep.end),
            deep = total(DEEP),
            light = total(LIGHT),
            rem = total(REM),
            awake = total(AWAKE),
            score = sleep.score,
            averageHeartRate = overnight.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() },
            lowestHeartRate = overnight.minOrNull(),
            hrv = hrvByDate[date],
            stages = spans,
        )
    }

    private fun addMonitoring(records: List<FitRecord>) {
        var clock: Long? = null
        for (record in records) {
            when (record.message) {
                MONITORING_INFO -> clock = record.timestamp ?: clock
                MONITORING -> {
                    // Most records carry only the low 16 bits of the time.
                    val short = record.long(26)
                    val last = clock
                    val time = when {
                        record.timestamp != null -> record.timestamp
                        short != null && last != null -> last + ((short - (last and 0xFFFF)) and 0xFFFF)
                        else -> last
                    } ?: continue
                    clock = time
                    record.int(27)?.takeIf { it > 0 }?.let { heartRates[time] = it }
                    val activity = record.int(5) ?: record.int(24)?.let { it and 0x1F } ?: -1
                    record.long(3)?.let { steps += Steps(time, activity, it) }
                }
                RESTING_HEART_RATE -> record.timestamp?.let { time ->
                    (record.int(1) ?: record.int(0))?.takeIf { it > 0 }?.let { restingByDate[dateOf(time)] = it }
                }
                STRESS -> (record.long(1) ?: record.timestamp)?.let { time ->
                    record.int(0)?.takeIf { it >= 0 }?.let { stress[time] = it }
                    record.int(3)?.takeIf { it in 0..100 }?.let { bodyBattery[time] = it }
                }
            }
        }
    }

    /** The watch counts up through the day, separately for walking, running and so on. */
    private fun stepsByDate(): Map<LocalDate, Int> = steps
        // The last count of a day can be stamped exactly midnight.
        .groupBy { dateOf(it.time - 1) }
        .mapValues { (_, ofDay) ->
            ofDay.groupBy { it.activity }.values.sumOf { counts -> counts.maxOf { it.total } }.toInt()
        }

    private fun addHrv(records: List<FitRecord>) {
        for (record in records.filter { it.message == HRV_SUMMARY }) {
            val time = record.timestamp ?: continue
            record.scaled(1, 128.0)?.let { hrvByDate[dateOf(time)] = Math.round(it).toInt() }
        }
    }

    private fun addActivity(records: List<FitRecord>) {
        for (record in records.filter { it.message == SESSION }) {
            val start = GarminTime.toInstant(record.long(2) ?: continue)
            activities[start] = Activity(
                start = start,
                sport = record.int(5),
                duration = (record.long(8) ?: record.long(7))?.let(Duration::ofMillis),
                distanceMeters = record.scaled(9, 100.0),
                averageHeartRate = record.int(16),
                calories = record.int(11),
            )
        }
    }

    private fun dateOf(garminSeconds: Long): LocalDate = GarminTime.toInstant(garminSeconds).atZone(zone).toLocalDate()

    private fun localTime(garminSeconds: Long) = GarminTime.toInstant(garminSeconds).atZone(zone).toLocalTime()

    private companion object {
        const val MAX_FIRST_STEPS = 500

        const val SESSION = 18
        const val EVENT = 21
        const val MONITORING = 55
        const val MONITORING_INFO = 103
        const val RESTING_HEART_RATE = 211
        const val STRESS = 227
        const val SLEEP_STAGE = 275
        const val SLEEP_STATS = 346
        const val HRV_SUMMARY = 370

        const val SLEEP_EVENT = 74
        const val AWAKE = 1
        const val LIGHT = 2
        const val DEEP = 3
        const val REM = 4
        val STAGES = mapOf(AWAKE to Stage.AWAKE, LIGHT to Stage.LIGHT, DEEP to Stage.DEEP, REM to Stage.REM)
    }
}
