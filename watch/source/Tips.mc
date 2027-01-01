/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.WatchUi;

/** The insights, which the phone works out because it has the full history. */
module Tips {
    function draw(dc as Graphics.Dc, tip as Dictionary) as Void {
        if (tip["text"] != null) { words(dc, tip["title"] as String, tip["text"] as String); } else { compare(dc, tip); }
    }

    function words(dc as Graphics.Dc, title as String, text as String) as Void {
        var w = dc.getWidth(), h = dc.getHeight();
        area(dc, title, Look.ACCENT, [Graphics.FONT_TINY, Graphics.FONT_XTINY], w * 0.20, h * 0.10, w * 0.60, h * 0.26);
        area(dc, text, Look.INK, [Graphics.FONT_TINY, Graphics.FONT_XTINY], w * 0.13, h * 0.37, w * 0.74, h * 0.46);
    }

    function area(dc as Graphics.Dc, text as String, color as Number, fonts as Array, x as Numeric, y as Numeric, wide as Numeric, tall as Numeric) as Void {
        new WatchUi.TextArea({
            :text => text, :color => color, :backgroundColor => Graphics.COLOR_BLACK, :font => fonts,
            :locX => x, :locY => y, :width => wide, :height => tall, :justification => Look.CENTER
        }).draw(dc);
    }

    /** Two averages side by side, such as sleep scores with and without drinks. */
    function compare(dc as Graphics.Dc, tip as Dictionary) as Void {
        var w = dc.getWidth(), h = dc.getHeight(), most = tip["x"] > tip["y"] ? tip["x"] : tip["y"];
        var sure = tip["sure"] as Number;
        Look.text(dc, w / 2, h * 0.12, Graphics.FONT_XTINY, sure == 2 ? "Clear pattern" : sure == 1 ? "Possible pattern" : "No difference", sure == 2 ? Look.ACCENT : Look.QUIET, Look.CENTER);
        area(dc, tip["title"] as String, Look.INK, [Graphics.FONT_SMALL, Graphics.FONT_TINY, Graphics.FONT_XTINY], w * 0.14, h * 0.18, w * 0.72, h * 0.15);
        bar(dc, h * 0.42, tip["a"] as String, tip["x"] as Numeric, tip["unit"] as String, most, Look.ALCOHOL);
        bar(dc, h * 0.64, tip["b"] as String, tip["y"] as Numeric, tip["unit"] as String, most, Look.WATER);
        Look.text(dc, w / 2, h * 0.88, Graphics.FONT_XTINY, tip["count"] as String, Look.QUIET, Look.CENTER);
    }

    function bar(dc as Graphics.Dc, y as Numeric, name as String, value as Numeric, unit as String, most as Numeric, color as Number) as Void {
        var w = dc.getWidth(), left = w * 0.14, wide = w * 0.72;
        Look.text(dc, left, y, Graphics.FONT_XTINY, name, Look.QUIET, Look.LEFT);
        Look.text(dc, left + wide, y, Graphics.FONT_TINY, value + unit, Look.INK, Look.RIGHT);
        dc.setColor(Look.FAINT, Graphics.COLOR_TRANSPARENT);
        dc.fillRoundedRectangle(left, y + w * 0.065, wide, 10, 5);
        dc.setColor(color, Graphics.COLOR_TRANSPARENT);
        if (most > 0 && value > 0) { dc.fillRoundedRectangle(left, y + w * 0.065, wide * value / most, 10, 5); }
    }
}
