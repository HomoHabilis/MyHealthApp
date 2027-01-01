/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Application;
import Toybox.Lang;
import Toybox.Time;

/**
 * What the watch knows. "phone" is the last summary from the phone app, and "entries" are the things logged
 * here that this summary does not contain yet. Everything shown is the summary plus those entries, so logging
 * works the same with and without the phone.
 */
(:glance)
module Store {
    enum { WATER = 0, ALCOHOL = 1, PRESSURE = 2 }

    /**
     * The fields of an entry. A, B and C are millilitres for water, tenths of a gram and a name for a drink, and
     * upper, lower and pulse (0 if not measured) for blood pressure.
     */
    enum { ID = 0, TIME, KIND, A, B, C, STATE, REMOVED }

    enum { NEW = 0, SENT, STORED, SUMMARIZED }

    /** REMOVE asks the phone to delete the entry, and GONE means that it did. */
    enum { KEEP = 0, REMOVE, GONE }

    /** One stored value can hold 32 KB, and this stays well below it. */
    const MAX_ENTRIES = 300;
    const MAX_BATCH = 40;

    function entries() as Array {
        var stored = Application.Storage.getValue("entries");
        return stored == null ? [] : stored as Array;
    }

    function phone() as Dictionary? {
        return Application.Storage.getValue("phone") as Dictionary?;
    }

    function save(list as Array) as Void {
        Application.Storage.setValue("entries", list as Application.PropertyValueType);
    }

    /** Returns false when the watch is full, which takes weeks without the phone. */
    function add(kind as Number, a, b, c, now as Number) as Boolean {
        var list = entries();
        if (list.size() >= MAX_ENTRIES) { return false; }
        // The time is also the name, so two entries must never share one.
        var id = now;
        for (var i = 0; i < list.size(); i++) {
            if (list[i][ID] >= id) { id = list[i][ID] + 1; }
        }
        list.add([id, now, kind, a, b, c, NEW, KEEP]);
        save(list);
        return true;
    }

    /** The newest entry that can still be taken back here. */
    function last() as Array? {
        var list = entries();
        for (var i = list.size() - 1; i >= 0; i--) {
            if (list[i][REMOVED] == KEEP) { return list[i]; }
        }
        return null;
    }

    function removeLast() as Void {
        var target = last();
        if (target == null) { return; }
        var list = entries(), kept = [];
        for (var i = 0; i < list.size(); i++) {
            var entry = list[i];
            if (entry[ID] == target[ID]) {
                if (entry[STATE] == NEW) { continue; }
                entry[REMOVED] = REMOVE;
            }
            kept.add(entry);
        }
        save(kept);
    }

    /** How many changes the phone has not confirmed. */
    function waiting() as Number {
        var list = entries(), count = 0;
        for (var i = 0; i < list.size(); i++) {
            if (list[i][REMOVED] == REMOVE || (list[i][REMOVED] == KEEP && list[i][STATE] < STORED)) { count++; }
        }
        return count;
    }

    /** What to tell the phone next. Marks the entries, because an answer can get lost. */
    function request() as Dictionary {
        var list = entries(), add = [], remove = [];
        for (var i = 0; i < list.size(); i++) {
            var entry = list[i];
            if (entry[REMOVED] == REMOVE) {
                remove.add(entry[ID]);
            } else if (entry[REMOVED] == KEEP && entry[STATE] < STORED && add.size() < MAX_BATCH) {
                entry[STATE] = SENT;
                add.add(entry.slice(ID, STATE));
            }
        }
        save(list);
        return { "v" => 1, "add" => add, "remove" => remove };
    }

    /** Takes in the phone's answer. It has no summary when the phone could store the entries but not read its data. */
    function settle(answer as Dictionary) as Void {
        var added = answer["added"], removed = answer["removed"], summary = answer["summary"];
        if (!(added instanceof Array) || !(removed instanceof Array)) { return; }
        var list = entries(), kept = [];
        for (var i = 0; i < list.size(); i++) {
            var entry = list[i];
            if (entry[STATE] < STORED && added.indexOf(entry[ID]) >= 0) { entry[STATE] = STORED; }
            if (entry[REMOVED] == REMOVE && removed.indexOf(entry[ID]) >= 0) { entry[REMOVED] = GONE; }
            if (entry[REMOVED] == GONE && (summary != null || entry[STATE] < SUMMARIZED)) { continue; }
            if (summary != null && entry[STATE] == STORED) { entry[STATE] = SUMMARIZED; }
            kept.add(entry);
        }
        // The newest one stays, so that it can still be taken back.
        list = [];
        for (var i = 0; i < kept.size(); i++) {
            var entry = kept[i];
            if (entry[STATE] < SUMMARIZED || entry[REMOVED] != KEEP || i == kept.size() - 1) { list.add(entry); }
        }
        if (summary instanceof Dictionary) {
            var before = phone();
            if (summary["tips"] == null && before != null) { summary["tips"] = before["tips"]; }
            Application.Storage.setValue("phone", summary as Application.PropertyValueType);
        }
        save(list);
    }

    /** Counts calendar days. An evening with drinks runs from noon to noon, as in the phone app. */
    function dayOf(time as Number, kind as Number) as Number {
        var date = Time.Gregorian.info(new Time.Moment(kind == ALCOHOL ? time - 43200 : time), Time.FORMAT_SHORT);
        return Time.Gregorian.moment({
            :year => date.year, :month => date.month as Number, :day => date.day, :hour => 0, :minute => 0, :second => 0
        }).value() / 86400;
    }

    /** One total for each of the last days, and today's is the last one. */
    function totals(kind as Number, count as Number, now as Number) as Array<Number> {
        var result = new [count] as Array<Number>, end = dayOf(now, kind), summary = phone();
        for (var i = 0; i < count; i++) { result[i] = 0; }
        if (summary != null) {
            var list = summary[kind == WATER ? "water" : "alcohol"] as Array, first = (summary["day"] as Number) - list.size() + 1;
            for (var i = 0; i < list.size(); i++) {
                var at = count - 1 - (end - (first + i));
                if (at >= 0 && at < count) { result[at] += list[i] as Number; }
            }
        }
        var own = entries();
        for (var i = 0; i < own.size(); i++) {
            var entry = own[i];
            if (entry[KIND] != kind) { continue; }
            var at = count - 1 - (end - dayOf(entry[TIME], kind));
            if (at >= 0 && at < count) { result[at] += sign(entry) * entry[A]; }
        }
        return result;
    }

    /** Whether an entry has to be added to the summary (1), taken out of it (-1), or is already right (0). */
    function sign(entry as Array) as Number {
        if (entry[REMOVED] == KEEP) { return entry[STATE] < SUMMARIZED ? 1 : 0; }
        return entry[STATE] == SUMMARIZED ? -1 : 0;
    }

    /** The latest blood pressure readings as [time, upper, lower, pulse], oldest first. */
    function readings(count as Number) as Array {
        var result = [], summary = phone(), own = entries();
        if (summary != null) {
            var list = summary["pressure"] as Array;
            for (var i = 0; i < list.size(); i++) {
                var taken = false;
                for (var j = 0; j < own.size(); j++) {
                    if (own[j][KIND] == PRESSURE && own[j][TIME] == list[i][0] && sign(own[j]) < 0) { taken = true; }
                }
                if (!taken) { result.add(list[i]); }
            }
        }
        for (var i = 0; i < own.size(); i++) {
            if (own[i][KIND] == PRESSURE && sign(own[i]) > 0) { result.add([own[i][TIME], own[i][A], own[i][B], own[i][C]]); }
        }
        return result.size() > count ? result.slice(result.size() - count, null) : result;
    }

    function tips() as Array {
        var summary = phone();
        return summary == null || summary["tips"] == null ? [] : summary["tips"] as Array;
    }

    /** The amount as it is shown, without its unit. */
    function amount(kind as Number, value as Numeric) as String {
        return kind == WATER ? (value / 1000.0).format(value.toNumber() % 100 == 0 ? "%.1f" : "%.2f") : (value / 10.0 + 0.5).toNumber().toString();
    }

    function unit(kind as Number) as String { return kind == WATER ? "L" : "g"; }
}
