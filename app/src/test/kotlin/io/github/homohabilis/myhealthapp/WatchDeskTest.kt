/*
 * MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE.
 */
package io.github.homohabilis.myhealthapp

import io.github.homohabilis.myhealthapp.garmin.MonkeyValue
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchDeskTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val now = Instant.parse("2027-01-01T20:00:00Z")
    private val seconds = now.epochSecond.toInt()

    private class Memory : WatchDesk.Store {
        val entries = LinkedHashMap<String, Entry>()
        var locked = false
        override fun save(entry: Entry) { entries[entry.id] = entry }
        override fun holds(id: String) = id in entries
        override fun delete(id: String) { checkNotNull(entries.remove(id)) }
        override fun load() = if (locked) null else entries.values.toList()
    }

    private val memory = Memory()
    private val desk = WatchDesk(memory) {}
    private fun ask(add: List<Any?> = emptyList(), remove: List<Any?> = emptyList()) =
        desk.answer(mapOf("v" to 1, "add" to add, "remove" to remove), now, madrid)!!

    @Test
    fun `stores entries once and sums them up`() {
        memory.save(Entry("phone", now.minusSeconds(86400), Entry.Water(500)))
        val items = listOf(
            listOf(seconds - 9, seconds - 9, 0, 250, 0, 0),
            listOf(seconds - 8, seconds - 8, 1, 148, "Wine", 0),
            listOf(seconds - 7, seconds - 7, 2, 121, 79, 0),
        )
        ask(add = items)
        val answer = ask(add = items)
        assertEquals(listOf(seconds - 9, seconds - 8, seconds - 7), answer["added"])
        assertEquals(4, memory.entries.size)
        assertEquals(Entry.BloodPressure(121, 79, null), memory.entries["watch-${seconds - 7}"]!!.value)
        val summary = answer["summary"] as Map<*, *>
        assertEquals(LocalDate.of(2027, 1, 1).toEpochDay().toInt(), summary["day"])
        assertEquals(listOf(500, 250), (summary["water"] as List<*>).takeLast(2))
        assertEquals(28, (summary["alcohol"] as List<*>).size)
        assertEquals(148, (summary["alcohol"] as List<*>).last())
        assertEquals(listOf(listOf(seconds - 7, 121, 79, 0)), summary["pressure"])
        assertEquals(answer, MonkeyValue.decode(MonkeyValue.encode(answer)))
    }

    @Test
    fun `a drink after midnight counts for the evening before`() {
        val late = Instant.parse("2027-01-01T01:00:00Z").epochSecond.toInt()
        val summary = ask(add = listOf(listOf(late, late, 1, 100, "Shot", 0)))["summary"] as Map<*, *>
        assertEquals(listOf(100, 0), (summary["alcohol"] as List<*>).takeLast(2))
    }

    @Test
    fun `removes entries, also ones that are already gone`() {
        ask(add = listOf(listOf(5, seconds, 0, 250, 0, 0)))
        assertEquals(listOf(5), ask(remove = listOf(5))["removed"])
        assertEquals(listOf(5), ask(remove = listOf(5))["removed"])
        assertTrue(memory.entries.isEmpty())
    }

    @Test
    fun `stores entries while the data is locked, without a summary`() {
        memory.locked = true
        val answer = ask(add = listOf(listOf(5, seconds, 0, 250, 0, 0)))
        assertEquals(listOf(5), answer["added"])
        assertFalse("summary" in answer)
        assertEquals(1, memory.entries.size)
    }

    @Test
    fun `turns down nonsense`() {
        assertNull(desk.answer("hello", now, madrid))
        assertNull(desk.answer(mapOf("v" to 2), now, madrid))
        ask(add = listOf(listOf(5, seconds, 2, 80, 120, 0), listOf(6, seconds, 9, 1, 0, 0), listOf("../x", seconds, 0, 250), 7), remove = listOf("../x"))
        assertTrue(memory.entries.isEmpty())
    }

    @Test
    fun `passes insights on when there are some`() {
        assertFalse("tips" in (ask()["summary"] as Map<*, *>))
        @Suppress("UNCHECKED_CAST")
        desk.tips = WatchDesk.plain(JSONArray("""[{"title":"Sleep score","x":63,"text":null}]""")) as List<Any?>
        assertEquals(listOf(mapOf("title" to "Sleep score", "x" to 63, "text" to null)), (ask()["summary"] as Map<*, *>)["tips"])
    }
}
