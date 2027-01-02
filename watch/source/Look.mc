/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Math;

/** Colours and shapes. The screen has 64 colours, so every part of a colour is 00, 55, AA or FF. */
module Look {
    const INK = 0xFFFFFF;
    const QUIET = 0xAAAAAA;
    const FAINT = 0x555555;
    const ACCENT = 0x55FFAA;
    const WATER = 0x55AAFF;
    const ALCOHOL = 0xFFAA00;
    const PRESSURE = 0xFF5555;
    const CENTER = Graphics.TEXT_JUSTIFY_CENTER | Graphics.TEXT_JUSTIFY_VCENTER;
    const LEFT = Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER;
    const RIGHT = Graphics.TEXT_JUSTIFY_RIGHT | Graphics.TEXT_JUSTIFY_VCENTER;

    function colorOf(kind as Number) as Number {
        return kind == Store.WATER ? WATER : kind == Store.ALCOHOL ? ALCOHOL : PRESSURE;
    }

    function clear(dc as Graphics.Dc) as Void {
        dc.setAntiAlias(true);
        dc.setColor(INK, Graphics.COLOR_BLACK);
        dc.clear();
    }

    function text(dc as Graphics.Dc, x as Numeric, y as Numeric, font, words as String, color as Number, align as Number) as Void {
        dc.setColor(color, Graphics.COLOR_TRANSPARENT);
        dc.drawText(x, y, font, words, align);
    }

    /** A number with its smaller unit, centred as one piece. */
    function figure(dc as Graphics.Dc, x as Numeric, y as Numeric, font, number as String, unit as String, color as Number) as Void {
        var wide = dc.getTextWidthInPixels(number, font), extra = unit.equals("") ? 0 : dc.getTextWidthInPixels(unit, Graphics.FONT_TINY) + 5;
        var left = x - (wide + extra) / 2;
        text(dc, left, y, font, number, color, LEFT);
        if (extra > 0) {
            // Both stand on the same line.
            var drop = (Graphics.getFontAscent(font) - Graphics.getFontHeight(font) / 2) - (Graphics.getFontAscent(Graphics.FONT_TINY) - Graphics.getFontHeight(Graphics.FONT_TINY) / 2);
            text(dc, left + wide + 5, y + drop, Graphics.FONT_TINY, unit, QUIET, LEFT);
        }
    }

    function icon(dc as Graphics.Dc, kind as Number, x as Numeric, y as Numeric) as Void {
        dc.setColor(colorOf(kind), Graphics.COLOR_TRANSPARENT);
        if (kind == Store.WATER) {
            dc.fillCircle(x, y + 4, 8);
            dc.fillPolygon([[x, y - 12], [x + 7, y + 1], [x - 7, y + 1]]);
        } else if (kind == Store.ALCOHOL) {
            dc.fillPolygon([[x - 9, y - 11], [x + 9, y - 11], [x + 6, y - 1], [x + 1, y + 3], [x - 1, y + 3], [x - 6, y - 1]]);
            dc.fillRectangle(x - 1, y + 2, 3, 8);
            dc.fillRectangle(x - 6, y + 9, 13, 3);
        } else {
            dc.fillCircle(x - 5, y - 4, 6);
            dc.fillCircle(x + 5, y - 4, 6);
            dc.fillPolygon([[x - 11, y - 1], [x + 11, y - 1], [x, y + 11]]);
        }
    }

    /** Dots at the left edge that say which page this is. */
    function pages(dc as Graphics.Dc, page as Number, count as Number) as Void {
        var middle = dc.getWidth() / 2, radius = middle - 9;
        for (var i = 0; i < count; i++) {
            var angle = Math.toRadians(180 + (i - (count - 1) / 2.0) * 7);
            dc.setColor(i == page ? INK : FAINT, Graphics.COLOR_TRANSPARENT);
            dc.fillCircle(middle + radius * Math.cos(angle), middle - radius * Math.sin(angle), i == page ? 4 : 3);
        }
    }

    /** Marks the START button, which does something on this page. */
    function startMark(dc as Graphics.Dc) as Void {
        var middle = dc.getWidth() / 2;
        dc.setColor(ACCENT, Graphics.COLOR_TRANSPARENT);
        dc.setPenWidth(6);
        dc.drawArc(middle, middle, middle - 5, Graphics.ARC_COUNTER_CLOCKWISE, 20, 40);
        dc.setPenWidth(1);
    }
}
