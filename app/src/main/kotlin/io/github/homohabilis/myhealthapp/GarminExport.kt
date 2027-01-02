/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.Activity
import io.github.homohabilis.myhealthapp.garmin.Day
import io.github.homohabilis.myhealthapp.garmin.DayValue
import io.github.homohabilis.myhealthapp.garmin.FileType
import io.github.homohabilis.myhealthapp.garmin.FitFile
import io.github.homohabilis.myhealthapp.garmin.HealthData
import io.github.homohabilis.myhealthapp.garmin.HealthReader
import io.github.homohabilis.myhealthapp.garmin.ProtocolException
import io.github.homohabilis.myhealthapp.garmin.TRAINING_STATUSES
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Reads the ZIP file from "Export Your Data" on Garmin's website. It holds the original files of the watch, in more
 * ZIP files inside, and Garmin's own summaries as JSON. Garmin does not document any of it, so everything is optional.
 *
 * The content goes through memory only, because a copy on the phone's storage would not be encrypted.
 */
class GarminExport(private val zone: ZoneId, private val onProgress: (Int) -> Unit) {
    private val reader = HealthReader(zone)

    /** Files that held health data. */
    var used = 0
        private set
    var damaged = 0
        private set

    /** An archive stopped before its end, as after an interrupted download. */
    var cutOff = false
        private set

    /** What went wrong and how often, without names or values. */
    val problems = sortedMapOf<String, Int>()

    /** The first damaged files by name, each with the reason. Names are shortened by [masked]. */
    val damagedFiles = mutableListOf<String>()

    /** Kinds of files that this app does not use, and how many there are. */
    val unused = sortedMapOf<String, Int>()

    /** What the fields are called in files that should have given values and did not. Never the values. */
    val fieldNames = sortedMapOf<String, String>()

    /** How many values came from Garmin's training files. */
    val training = sortedMapOf<String, Int>()

    /** Valid but unusual ways in which the archive was written. */
    val oddities = sortedMapOf<String, Int>()
    private var seen = 0
    private val manual = mutableListOf<Activity>()
    private val water = mutableMapOf<LocalDate, Double>()
    private val alerts = mutableMapOf<LocalDate, MutableMap<String, Int>>()
    private val knownWater = HashSet<String>()

    /** Can be called several times, for an export that came in parts. */
    fun add(input: InputStream) {
        val before = seen
        if (!readZip(ZipScanner(input), 0) && seen > before) cutOff = true
    }

    fun result(): HealthData {
        manual.forEach(reader::add) // after the files, which know more
        fun add(date: LocalDate, kind: DayValue, value: Int) = reader.add(noon(date), kind, value)
        for ((date, amount) in water) Math.round(amount).toInt().takeIf { it > 0 }?.let { add(date, DayValue.WATER, it) }
        for ((date, rates) in alerts) {
            add(date, DayValue.HEART_ALERTS, rates.size)
            add(date, DayValue.HEART_ALERT_HIGHEST, rates.values.max())
        }
        return reader.read()
    }

    /** Returns whether the archive was there to its end. */
    private fun readZip(zip: ZipScanner, depth: Int): Boolean {
        try {
            return readEntries(zip, depth)
        } finally {
            for ((oddity, count) in zip.oddities) oddities.merge(oddity, count, Int::plus)
        }
    }

    private fun readEntries(zip: ZipScanner, depth: Int): Boolean {
        while (true) {
            var entry: ZipScanner.Entry? = null
            if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
            try {
                entry = zip.next() ?: return zip.complete
                use(entry, depth)
                zip.finish()
                if (!entry.intact) problem(ZipScanner.DamagedException("Checksum differs from the archive's"), entry)
            } catch (e: InterruptedIOException) {
                throw e
            } catch (e: IOException) {
                // A damaged file must not hide the ones after it. An archive inside another one leaves it to that one.
                if (zip.failure != null) {
                    if (depth > 0) throw e
                    problem(e, entry)
                    return false
                }
                problem(e, entry)
                zip.giveUp()
            } catch (e: ProtocolException) {
                problem(e, entry)
            } catch (e: JSONException) { // not a RuntimeException on Android
                problem(e, entry)
            } catch (e: RuntimeException) {
                problem(e, entry)
            }
            if (++seen % 25 == 0) onProgress(seen)
        }
    }

    private fun use(entry: ZipScanner.Entry, depth: Int) {
        val name = entry.name.substringAfterLast('/').lowercase()
        when {
            name.endsWith(".zip") && depth < MAX_DEPTH -> {
                val inner = ZipScanner(entry.content)
                if (!readZip(inner, depth + 1)) problem(ZipScanner.DamagedException("An inner archive has no end after ${inner.files} files and ${inner.bytes} bytes"), entry)
            }
            name.endsWith(".fit") -> addFit(read(entry.content))
            name.endsWith(".json") -> {
                val kind = kindOf(entry.name)
                val use = summaryReader(name)
                if (use == null) return skipped(kind)
                val items = items(JSONTokener(String(read(entry.content))).nextValue())
                val before = training.values.sum()
                items.forEach(use)
                if (items.isNotEmpty() && COUNTED.any { it in name } && training.values.sum() == before) fieldNames.putIfAbsent(kind, fieldsOf(items[0]))
                used++
            }
            else -> skipped("*." + name.substringAfterLast('.', "").filter(Char::isLetterOrDigit).take(8))
        }
    }

    private fun skipped(kind: String) {
        unused.merge(kind, 1, Int::plus)
    }

    private fun problem(e: Exception, entry: ZipScanner.Entry?) {
        damaged++
        // Only our own words: other messages can quote the file.
        val text = if (e is ZipScanner.DamagedException || e is ProtocolException) e.message!!
            else "${e.javaClass.simpleName} at line ${e.stackTrace.firstOrNull { "GarminExport" in it.className }?.lineNumber}"
        problems.merge(text, 1, Int::plus)
        if (entry != null && damagedFiles.size < MAX_NAMED) {
            damagedFiles += "${masked(entry.name)}: $text${entry.oddity?.let { " ($it)" } ?: ""}"
        }
    }

    private fun read(zip: InputStream): ByteArray {
        val content = zip.readNBytes(MAX_SIZE + 1)
        if (content.size > MAX_SIZE) throw ProtocolException("Too large to be one of Garmin's files")
        return content
    }

    private fun addFit(content: ByteArray) {
        val records = FitFile.parse(content, MESSAGES)
        val type = FileType.of(records)
            ?: return skipped("FIT type ${records.firstOrNull { it.message == 0 }?.int(0) ?: "unknown"}")
        reader.add(type, records)
        used++
    }

    private fun summaryReader(name: String): ((JSONObject) -> Unit)? = when {
        "sleepdata" in name -> ::addNight
        name.startsWith("udsfile") -> ::addDay
        "healthstatusdata" in name -> ::addHealthStatus
        "summarizedactivities" in name -> ::addActivity
        TRAINING.any { it in name } -> ::addTraining
        "hydrationlog" in name -> ::addWater
        "abnormalhrevents" in name -> ::addAlert
        "fitnessagedata" in name -> ::addFitnessAge
        else -> null
    }

    /** The records in a file, which are in a list, sometimes with one more object and list around them. */
    private fun items(value: Any?): List<JSONObject> = when (value) {
        is JSONArray -> (0 until value.length()).mapNotNull(value::optJSONObject).flatMap { inner ->
            inner.optJSONArray("summarizedActivitiesExport")?.let(::items) ?: listOf(inner)
        }
        is JSONObject -> value.keys().asSequence().mapNotNull(value::optJSONArray).firstOrNull()?.let(::items) ?: listOf(value)
        else -> emptyList()
    }

    private fun addNight(json: JSONObject) {
        val start = json.time("sleepStartTimestampGMT") ?: return
        val end = json.time("sleepEndTimestampGMT") ?: return
        fun stage(name: String) = json.whole("${name}SleepSeconds")?.let { Duration.ofSeconds(it.toLong()) }
        val (deep, light, rem) = listOf("deep", "light", "rem").map(::stage)
        // The watch was not worn, or it found no sleep.
        if (listOfNotNull(deep, light, rem).none { it > Duration.ZERO }) return
        reader.addNight(start, end, deep, light, rem, stage("awake"), json.optJSONObject("sleepScores")?.whole("overallScore"))
        json.whole("avgOvernightHrv")?.let { value -> json.date()?.let { reader.addHrv(it, value) } }
    }

    private fun addDay(json: JSONObject) {
        val date = json.date() ?: return
        val battery = json.optJSONObject("bodyBattery")?.optJSONArray("bodyBatteryStatList")?.let(::items).orEmpty()
        fun battery(kind: String) = battery.firstOrNull { it.optString("bodyBatteryStatType") == kind }?.whole("statsValue")
        val stress = json.optJSONObject("allDayStress")?.optJSONArray("aggregatorList")?.let(::items)
            ?.firstOrNull { it.optString("type") == "TOTAL" }?.whole("averageStressLevel")
        val day = Day(
            date, json.whole("totalSteps"), (json.whole("restingHeartRate") ?: json.whole("currentDayRestingHeartRate"))?.takeIf { it > 0 },
            stress, battery("HIGHEST"), battery("LOWEST"),
        )
        if (day != Day(date, null, null, null, null, null)) reader.add(day)
    }

    private fun addHealthStatus(json: JSONObject) {
        val value = json.optJSONArray("metrics")?.let(::items)?.firstOrNull { it.optString("type") == "HRV" }?.whole("value") ?: return
        json.date()?.takeIf { value > 0 }?.let { reader.addHrv(it, value) }
    }

    private fun noon(date: LocalDate) = date.atTime(12, 0).atZone(zone).toInstant()

    private fun count(kind: DayValue) = training.merge(kind.key, 1, Int::plus)

    /** Also holds corrections below zero, and entries that only estimate the sweat of an activity. */
    private fun addWater(json: JSONObject) {
        val amount = json.number("valueInML")?.takeIf { it != 0.0 && it > -1e5 && it < 1e5 } ?: return
        val date = json.date() ?: return
        val id = (json.optJSONObject("uuid") ?: json).optString("uuid")
        if (id.isNotEmpty() && !knownWater.add(id)) return // neighbouring files can overlap
        water.merge(date, amount, Double::plus)
        count(DayValue.WATER)
    }

    private fun addAlert(json: JSONObject) {
        val rate = json.whole("abnormalHrValue")?.takeIf { it in 20..250 } ?: return
        val time = json.moment("abnormalHrEventGMT")
        val date = json.date() ?: time?.atZone(zone)?.toLocalDate() ?: return
        val ofDay = alerts.getOrPut(date) { mutableMapOf() }
        if (ofDay.put(time?.toString() ?: "#${ofDay.size}", rate) == null) count(DayValue.HEART_ALERTS)
    }

    private fun addFitnessAge(json: JSONObject) {
        val time = json.moment("asOfDateGmt") ?: json.moment("createTimestamp")
            ?: runCatching { noon(LocalDate.parse(json.getString("asOfDateGmt").take(10))) }.getOrNull() ?: return
        for ((field, kind) in listOf("currentBioAge" to DayValue.FITNESS_AGE, "chronologicalAge" to DayValue.AGE)) {
            val age = json.number(field)?.takeIf { it in 5.0..120.0 } ?: continue
            reader.add(time, kind, Math.round(age * kind.scale).toInt())
            count(kind)
        }
    }

    private fun addTraining(json: JSONObject) {
        val stamp = json.moment("timestamp") ?: json.moment("updateTimestamp")
        val date = json.date() ?: stamp?.atZone(zone)?.toLocalDate() ?: return
        // A value can be worked out again much later, and still belongs to its own day.
        val time = stamp?.takeIf { it.atZone(zone).toLocalDate() == date } ?: noon(date)
        fun add(field: String, kind: DayValue, factor: Int = 1) {
            val value = json.number(field)?.takeIf { it > 0 && it < 1e6 } ?: return
            reader.add(time, kind, Math.round(value * factor).toInt())
            training.merge(kind.key, 1, Int::plus)
        }
        if (json.optString("sport") != "CYCLING") add("vo2MaxValue", DayValue.VO2_MAX, DayValue.VO2_MAX.scale)
        add("dailyTrainingLoadAcute", DayValue.LOAD)
        add("dailyTrainingLoadChronic", DayValue.LOAD_USUAL)
        add("raceTime5K", DayValue.RACE_5K)
        add("raceTime10K", DayValue.RACE_10K)
        add("raceTimeHalf", DayValue.RACE_HALF)
        add("raceTimeMarathon", DayValue.RACE_MARATHON)
        val status = TRAINING_STATUSES.indexOf(json.optString("trainingStatus").uppercase().trimEnd { it.isDigit() || it == '_' })
        if (status >= 0) {
            reader.add(time, DayValue.TRAINING_STATUS, status)
            training.merge(DayValue.TRAINING_STATUS.key, 1, Int::plus)
        }
    }

    /** Most activities are also in a file of the watch. This adds the ones that were typed in by hand. */
    private fun addActivity(json: JSONObject) {
        val start = json.number("startTimeGmt") ?: json.number("beginTimestamp") ?: return
        manual += Activity(
            Instant.ofEpochMilli(start.toLong()), sport(json.optString("activityType")),
            json.number("duration")?.let { Duration.ofMillis(it.toLong()) }, json.number("distance")?.div(100), json.whole("avgHr"), calories = null,
        )
    }

    private fun sport(type: String) = when {
        "running" in type -> 1
        "cycling" in type || "biking" in type -> 2
        "swimming" in type -> 5
        "walking" in type -> 11
        "hiking" in type -> 17
        "rowing" in type -> 15
        "ski" in type -> 13
        "training" in type || "yoga" in type || "cardio" in type -> 10
        else -> null
    }

    private fun JSONObject.number(key: String) = (opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }

    /** Garmin writes -1 and -2 for "no data". */
    private fun JSONObject.whole(key: String) = number(key)?.takeIf { it in 0.0..1e9 }?.let { Math.round(it).toInt() }

    private fun JSONObject.time(key: String) = runCatching { LocalDateTime.parse(getString(key)).toInstant(ZoneOffset.UTC) }.getOrNull()

    /** A time as milliseconds or as text, both in UTC. */
    private fun JSONObject.moment(key: String) = number(key)?.takeIf { it > 1e11 }?.let { Instant.ofEpochMilli(it.toLong()) } ?: time(key)

    private fun JSONObject.date() = number("calendarDate")?.takeIf { it > 1e11 }?.let { Instant.ofEpochMilli(it.toLong()).atZone(ZoneOffset.UTC).toLocalDate() } ?: runCatching {
        LocalDate.parse((optJSONObject("calendarDate")?.getString("date") ?: getString("calendarDate")).take(10))
    }.getOrNull()

    companion object {
        /**
         * A file name that can be shared: Garmin puts the email address and account number into it. Dates and the last
         * four digits of numbers stay, so that the person can still find the file.
         */
        fun masked(path: String): String = path.split('/').takeLast(2).joinToString("/")
            .replace(Regex("[^/\\s]*@[^/_\\s]*"), "(email)")
            .replace(Regex("\\d{5,}")) { "…" + it.value.takeLast(4) }
            .filterNot(Char::isISOControl).take(120)

        private val TRAINING = listOf("maxmetdata", "acutetrainingload", "racepredictions", "traininghistory")
        private val COUNTED = TRAINING + listOf("hydrationlog", "abnormalhrevents", "fitnessagedata")

        /** Field names are fixed words of Garmin's. Anything that is not plain letters is left out, as it could be data. */
        private fun fieldsOf(json: JSONObject, depth: Int = 0): String = json.keys().asSequence().filter { key -> key.length < 40 && key.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' } && key.any(Char::isLetter) }
            .sorted().take(30).joinToString { key ->
                val inner = json.optJSONObject(key) ?: json.optJSONArray(key)?.optJSONObject(0)
                if (inner == null || depth > 1) key else "$key(${fieldsOf(inner, depth + 1)})"
            }

        /** What the files of one kind have in common: the letters of the last part of the name. */
        private fun kindOf(path: String): String = masked(path).substringAfterLast('/').substringBeforeLast('.').replace("(email)", "")
            .split('_', '-', ' ').map { part -> part.filter(Char::isLetter) }.filter { it.length > 2 }.joinToString("_").take(60).ifEmpty { "other" } + ".json"

        private const val MAX_NAMED = 15
        private const val MAX_DEPTH = 2
        private const val MAX_SIZE = 64 * 1024 * 1024
        private val MESSAGES = HealthReader.MESSAGES + 0 // the record that says what a file is
    }
}
