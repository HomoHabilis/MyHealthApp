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

/**
 * What a watch may say about a night beyond the basics. [key] is the name on the screens, which see the stored
 * number divided by [scale]. The history file stores the position in this list, so new ones go at the end.
 */
enum class NightValue(val key: String, val scale: Int = 1) {
    /** Breaths per minute. */
    BREATHING("breathing", 10),

    /** Blood oxygen in percent. */
    OXYGEN("oxygen"),
    OXYGEN_LOWEST("oxygenLow"),
    RESTLESS_MOMENTS("restless"),
    AWAKENINGS("awakenings"),

    /** The average of seven nights, and the range that the watch found to be normal for this person. */
    HRV_WEEK("hrvWeek"),
    HRV_NORMAL_FROM("hrvFrom"),
    HRV_NORMAL_TO("hrvTo"),

    /** 1 poor, 2 low, 3 unbalanced, 4 balanced. */
    HRV_STATUS("hrvStatus"),

    /** The parts of the sleep score, each from 0 to 100. */
    SCORE_DURATION("scoreDuration"),
    SCORE_DEEP("scoreDeep"),
    SCORE_LIGHT("scoreLight"),
    SCORE_REM("scoreRem"),
    SCORE_AWAKE("scoreAwake"),
    SCORE_RESTLESSNESS("scoreRestless"),
    SCORE_RECOVERY("scoreRecovery"),
}

/** The same for a day. */
enum class DayValue(val key: String, val scale: Int = 1) {
    /** Running or general VO2 max, in ml/kg/min. */
    VO2_MAX("vo2max", 10),

    /** From 0 to 100. Only some models work it out. */
    READINESS("readiness"),

    /** Training load of the last days, and of the last weeks. */
    LOAD("load"),
    LOAD_USUAL("loadUsual"),

    /** When the body has recovered from training, in minutes since 1970. */
    RECOVERED_AT("recoveredAt"),

    /** Race times the watch predicts, in seconds. */
    RACE_5K("race5k"),
    RACE_10K("race10k"),
    RACE_HALF("raceHalf"),
    RACE_MARATHON("raceMarathon"),
    MODERATE_MINUTES("moderate"),
    VIGOROUS_MINUTES("vigorous"),

    /** Garmin's word for how training goes, as the position in [TRAINING_STATUSES]. Only its export says it in words. */
    TRAINING_STATUS("status"),

    /** Water that was logged in Garmin Connect or on the watch, in milliliters. */
    WATER("water"),

    /** How often the watch warned of an unusual heart rate at rest, and the highest rate it warned of. */
    HEART_ALERTS("alerts"),
    HEART_ALERT_HIGHEST("alertHigh"),

    /** Garmin's fitness age, and the real age on the same day. */
    FITNESS_AGE("fitnessAge", 10),
    AGE("age", 10),
}

val TRAINING_STATUSES = listOf("NO_STATUS", "DETRAINING", "RECOVERY", "MAINTAINING", "PRODUCTIVE", "PEAKING", "OVERREACHING", "UNPRODUCTIVE", "STRAINED", "PAUSED")

data class Nap(val start: Instant, val end: Instant)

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
    val values: Map<NightValue, Int> = emptyMap(),
) {
    /** Time asleep, or time in bed when the watch gave no stages. */
    val asleep: Duration get() = Duration.between(start, end).minus(awake ?: Duration.ZERO)

    /** Takes missing values from another record of the same night. The stages and times stay together. */
    fun filledFrom(other: Night): Night {
        val staged = if (deep == null && light == null && other.light != null) other else this
        return staged.copy(
            score = score ?: other.score,
            averageHeartRate = averageHeartRate ?: other.averageHeartRate,
            lowestHeartRate = lowestHeartRate ?: other.lowestHeartRate,
            hrv = hrv ?: other.hrv,
            values = other.values + values,
        )
    }
}

data class Day(
    val date: LocalDate,
    val steps: Int?,
    val restingHeartRate: Int?,
    val averageStress: Int?,
    val bodyBatteryHigh: Int?,
    val bodyBatteryLow: Int?,
    val values: Map<DayValue, Int> = emptyMap(),
) {
    /** Takes missing values from another record of the same day. Steps only ever grow, so the larger count is the later one. */
    fun filledFrom(other: Day) = Day(
        date = date,
        steps = listOfNotNull(steps, other.steps).maxOrNull(),
        restingHeartRate = restingHeartRate ?: other.restingHeartRate,
        averageStress = averageStress ?: other.averageStress,
        bodyBatteryHigh = listOfNotNull(bodyBatteryHigh, other.bodyBatteryHigh).maxOrNull(),
        bodyBatteryLow = listOfNotNull(bodyBatteryLow, other.bodyBatteryLow).minOrNull(),
        values = other.values + values,
    )
}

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
 * How a day went, by local clock time. Each list holds one average per five minutes, and null where the watch has
 * no value, except for the steps.
 */
data class DayCurve(
    val date: LocalDate,
    val heartRate: List<Int?>,
    val stress: List<Int?>,
    val bodyBattery: List<Int?>,
    /** Steps in each hour. Steps from before the first file of the day cannot be placed and are left out. */
    val steps: List<Int>,
    /** Breaths per minute, times [BREATHING_SCALE]. */
    val breathing: List<Int?> = NO_VALUES,
    /** Blood oxygen in percent. */
    val oxygen: List<Int?> = NO_VALUES,
) {
    fun filledFrom(other: DayCurve) = DayCurve(
        date,
        heartRate.zip(other.heartRate) { a, b -> a ?: b },
        stress.zip(other.stress) { a, b -> a ?: b },
        bodyBattery.zip(other.bodyBattery) { a, b -> a ?: b },
        steps.zip(other.steps) { a, b -> maxOf(a, b) },
        breathing.zip(other.breathing) { a, b -> a ?: b },
        oxygen.zip(other.oxygen) { a, b -> a ?: b },
    )

    companion object {
        const val SLOTS = 24 * 12
        const val BREATHING_SCALE = 5
        val NO_VALUES = List<Int?>(SLOTS) { null }
    }
}

data class HealthData(
    val nights: List<Night>,
    val days: List<Day>,
    val activities: List<Activity>,
    val curves: List<DayCurve> = emptyList(),
    val naps: List<Nap> = emptyList(),
) {
    /** Joins two sources. Where both know a value, this one wins. */
    fun filledFrom(other: HealthData): HealthData {
        val curves = join(curves, other.curves, { it.date }, DayCurve::filledFrom)
        val both = this.curves.mapTo(mutableSetOf()) { it.date }.apply { retainAll(other.curves.mapTo(mutableSetOf()) { it.date }) }
        val joined = curves.filter { it.date in both }.associateBy { it.date }
        val days = join(days, other.days, { it.date }, Day::filledFrom).map { day ->
            // Each source may cover only a part of the day, so the average has to come from both.
            val stress = joined[day.date]?.stress?.filterNotNull().orEmpty()
            if (stress.isEmpty()) day else day.copy(averageStress = Math.round(stress.average()).toInt())
        }
        return HealthData(
            join(nights, other.nights, { it.date }, Night::filledFrom),
            days,
            join(activities, other.activities, { it.start }) { mine, _ -> mine },
            curves,
            join(naps, other.naps, { it.start }) { mine, _ -> mine },
        )
    }

    private fun <T : Any, K : Comparable<K>> join(mine: List<T>, others: List<T>, key: (T) -> K, fill: (T, T) -> T): List<T> {
        val result = mine.associateByTo(mutableMapOf(), key)
        for (other in others) result.merge(key(other), other) { a, b -> fill(a, b) }
        return result.values.sortedByDescending(key)
    }
}

/** Turns the files from the watch into nights, days and activities, newest first. */
class HealthReader(private val zone: ZoneId) {
    /**
     * One sleep, as its stages or, from Garmin's summaries, as the seconds spent in each stage. Each stage carries the
     * time at which it ended.
     */
    private data class Sleep(
        val start: Long,
        val end: Long,
        val stages: List<Pair<Long, Int>>,
        val score: Int?,
        val totals: Map<Int, Long>? = null,
        val values: Map<NightValue, Int> = emptyMap(),
    )

    /** The last value of each kind for each day, whatever order the files come in. */
    private inner class Latest<K : Any> {
        private val byDate = mutableMapOf<LocalDate, MutableMap<K, Pair<Long, Int>>>()
        val dates get() = byDate.keys
        fun add(time: Long, kind: K, value: Int?) {
            if (value != null) byDate.getOrPut(dateOf(time)) { mutableMapOf() }.merge(kind, time to value) { old, new -> if (new.first >= old.first) new else old }
        }
        operator fun get(date: LocalDate): Map<K, Int> = byDate[date]?.mapValues { it.value.second }.orEmpty()
    }

    private data class Steps(val time: Long, val activity: Int, val total: Long)

    private val sleeps = mutableListOf<Sleep>()
    private val heartRates = Samples()
    private val hrvByDate = mutableMapOf<LocalDate, Int>()
    private val restingByDate = mutableMapOf<LocalDate, Int>()
    private val stress = Samples()
    private val bodyBattery = Samples()
    private val breaths = Samples()
    private val oxygen = Samples()
    private val dayValues = Latest<DayValue>()
    private val hrvValues = Latest<NightValue>()
    /** Minutes of moderate and of vigorous movement, by the time they were counted. */
    private val movement = mutableMapOf<Long, Pair<Int, Int>>()
    private val naps = sortedMapOf<Instant, Nap>()
    private val steps = mutableListOf<Steps>()
    private val activities = sortedMapOf<Instant, Activity>()
    private val summaries = mutableMapOf<LocalDate, Day>()

    fun add(type: FileType, records: List<FitRecord>) = when (type) {
        FileType.SLEEP -> addSleep(records)
        FileType.MONITOR -> addMonitoring(records)
        FileType.HRV_STATUS -> addHrv(records)
        FileType.ACTIVITY -> addActivity(records)
        FileType.METRICS -> addMetrics(records)
    }.also { addNaps(records) }

    /** A day as Garmin Connect summed it up. Fills what the files from the watch do not say. */
    fun add(day: Day) {
        summaries[day.date] = summaries[day.date]?.filledFrom(day) ?: day
    }

    /** A single value from Garmin Connect. The latest of a day counts, also against the files. */
    fun add(time: Instant, kind: DayValue, value: Int) = dayValues.add(GarminTime.fromEpochSeconds(time.epochSecond), kind, value)

    /** A night as Garmin Connect summed it up, without the order of the stages. */
    fun addNight(start: Instant, end: Instant, deep: Duration?, light: Duration?, rem: Duration?, awake: Duration?, score: Int?) {
        if (end <= start) return
        val totals = mapOf(DEEP to deep, LIGHT to light, REM to rem, AWAKE to awake).mapNotNull { (stage, time) -> time?.let { stage to it.seconds } }.toMap()
        sleeps += Sleep(GarminTime.fromEpochSeconds(start.epochSecond), GarminTime.fromEpochSeconds(end.epochSecond), emptyList(), score, totals)
    }

    fun addHrv(date: LocalDate, value: Int) {
        hrvByDate.putIfAbsent(date, value)
    }

    /** Skips an activity that is already known from its file. */
    fun add(activity: Activity) {
        val near = activities.subMap(activity.start.minus(SAME_START), activity.start.plus(SAME_START))
        if (near.isEmpty()) activities[activity.start] = activity
    }

    fun read(): HealthData {
        val nights = joinParts(sleeps).map(::toNight)
            .groupBy { it.date }
            .map { (_, sameDate) ->
                sameDate.sortedWith(compareByDescending<Night> { it.stages.isNotEmpty() }.thenByDescending { Duration.between(it.start, it.end) })
                    .reduce { best, other -> best.filledFrom(other) }
            }
        val hearts = byDay(heartRates)
        val stresses = byDay(stress)
        val batteries = byDay(bodyBattery)
        val breathing = byDay(breaths)
        val oxygens = byDay(oxygen)
        val stepsByDate = stepsByDate()
        for ((date, minutes) in movement.entries.groupBy({ dateOf(it.key - 1) }, { it.value })) {
            val midday = GarminTime.fromEpochSeconds(date.atTime(12, 0).atZone(zone).toEpochSecond())
            dayValues.add(midday, DayValue.MODERATE_MINUTES, minutes.sumOf { it.first })
            dayValues.add(midday, DayValue.VIGOROUS_MINUTES, minutes.sumOf { it.second })
        }
        val dates = hearts.keys + stresses.keys + batteries.keys + stepsByDate.keys + restingByDate.keys + summaries.keys + dayValues.dates
        val days = dates.map { date ->
            val day = Day(
                date = date,
                steps = stepsByDate[date],
                restingHeartRate = restingByDate[date],
                averageStress = stresses[date]?.average,
                bodyBatteryHigh = batteries[date]?.high,
                bodyBatteryLow = batteries[date]?.low,
                values = dayValues[date],
            )
            summaries[date]?.let(day::filledFrom) ?: day
        }
        val hourly = stepsByHour()
        val empty = DayCurve.NO_VALUES
        val curves = (hearts.keys + stresses.keys + batteries.keys + hourly.keys + breathing.keys + oxygens.keys).map { date ->
            DayCurve(
                date, hearts[date]?.slots ?: empty, stresses[date]?.slots ?: empty, batteries[date]?.slots ?: empty,
                hourly[date]?.toList() ?: List(24) { 0 }, breathing[date]?.slots ?: empty, oxygens[date]?.slots ?: empty,
            )
        }
        return HealthData(
            nights.sortedByDescending { it.date },
            days.sortedByDescending { it.date },
            activities.values.sortedByDescending { it.start },
            curves.sortedByDescending { it.date },
            naps.values.sortedByDescending { it.start },
        )
    }

    /**
     * A sync in the middle of the night splits one sleep over several files. This joins the parts again, and a short
     * gap between them counts as awake.
     */
    private fun joinParts(all: List<Sleep>): List<Sleep> {
        val (summaries, recorded) = all.partition { it.totals != null }
        val result = mutableListOf<Sleep>()
        for (next in recorded.sortedWith(compareBy<Sleep> { it.start }.thenByDescending { it.end })) {
            val last = result.lastOrNull()
            if (last == null || next.start - last.end > MAX_GAP || last.stages.isEmpty() != next.stages.isEmpty()) {
                result += next
                continue
            }
            // The watch judges the whole sleep at its end, so the later part has the final score.
            val (final, earlier) = if (next.end > last.end) next to last else last to next
            val gap = if (next.start > last.end && next.stages.isNotEmpty()) listOf(next.start to AWAKE) else emptyList()
            result[result.lastIndex] = Sleep(
                last.start, final.end, last.stages + gap + next.stages.filter { it.first > maxOf(last.end, next.start) },
                final.score ?: earlier.score, values = earlier.values + final.values,
            )
        }
        return summaries + result
    }

    private class DaySamples(val average: Int, val high: Int, val low: Int, val slots: List<Int?>)

    /** Years of samples pass through here, so this keeps plain numbers and looks up the local time once per hour. */
    private fun byDay(samples: Samples): Map<LocalDate, DaySamples> {
        val result = mutableMapOf<LocalDate, DaySamples>()
        val sums = IntArray(DayCurve.SLOTS)
        val counts = IntArray(DayCurve.SLOTS)
        var high = Int.MIN_VALUE
        var low = Int.MAX_VALUE
        var date: LocalDate? = null
        fun finish() {
            date?.let {
                val slots = List(DayCurve.SLOTS) { slot -> if (counts[slot] == 0) null else rounded(sums[slot], counts[slot]) }
                result[it] = DaySamples(rounded(sums.sum(), counts.sum()), high, low, slots)
            }
            sums.fill(0)
            counts.fill(0)
            high = Int.MIN_VALUE
            low = Int.MAX_VALUE
        }
        var hour = Long.MIN_VALUE
        var hourStart = 0
        var hourDate = LocalDate.MIN
        samples.forEach { time, value ->
            if (Math.floorDiv(time, 3600L) != hour) {
                hour = Math.floorDiv(time, 3600L)
                val local = GarminTime.toInstant(hour * 3600).atZone(zone)
                hourStart = local.toLocalTime().toSecondOfDay()
                hourDate = local.toLocalDate()
            }
            val second = hourStart + Math.floorMod(time, 3600L).toInt()
            // In zones with a half hour, midnight falls inside one of these hours.
            val day = if (second < 24 * 3600) hourDate else hourDate.plusDays(1)
            if (day != date) {
                finish()
                date = day
            }
            val slot = second % (24 * 3600) / (24 * 3600 / DayCurve.SLOTS)
            sums[slot] += value
            counts[slot]++
            high = maxOf(high, value)
            low = minOf(low, value)
        }
        finish()
        return result
    }

    private fun rounded(sum: Int, count: Int) = Math.round(sum.toDouble() / count).toInt()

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
        val stats = records.lastOrNull { it.message == SLEEP_STATS }
        val values = mutableMapOf<NightValue, Int>()
        for ((value, field) in SCORE_FIELDS) stats?.int(field)?.takeIf { it in 0..100 }?.let { values[value] = it }
        stats?.int(11)?.let { values[NightValue.AWAKENINGS] = it }
        records.lastOrNull { it.message == RESTLESS_MOMENTS }?.int(1)?.let { values[NightValue.RESTLESS_MOMENTS] = it }
        // Some watches send only "awake" placeholders when they cannot work out stages.
        val usable = stages.takeIf { list -> list.any { it.second > AWAKE } }.orEmpty()
        sleeps += Sleep(start, end, usable, stats?.int(6), values = values)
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
        fun total(stage: Int) = if (sleep.stages.isEmpty()) sleep.totals?.get(stage)?.let(Duration::ofSeconds) else Duration.ofSeconds(seconds[stage])
        var (sum, count, lowest) = Triple(0, 0, Int.MAX_VALUE)
        heartRates.forEach(sleep.start, sleep.end) { _, rate ->
            sum += rate
            count++
            lowest = minOf(lowest, rate)
        }
        val date = dateOf(sleep.end)
        val values = sleep.values + hrvValues[date] + buildMap {
            average(breaths, sleep)?.let { put(NightValue.BREATHING, Math.round(it * NightValue.BREATHING.scale / DayCurve.BREATHING_SCALE).toInt()) }
            average(oxygen, sleep)?.let { put(NightValue.OXYGEN, Math.round(it).toInt()) }
            var lowestOxygen = Int.MAX_VALUE
            oxygen.forEach(sleep.start, sleep.end) { _, value -> lowestOxygen = minOf(lowestOxygen, value) }
            if (lowestOxygen <= 100) put(NightValue.OXYGEN_LOWEST, lowestOxygen)
        }
        return Night(
            date = date,
            start = GarminTime.toInstant(sleep.start),
            end = GarminTime.toInstant(sleep.end),
            deep = total(DEEP),
            light = total(LIGHT),
            rem = total(REM),
            awake = total(AWAKE),
            score = sleep.score,
            averageHeartRate = if (count == 0) null else rounded(sum, count),
            lowestHeartRate = lowest.takeIf { count > 0 },
            hrv = hrvByDate[date],
            stages = spans,
            values = values,
        )
    }

    private fun average(samples: Samples, sleep: Sleep): Double? {
        var sum = 0L
        var count = 0
        samples.forEach(sleep.start, sleep.end) { _, value ->
            sum += value
            count++
        }
        return if (count == 0) null else sum.toDouble() / count
    }

    private fun addMonitoring(records: List<FitRecord>) {
        var clock: Long? = null
        val minutes = mutableMapOf<Long, Pair<Int, Int>>()
        for (record in records) {
            when (record.message) {
                MONITORING_INFO -> clock = record.timestamp ?: clock
                MONITORING -> {
                    // Most records carry only the low 16 bits of the time. It can also step back a little.
                    val short = record.long(26)
                    val last = clock
                    val time = when {
                        record.timestamp != null -> record.timestamp
                        short != null && last != null -> last + (short - last).toShort()
                        else -> last
                    } ?: continue
                    clock = time
                    record.int(27)?.takeIf { it > 0 }?.let { heartRates.add(time, it) }
                    val activity = record.int(5) ?: record.int(24)?.let { it and 0x1F } ?: -1
                    record.long(3)?.let { steps += Steps(time, activity, it) }
                    val moderate = record.int(33) ?: 0
                    val vigorous = record.int(34) ?: 0
                    if (moderate > 0 || vigorous > 0) minutes.merge(time, moderate to vigorous) { a, b -> a.first + b.first to a.second + b.second }
                }
                RESTING_HEART_RATE -> record.timestamp?.let { time ->
                    (record.int(1) ?: record.int(0))?.takeIf { it > 0 }?.let { restingByDate[dateOf(time)] = it }
                }
                RESPIRATION -> record.timestamp?.let { time ->
                    record.scaled(0, 100.0)?.takeIf { it >= 1 && it <= 50 }?.let { breaths.add(time, Math.round(it * DayCurve.BREATHING_SCALE).toInt()) }
                }
                OXYGEN -> record.timestamp?.let { time -> record.int(0)?.takeIf { it in 1..100 }?.let { oxygen.add(time, it) } }
                STRESS -> (record.long(1) ?: record.timestamp)?.let { time ->
                    record.int(0)?.takeIf { it >= 0 }?.let { stress.add(time, it) }
                    record.int(3)?.takeIf { it in 0..100 }?.let { bodyBattery.add(time, it) }
                }
            }
        }
        // The same file can come twice, once from the watch and once from an export.
        movement += minutes
    }

    private fun addMetrics(records: List<FitRecord>) {
        // Some records carry no time of their own and belong to the one before them, or else to the file.
        var clock = records.firstOrNull { it.message == FILE_ID }?.long(4)
        for (record in records) {
            clock = record.timestamp ?: record.long(0).takeIf { record.message == MAX_MET } ?: clock
            val time = clock ?: continue
            when (record.message) {
                // Cycling has a value of its own, which would make the trend jump.
                MAX_MET -> if (record.int(8) != CYCLING) dayValues.add(time, DayValue.VO2_MAX, record.positive(2))
                TRAINING_READINESS -> dayValues.add(time, DayValue.READINESS, record.int(0)?.takeIf { it in 1..100 })
                TRAINING_LOAD -> {
                    dayValues.add(time, DayValue.LOAD, record.int(3))
                    dayValues.add(time, DayValue.LOAD_USUAL, record.int(4))
                }
                RECOVERY -> record.int(0)?.let { minutes ->
                    dayValues.add(time, DayValue.RECOVERED_AT, ((record.long(1) ?: time) + GarminTime.EPOCH).floorDiv(60L).toInt() + minutes)
                }
                RACE_PREDICTION -> RACES.forEachIndexed { i, race -> dayValues.add(time, race, record.positive(i + 1)) }
            }
        }
    }

    private fun FitRecord.positive(field: Int) = int(field)?.takeIf { it > 0 }

    private fun addNaps(records: List<FitRecord>) {
        for (record in records.filter { it.message == NAP }) {
            val start = GarminTime.toInstant(record.long(0) ?: continue)
            val end = GarminTime.toInstant(record.long(2) ?: continue)
            if (record.int(5) == 1) naps.remove(start) else if (end > start) naps[start] = Nap(start, end)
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
            fun milliseconds(field: Int) = record.scaled(field, 128.0)?.takeIf { it > 0 }?.let { Math.round(it).toInt() }
            milliseconds(1)?.let { hrvByDate[dateOf(time)] = it }
            hrvValues.add(time, NightValue.HRV_WEEK, milliseconds(0))
            hrvValues.add(time, NightValue.HRV_NORMAL_FROM, milliseconds(4))
            hrvValues.add(time, NightValue.HRV_NORMAL_TO, milliseconds(5))
            hrvValues.add(time, NightValue.HRV_STATUS, record.int(6)?.takeIf { it in 1..4 })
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

    companion object {
        /** The messages this class understands. */
        val MESSAGES by lazy { setOf(SESSION, EVENT, MONITORING, MONITORING_INFO, RESTING_HEART_RATE, STRESS, SLEEP_STAGE, SLEEP_STATS, HRV_SUMMARY,
            RESPIRATION, OXYGEN, MAX_MET, TRAINING_READINESS, TRAINING_LOAD, RECOVERY, RACE_PREDICTION, RESTLESS_MOMENTS, NAP, FILE_ID) }

        private val SAME_START: Duration = Duration.ofMinutes(2)
        private const val MAX_FIRST_STEPS = 500
        private const val MAX_GAP = 3600L

        private const val FILE_ID = 0
        private const val SESSION = 18
        private const val EVENT = 21
        private const val MONITORING = 55
        private const val MONITORING_INFO = 103
        private const val RESTING_HEART_RATE = 211
        private const val STRESS = 227
        private const val MAX_MET = 229
        private const val OXYGEN = 269
        private const val SLEEP_STAGE = 275
        private const val RECOVERY = 284
        private const val RESPIRATION = 297
        private const val RACE_PREDICTION = 339
        private const val SLEEP_STATS = 346
        private const val TRAINING_READINESS = 369
        private const val HRV_SUMMARY = 370
        private const val TRAINING_LOAD = 378
        private const val RESTLESS_MOMENTS = 382
        private const val NAP = 412
        private const val CYCLING = 1

        private val RACES = listOf(DayValue.RACE_5K, DayValue.RACE_10K, DayValue.RACE_HALF, DayValue.RACE_MARATHON)
        private val SCORE_FIELDS = mapOf(
            NightValue.SCORE_AWAKE to 1, NightValue.SCORE_DEEP to 3, NightValue.SCORE_DURATION to 4, NightValue.SCORE_LIGHT to 5,
            NightValue.SCORE_RECOVERY to 8, NightValue.SCORE_REM to 9, NightValue.SCORE_RESTLESSNESS to 10,
        )

        private const val SLEEP_EVENT = 74
        private const val AWAKE = 1
        private const val LIGHT = 2
        private const val DEEP = 3
        private const val REM = 4
        private val STAGES = mapOf(AWAKE to Stage.AWAKE, LIGHT to Stage.LIGHT, DEEP to Stage.DEEP, REM to Stage.REM)
    }
}
