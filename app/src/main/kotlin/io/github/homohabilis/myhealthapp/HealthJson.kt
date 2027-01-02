/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.DayCurve
import io.github.homohabilis.myhealthapp.garmin.HealthData
import java.time.Duration
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/** Translates between the app and its screens in assets/ui. Values the watch did not record are left out. */
object HealthJson {
    fun write(data: HealthData, entries: List<Entry>): JSONObject {
        val curves = data.curves.associateBy { it.date }
        return JSONObject()
        .put("nights", JSONArray(data.nights.map { night ->
            JSONObject()
                .put("date", night.date.toString())
                .put("start", night.start.toEpochMilli())
                .put("end", night.end.toEpochMilli())
                .put("asleep", night.asleep.toMinutes())
                .putOpt("deep", night.deep?.toMinutes())
                .putOpt("light", night.light?.toMinutes())
                .putOpt("rem", night.rem?.toMinutes())
                .putOpt("awake", night.awake?.toMinutes())
                .putOpt("score", night.score)
                .putOpt("hr", night.averageHeartRate)
                .putOpt("hrLow", night.lowestHeartRate)
                .putOpt("hrv", night.hrv)
                .also { json -> night.values.forEach { (kind, value) -> json.put(kind.key, scaled(value, kind.scale)) } }
        }))
        .put("days", JSONArray(data.days.map { day ->
            JSONObject()
                .put("date", day.date.toString())
                .putOpt("steps", day.steps)
                .putOpt("resting", day.restingHeartRate)
                .putOpt("stress", day.averageStress)
                .putOpt("bbHigh", day.bodyBatteryHigh)
                .putOpt("bbLow", day.bodyBatteryLow)
                .also { json -> day.values.forEach { (kind, value) -> json.put(kind.key, scaled(value, kind.scale)) } }
                .putOpt("hr", range(curves[day.date]?.heartRate))
                .putOpt("bb", range(curves[day.date]?.bodyBattery))
        }))
        .put("activities", JSONArray(data.activities.map { activity ->
            JSONObject()
                .put("start", activity.start.toEpochMilli())
                .putOpt("sport", activity.sport)
                .putOpt("minutes", activity.duration?.plus(Duration.ofSeconds(30))?.toMinutes())
                .putOpt("km", activity.distanceMeters?.div(1000))
                .putOpt("hr", activity.averageHeartRate)
                .putOpt("kcal", activity.calories)
        }))
        .put("naps", JSONArray(data.naps.map { JSONObject().put("start", it.start.toEpochMilli()).put("end", it.end.toEpochMilli()) }))
        .put("entries", JSONArray(entries.map(::writeEntry)))
    }

    /** How one day and the night before it went, five minutes at a time. The screens ask for it when they draw that day. */
    fun details(data: HealthData, date: LocalDate): JSONObject {
        val json = JSONObject()
        data.curves.firstOrNull { it.date == date }?.let { curve ->
            json.put("curve", JSONObject()
                .put("hr", numbers(curve.heartRate))
                .put("stress", numbers(curve.stress))
                .put("bb", numbers(curve.bodyBattery))
                .put("steps", numbers(curve.steps))
                .put("breathing", JSONArray().apply { curve.breathing.forEach { put(it?.let { value -> scaled(value, DayCurve.BREATHING_SCALE) } ?: JSONObject.NULL) } })
                .put("oxygen", numbers(curve.oxygen)))
        }
        return json.put("stages", JSONArray(data.nights.firstOrNull { it.date == date }?.stages.orEmpty().map { span ->
            JSONArray().put(span.start.toEpochMilli()).put(span.end.toEpochMilli()).put(span.stage.name.lowercase())
        }))
    }

    private fun scaled(value: Int, scale: Int): Number = if (scale == 1) value else value.toDouble() / scale

    private fun range(values: List<Int?>?): JSONObject? = values?.filterNotNull()?.takeIf { it.isNotEmpty() }?.let {
        JSONObject().put("low", it.min()).put("high", it.max()).put("mean", it.average())
    }

    fun readEntry(json: JSONObject): Entry.Value = when (val kind = json.getString("kind")) {
        "water" -> Entry.Water(json.getInt("ml"))
        "alcohol" -> Entry.Alcohol(json.getString("name"), json.getDouble("grams"))
        "pressure" -> requireNotNull(
            Entry.bloodPressure(json.getInt("sys"), json.getInt("dia"), if (json.isNull("pulse")) null else json.getInt("pulse")),
        ) { "Impossible blood pressure" }
        else -> throw IllegalArgumentException("Unknown entry $kind")
    }

    private fun writeEntry(entry: Entry): JSONObject {
        val json = JSONObject().put("id", entry.id).put("time", entry.time.toEpochMilli())
        return when (val value = entry.value) {
            is Entry.Water -> json.put("kind", "water").put("ml", value.milliliters)
            is Entry.Alcohol -> json.put("kind", "alcohol").put("name", value.name).put("grams", value.grams)
            is Entry.BloodPressure -> json.put("kind", "pressure").put("sys", value.systolic).put("dia", value.diastolic)
                .putOpt("pulse", value.pulse)
        }
    }

    private fun numbers(values: List<Int?>) = JSONArray().apply { values.forEach { put(it ?: JSONObject.NULL) } }
}
