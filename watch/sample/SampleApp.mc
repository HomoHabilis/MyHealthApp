/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Application;
import Toybox.Lang;
import Toybox.Time;
import Toybox.Timer;
import Toybox.WatchUi;

/** Shows every page for a few seconds with invented numbers. Only used to check the design. */
class SampleApp extends HealthApp {
    private var _view as PagesView?;
    private var _timer as Timer.Timer = new Timer.Timer();
    private var _shown as Number = 0;

    function initialize() {
        HealthApp.initialize();
    }

    function getInitialView() as [Views] or [Views, InputDelegates] {
        var now = Time.now().value(), water = [], alcohol = [], pressure = [];
        for (var i = 0; i < 28; i++) {
            water.add(i == 27 ? 1000 : 900 + (i * 37 % 11) * 130);
            alcohol.add(i == 27 ? 148 : i % 7 == 2 ? 148 : i % 7 > 4 ? 250 + i * 3 : 0);
            if (i % 3 == 0) { pressure.add([now - (27 - i) * 86400 - 3600, 118 + (i * 5 % 17), 74 + (i * 3 % 11), 62]); }
        }
        Application.Storage.clearValues();
        Application.Storage.setValue("phone", {
            "day" => Store.dayOf(now, Store.WATER), "water" => water, "alcohol" => alcohol, "pressure" => pressure,
            "tips" => [
                { "title" => "Sleep score", "a" => "After drinks", "b" => "Without", "x" => 63, "y" => 79, "unit" => "", "sure" => 2, "count" => "11 and 24 nights" },
                { "title" => "Overnight heart rate", "a" => "After drinks", "b" => "Without", "x" => 61, "y" => 52, "unit" => " bpm", "sure" => 1, "count" => "11 and 24 nights" },
                { "title" => "Resting heart rate is 6 above your usual", "text" => "Alcohol, a hard workout, short sleep, stress or an illness on its way can all do this." }
            ]
        } as Application.PropertyValueType);
        Store.add(Store.WATER, 250, 0, 0, now);
        var first = HealthApp.getInitialView();
        _view = first[0] as PagesView;
        _timer.start(method(:onNext), 4000, true);
        return first;
    }

    function onNext() as Void {
        var view = _view as PagesView;
        _shown++;
        if (_shown < view.count()) {
            view.turn(1);
        } else if (_shown == view.count()) {
            view.month = true;
            view.page = PagesView.FIRST_CHART;
            WatchUi.requestUpdate();
        } else if (_shown == view.count() + 1) {
            Log.open(view);
        } else if (_shown == view.count() + 2) {
            Log.choose(Store.ALCOHOL, view, true);
        } else if (_shown == view.count() + 3) {
            Log.choose(Store.PRESSURE, view, true);
        } else {
            _timer.stop();
        }
    }
}
