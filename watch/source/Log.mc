/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Application;
import Toybox.Attention;
import Toybox.Lang;
import Toybox.Time;
import Toybox.WatchUi;

/** Logging with as few presses as possible: each list opens on what was chosen the last time. */
module Log {
    /** The same choices as in the phone app. */
    const WATERS = [150, 250, 330, 500, 750, 1000];
    /** Name, size, and tenths of a gram of alcohol. */
    const DRINKS = [
        ["Small beer", "250 ml, 5%", 99], ["Large beer", "500 ml, 5%", 197], ["Wine", "150 ml, 12.5%", 148],
        ["Sparkling wine", "120 ml, 12%", 114], ["Shot", "40 ml, 40%", 126], ["Cocktail", "50 ml spirit, 40%", 158]
    ];

    function open(view as PagesView) as Void {
        var menu = new WatchUi.Menu2({ :title => "Log" }), last = Store.last();
        menu.addItem(new WatchUi.MenuItem("Water", null, Store.WATER, {}));
        menu.addItem(new WatchUi.MenuItem("Drink", null, Store.ALCOHOL, {}));
        menu.addItem(new WatchUi.MenuItem("Blood pressure", null, Store.PRESSURE, {}));
        if (last != null) { menu.addItem(new WatchUi.MenuItem("Remove last", describe(last), :remove, {})); }
        menu.addItem(new WatchUi.MenuItem("Sync now", theLink().describe(), :sync, {}));
        WatchUi.pushView(menu, new LogDelegate(view, -1), WatchUi.SLIDE_LEFT);
    }

    /** replace is set when this follows the first list, so that one press of BACK always returns to the page. */
    function choose(kind as Number, view as PagesView, replace as Boolean) as Void {
        if (kind == Store.PRESSURE) {
            var picker = new PressureView();
            show(picker, new PressureDelegate(picker), replace);
            return;
        }
        var focus = Application.Storage.getValue(kind == Store.WATER ? "lastWater" : "lastDrink");
        var menu = new WatchUi.Menu2({ :title => kind == Store.WATER ? "Water" : "Drink", :focus => focus == null ? (kind == Store.WATER ? 1 : 0) : focus });
        if (kind == Store.WATER) {
            for (var i = 0; i < WATERS.size(); i++) { menu.addItem(new WatchUi.MenuItem(WATERS[i] + " ml", null, i, {})); }
        } else {
            for (var i = 0; i < DRINKS.size(); i++) { menu.addItem(new WatchUi.MenuItem(DRINKS[i][0] as String, DRINKS[i][1] as String, i, {})); }
        }
        menu.addItem(new WatchUi.MenuItem(view.month ? "Show 7 days" : "Show 4 weeks", "In the charts", :range, {}));
        show(menu, new LogDelegate(view, kind), replace);
    }

    function show(next, delegate, replace as Boolean) as Void {
        if (replace) { WatchUi.switchToView(next, delegate, WatchUi.SLIDE_LEFT); } else { WatchUi.pushView(next, delegate, WatchUi.SLIDE_LEFT); }
    }

    function describe(entry as Array) as String {
        switch (entry[Store.KIND]) {
            case Store.WATER: return entry[Store.A] + " ml water";
            case Store.ALCOHOL: return entry[Store.B];
            default: return entry[Store.A] + "/" + entry[Store.B];
        }
    }

    /** Saves with the time now, confirms and returns to the page. */
    function save(kind as Number, a, b, c) as Void {
        var saved = Store.add(kind, a, b, c, Time.now().value());
        WatchUi.popView(WatchUi.SLIDE_RIGHT);
        if (saved) {
            confirm("Logged " + describe(Store.last() as Array));
            theLink().sync();
        } else {
            confirm("Watch is full, sync first");
        }
    }

    function confirm(words as String) as Void {
        if (Attention has :vibrate) { Attention.vibrate([new Attention.VibeProfile(50, 120)]); }
        WatchUi.showToast(words, null);
    }
}

class LogDelegate extends WatchUi.Menu2InputDelegate {
    private var _view as PagesView;
    private var _kind as Number;

    /** kind is -1 for the first list. */
    function initialize(view as PagesView, kind as Number) {
        Menu2InputDelegate.initialize();
        _view = view;
        _kind = kind;
    }

    function onSelect(item as WatchUi.MenuItem) as Void {
        var id = item.getId();
        if (id == :remove) {
            Store.removeLast();
            WatchUi.popView(WatchUi.SLIDE_RIGHT);
            Log.confirm("Removed");
            theLink().sync();
        } else if (id == :sync) {
            WatchUi.popView(WatchUi.SLIDE_RIGHT);
            theLink().sync();
        } else if (id == :range) {
            _view.month = !_view.month;
            // Shows the change also when this list was opened from another page.
            _view.page = PagesView.FIRST_CHART + _kind;
            WatchUi.popView(WatchUi.SLIDE_RIGHT);
        } else if (_kind < 0) {
            Log.choose(id as Number, _view, true);
        } else if (_kind == Store.WATER) {
            Application.Storage.setValue("lastWater", id as Number);
            Log.save(_kind, Log.WATERS[id as Number], 0, 0);
        } else {
            Application.Storage.setValue("lastDrink", id as Number);
            Log.save(_kind, Log.DRINKS[id as Number][2], Log.DRINKS[id as Number][0], 0);
        }
    }
}
