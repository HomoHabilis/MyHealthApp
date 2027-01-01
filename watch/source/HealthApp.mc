/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Application;
import Toybox.Lang;
import Toybox.WatchUi;

class HealthApp extends Application.AppBase {
    var link as Link?;

    function initialize() {
        AppBase.initialize();
    }

    function getInitialView() as [Views] or [Views, InputDelegates] {
        link = new Link();
        link.start();
        var view = new PagesView();
        return [view, new PagesDelegate(view)];
    }

    function onStop(state as Dictionary?) as Void {
        if (link != null) { link.stop(); }
    }

    (:glance)
    function getGlanceView() as [GlanceView] or [GlanceView, GlanceViewDelegate] or Null {
        return [new HealthGlance()];
    }
}

function theLink() as Link {
    return (Application.getApp() as HealthApp).link as Link;
}
