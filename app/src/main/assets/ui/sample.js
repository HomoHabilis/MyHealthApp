/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
/** Invented data that shows what the screens look like once there is a history. The app labels it as sample data. */
function sampleData(now = Date.now(), count = 45) {
  let seed = 7;
  const random = () => { seed = (seed * 16807) % 2147483647; return seed / 2147483647; };
  const range = values => { const known = values.filter(v => v != null); return known.length ? { low: Math.min(...known), high: Math.max(...known), mean: Insights.mean(known) } : null; };
  const around = (middle, spread) => middle + (random() + random() + random() - 1.5) * spread;
  const data = { nights: [], days: [], curves: {}, activities: [], naps: [], entries: [], sample: true };
  const today = Insights.localDate(now);
  const at = (date, hour) => { const [y, m, d] = date.split('-').map(Number); return new Date(y, m - 1, d, 0, Math.round(hour * 60)).getTime(); };
  const hourNow = (now - at(today, 0)) / 3600000;
  const drinks = [['Small beer', 9.9], ['Wine', 14.8], ['Large beer', 19.7], ['Cocktail or long drink', 15.8]];
  for (let back = count - 1; back >= 0; back--) {
    const date = Insights.shift(today, -back), before = Insights.shift(date, -1);
    const weekday = new Date(at(date, 12)).getDay();
    const drank = random() < (weekday === 6 || weekday === 0 ? 0.6 : 0.08);
    const glasses = drank ? 1 + Math.floor(random() * 3) : 0;
    let grams = 0;
    for (let i = 0; i < glasses; i++) {
      const [name, amount] = drinks[Math.floor(random() * drinks.length)];
      grams += amount;
      data.entries.push({ id: `a${back}-${i}`, time: at(before, 20 + i * 1.1), kind: 'alcohol', name, grams: amount });
    }
    const start = at(before, 23 + around(0.4, 0.8)), asleep = Math.round(around(445 - grams * 0.5, 70)), awake = Math.round(around(14 + grams / 3, 12));
    const stages = [];
    let clock = start, totals = { deep: 0, light: 0, rem: 0, awake: 0 };
    const end = start + (asleep + awake) * 60000;
    while (clock < end) {
      const progress = (clock - start) / (end - start);
      for (const [stage, share] of [['light', 34], ['deep', Math.max(4, 40 * (1 - progress) - grams / 4)], ['light', 14], ['rem', 6 + 32 * progress], ['awake', random() < 0.45 ? 5 : 0]]) {
        const until = Math.min(end, clock + Math.round(around(share, share / 3)) * 60000);
        if (until > clock) { stages.push([clock, until, stage]); totals[stage] += (until - clock) / 60000; clock = until; }
      }
    }
    const hr = Math.round(around(54 + grams * 0.16, 4));
    data.nights.unshift({
      date, start, end, asleep: Math.round((end - start) / 60000 - totals.awake), ...totals, stages,
      score: Math.min(98, Math.round(around(82 - grams * 0.42, 12))), hr, hrLow: hr - 6, hrv: Math.round(around(58 - grams * 0.4, 9)),
    });
    const part = (middle, swing) => Math.round(Math.max(20, Math.min(100, middle + Math.sin(back * 1.7 + middle) * swing)));
    const week = data.nights.slice(0, 7);
    Object.assign(data.nights[0], {
      breathing: Math.round((14 + Math.sin(back * 1.3) * 0.5 + grams * 0.02) * 10) / 10, oxygen: 95 + back % 3, oxygenLow: 88 + back % 4, awakenings: back % 4, restless: 18 + back % 13,
      hrvWeek: Math.round(Insights.mean(week.map(n => n.hrv))), hrvFrom: 50, hrvTo: 64, hrvStatus: Insights.mean(week.map(n => n.hrv)) < 50 ? 3 : 4,
      scoreDuration: part(88 - grams / 4, 8), scoreDeep: part(84 - grams / 2, 10), scoreRem: part(76, 14), scoreLight: part(90, 6), scoreAwake: part(86 - grams / 3, 8), scoreRestless: part(78 - grams / 3, 10), scoreRecovery: part(82 - grams, 10),
    });
    if (back % 9 === 0 && at(date, 15) < now) data.naps.unshift({ start: at(date, 14.5), end: at(date, 14.85) });
    const curve = { hr: [], stress: [], bb: [], steps: Array(24).fill(0) }, wake = (end - at(date, 0)) / 3600000;
    const walk = 12 + Math.floor(random() * 7), top = Math.round(around(88 - grams * 0.7, 12));
    for (let slot = 0; slot < 288; slot++) {
      const hour = slot / 12, late = back === 0 && hour > hourNow;
      const sleeping = hour < wake || hour > 23.3, moving = Math.floor(hour) === walk;
      curve.hr.push(late ? null : Math.round(sleeping ? around(hr, 5) : moving ? around(118, 22) : around(74, 14)));
      curve.stress.push(late || moving ? null : Math.max(1, Math.round(sleeping ? around(16 + grams / 3, 8) : around(34 + 14 * Math.sin((hour - 9) / 2.2), 18))));
      curve.bb.push(late ? null : Math.round(hour < wake ? top - (wake - hour) * 7.5 : Math.max(8, top - (hour - wake) * 4.3)));
    }
    for (let hour = Math.ceil(wake); hour < 23; hour++) if (back || hour < hourNow) curve.steps[hour] = Math.max(0, Math.round(hour === walk ? around(4200, 1800) : around(380, 420)));
    curve.breathing = curve.hr.map((v, slot) => v == null ? null : Math.round((slot / 12 < wake || slot > 279 ? 14 + Math.sin(slot / 9) : 15.5 + Math.sin(slot / 7) * 1.5) * 10) / 10);
    curve.oxygen = curve.hr.map((v, slot) => v == null || slot / 12 > wake ? null : 95 + Math.round(Math.sin(slot * 2.1) * 2 + Math.sin(slot / 11)));
    data.curves[date] = curve;
    const stress = curve.stress.filter(v => v != null), battery = curve.bb.filter(v => v != null);
    data.days.unshift({
      date, steps: curve.steps.reduce((a, b) => a + b, 0), resting: Math.round(around(56 + grams * 0.1, 3)),
      stress: Math.round(Insights.mean(stress)), bbHigh: Math.max(...battery), bbLow: Math.min(...battery), hr: range(curve.hr), bb: range(curve.bb),
      vo2max: Math.round((47 - back * 0.03) * 10) / 10, readiness: Math.round(62 + Math.sin(back / 3) * 18), load: Math.round(420 + Math.sin(back / 6) * 90), loadUsual: 430, status: 4, fitnessAge: Math.round((36 + back * 0.02) * 10) / 10, age: 39.5, ...(back % 17 === 4 ? { alerts: 2, alertHigh: 112 } : {}),
      moderate: 12 + back * 7 % 25, vigorous: back % 3 ? 0 : 20 + back % 11, recoveredAt: Math.round((back ? at(date, 30) : now + 14 * 3600000) / 60000), race5k: 1515 + back, race10k: 3150 + back * 2, raceHalf: 7050 + back * 5, raceMarathon: 15120 + back * 11,
    });
    if (random() < 0.35 && back) data.activities.unshift({ start: at(date, walk), sport: random() < 0.6 ? 1 : 2, minutes: Math.round(around(48, 20)), km: around(8, 4), hr: Math.round(around(146, 14)), kcal: Math.round(around(480, 160)) });
    for (let i = 0; i < 4; i++) { const time = at(date, 9 + i * 3); if (time < now) data.entries.push({ id: `w${back}-${i}`, time, kind: 'water', ml: [250, 330, 500][Math.floor(random() * 3)] }); }
    if (back % 3 === 0 && at(date, 8) < now) data.entries.push({ id: `p${back}`, time: at(date, 8), kind: 'pressure', sys: Math.round(around(122, 9)), dia: Math.round(around(78, 6)), pulse: Math.round(around(62, 6)) });
  }
  data.entries.sort((a, b) => b.time - a.time);
  return data;
}
if (typeof module !== 'undefined') { globalThis.Insights = require('./insights.js'); module.exports = sampleData; }
