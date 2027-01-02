/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
/** Days, calendar weeks and months, and each measurement by date. No drawing happens here. */
const History = (() => {
  const { shift, mean, localDate } = Insights;
  const utc = date => new Date(`${date}T00:00:00Z`);

  /** The dates of the day, week (from Monday) or month that holds the date. A year is twelve whole months and ends with the month of the date, so it is never almost empty in January. */
  function period(span, date) {
    let start = date, count = 1;
    if (span === 'week') { start = shift(date, -((utc(date).getUTCDay() + 6) % 7)); count = 7; }
    if (span === 'month') { start = `${date.slice(0, 8)}01`; count = new Date(Date.UTC(+date.slice(0, 4), +date.slice(5, 7), 0)).getUTCDate(); }
    if (span === 'year') {
      const [year, month] = date.split('-').map(Number), first = new Date(Date.UTC(year, month - 12, 1));
      start = first.toISOString().slice(0, 10);
      count = Math.round((Date.UTC(year, month, 1) - first) / 86400000);
    }
    const dates = Array.from({ length: count }, (_, i) => shift(start, i));
    return { start, end: dates[count - 1], dates };
  }

  /** The last day of the period before (-1) or after (1), but never a day in the future. */
  function step(span, date, direction, today) {
    const { start, end } = period(span, date);
    const next = span === 'year' ? `${+end.slice(0, 4) + 1}${end.slice(4, 8)}01` : shift(end, 1);
    const moved = direction < 0 ? shift(start, -1) : span === 'year' ? period('month', next).end : period(span, next).end;
    return moved > today ? today : moved;
  }

  /** One value per calendar month: the average of its days, or with sum their total. Null for months without data. */
  function monthly(byDate, dates, sum) {
    const months = [...new Set(dates.map(date => date.slice(0, 7)))], lists = Object.fromEntries(months.map(month => [month, []]));
    for (const date of dates) if (byDate[date] != null) lists[date.slice(0, 7)].push(byDate[date]);
    const join = list => {
      if (!list.length) return null;
      if (typeof list[0] === 'number') return sum ? list.reduce((a, b) => a + b) : mean(list);
      // Heart rate and the like have a lowest, highest and average value, and blood pressure has two.
      return Object.fromEntries(Object.keys(list[0]).map(part => [part, Math.round(mean(list.map(v => v[part])))]));
    };
    return { starts: months.map(month => `${month}-01`), values: months.map(month => join(lists[month])) };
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

  return { period, step, monthly, values };
})();
if (typeof module !== 'undefined') module.exports = History;
