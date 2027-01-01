/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
/** Picks the insights that fit on the watch. No drawing happens here: the watch app does that itself. */
const WatchTips = (() => {
  const MOST = 6;
  const capital = text => text[0].toUpperCase() + text.slice(1);

  /** Comparisons with a pattern first. Ones without a difference only fill up the rest. */
  function from(data) {
    const order = { clear: 2, possible: 1, none: 0 };
    const compared = Insights.comparisons(data).filter(c => c.status !== 'waiting' && !c.digits) // the watch shows whole numbers only
     
      .sort((a, b) => order[b.status] - order[a.status])
      .map(({ name, a, b, unit, status }) => ({
        title: capital(name), a: a.label, b: b.label, x: Math.round(Insights.mean(a.values)), y: Math.round(Insights.mean(b.values)),
        unit, sure: order[status], count: `${a.values.length} against ${b.values.length}`,
      }));
    // Without the day's curve, which would be out of date by the time somebody looks at the watch.
    return [...Insights.today(data, null), ...compared].slice(0, MOST);
  }

  return { from };
})();
if (typeof module !== 'undefined') module.exports = WatchTips;
