/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
/** Finds patterns in the person's own data and says how sure they are. No drawing happens here. */
const Insights = (() => {
  const MIN_GROUP = 3;
  const mean = list => list.reduce((sum, v) => sum + v, 0) / list.length;
  const median = list => {
    const sorted = [...list].sort((a, b) => a - b), middle = sorted.length >> 1;
    return sorted.length % 2 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
  };

  /** Shifts a YYYY-MM-DD date by whole days. */
  const shift = (date, days) => {
    const [y, m, d] = date.split('-').map(Number);
    return new Date(Date.UTC(y, m - 1, d + days)).toISOString().slice(0, 10);
  };
  const localDate = time => {
    const at = new Date(time);
    return `${at.getFullYear()}-${String(at.getMonth() + 1).padStart(2, '0')}-${String(at.getDate()).padStart(2, '0')}`;
  };
  /** The date of the night an entry can affect: noon to noon, filed under the date the night ends. */
  const nightOf = time => {
    const at = new Date(time);
    return at.getHours() >= 12 ? shift(localDate(time), 1) : localDate(time);
  };

  /** How often a difference this large appears when the same values are dealt out by chance. */
  function chance(a, b) {
    const all = [...a, ...b], observed = Math.abs(mean(a) - mean(b)), rounds = 4000;
    let seed = 42, hits = 0;
    const random = () => {
      seed = (seed + 0x6D2B79F5) | 0;
      let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
    for (let round = 0; round < rounds; round++) {
      for (let i = all.length - 1; i > 0; i--) {
        const j = Math.floor(random() * (i + 1));
        [all[i], all[j]] = [all[j], all[i]];
      }
      if (Math.abs(mean(all.slice(0, a.length)) - mean(all.slice(a.length))) >= observed - 1e-9) hits++;
    }
    return (hits + 1) / (rounds + 1);
  }

  /** Several comparisons run side by side, so "clear" asks for more than the usual one in twenty. */
  function compare(base) {
    const { a, b } = base;
    if (a.values.length < MIN_GROUP || b.values.length < MIN_GROUP) return { ...base, status: 'waiting', need: MIN_GROUP };
    const p = chance(a.values, b.values);
    return { ...base, p, difference: mean(a.values) - mean(b.values), status: p < 0.02 ? 'clear' : p < 0.15 ? 'possible' : 'none' };
  }

  const alcoholByNight = entries => {
    const result = {};
    for (const entry of entries) {
      if (entry.kind !== 'alcohol') continue;
      const night = result[nightOf(entry.time)] ??= { grams: 0, last: 0 };
      night.grams += entry.grams;
      night.last = Math.max(night.last, entry.time);
    }
    return result;
  };

  /** Uses the last year, because habits and fitness change, and old differences would hide today's. */
  function comparisons(all) {
    const newest = [all.nights[0]?.date, all.days[0]?.date].filter(Boolean).sort().at(-1), from = newest && shift(newest, -365);
    const data = { ...all, nights: all.nights.filter(n => n.date > from), days: all.days.filter(d => d.date > from) };
    const result = [];
    const alcohol = alcoholByNight(data.entries);
    const first = Object.keys(alcohol).sort()[0];
    // Nights before the first logged drink say nothing, because nothing was being logged yet.
    const logged = first ? data.nights.filter(n => n.date >= first) : [];
    const metrics = [
      ['score', 'sleep score', '', 0], ['hr', 'overnight heart rate', ' bpm', 0], ['hrv', 'overnight HRV', ' ms', 0], ['deep', 'deep sleep', ' min', 0], ['breathing', 'breathing rate', ' per min', 1],
    ];
    for (const [key, name, unit, digits] of metrics) {
      const usable = logged.filter(n => n[key] != null);
      if (key === 'breathing' && !usable.length) continue; // not every watch records it
      result.push(compare({
        id: `alcohol-${key}`, topic: 'Alcohol and sleep', name, unit, digits,
        a: { label: 'After drinks', values: usable.filter(n => alcohol[n.date]).map(n => n[key]) },
        b: { label: 'Without', values: usable.filter(n => !alcohol[n.date]).map(n => n[key]) },
        note: 'Nights without a logged drink count as alcohol-free.',
      }));
    }

    const nights = Object.fromEntries(data.nights.map(n => [n.date, n]));
    const active = data.days.filter(d => d.steps != null && nights[shift(d.date, 1)]?.score != null);
    if (active.length) {
      const usual = median(active.map(d => d.steps));
      const score = day => nights[shift(day.date, 1)].score;
      result.push(compare({
        id: 'steps-score', topic: 'Movement and sleep', name: 'sleep score', unit: '',
        a: { label: 'Active days', values: active.filter(d => d.steps > usual).map(score) },
        b: { label: 'Quieter days', values: active.filter(d => d.steps <= usual).map(score) },
        note: `Active means more than your usual ${Math.round(usual).toLocaleString()} steps.`,
      }));
    }
    const rested = data.days.filter(d => d.stress != null && nights[d.date]);
    if (rested.length) {
      result.push(compare({
        id: 'sleep-stress', topic: 'Sleep and stress', name: 'stress the next day', unit: '',
        a: { label: 'Under 7 h sleep', values: rested.filter(d => nights[d.date].asleep < 420).map(d => d.stress) },
        b: { label: '7 h or more', values: rested.filter(d => nights[d.date].asleep >= 420).map(d => d.stress) },
      }));
    }
    return result;
  }

  /** Plain observations about the newest day, some of which need no history. */
  function today(data, curve) {
    const day = data.days[0], result = [];
    if (!day) return result;
    const usual = key => {
      const past = data.days.slice(1, 29).map(d => d[key]).filter(v => v != null);
      return past.length >= 7 ? past : null;
    };
    const resting = usual('resting');
    if (resting && day.resting != null) {
      const difference = Math.round(day.resting - mean(resting));
      const spread = Math.sqrt(mean(resting.map(v => (v - mean(resting)) ** 2)));
      if (Math.abs(difference) >= 3 && Math.abs(difference) > 1.5 * spread) {
        result.push(difference > 0
          ? { title: `Resting heart rate is ${difference} above your usual`, text: 'Alcohol, a hard workout, short sleep, stress or an illness on its way can all do this.' }
          : { title: `Resting heart rate is ${-difference} below your usual`, text: 'That often goes with good recovery.' });
      }
    }
    if (curve) {
      const battery = curve.bb.filter(v => v != null), now = battery[battery.length - 1];
      if (now != null && now <= 25) result.push({ title: `Body Battery is low, at ${now}`, text: 'Garmin counts 25 and below as very low. An easy evening and an early night would help most.' });
      const hours = Array.from({ length: 24 }, (_, h) => curve.stress.slice(h * 12, h * 12 + 12).filter(v => v != null));
      const measured = hours.map((values, hour) => ({ hour, level: values.length >= 4 ? mean(values) : null })).filter(h => h.level != null);
      if (measured.length >= 3) {
        const peak = measured.reduce((a, b) => b.level > a.level ? b : a);
        if (peak.level >= 50) result.push({ title: `Stress peaked between ${peak.hour}:00 and ${peak.hour + 1}:00`, text: `It averaged ${Math.round(peak.level)} in that hour, against ${Math.round(mean(measured.map(h => h.level)))} over the measured day.` });
      }
    }
    return result;
  }

  return { mean, median, shift, localDate, nightOf, chance, comparisons, today, alcoholByNight, MIN_GROUP };
})();
if (typeof module !== 'undefined') module.exports = Insights;
