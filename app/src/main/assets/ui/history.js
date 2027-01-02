/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
/** Days, calendar weeks and months, and each measurement by date. No drawing happens here. */
const History = (() => {
  const { shift, mean, localDate } = Insights;
  const utc = date => new Date(`${date}T00:00:00Z`);

  /** The dates of the day, week (from Monday) or month that holds the date. */
  function period(span, date) {
    let start = date, count = 1;
    if (span === 'week') { start = shift(date, -((utc(date).getUTCDay() + 6) % 7)); count = 7; }
    if (span === 'month') { start = `${date.slice(0, 8)}01`; count = new Date(Date.UTC(+date.slice(0, 4), +date.slice(5, 7), 0)).getUTCDate(); }
    const dates = Array.from({ length: count }, (_, i) => shift(start, i));
    return { start, end: dates[count - 1], dates };
  }

  /** The last day of the period before (-1) or after (1), but never a day in the future. */
  function step(span, date, direction, today) {
    const { start, end } = period(span, date);
    const moved = direction < 0 ? shift(start, -1) : period(span, shift(end, 1)).end;
    return moved > today ? today : moved;
  }

  const pick = (list, key) => Object.fromEntries(list.filter(x => x[key] != null).map(x => [x.date, x[key]]));

  /** Garmin's totals for the day, plus what was logged here. */
  function water({ entries, days = [] }) {
    const result = Object.fromEntries(days.filter(d => d.water).map(d => [d.date, d.water / 1000]));
    for (const e of entries) if (e.kind === 'water') result[localDate(e.time)] = (result[localDate(e.time)] ?? 0) + e.ml / 1000;
    return result;
  }

  function pressure(entries) {
    const lists = {};
    for (const e of entries) if (e.kind === 'pressure') (lists[localDate(e.time)] ??= []).push(e);
    return Object.fromEntries(Object.entries(lists).map(([date, list]) => [date, { sys: Math.round(mean(list.map(e => e.sys))), dia: Math.round(mean(list.map(e => e.dia))) }]));
  }

  /** Values by date. Drinks count for the evening they belong to, also after midnight. */
  function values(data, key) {
    switch (key) {
      case 'hr': case 'bb': case 'steps': case 'resting': case 'stress': case 'vo2max': case 'readiness': case 'load': case 'alerts': case 'fitnessAge': return pick(data.days, key);
      // As the WHO counts them, a vigorous minute is worth two moderate ones.
      case 'intensity': return Object.fromEntries(data.days.filter(d => d.moderate != null || d.vigorous != null).map(d => [d.date, (d.moderate ?? 0) + 2 * (d.vigorous ?? 0)]));
      case 'sleep': return Object.fromEntries(data.nights.map(n => [n.date, n.asleep / 60]));
      case 'score': case 'hrv': case 'breathing': case 'oxygen': return pick(data.nights, key);
      case 'water': return water(data);
      case 'alcohol': return Object.fromEntries(Object.entries(Insights.alcoholByNight(data.entries)).map(([night, { grams }]) => [shift(night, -1), grams]));
      case 'pressure': return pressure(data.entries);
      default: throw new Error(`Unknown measurement ${key}`);
    }
  }

  return { period, step, values };
})();
if (typeof module !== 'undefined') module.exports = History;
