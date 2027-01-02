/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Graphics;
import Toybox.Lang;
import Toybox.Timer;
import Toybox.WatchUi;

/** Asks for the upper value, the lower value and the pulse, one after the other, starting from the last reading. */
class PressureView extends WatchUi.View {
    const NAMES = ["Upper (SYS)", "Lower (DIA)", "Pulse"];
    const UNITS = ["mmHg", "mmHg", "bpm"];
    const LOWEST = [50, 30, 25];
    const HIGHEST = [280, 180, 250];

    var step as Number = 0;
    /** A pulse of 0 means that none was measured. */
    var values as Array<Number> = [120, 80, 0];

    function initialize() {
        View.initialize();
        var last = Store.readings(1);
        if (last.size() > 0) { values = [last[0][1], last[0][2], last[0][3]] as Array<Number>; }
    }

    function change(by as Number) as Void {
        var value = values[step];
        if (step == 2 && value == 0) {
            value = by > 0 ? 65 : 64;
        } else {
            value += by;
            if (step == 2 && value < LOWEST[2]) { value = 0; } else if (value < LOWEST[step]) { value = LOWEST[step]; }
        }
        var most = step == 1 ? values[0] - 1 : HIGHEST[step];
        values[step] = value > most ? most : value;
        WatchUi.requestUpdate();
    }

    /** Returns false after the last one. */
    function next() as Boolean {
        if (step == 2) { return false; }
        step++;
        change(0);
        return true;
    }

    /** Returns false before the first one. */
    function back() as Boolean {
        if (step == 0) { return false; }
        step--;
        WatchUi.requestUpdate();
        return true;
    }

    function onUpdate(dc as Graphics.Dc) as Void {
        var w = dc.getWidth(), h = dc.getHeight(), value = values[step];
        Look.clear(dc);
        Look.text(dc, w / 2, h * 0.14, Graphics.FONT_TINY, NAMES[step], Look.PRESSURE, Look.CENTER);
        arrow(dc, w / 2, h * 0.27, -1);
        if (value == 0) {
            Look.text(dc, w / 2, h * 0.5, Graphics.FONT_LARGE, "Skip", Look.INK, Look.CENTER);
        } else {
            Look.text(dc, w / 2, h * 0.5, Graphics.FONT_NUMBER_HOT, value.toString(), Look.INK, Look.CENTER);
        }
        arrow(dc, w / 2, h * 0.73, 1);
        Look.text(dc, w / 2, h * 0.83, Graphics.FONT_XTINY, step == 0 ? UNITS[0] : values[0] + "/" + (step == 2 ? values[1] + " " : "") + (step == 2 ? UNITS[2] : ""), Look.QUIET, Look.CENTER);
        for (var i = 0; i < 3; i++) {
            dc.setColor(i == step ? Look.INK : Look.FAINT, Graphics.COLOR_TRANSPARENT);
            dc.fillCircle(w / 2 + (i - 1) * 14, h * 0.93, 4);
        }
        Look.startMark(dc);
    }

    private function arrow(dc as Graphics.Dc, x as Numeric, y as Numeric, direction as Number) as Void {
        dc.setColor(Look.QUIET, Graphics.COLOR_TRANSPARENT);
        dc.fillPolygon([[x - 12, y - 4 * direction], [x + 12, y - 4 * direction], [x, y + 6 * direction]]);
    }
}

/** UP and DOWN change the value, and holding them speeds up. START goes on and BACK goes back. */
class PressureDelegate extends WatchUi.InputDelegate {
    private var _view as PressureView;
    private var _timer as Timer.Timer = new Timer.Timer();
    private var _direction as Number = 0;
    private var _repeats as Number = 0;

    function initialize(view as PressureView) {
        InputDelegate.initialize();
        _view = view;
    }

    private function directionOf(event as WatchUi.KeyEvent) as Number {
        var key = event.getKey();
        return key == WatchUi.KEY_UP ? 1 : key == WatchUi.KEY_DOWN ? -1 : 0;
    }

    function onKeyPressed(event as WatchUi.KeyEvent) as Boolean {
        stop();
        _direction = directionOf(event);
        if (_direction == 0) { return false; }
        _view.change(_direction);
        _repeats = 0;
        _timer.start(method(:onRepeat), 120, true);
        return true;
    }

    function onKeyReleased(event as WatchUi.KeyEvent) as Boolean {
        stop();
        return directionOf(event) != 0;
    }

    /** Waits a moment, so that a short press counts once. The end guards against a release that never arrives. */
    function onRepeat() as Void {
        _repeats++;
        if (_repeats > 80) { stop(); } else if (_repeats > 3) { _view.change(_direction); }
    }

    private function stop() as Void {
        _timer.stop();
    }

    function onKey(event as WatchUi.KeyEvent) as Boolean {
        var key = event.getKey();
        if (key == WatchUi.KEY_ENTER) {
            stop();
            if (!_view.next()) { Log.save(Store.PRESSURE, _view.values[0], _view.values[1], _view.values[2]); }
        } else if (key == WatchUi.KEY_ESC) {
            stop();
            if (!_view.back()) { WatchUi.popView(WatchUi.SLIDE_RIGHT); }
        }
        // Holding UP also arrives as the menu key, which means nothing here.
        return true;
    }
}
