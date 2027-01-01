/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Talks with our app on the watch. Its entries go into the journal, and it gets back what it shows: totals for
 * the last four weeks, the latest blood pressure readings and the insights. Called from one thread at a time.
 *
 * An entry keeps the name the watch gave it, so one that is sent twice is stored once.
 */
class WatchDesk(private val store: Store, private val log: (String) -> Unit) {
    /** The part of the journal that this needs. */
    interface Store {
        fun save(entry: Entry)
        fun holds(id: String): Boolean
        fun delete(id: String)

        /** Returns null when the data cannot be read right now, for example because it is locked. */
        fun load(): List<Entry>?
    }

    /** What the insights page found, or null while it has not looked yet. The watch then keeps what it has. */
    @Volatile
    var tips: List<Any?>? = null

    /** How many entries the last request changed. */
    var changes = 0
        private set

    fun answer(request: Any?, now: Instant, zone: ZoneId): Map<String, Any?>? {
        changes = 0
        val fields = request as? Map<*, *>
        if (fields?.get("v") != 1) {
            log("The watch app speaks another version")
            return null
        }
        val added = ArrayList<Int>()
        for (item in fields["add"] as? List<*> ?: emptyList<Any>()) {
            val id = (item as? List<*>)?.firstOrNull() as? Int ?: continue
            val entry = readEntry(id, item)
            // A damaged entry is confirmed too, because sending it again would never help.
            if (entry == null) log("The watch sent an entry that makes no sense") else store.save(entry)
            added += id
        }
        val removed = ArrayList<Int>()
        for (id in fields["remove"] as? List<*> ?: emptyList<Any>()) {
            if (id !is Int) continue
            if (store.holds(name(id))) store.delete(name(id))
            removed += id
        }
        changes = added.size + removed.size
        if (changes > 0) log("From the watch: ${added.size} new entries, ${removed.size} removed")
        val answer = mutableMapOf<String, Any?>("added" to added, "removed" to removed)
        store.load()?.let { answer["summary"] = summary(it, now, zone) }
        return answer
    }

    private fun readEntry(id: Int, fields: List<*>): Entry? {
        val time = Instant.ofEpochSecond((fields.getOrNull(1) as? Int ?: return null).toLong())
        val first = fields.getOrNull(3) as? Int ?: return null
        val value = when (fields.getOrNull(2)) {
            WATER -> if (first in 1..5000) Entry.Water(first) else null
            ALCOHOL -> if (first in 1..5000) Entry.Alcohol((fields.getOrNull(4) as? String ?: "Drink").replace('\t', ' ').take(40), first / 10.0) else null
            PRESSURE -> Entry.bloodPressure(first, fields.getOrNull(4) as? Int, (fields.getOrNull(5) as? Int)?.takeIf { it > 0 })
            else -> null
        }
        return value?.let { Entry(name(id), time, it) }
    }

    private fun summary(entries: List<Entry>, now: Instant, zone: ZoneId): Map<String, Any?> {
        val today = now.atZone(zone).toLocalDate()
        fun totals(day: (Entry) -> LocalDate, amount: (Entry.Value) -> Double?): List<Int> {
            val sums = DoubleArray(DAYS)
            for (entry in entries) {
                val value = amount(entry.value) ?: continue
                val at = DAYS - 1 - (today.toEpochDay() - day(entry).toEpochDay())
                if (at in 0 until DAYS) sums[at.toInt()] += value
            }
            return sums.map { it.roundToInt() }
        }
        val result = mutableMapOf<String, Any?>(
            "day" to today.toEpochDay().toInt(),
            "water" to totals({ it.time.atZone(zone).toLocalDate() }) { (it as? Entry.Water)?.milliliters?.toDouble() },
            // An evening with drinks runs from noon to noon and counts for the day it starts on. Tenths of a gram.
            "alcohol" to totals({ it.night(zone).minusDays(1) }) { (it as? Entry.Alcohol)?.grams?.times(10) },
            "pressure" to entries.filter { it.value is Entry.BloodPressure && it.time <= now }.sortedBy { it.time }.takeLast(READINGS).map {
                val value = it.value as Entry.BloodPressure
                listOf(it.time.epochSecond.toInt(), value.systolic, value.diastolic, value.pulse ?: 0)
            },
        )
        tips?.let { result["tips"] = it }
        return result
    }

    companion object {
        private const val WATER = 0
        private const val ALCOHOL = 1
        private const val PRESSURE = 2
        private const val DAYS = 28
        private const val READINGS = 12

        private fun name(id: Int) = "watch-$id"

        /** Turns JSON from the page into the lists and maps that can be sent to the watch. */
        fun plain(json: Any?): Any? = when (json) {
            null, JSONObject.NULL -> null
            is JSONArray -> List(json.length()) { plain(json.opt(it)) }
            is JSONObject -> json.keys().asSequence().associateWith { plain(json.opt(it)) }
            else -> json
        }
    }
}
