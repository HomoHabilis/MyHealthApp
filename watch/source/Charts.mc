/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Time;

module Charts {
    const WEEKDAYS = ["S", "M", "T", "W", "T", "F", "S"];

    function heading(dc as Graphics.Dc, kind as Number, name as String) as Void {
        var w = dc.getWidth(), y = dc.getHeight() * 0.13;
        Look.text(dc, w / 2, y, Graphics.FONT_XTINY, name, Look.colorOf(kind), Look.CENTER);
    }

    /** One bar for each of the last 7 or 28 days. */
    function amounts(dc as Graphics.Dc, kind as Number, month as Boolean) as Void {
        var w = dc.getWidth(), h = dc.getHeight(), now = Time.now().value(), count = month ? 28 : 7;
        var values = Store.totals(kind, count, now), most = 0, sum = 0, days = 0;
        for (var i = 0; i < count; i++) {
            if (values[i] > most) { most = values[i]; }
            // Today is not over, so it would pull the average for water down.
            if (values[i] > 0 && (kind == Store.ALCOHOL || i < count - 1)) { sum += values[i]; days++; }
        }
        heading(dc, kind, kind == Store.WATER ? "Water today" : "Alcohol tonight");
        Look.figure(dc, w / 2, h * 0.27, Graphics.FONT_NUMBER_MILD, Store.amount(kind, values[count - 1]), Store.unit(kind), Look.INK);

        var left = w * 0.17, right = w * 0.83, top = h * 0.41, bottom = h * 0.73, step = (right - left) / count, color = Look.colorOf(kind);
        dc.setColor(Look.FAINT, Graphics.COLOR_TRANSPARENT);
        dc.drawLine(left, bottom + 1, right, bottom + 1);
        var thick = month ? step - 2 : step * 0.62;
        for (var i = 0; i < count; i++) {
            if (values[i] <= 0) { continue; }
            var tall = (bottom - top) * values[i] / most, x = left + step * i + (step - thick) / 2;
            if (tall < 3) { tall = 3; }
            dc.setColor(i == count - 1 ? Look.INK : color, Graphics.COLOR_TRANSPARENT);
            if (month) { dc.fillRectangle(x, bottom - tall, thick, tall); } else { dc.fillRoundedRectangle(x, bottom - tall, thick, tall, 3); }
        }
        var y = h * 0.79;
        if (month) {
            Look.text(dc, left, y, Graphics.FONT_XTINY, "4 weeks", Look.QUIET, Look.LEFT);
            Look.text(dc, right, y, Graphics.FONT_XTINY, kind == Store.WATER ? "Today" : "Tonight", Look.QUIET, Look.RIGHT);
        } else {
            // Day 0 was a Thursday.
            var today = Store.dayOf(now, kind);
            for (var i = 0; i < count; i++) {
                Look.text(dc, left + step * (i + 0.5), y, Graphics.FONT_XTINY, WEEKDAYS[(today - count + 1 + i + 4) % 7], i == count - 1 ? Look.INK : Look.QUIET, Look.CENTER);
            }
        }
        var note = days == 0 ? (most == 0 ? "START to log" : "") : kind == Store.WATER ? "usually " + Store.amount(kind, (sum / days + 50) / 100 * 100) + " L" : Store.amount(kind, sum) + " g in " + days + (days == 1 ? " day" : " days");
        Look.text(dc, w / 2, h * 0.89, Graphics.FONT_XTINY, note, Look.QUIET, Look.CENTER);
    }

    /** Each reading is a bar from the lower to the upper value. */
    function pressure(dc as Graphics.Dc) as Void {
        var w = dc.getWidth(), h = dc.getHeight(), list = Store.readings(10), count = list.size();
        heading(dc, Store.PRESSURE, "Blood pressure");
        if (count == 0) {
            Look.text(dc, w / 2, h * 0.48, Graphics.FONT_SMALL, "No readings yet", Look.INK, Look.CENTER);
            Look.text(dc, w / 2, h * 0.62, Graphics.FONT_XTINY, "START to log", Look.QUIET, Look.CENTER);
            return;
        }
        var newest = list[count - 1], low = 300, high = 0;
        for (var i = 0; i < count; i++) {
            if (list[i][2] < low) { low = list[i][2]; }
            if (list[i][1] > high) { high = list[i][1]; }
        }
        Look.figure(dc, w / 2, h * 0.27, Graphics.FONT_NUMBER_MILD, newest[1] + "/" + newest[2], "", Look.INK);

        low = low / 20 * 20;
        high = (high + 19) / 20 * 20;
        var left = w * 0.25, right = w * 0.87, top = h * 0.42, bottom = h * 0.78, scale = (bottom - top) / (high - low);
        var lines = high - low > 80 ? 40 : 20;
        for (var value = low; value <= high; value += lines) {
            var y = bottom - (value - low) * scale;
            dc.setColor(Look.FAINT, Graphics.COLOR_TRANSPARENT);
            dc.drawLine(left, y, right, y);
            Look.text(dc, left - 6, y, Graphics.FONT_XTINY, value.toString(), Look.QUIET, Look.RIGHT);
        }
        var step = (right - left) / (count < 5 ? 5 : count), thick = step * 0.5;
        if (thick > 12) { thick = 12; }
        for (var i = 0; i < count; i++) {
            var x = right - step * (count - i - 0.5), y = bottom - (list[i][1] - low) * scale;
            dc.setColor(i == count - 1 ? Look.INK : Look.PRESSURE, Graphics.COLOR_TRANSPARENT);
            dc.fillRoundedRectangle(x - thick / 2, y, thick, (list[i][1] - list[i][2]) * scale, thick / 2);
        }
        var when = Time.Gregorian.info(new Time.Moment(newest[0]), Time.FORMAT_MEDIUM);
        Look.text(dc, w / 2, h * 0.89, Graphics.FONT_XTINY, when.day + " " + when.month + ", " + when.hour.format("%02d") + ":" + when.min.format("%02d"), Look.QUIET, Look.CENTER);
    }
}
