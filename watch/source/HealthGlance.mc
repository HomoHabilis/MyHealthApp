/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Time;
import Toybox.WatchUi;

/** The strip in the list of glances: today's water and tonight's alcohol. */
(:glance)
class HealthGlance extends WatchUi.GlanceView {
    function initialize() {
        GlanceView.initialize();
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        var now = Time.now().value(), h = dc.getHeight();
        var water = Store.totals(Store.WATER, 1, now)[0], alcohol = Store.totals(Store.ALCOHOL, 1, now)[0];
        dc.setColor(Graphics.COLOR_WHITE, Graphics.COLOR_TRANSPARENT);
        dc.drawText(0, h * 0.28, Graphics.FONT_GLANCE, "MyHealthApp", Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
        var first = Store.amount(Store.WATER, water) + " L water";
        dc.setColor(0x55AAFF, Graphics.COLOR_TRANSPARENT);
        dc.drawText(0, h * 0.72, Graphics.FONT_GLANCE, first, Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
        if (alcohol > 0) {
            dc.setColor(0xFFAA00, Graphics.COLOR_TRANSPARENT);
            dc.drawText(dc.getTextWidthInPixels(first + "  ", Graphics.FONT_GLANCE), h * 0.72, Graphics.FONT_GLANCE,
                Store.amount(Store.ALCOHOL, alcohol) + " g", Graphics.TEXT_JUSTIFY_LEFT | Graphics.TEXT_JUSTIFY_VCENTER);
        }
    }
}
