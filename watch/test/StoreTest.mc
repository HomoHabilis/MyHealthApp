/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
import Toybox.Application;
import Toybox.Lang;
import Toybox.Test;
import Toybox.Time;

/** These use the calendar of the machine they run on, so they count days from the time they start. */
module StoreTest {
    function begin() as Number {
        Application.Storage.clearValues();
        // Evening, so that nothing crosses midnight or noon by accident.
        var today = Time.today().value();
        return today + 20 * 3600;
    }

    function summary(now as Number, water as Number, alcohol as Number, pressure as Array) as Dictionary {
        return { "day" => Store.dayOf(now, Store.WATER), "water" => [500, water], "alcohol" => [0, alcohol], "pressure" => pressure };
    }

    (:test)
    function countsWithoutPhone(logger as Logger) as Boolean {
        var now = begin();
        Store.add(Store.WATER, 250, 0, 0, now);
        Store.add(Store.WATER, 500, 0, 0, now);
        Store.add(Store.ALCOHOL, 148, "Wine", 0, now + 5 * 3600); // 1 am still belongs to this evening
        Test.assertEqual(750, Store.totals(Store.WATER, 7, now)[6]);
        Test.assertEqual(148, Store.totals(Store.ALCOHOL, 7, now)[6]);
        Test.assertEqual(3, Store.waiting());
        return true;
    }

    (:test)
    function givesEveryEntryItsOwnName(logger as Logger) as Boolean {
        var now = begin();
        for (var i = 0; i < 4; i++) { Store.add(Store.WATER, 250, 0, 0, now); }
        var list = Store.entries();
        for (var i = 1; i < 4; i++) { Test.assert(list[i][Store.ID] > list[i - 1][Store.ID]); }
        return true;
    }

    (:test)
    function neverCountsTwice(logger as Logger) as Boolean {
        var now = begin();
        Store.add(Store.WATER, 250, 0, 0, now);
        var request = Store.request(), id = request["add"][0][0];
        Store.add(Store.WATER, 330, 0, 0, now); // logged while the phone is answering
        Store.settle({ "added" => [id], "removed" => [], "summary" => summary(now, 1250, 0, []) });
        Test.assertEqual(1580, Store.totals(Store.WATER, 2, now)[1]);
        Test.assertEqual(500, Store.totals(Store.WATER, 2, now)[0]);
        Test.assertEqual(1, Store.waiting());
        return true;
    }

    (:test)
    function keepsStoredEntriesUntilASummaryHasThem(logger as Logger) as Boolean {
        var now = begin();
        Store.add(Store.WATER, 250, 0, 0, now);
        var id = Store.request()["add"][0][0];
        Store.settle({ "added" => [id], "removed" => [] }); // the phone is locked
        Test.assertEqual(0, Store.waiting());
        Test.assertEqual(250, Store.totals(Store.WATER, 1, now)[0]);
        Store.settle({ "added" => [], "removed" => [], "summary" => summary(now, 250, 0, []) });
        Test.assertEqual(250, Store.totals(Store.WATER, 1, now)[0]);
        return true;
    }

    (:test)
    function sendsAgainWhenTheAnswerWasLost(logger as Logger) as Boolean {
        var now = begin();
        Store.add(Store.WATER, 250, 0, 0, now);
        Store.request();
        Test.assertEqual(1, Store.request()["add"].size());
        return true;
    }

    (:test)
    function takesBackTheLastEntry(logger as Logger) as Boolean {
        var now = begin();
        Store.add(Store.PRESSURE, 120, 80, 0, now);
        Store.removeLast();
        Test.assertEqual(0, Store.entries().size()); // the phone never heard of it
        Store.add(Store.PRESSURE, 130, 85, 60, now);
        var id = Store.request()["add"][0][0];
        Store.settle({ "added" => [id], "removed" => [], "summary" => summary(now, 0, 0, [[now, 130, 85, 60]]) });
        Test.assertEqual(1, Store.readings(5).size());
        Store.removeLast();
        Test.assertEqual(0, Store.readings(5).size());
        Test.assertEqual(id, Store.request()["remove"][0]);
        Store.settle({ "added" => [], "removed" => [id] });
        Test.assertEqual(0, Store.waiting());
        Test.assertEqual(0, Store.readings(5).size());
        Store.settle({ "added" => [], "removed" => [], "summary" => summary(now, 0, 0, []) });
        Test.assertEqual(0, Store.entries().size());
        return true;
    }

    (:test)
    function removingWhileSendingStillReachesThePhone(logger as Logger) as Boolean {
        var now = begin();
        Store.add(Store.WATER, 250, 0, 0, now);
        var id = Store.request()["add"][0][0];
        Store.removeLast();
        Store.settle({ "added" => [id], "removed" => [], "summary" => summary(now, 250, 0, []) });
        Test.assertEqual(0, Store.totals(Store.WATER, 1, now)[0]);
        Test.assertEqual(1, Store.request()["remove"].size());
        return true;
    }

    (:test)
    function keepsInsightsWhenThePhoneSendsNone(logger as Logger) as Boolean {
        var now = begin(), first = summary(now, 0, 0, []);
        first["tips"] = [{ "title" => "A", "text" => "B" }];
        Store.settle({ "added" => [], "removed" => [], "summary" => first });
        Store.settle({ "added" => [], "removed" => [], "summary" => summary(now, 0, 0, []) });
        Test.assertEqual(1, Store.tips().size());
        return true;
    }

    (:test)
    function writesAmounts(logger as Logger) as Boolean {
        Test.assertEqual("1.25", Store.amount(Store.WATER, 1250));
        Test.assertEqual("1.5", Store.amount(Store.WATER, 1500));
        Test.assertEqual("0.0", Store.amount(Store.WATER, 0));
        Test.assertEqual("15", Store.amount(Store.ALCOHOL, 148));
        return true;
    }
}
