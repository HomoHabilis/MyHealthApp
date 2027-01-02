/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Application;
import Toybox.Communications;
import Toybox.Lang;
import Toybox.System;
import Toybox.Time;
import Toybox.Timer;
import Toybox.WatchUi;

/**
 * Exchanges entries and insights with the phone app. The watch sends web requests through the phone, and the
 * phone app answers this address itself. Names ending in .invalid exist nowhere, so if another app, such as Garmin
 * Connect, holds the link instead, the request fails and the entries stay on the watch.
 */
class Link {
    enum { IDLE, BUSY, DONE, NO_PHONE, NO_ANSWER }

    const ADDRESS = "https://myhealthapp.invalid/watch";
    const RETRY = 20000;

    var state as Number = IDLE;
    private var _timer as Timer.Timer = new Timer.Timer();

    function start() as Void {
        sync();
        _timer.start(method(:onTimer), RETRY, true);
    }

    function stop() as Void {
        _timer.stop();
    }

    function onTimer() as Void {
        if (state != DONE || Store.waiting() > 0) { sync(); }
    }

    function sync() as Void {
        if (state == BUSY) { return; }
        if (!System.getDeviceSettings().phoneConnected) {
            state = NO_PHONE;
        } else {
            state = BUSY;
            Communications.makeWebRequest(ADDRESS, Store.request(), {
                :method => Communications.HTTP_REQUEST_METHOD_POST,
                :headers => { "Content-Type" => Communications.REQUEST_CONTENT_TYPE_JSON },
                :responseType => Communications.HTTP_RESPONSE_CONTENT_TYPE_JSON
            }, method(:onAnswer));
        }
        WatchUi.requestUpdate();
    }

    function onAnswer(code as Number, data as Dictionary or String or Null) as Void {
        if (code == 200 && data instanceof Dictionary) {
            var before = Store.waiting();
            Store.settle(data);
            state = DONE;
            Application.Storage.setValue("synced", Time.now().value());
            // Either a batch is done and more wait, or something was logged in the meantime.
            if (Store.waiting() > 0 && Store.waiting() != before) { sync(); }
        } else {
            System.println("Answer " + code);
            state = NO_ANSWER;
        }
        WatchUi.requestUpdate();
    }

    /** One short line, and the same with more words for the details. */
    function describe() as String {
        var waiting = Store.waiting();
        if (state == BUSY) { return "Syncing"; }
        if (waiting > 0) { return waiting + " to sync"; }
        if (state == DONE) { return "Synced"; }
        return state == NO_PHONE ? "No phone" : "Phone app closed";
    }
}
