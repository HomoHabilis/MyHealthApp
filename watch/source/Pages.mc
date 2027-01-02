/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Time;
import Toybox.WatchUi;

/** The pages behind UP and DOWN: today, the three charts, then one page for each insight. */
class PagesView extends WatchUi.View {
    enum { TODAY, FIRST_CHART, FIRST_TIP = 4 }

    var page as Number = TODAY;
    var month as Boolean = false;

    function initialize() {
        View.initialize();
    }

    function count() as Number {
        var tips = Store.tips().size();
        return FIRST_TIP + (tips == 0 ? 1 : tips);
    }

    function turn(by as Number) as Void {
        page = (page + by + count()) % count();
        WatchUi.requestUpdate();
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        if (page >= count()) { page = TODAY; }
        Look.clear(dc);
        if (page == TODAY) {
            drawToday(dc);
        } else if (page < FIRST_TIP) {
            var kind = page - FIRST_CHART;
            if (kind == Store.PRESSURE) { Charts.pressure(dc); } else { Charts.amounts(dc, kind, month); }
        } else {
            var tips = Store.tips();
            if (tips.size() == 0) {
                Tips.words(dc, "Insights", "Open MyHealthApp on your phone to bring your insights here.");
            } else {
                Tips.draw(dc, tips[page - FIRST_TIP] as Dictionary);
            }
        }
        if (page < FIRST_TIP) { Look.startMark(dc); }
        Look.pages(dc, page, count());
    }

    private function drawToday(dc as Graphics.Dc) as Void {
        var w = dc.getWidth(), h = dc.getHeight(), now = Time.now(), date = Time.Gregorian.info(now, Time.FORMAT_MEDIUM);
        Look.text(dc, w / 2, h * 0.13, Graphics.FONT_XTINY, date.day_of_week + " " + date.day + " " + date.month, Look.QUIET, Look.CENTER);
        var water = Store.totals(Store.WATER, 1, now.value())[0], alcohol = Store.totals(Store.ALCOHOL, 1, now.value())[0];
        var last = Store.readings(1);
        row(dc, 0, Store.WATER, Store.amount(Store.WATER, water), "L", "water");
        row(dc, 1, Store.ALCOHOL, Store.amount(Store.ALCOHOL, alcohol), "g", "alcohol");
        row(dc, 2, Store.PRESSURE, last.size() == 0 ? "--" : last[0][1] + "/" + last[0][2], "", "last");
        var link = theLink();
        Look.text(dc, w / 2, h * 0.88, Graphics.FONT_XTINY, link.describe(), Store.waiting() > 0 ? Look.ALCOHOL : Look.QUIET, Look.CENTER);
    }

    private function row(dc as Graphics.Dc, index as Number, kind as Number, number as String, unit as String, name as String) as Void {
        var w = dc.getWidth(), y = dc.getHeight() * (0.30 + index * 0.20), x = w * 0.30;
        Look.icon(dc, kind, w * 0.19, y);
        Look.text(dc, x, y, Graphics.FONT_MEDIUM, number, Look.INK, Look.LEFT);
        x += dc.getTextWidthInPixels(number, Graphics.FONT_MEDIUM) + 6;
        Look.text(dc, x, y + 3, Graphics.FONT_XTINY, unit.equals("") ? name : unit + " " + name, Look.QUIET, Look.LEFT);
    }
}

class PagesDelegate extends WatchUi.BehaviorDelegate {
    private var _view as PagesView;

    function initialize(view as PagesView) {
        BehaviorDelegate.initialize();
        _view = view;
    }

    function onNextPage() as Boolean { _view.turn(1); return true; }

    function onPreviousPage() as Boolean { _view.turn(-1); return true; }

    /** On a chart, START goes straight to what the chart shows. */
    function onSelect() as Boolean {
        if (_view.page == PagesView.TODAY) {
            Log.open(_view);
        } else if (_view.page < PagesView.FIRST_TIP) {
            Log.choose(_view.page - PagesView.FIRST_CHART, _view, false);
        }
        return true;
    }

    function onMenu() as Boolean { Log.open(_view); return true; }
}
