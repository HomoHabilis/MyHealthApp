/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
/** The screens. Kotlin sends data with App.setData() and receives actions through the Phone object. */
const App = (() => {
  const { number, escape } = Charts;
  const $ = id => document.getElementById(id);
  const phone = (name, ...args) => { if (window.Phone) window.Phone[name](...args); };
  const ICONS = {
    lock: '<path d="M6 11h12v9H6zM8.500 11V8a3.500 3.500 0 0 1 7 0v3"/>',
    today: '<circle cx="12" cy="12" r="4"/><path d="M12 3v2M12 19v2M3 12h2M19 12h2M5.6 5.6 7 7M17 17l1.4 1.4M5.6 18.4 7 17M17 7l1.4-1.4"/>',
    sleep: '<path d="M20 14.5A8.5 8.5 0 1 1 9.5 4a7 7 0 0 0 10.500 10.500Z"/>',
    trends: '<path d="M4 19h16M6.500 15V11M12 15V5M17.500 15V8"/>',
    insights: '<path d="M9.500 18h5M10.500 21h3M12 3a6 6 0 0 0-3.600 10.800c.7.6 1.100 1.300 1.100 2.200h5c0-.9.4-1.600 1.100-2.200A6 6 0 0 0 12 3Z"/>',
    sync: '<path d="M20 11a8 8 0 0 0-14.300-4L4 9M4 4v5h5M4 13a8 8 0 0 0 14.300 4L20 15M20 20v-5h-5"/>',
    more: '<path d="M12 5.500v.01M12 12v.01M12 18.500v.01" stroke-width="3"/>',
    water: '<path d="M12 3.500s6.500 6.700 6.500 11a6.500 6.500 0 0 1-13 0c0-4.300 6.500-11 6.500-11Z"/>',
    alcohol: '<path d="M7 3h10l-.6 6a4.400 4.400 0 0 1-8.800 0L7 3ZM12 13.500V21M8.500 21h7"/>',
    pressure: '<path d="M12 20s-8-4.900-8-10.500A4.500 4.500 0 0 1 12 7a4.500 4.500 0 0 1 8 2.500C20 15.100 12 20 12 20ZM6.500 12H10l1.500-2.500L13.500 14l1-2h3"/>',
    back: '<path d="m14.500 5-7 7 7 7"/>', next: '<path d="m9.500 5 7 7-7 7"/>',
  };
  const icon = name => `<svg class="icon" viewBox="0 0 24 24" aria-hidden="true">${ICONS[name]}</svg>`;
  const DRINKS = [
    ['Small beer', 250, 5, '250 ml, 5%'], ['Large beer', 500, 5, '500 ml, 5%'], ['Wine', 150, 12.5, '150 ml, 12.5%'],
    ['Sparkling wine', 120, 12, '120 ml, 12%'], ['Shot', 40, 40, '40 ml, 40%'], ['Cocktail or long drink', 50, 40, '50 ml spirit, 40%'],
  ];
  const SPORTS = { 0: 'Workout', 1: 'Running', 2: 'Cycling', 4: 'Fitness equipment', 5: 'Swimming', 10: 'Training', 11: 'Walking', 13: 'Skiing', 15: 'Rowing', 17: 'Hiking' };
  const TABS = [['today', 'Today'], ['sleep', 'Sleep'], ['trends', 'Trends'], ['insights', 'Insights']];

  let real = null, problem = null, sample = null, tab = 'today', range = 30, nightDate = null;
  /** The measurement that fills the page after a tap on a chart: {key, span, date, top}. */
  let detail = null;
  const data = () => sample ?? real;

  /** The curve of a day and the stages of its night. Kotlin hands them out one day at a time, because a history can be long. */
  function details(d, date) {
    if (d.sample) return { curve: d.curves[date], stages: d.nights.find(n => n.date === date)?.stages ?? [] };
    d.details ??= {};
    return d.details[date] ??= { stages: [], ...JSON.parse(window.Phone?.details(date) ?? '{}') };
  }

  // Words

  const noon = date => { const [y, m, d] = date.split('-').map(Number); return new Date(y, m - 1, d, 12); };
  const day = (date, style = { weekday: 'long', day: 'numeric', month: 'long' }) => noon(date).toLocaleDateString('en-GB', style);
  const short = date => day(date, { day: 'numeric', month: 'short' });
  const clock = time => new Date(time).toLocaleTimeString('en-GB', { hour: '2-digit', minute: '2-digit' });
  const slotTime = slot => `${String(Math.floor(slot / 12)).padStart(2, '0')}:${String(slot % 12 * 5).padStart(2, '0')}`;
  const hours = minutes => `${Math.floor(minutes / 60)} h ${String(Math.round(minutes % 60)).padStart(2, '0')}`;
  const figure = (value, unit = '') => value == null ? '–' : `${escape(value)}${unit ? ` <small>${unit}</small>` : ''}`;
  const today = () => Insights.localDate(Date.now());
  const nameOfDay = date => date === today() ? 'Today' : date === Insights.shift(today(), -1) ? 'Yesterday' : day(date, { weekday: 'long' });
  const describe = e => e.kind === 'water' ? `${number(e.ml)} ml water` : e.kind === 'alcohol' ? `${e.name}, ${number(e.grams)} g alcohol`
    : `${e.sys}/${e.dia}${e.pulse ? `, pulse ${e.pulse}` : ''}`;

  // Building blocks

  function element(html) {
    const holder = document.createElement('template');
    holder.innerHTML = html.trim();
    return holder.content.firstChild;
  }

  /** A chart card. open runs after a short tap, so that sliding over the chart still shows values. rows gives the same values as a table, for everyone who prefers numbers. */
  function chartCard({ title, value, sub, chart, legend, rows, columns, note, open }) {
    const card = element(`<section class="card"><div class="card-head"><div><h2>${open ? `<button class="open">${title}${icon('next')}</button>` : title}</h2>${value ? `<p class="figure">${value}</p>` : ''}${sub ? `<p class="sub">${sub}</p>` : ''}</div>
      ${rows ? '<button class="link">Numbers</button>' : ''}</div><div class="body"></div>${legend || ''}${note ? `<p class="note">${note}</p>` : ''}</section>`);
    const body = card.querySelector('.body');
    body.append(chart);
    if (open) {
      let from = null;
      card.addEventListener('pointerdown', event => { from = event; });
      card.addEventListener('click', event => {
        if (event.target.closest('.link, table')) return;
        const tapped = !from || !event.detail || (Math.hypot(event.clientX - from.clientX, event.clientY - from.clientY) < 10 && event.timeStamp - from.timeStamp < 400);
        if (tapped) open();
      });
    }
    if (rows) {
      let table = null;
      card.querySelector('.link').onclick = event => {
        if (table) { table.remove(); table = null; chart.hidden = false; event.target.textContent = 'Numbers'; return; }
        table = element(`<table><thead><tr>${columns.map(c => `<th>${c}</th>`).join('')}</tr></thead><tbody>${rows.map(r => `<tr>${r.map(c => `<td>${escape(c ?? '–')}</td>`).join('')}</tr>`).join('')}</tbody></table>`);
        chart.hidden = true;
        body.append(table);
        event.target.textContent = 'Chart';
      };
    }
    return card;
  }

  function empty(name, title, text, button, action) {
    const card = element(`<section class="card empty"><div class="bubble">${icon(name)}</div><h2>${title}</h2><p>${text}</p>${button ? `<button class="wide">${button}</button>` : ''}</section>`);
    if (button) card.querySelector('button').onclick = action;
    return card;
  }

  const heading = text => element(`<h3>${text}</h3>`);

  function entryRows(entries) {
    const card = element('<section class="card"><div class="rows"></div></section>');
    for (const entry of entries) {
      const row = element(`<button class="row"><span class="bubble">${icon(entry.kind)}</span><div>${escape(describe(entry))}</div><time>${clock(entry.time)}</time></button>`);
      row.onclick = () => entrySheet(entry);
      card.firstChild.append(row);
    }
    return card;
  }

  // Today

  const DAY_TICKS = [[0, '00', 'start'], [72, '06'], [144, '12'], [216, '18'], [287, '24', 'end']];

  /** One value per hour is enough for a table. */
  function hourly(values, digits = 0) {
    return Array.from({ length: 24 }, (_, hour) => {
      const known = values.slice(hour * 12, hour * 12 + 12).filter(v => v != null);
      return known.length ? [`${String(hour).padStart(2, '0')}:00`, number(Insights.mean(known), digits)] : null;
    }).filter(Boolean);
  }

  const hourName = hour => `${String(hour % 24).padStart(2, '0')}:00`;

  /** Heart rate, Body Battery or stress through one day. Null when there is nothing to show. */
  function curveCard(d, key, date, open) {
    const { curve } = details(d, date), known = curve?.[key].filter(v => v != null) ?? [];
    if (!known.length) return null;
    const metric = METRICS[key], { unit = '', color, hint } = metric, title = metric.dayTitle ?? metric.title, resting = d.days.find(x => x.date === date)?.resting;
    const look = key === 'breathing' ? {} : key === 'oxygen' ? { low: Math.min(90, ...known), high: 100 } : key !== 'hr' ? { low: 0, high: 100, area: true } : resting ? { reference: { value: resting, label: `Resting ${resting}` } } : {};
    return chartCard({
      title, value: withUnit([Math.min(...known), Math.max(...known)].map(v => number(v, 1)).join('–'), unit), sub: hint, open, columns: ['Hour', 'Average'], rows: hourly(curve[key], key === 'breathing' ? 1 : 0),
      chart: Charts.line({ series: [{ color, values: curve[key] }], labels: Array.from({ length: 288 }, (_, i) => slotTime(i)), x: DAY_TICKS, unit: unit && ` ${unit}`, bridge: 6, label: title, ...look }),
    });
  }

  function stepsCard(d, date, open) {
    const steps = details(d, date).curve?.steps ?? [], placed = steps.reduce((a, b) => a + b, 0), total = d.days.find(x => x.date === date)?.steps ?? placed;
    if (!placed) return null;
    return chartCard({
      title: open ? 'Steps by hour' : 'Steps', value: number(total), open, columns: ['Hour', 'Steps'], rows: steps.map((v, h) => [hourName(h), number(v)]).filter((_, h) => steps[h]),
      chart: Charts.bars({ values: steps, labels: steps.map((_, h) => hourName(h)), x: [[0, '00'], [6, '06'], [12, '12'], [18, '18'], [23, '23']], color: 'green', label: 'Steps by hour' }),
      note: total - placed > 100 ? `${number(total - placed)} earlier steps have no time, because another app collected those details first.` : '',
    });
  }

  function todayPage() {
    const d = data(), latest = d.days[0], parts = [];
    const log = element('<div class="log"></div>');
    const loggedToday = d.entries.filter(e => Insights.localDate(e.time) === today());
    const water = loggedToday.filter(e => e.kind === 'water').reduce((s, e) => s + e.ml, 0);
    const tonight = d.entries.filter(e => e.kind === 'alcohol' && Insights.nightOf(e.time) === Insights.nightOf(Date.now())).reduce((s, e) => s + e.grams, 0);
    const recent = d.entries.filter(e => e.time > Date.now() - 86400000); // still shows last evening after midnight
    const pressure = d.entries.find(e => e.kind === 'pressure');
    for (const [name, title, sub, action] of [
      ['water', 'Water', water ? `${number(water / 1000, 2)} L today` : 'none yet', waterSheet],
      ['alcohol', 'Drink', tonight ? `${number(tonight)} g so far` : 'none yet', drinkSheet],
      ['pressure', 'Pressure', pressure ? `${pressure.sys}/${pressure.dia}` : 'none yet', pressureSheet],
    ]) {
      const button = element(`<button><span class="bubble">${icon(name)}</span>${title}<small>${sub}</small></button>`);
      button.onclick = action;
      log.append(button);
    }

    if (!latest) {
      parts.push(empty('sync', 'No watch data yet', 'Sync your watch to fill this page. You can already log water, drinks and blood pressure.', 'Sync now', () => phone('sync')),
        log, ...(recent.length ? [heading('Logged in the last 24 hours'), entryRows(recent)] : []));
      return parts;
    }

    const { curve } = details(d, latest.date);
    const battery = curve ? curve.bb.findLast(v => v != null) : null;
    parts.push(element(`<section class="card hero"><div class="ring">${Charts.ring(battery ?? latest.bbHigh, 'blue')}<div><b>${battery ?? '–'}</b><span>Body Battery</span></div></div>
      <div class="facts"><p><b>${latest.steps == null ? '–' : number(latest.steps)}</b>steps</p><p><b>${latest.resting ?? '–'} <small class="sub">bpm</small></b>resting heart rate</p><p><b>${latest.stress ?? '–'}</b>average stress</p></div></section>`));
    parts.push(log);
    for (const item of Insights.today(d, curve)) parts.push(element(`<section class="card"><h2>${escape(item.title)}</h2><p class="sub">${escape(item.text)}</p></section>`));

    const open = key => () => openDetail(key, 'day', latest.date);
    parts.push(...[...['hr', 'bb', 'stress', 'breathing', 'oxygen'].map(key => curveCard(d, key, latest.date, open(key))), stepsCard(d, latest.date, open('steps'))].filter(Boolean));
    parts.push(...fitness(d));
    const sports = d.activities.filter(a => Insights.localDate(a.start) === latest.date);
    if (sports.length) parts.push(heading('Activities'), activityCard(sports));
    if (recent.length) parts.push(heading('Logged in the last 24 hours'), entryRows(recent));
    return parts;
  }

  /** Tiles of which some open their history. items: [name, figure, small text, measurement] */
  function tiles(items) {
    const box = element('<div class="tiles"></div>');
    for (const [name, value, sub, key, date] of items) {
      const tile = element(`<${key ? 'button' : 'div'} class="tile"><p>${name}${key ? icon('next') : ''}</p><p class="figure">${value}</p><p>${sub || '&nbsp;'}</p></${key ? 'button' : 'div'}>`);
      if (key) tile.onclick = () => openDetail(key, 'month', date);
      box.append(tile);
    }
    return box;
  }

  const duration = seconds => {
    const parts = [Math.floor(seconds / 3600), Math.floor(seconds / 60) % 60, Math.round(seconds % 60)];
    return (parts[0] ? parts : parts.slice(1)).map((v, i) => i ? String(v).padStart(2, '0') : v).join(':');
  };

  /** In the order of TRAINING_STATUSES in HealthReader.kt. */
  const STATUSES = ['', 'Detraining', 'Recovery', 'Maintaining', 'Productive', 'Peaking', 'Overreaching', 'Unproductive', 'Strained', 'Paused'];

  /** What the watch works out after workouts. It does not repeat this every day, so this takes the newest of the last weeks. */
  function fitness(d) {
    const from = Insights.shift(d.days[0].date, -30), recent = d.days.filter(x => x.date >= from), newest = key => recent.find(x => x[key] != null);
    const items = [], vo2max = newest('vo2max'), load = newest('load'), ready = d.days[0].readiness, recovered = newest('recoveredAt'), races = newest('race5k'), status = recent.find(x => x.status > 0), age = newest('fitnessAge');
    if (vo2max) {
      const earlier = d.days.find(x => x.vo2max != null && x.date <= Insights.shift(vo2max.date, -28)), change = earlier && Math.round((vo2max.vo2max - earlier.vo2max) * 10) / 10;
      items.push(['VO2 max', number(vo2max.vo2max, 1), change == null ? `measured ${short(vo2max.date)}` : change ? `${number(Math.abs(change), 1)} ${change > 0 ? 'higher' : 'lower'} than a month before` : 'same as a month before', 'vo2max', vo2max.date]);
    }
    if (status) items.push(['Training status', STATUSES[status.status], `on ${short(status.date)}`]);
    if (load) items.push(['Training load', number(load.load), load.loadUsual ? `your usual is ${number(load.loadUsual)}` : '', 'load', load.date]);
    if (age) {
      const gap = age.age && Math.round((age.age - age.fitnessAge) * 10) / 10;
      items.push(['Fitness age', number(age.fitnessAge, 1), gap ? `${number(Math.abs(gap), 1)} years ${gap > 0 ? 'younger' : 'older'} than you are` : '', 'fitnessAge', age.date]);
    }
    if (ready != null) items.push(['Training readiness', number(ready), 'out of 100', 'readiness', d.days[0].date]);
    if (recovered) {
      const time = recovered.recoveredAt * 60000, left = time - Date.now();
      items.push(['Recovery', left > 0 ? `${Math.ceil(left / 3600000)} <small>h left</small>` : 'Done', left > 0 ? `until ${new Date(time).toLocaleDateString('en-GB', { weekday: 'short' })} ${clock(time)}` : 'since your last workout']);
    }
    const parts = items.length ? [heading('Fitness'), tiles(items)] : [];
    if (races) {
      parts.push(element(`<section class="card"><h2>Race times your watch predicts</h2><table><tbody>${[['5 km', 'race5k'], ['10 km', 'race10k'], ['Half marathon', 'raceHalf'], ['Marathon', 'raceMarathon']]
        .filter(([, key]) => races[key]).map(([name, key]) => `<tr><td>${name}</td><td><b>${duration(races[key])}</b></td></tr>`).join('')}</tbody></table></section>`));
    }
    return parts;
  }

  function activityCard(list) {
    const card = element('<section class="card"><div class="rows"></div></section>');
    for (const a of list) {
      const facts = [a.minutes && hours(a.minutes), a.km > 0 && `${number(a.km, 1)} km`, a.hr && `${a.hr} bpm`].filter(Boolean).join(', ');
      card.firstChild.append(element(`<div class="row"><span class="bubble">${icon('trends')}</span><div>${SPORTS[a.sport] ?? 'Activity'}<p class="sub">${facts}</p></div><time>${short(Insights.localDate(a.start))}</time></div>`));
    }
    return card;
  }

  // Sleep

  function stagesCard(d, summary, open) {
    const night = { ...summary, stages: details(d, summary.date).stages };
    if (!night.asleep || night.light == null) return null;
    const list = [...Charts.STAGES].reverse().filter(([key]) => night[key]);
    return chartCard({
      title: 'Sleep stages', open, chart: night.stages.length ? Charts.hypnogram(night, clock) : element('<div></div>'), columns: ['Stage', 'Time', 'Share'],
      rows: list.map(([key, name]) => [name, hours(night[key]), `${Math.round(night[key] / (night.asleep + (night.awake ?? 0)) * 100)}%`]),
      legend: `<div class="split">${list.map(([key, , color]) => `<i style="flex:${night[key]};background:var(--${color})"></i>`).join('')}</div>
        <div class="legend">${list.map(([key, name, color]) => `<span><i style="background:var(--${color})"></i>${name} <b>${hours(night[key])}</b></span>`).join('')}</div>`,
    });
  }

  const HRV_STATUS = { 1: 'Poor', 2: 'Low', 3: 'Unbalanced', 4: 'Balanced' };

  /** Where the weekly average lies against the range that is normal for this person. */
  function hrvCard({ hrvWeek, hrvFrom, hrvTo, hrvStatus }) {
    if (!hrvWeek || !hrvFrom || !hrvTo) return null;
    const margin = Math.max(6, (hrvTo - hrvFrom) / 2), low = Math.min(hrvWeek, hrvFrom) - margin, high = Math.max(hrvWeek, hrvTo) + margin, place = v => (v - low) / (high - low) * 100;
    return element(`<section class="card"><h2>HRV status${HRV_STATUS[hrvStatus] ? `: ${HRV_STATUS[hrvStatus]}` : ''}</h2><p class="sub">Your average of 7 nights is ${hrvWeek} ms. ${hrvFrom} to ${hrvTo} ms is normal for you.</p>
      <div class="scale" aria-hidden="true"><i style="left:${place(hrvFrom)}%;width:${place(hrvTo) - place(hrvFrom)}%"></i><b style="left:${place(hrvWeek)}%"></b><span style="left:${place(hrvFrom)}%">${hrvFrom}</span><span style="left:${place(hrvTo)}%">${hrvTo}</span></div></section>`);
  }

  function scoreCard(night) {
    const known = [['scoreDuration', 'Duration'], ['scoreDeep', 'Deep sleep'], ['scoreRem', 'REM sleep'], ['scoreLight', 'Light sleep'], ['scoreAwake', 'Time awake'], ['scoreRestless', 'Restlessness'], ['scoreRecovery', 'Recovery']].filter(([key]) => night[key] != null);
    if (known.length < 2) return null;
    return element(`<section class="card"><h2>What made up the score</h2><p class="sub">Each part goes from 0 to 100, and more is better.</p>
      <div class="meters">${known.map(([key, name]) => `<span>${name}</span><div class="progress"><i style="width:${night[key]}%;background:var(--violet)"></i></div><b>${night[key]}</b>`).join('')}</div></section>`);
  }

  function sleepPage() {
    const d = data(), parts = [];
    if (!d.nights.length) return [empty('sleep', 'Your first night will appear here', 'Wear the watch to bed, then sync in the morning. You will see your sleep stages, heart rate and any drinks from the evening before.', 'See an example', () => showSample(true))];
    let index = d.nights.findIndex(n => n.date === nightDate);
    if (index < 0) index = 0;
    const night = d.nights[index], alcohol = Insights.alcoholByNight(d.entries), drinks = alcohol[night.date];
    const pager = element(`<div class="pager"><button class="round" aria-label="Earlier night">${icon('back')}</button><b>${nameOfDay(night.date) === 'Today' ? 'Last night' : `Night to ${day(night.date, { weekday: 'short', day: 'numeric', month: 'short' })}`}</b><button class="round" aria-label="Later night">${icon('next')}</button></div>`);
    const [earlier, , later] = pager.children;
    earlier.disabled = index === d.nights.length - 1;
    later.disabled = index === 0;
    earlier.onclick = () => { nightDate = d.nights[index + 1].date; render(true); };
    later.onclick = () => { nightDate = d.nights[index - 1].date; render(true); };
    parts.push(pager);
    parts.push(element(`<section class="card hero"><div class="ring">${Charts.ring(night.score, 'violet')}<div><b>${night.score ?? '–'}</b><span>sleep score</span></div></div>
      <div class="facts"><p><b>${hours(night.asleep)}</b>asleep</p><p><b>${clock(night.start)} – ${clock(night.end)}</b>in bed</p><p><b>${drinks ? `${number(drinks.grams)} g` : 'None'}</b>${drinks ? `alcohol, last at ${clock(drinks.last)}` : 'alcohol logged'}</p></div></section>`));
    const stages = stagesCard(d, night, () => openDetail('sleep', 'day', night.date));
    if (stages) parts.push(stages);
    const before = d.nights.slice(index + 1, index + 29);
    const usual = (key, unit, digits) => {
      const known = before.map(n => n[key]).filter(v => v != null);
      return known.length >= 3 ? `usually ${number(Insights.mean(known), digits)}${unit}` : '';
    };
    parts.push(tiles([['hr', 'Heart rate', 'bpm'], ['hrLow', 'Lowest heart rate', 'bpm'], ['hrv', 'HRV', 'ms'], ['deep', 'Deep sleep', 'min'],
      ...[['breathing', 'Breathing', 'per min', 1], ['oxygen', 'Blood oxygen', '%'], ['oxygenLow', 'Lowest blood oxygen', '%'], ['awakenings', 'Times awake', ''], ['restless', 'Restless moments', '']].filter(([key]) => night[key] != null)]
      .map(([key, name, unit, digits]) => [name, figure(night[key] == null ? null : number(night[key], digits), unit), usual(key, unit && ` ${unit}`, digits), METRICS[key] && night[key] != null ? key : null, night.date])));
    parts.push(...[hrvCard(night), scoreCard(night)].filter(Boolean));
    const naps = (d.naps ?? []).filter(nap => Insights.localDate(nap.start) === night.date);
    if (naps.length) parts.push(heading('Naps that day'), element(`<section class="card"><div class="rows">${naps.map(nap => `<div class="row"><span class="bubble">${icon('sleep')}</span><div>${hours((nap.end - nap.start) / 60000)}</div><time>${clock(nap.start)} – ${clock(nap.end)}</time></div>`).join('')}</div></section>`));
    if (d.nights.length > 1) {
      const recent = d.nights.slice(0, 14).reverse();
      parts.push(chartCard({
        title: 'Last nights', open: () => openDetail('sleep', 'week', night.date), value: `${hours(Insights.mean(recent.map(n => n.asleep)))} <small>on average</small>`, columns: ['Night', 'Asleep', 'Score', 'Alcohol'],
        rows: [...recent].reverse().map(n => [short(n.date), hours(n.asleep), n.score, alcohol[n.date] ? `${number(alcohol[n.date].grams)} g` : '–']),
        chart: Charts.bars({ values: recent.map(n => n.asleep / 60), labels: recent.map(n => short(n.date)), format: v => hours(v * 60), color: 'violet', marked: recent.map(n => !!alcohol[n.date]),
          x: [[0, short(recent[0].date), 'start'], [recent.length - 1, short(recent.at(-1).date), 'end']], label: 'Hours asleep in the last nights' }),
        legend: recent.some(n => alcohol[n.date]) ? '<div class="legend"><span><i style="background:var(--violet)"></i>Hours asleep</span><span><i style="background:var(--orange);border-radius:5px"></i>Drinks that evening</span></div>' : '',
      }));
    }
    return parts;
  }

  // Trends

  const RANGES = [[7, '7 days'], [30, '30 days'], [90, '90 days'], [365, '1 year']];

  function trendsPage() {
    const d = data(), parts = [], end = today();
    const dates = range === 365 ? History.period('year', end).dates.filter(date => date <= end) : Array.from({ length: range }, (_, i) => Insights.shift(end, i - range + 1));
    const chips = element(`<div class="chips">${RANGES.map(([n, name]) => `<button class="chip" aria-pressed="${n === range}">${name}</button>`).join('')}</div>`);
    [...chips.children].forEach((chip, i) => { chip.onclick = () => { range = RANGES[i][0]; render(true); }; });
    parts.push(chips);
    const x = [[0, short(dates[0]), 'start'], [dates.length - 1, 'Today', 'end']], labels = dates.map(short);
    for (const key of ['steps', 'sleep', 'score', 'resting', 'hrv', 'breathing', 'oxygen', 'stress', 'intensity', 'vo2max', 'fitnessAge', 'readiness', 'load', 'alerts', 'pressure', 'alcohol', 'water']) {
      const byDate = History.values(d, key), values = dates.map(date => byDate[date] ?? null), known = values.filter(v => v != null);
      if (!known.length) continue;
      const { title, unit = '', what = 'days' } = METRICS[key];
      parts.push(chartCard({
        ...(range === 365 ? yearDrawing(key, dates, byDate) : drawing(key, dates, values, x, labels)), title, value: withUnit(averageOf(key, known), unit),
        sub: known.length > 1 ? `average of ${number(known.length)} ${what}` : `only one ${what === 'nights' ? 'night' : 'day'} so far`, open: () => openDetail(key, range === 7 ? 'week' : range === 365 ? 'year' : 'month', end),
      }));
    }
    const from = dates[0], sports = d.activities.filter(a => Insights.localDate(a.start) >= from);
    if (sports.length) parts.push(heading('Activities'), activityCard(sports.slice(0, 20)));
    if (parts.length === 1) parts.push(empty('trends', 'Trends build up day by day', 'Sync your watch or log something, and it appears here.', 'See an example', () => showSample(true)));
    return parts;
  }

  // One measurement, by day, week or month

  const METRICS = {
    hr: { title: 'Heart rate', unit: 'bpm', color: 'red', kind: 'ranges' },
    bb: { title: 'Body Battery', color: 'blue', kind: 'ranges' },
    stress: { title: 'Stress', color: 'orange', kind: 'line', hint: 'Garmin counts under 26 as rest and over 75 as high.' },
    steps: { title: 'Steps', color: 'green', kind: 'bars' },
    sleep: { title: 'Sleep', color: 'violet', kind: 'bars', show: v => hours(v * 60), what: 'nights' },
    score: { title: 'Sleep score', color: 'violet', kind: 'line', what: 'nights', noDay: true },
    resting: { title: 'Resting heart rate', unit: 'bpm', color: 'red', kind: 'line', noDay: true },
    hrv: { title: 'Overnight HRV', unit: 'ms', color: 'aqua', kind: 'line', what: 'nights', noDay: true },
    breathing: { title: 'Breathing in sleep', dayTitle: 'Breathing', unit: 'per min', color: 'aqua', kind: 'line', show: v => number(v, 1), what: 'nights' },
    oxygen: { title: 'Blood oxygen in sleep', dayTitle: 'Blood oxygen', unit: '%', color: 'blue', kind: 'line', what: 'nights', hint: 'A wrist watch measures this only roughly, so look at the trend and not at single low values.' },
    intensity: { title: 'Active minutes', unit: 'min', color: 'green', kind: 'bars', noDay: true, note: 'Minutes of hard effort count twice. The WHO advises at least 150 a week.' },
    vo2max: { title: 'VO2 max', color: 'green', kind: 'line', show: v => number(v, 1), noDay: true },
    fitnessAge: { title: 'Fitness age', unit: 'years', color: 'violet', kind: 'line', show: v => number(v, 1), noDay: true },
    alerts: { title: 'Heart rate alerts', sum: true, color: 'red', kind: 'bars', what: 'days with alerts', noDay: true, note: 'How often the watch warned of an unusual heart rate while you were resting, as far as your Garmin export goes.' },
    readiness: { title: 'Training readiness', color: 'green', kind: 'line', noDay: true },
    load: { title: 'Training load', color: 'orange', kind: 'line', noDay: true },
    pressure: { title: 'Blood pressure', kind: 'pressure' },
    alcohol: { title: 'Alcohol', sum: true, unit: 'g', color: 'orange', kind: 'bars', what: 'days with drinks' },
    water: { title: 'Water', unit: 'L', color: 'blue', kind: 'bars', show: v => number(v, 1) },
  };
  const showOf = key => METRICS[key].show ?? (v => number(v));
  const withUnit = (text, unit) => `${text}${unit ? ` <small>${unit}</small>` : ''}`;
  function averageOf(key, known) {
    const average = pick => Insights.mean(known.map(pick)), { kind } = METRICS[key];
    return kind === 'pressure' ? `${number(average(v => v.sys))}/${number(average(v => v.dia))}` : showOf(key)(average(v => kind === 'ranges' ? v.mean : v));
  }

  /** The chart, table and legend for one value per date. */
  function yearDrawing(key, dates, byDate) {
    const { kind, sum, note } = METRICS[key], { starts, values } = History.monthly(byDate, dates, sum);
    const names = starts.map(date => day(date, { month: 'short', year: 'numeric' }));
    const result = drawing(key, starts, values, starts.map((date, i) => [i, day(date, { month: 'narrow' })]), names, names);
    const meaning = kind === 'ranges' ? 'Each bar goes from the average lowest to the average highest value of a day in that month.' : sum ? 'Each bar is the total of a month.' : `Each ${kind === 'bars' ? 'bar' : 'point'} is the average of a month.`;
    return { ...result, columns: ['Month', ...result.columns.slice(1)], note: [meaning, note].filter(Boolean).join(' ') };
  }

  /** names replaces the dates in the table. */
  function drawing(key, dates, values, x, labels, names) {
    const { title, unit = '', color, kind } = METRICS[key], show = showOf(key), known = values.filter(v => v != null), after = unit && ` ${unit}`;
    const common = { labels, x, label: title }, rows = cells => dates.map((date, i) => values[i] == null ? null : [names?.[i] ?? short(date), ...cells(values[i])]).filter(Boolean).reverse();
    if (kind === 'pressure') return {
      columns: ['Day', 'Upper', 'Lower'], rows: rows(v => [v.sys, v.dia]),
      chart: Charts.line({ ...common, series: [{ color: 'blue', values: values.map(v => v?.sys) }, { color: 'aqua', values: values.map(v => v?.dia) }], dots: true, bridge: 10 }),
      legend: '<div class="legend"><span><i style="background:var(--blue)"></i>Upper (systolic)</span><span><i style="background:var(--aqua)"></i>Lower (diastolic)</span></div>',
    };
    if (kind === 'ranges') return {
      columns: ['Day', 'Lowest', 'Average', 'Highest'], rows: rows(v => [v.low, number(v.mean), v.high]), chart: Charts.ranges({ ...common, values, color, unit: after }),
      note: 'Each bar goes from the lowest to the highest value of the day. The gap marks the average.',
    };
    return {
      columns: ['Day', title], rows: rows(v => [show(v)]), note: METRICS[key].note,
      chart: kind === 'bars' ? Charts.bars({ ...common, values, color, format: v => show(v) + after, reference: known.length > 2 ? { value: Insights.mean(known) } : null })
        : Charts.line({ ...common, series: [{ color, values }], unit: after, dots: true, bridge: 3 }),
    };
  }

  function openDetail(key, span, date) {
    detail = { key, span, date, top: $('page').scrollTop };
    render();
  }
  function closeDetail() {
    const { top } = detail;
    detail = null;
    render();
    $('page').scrollTop = top;
  }

  /** What one day looks like inside, as a list of cards. */
  function dayCards(d, key, date) {
    if (key === 'steps') return [stepsCard(d, date)];
    if (key === 'sleep') {
      const night = d.nights.find(n => n.date === date);
      return night ? [element(`<div class="tiles"><div class="tile"><p>Asleep</p><p class="figure">${hours(night.asleep)}</p></div><div class="tile"><p>In bed</p><p class="figure">${clock(night.start)}–${clock(night.end)}</p></div></div>`), stagesCard(d, night)] : [];
    }
    if (!['water', 'alcohol', 'pressure'].includes(key)) {
      const { alerts, alertHigh } = key === 'hr' && d.days.find(x => x.date === date) || {};
      return [curveCard(d, key, date), alerts ? element(`<section class="card"><h2>${alerts === 1 ? 'One heart rate alert' : `${alerts} heart rate alerts`}</h2><p class="sub">The watch warned of an unusual heart rate while you were resting${alerts === 1 ? `, at ${alertHigh} bpm` : `. The highest was ${alertHigh} bpm`}.</p></section>`) : null];
    }
    // An evening with drinks runs from noon to noon.
    const first = key === 'alcohol' ? 12 : 0, own = e => key === 'alcohol' ? Insights.shift(Insights.nightOf(e.time), -1) : Insights.localDate(e.time);
    const entries = d.entries.filter(e => e.kind === key && own(e) === date);
    const garmin = key === 'water' ? d.days.find(x => x.date === date)?.water : null, fromGarmin = garmin ? [element(`<section class="card"><h2>Logged with Garmin</h2><p class="figure">${number(garmin / 1000, 2)} <small>L</small></p></section>`)] : [];
    if (!entries.length) return fromGarmin;
    if (key === 'pressure') return [entryRows(entries)];
    const { title, unit, color } = METRICS[key], values = Array(24).fill(0), labels = values.map((_, i) => hourName(i + first));
    for (const e of entries) values[(new Date(e.time).getHours() + 24 - first) % 24] += key === 'water' ? e.ml / 1000 : e.grams;
    const show = v => number(v, key === 'water' ? 2 : 0);
    return [chartCard({
      title, value: withUnit(show(values.reduce((a, b) => a + b)), unit), columns: ['Hour', title], rows: labels.map((name, i) => [name, show(values[i])]).filter((_, i) => values[i]),
      chart: Charts.bars({ values, labels, color, format: v => `${show(v)} ${unit}`, x: [0, 6, 12, 18, 23].map(i => [i, labels[i].slice(0, 2)]), label: `${title} by hour` }),
    }), ...fromGarmin, entryRows(entries)];
  }

  function periodName(span, { start, end }) {
    const now = today();
    if (span === 'day') return [now, Insights.shift(now, -1)].includes(start) ? nameOfDay(start) : day(start, { weekday: 'short', day: 'numeric', month: 'short', year: start.slice(0, 4) === now.slice(0, 4) ? undefined : 'numeric' });
    if (span === 'year') return `${day(start, { month: 'short', year: 'numeric' })} – ${day(end, { month: 'short', year: 'numeric' })}`;
    if (span === 'month') return day(start, { month: 'long', year: 'numeric' });
    return start <= now && now <= end ? 'This week' : `${short(start)} – ${short(end)}`;
  }

  function detailPage() {
    const d = data(), { key, span, date } = detail, metric = METRICS[key], parts = [], now = today();
    const spans = [['day', 'Day'], ['week', 'Week'], ['month', 'Month'], ['year', 'Year']].filter(([id]) => id !== 'day' || !metric.noDay);
    const chips = element(`<div class="chips">${spans.map(([id, name]) => `<button class="chip" aria-pressed="${id === span}">${name}</button>`).join('')}</div>`);
    [...chips.children].forEach((chip, i) => { chip.onclick = () => { detail.span = spans[i][0]; render(); }; });

    const byDate = History.values(d, key), first = Object.keys(byDate).sort()[0] ?? now, shown = History.period(span, date);
    const pager = element(`<div class="pager"><button class="round" aria-label="Earlier">${icon('back')}</button><b>${periodName(span, shown)}</b><button class="round" aria-label="Later">${icon('next')}</button></div>`);
    const [earlier, , later] = pager.children;
    earlier.disabled = shown.start <= first;
    later.disabled = shown.end >= now;
    earlier.onclick = () => { detail.date = History.step(span, date, -1, now); render(true); };
    later.onclick = () => { detail.date = History.step(span, date, 1, now); render(true); };
    parts.push(chips, pager);

    const nothing = () => element(`<section class="card empty"><h2>Nothing recorded</h2><p>There is no data for this ${span}.</p></section>`);
    if (span === 'day') {
      const cards = dayCards(d, key, date).filter(Boolean);
      const total = key === 'steps' && !cards.length ? byDate[date] : null;
      if (total != null) cards.push(element(`<section class="card"><h2>Steps</h2><p class="figure">${number(total)}</p><p class="note">The hours are not known for this day.</p></section>`));
      return [...parts, ...(cards.length ? cards : [nothing()])];
    }

    const valuesIn = dates => dates.map(each => byDate[each] ?? null), values = valuesIn(shown.dates), known = values.filter(v => v != null);
    if (!known.length) return [...parts, nothing()];
    const x = shown.dates.map((each, i) => [i, span === 'week' ? day(each, { weekday: 'short' }) : String(i + 1)]).filter(([i]) => span === 'week' || i % 7 === 0);
    const labels = shown.dates.map(each => day(each, { weekday: 'short', day: 'numeric', month: 'short' }));
    const what = metric.what ?? 'days';
    parts.push(chartCard({ ...(span === 'year' ? yearDrawing(key, shown.dates, byDate) : drawing(key, shown.dates, values, x, labels)), title: 'Average', value: withUnit(averageOf(key, known), metric.unit), sub: known.length > 1 ? `of ${number(known.length)} ${what}` : `only one ${what === 'nights' ? 'night' : 'day'} with data` }));

    const when = date => span === 'year' ? day(date, { day: 'numeric', month: 'short', year: 'numeric' }) : short(date);
    const before = valuesIn(History.period(span, Insights.shift(shown.start, -1)).dates).filter(v => v != null);
    const tiles = [];
    if (metric.kind !== 'pressure') {
      const extreme = (sign, pick) => shown.dates.filter(each => byDate[each] != null).reduce((a, b) => sign * pick(byDate[b]) > sign * pick(byDate[a]) ? b : a);
      const high = v => v.high ?? v, low = v => v.low ?? v, top = extreme(1, high), bottom = extreme(-1, low);
      tiles.push(['Highest', showOf(key)(high(byDate[top])), when(top)], ['Lowest', showOf(key)(low(byDate[bottom])), when(bottom)]);
    }
    if (before.length) tiles.push([`Previous ${span}, average`, averageOf(key, before), `${before.length} of ${History.period(span, Insights.shift(shown.start, -1)).dates.length} ${what === 'nights' ? 'nights' : 'days'}`]);
    if (tiles.length) parts.push(element(`<div class="tiles">${tiles.map(([name, value, sub]) => `<div class="tile"><p>${name}</p><p class="figure">${withUnit(value, metric.unit)}</p><p>${sub}</p></div>`).join('')}</div>`));
    return parts;
  }

  // Insights

  const STATUS = { clear: 'Clear pattern', possible: 'Possible pattern', none: 'No difference found' };

  function sentence(c) {
    const size = number(Math.abs(c.difference), c.digits), more = c.difference > 0 ? 'higher' : 'lower';
    if (c.status === 'none') return `No reliable difference in your ${c.name} so far.`;
    const amount = c.unit === ' min' ? `${size} minutes ${c.difference > 0 ? 'longer' : 'shorter'}` : `${size}${c.unit}${c.unit ? '' : ' points'} ${more}`;
    const when = { 'Alcohol and sleep': 'after drinks', 'Movement and sleep': 'after active days', 'Sleep and stress': 'after less than 7 hours of sleep' }[c.topic];
    return `Your ${c.name} is ${amount} ${when}.`.replace('stress the next day', 'stress');
  }

  function insightsPage() {
    const d = data(), all = Insights.comparisons(d), ready = all.filter(c => c.status !== 'waiting'), parts = [];
    const order = { clear: 0, possible: 1, none: 2 };
    ready.sort((a, b) => order[a.status] - order[b.status]);
    for (const c of ready) {
      const card = element(`<section class="card insight"><span class="tag ${c.status}">${STATUS[c.status]}</span><p class="lead">${escape(sentence(c))}</p><div class="body"></div>
        <div class="legend"><span><i style="background:var(--orange);border-radius:5px"></i>${escape(c.a.label)} <b>${c.a.values.length}</b></span><span><i style="background:var(--blue);border-radius:5px"></i>${escape(c.b.label)} <b>${c.b.values.length}</b></span></div>
        <p class="note">Each dot is one night or day, and the lines are averages.${c.note ? ` ${escape(c.note)}` : ''}</p></section>`);
      card.querySelector('.body').append(Charts.strip(c));
      parts.push(card);
    }
    if (ready.length) parts.push(element('<p class="note" style="padding:0 6px">These patterns show what goes together in your data, not what causes what. They are not medical advice.</p>'));
    const nightsLogged = all[0];
    if (nightsLogged.status === 'waiting') {
      const a = Math.min(3, nightsLogged.a.values.length), b = Math.min(3, nightsLogged.b.values.length);
      parts.push(element(`<section class="card insight"><span class="tag">Collecting nights</span><p class="lead">How does alcohol change your sleep?</p>
        <p class="sub">${a} of 3 nights after drinks</p><div class="progress"><i style="width:${a / 3 * 100}%"></i></div>
        <p class="sub">${b} of 3 nights without</p><div class="progress"><i style="width:${b / 3 * 100}%"></i></div>
        <p class="sub">What to expect: in a study of 4,098 people, the body's recovery in the first hours of sleep fell by about 9 points after a little alcohol, 24 after a moderate amount and 39 after a lot (Pietilä and others, 2018).</p></section>`));
      parts.push(element(`<section class="card insight"><span class="tag">Collecting days</span><p class="lead">Do active days bring better sleep, and short nights more stress?</p><p class="sub">Both answers need at least three days or nights of each kind.</p></section>`));
      if (!sample) {
        const button = element('<button class="wide quiet">See an example with sample data</button>');
        button.onclick = () => showSample(true);
        parts.push(button);
      }
    }
    return parts;
  }

  // Sheets

  function openSheet(title, ...content) {
    const sheet = $('sheet');
    sheet.replaceChildren(element(`<h2>${escape(title)}</h2>`), ...content);
    sheet.hidden = $('shade').hidden = false;
  }
  function closeSheet() {
    document.activeElement?.blur();
    $('sheet').hidden = $('shade').hidden = true;
    $('sheet').replaceChildren();
  }
  function save(entry) {
    closeSheet();
    if (sample) return;
    phone('addEntry', JSON.stringify(entry));
  }
  function options(list) {
    const grid = element('<div class="options"></div>');
    for (const [title, sub, action] of list) {
      const button = element(`<button>${escape(title)}${sub ? `<small>${escape(sub)}</small>` : ''}</button>`);
      button.onclick = action;
      grid.append(button);
    }
    return grid;
  }
  const waterSheet = () => openSheet('Log water', options([150, 250, 330, 500, 750, 1000].map(ml => [`${number(ml)} ml`, '', () => save({ kind: 'water', ml })])));
  const drinkSheet = () => openSheet('Log a drink', options(DRINKS.map(([name, ml, percent, size]) => {
    const grams = ml * percent / 100 * 0.789;
    return [name, `${size}, ${number(grams)} g`, () => save({ kind: 'alcohol', name, grams })];
  })), element('<p class="note">Saved with the time now. Tap an entry on the Today page to change it.</p>'));

  function pressureSheet() {
    const form = element(`<form><div class="fields">${[['sys', 'Upper (SYS)'], ['dia', 'Lower (DIA)'], ['pulse', 'Pulse']].map(([id, name]) => `<label>${name}<input name="${id}" inputmode="numeric" pattern="[0-9]*" maxlength="3" autocomplete="off"></label>`).join('')}</div>
      <p class="error" hidden>Please check these numbers. The upper one must be larger than the lower one. Pulse is optional.</p><button class="wide">Save</button></form>`);
    form.onsubmit = event => {
      event.preventDefault();
      const [sys, dia, pulse] = ['sys', 'dia', 'pulse'].map(id => form.elements[id].value.trim() === '' ? null : Number(form.elements[id].value));
      const good = sys >= 50 && sys <= 280 && dia >= 30 && dia <= 180 && dia < sys && (pulse == null || (pulse >= 25 && pulse <= 250));
      if (!good) { form.querySelector('.error').hidden = false; return; }
      save({ kind: 'pressure', sys, dia, pulse });
    };
    openSheet('Log blood pressure', form);
    form.elements.sys.focus();
  }

  function entrySheet(entry) {
    const time = element(`<label class="field">Time<input type="time" value="${clock(entry.time)}"></label>`);
    const keep = element('<button class="wide">Save time</button>'), remove = element('<button class="wide quiet">Delete entry</button>');
    keep.onclick = () => { const value = time.querySelector('input').value; closeSheet(); if (!sample && value) phone('changeTime', entry.id, value); };
    remove.onclick = () => { closeSheet(); if (!sample) phone('deleteEntry', entry.id); };
    openSheet(describe(entry), time, keep, remove);
  }

  function moreSheet() {
    openSheet('More', options([
      [sample ? 'Show my data' : 'Show sample data', sample ? '' : 'See what builds up', () => { closeSheet(); showSample(!sample); }],
      ['Import Garmin history', 'From your data export', importSheet],
      ['Install the watch app', 'Forerunner 255', installSheet],
      ['Choose another watch', '', () => { closeSheet(); phone('chooseWatch'); }],
      ['Share technical log', 'No health values', () => { closeSheet(); phone('shareLog'); }],
    ]));
  }

  function installSheet() {
    const start = element('<button class="wide">Copy it to the watch</button>');
    start.onclick = () => { closeSheet(); phone('installWatchApp'); };
    openSheet('Install the watch app', element('<p>Log water, drinks and blood pressure on your wrist, with charts and your insights. Keep the watch close and this app open until it says that it is done.</p>'), start,
      element('<p class="note">Do this again after an update of this app. Entries on the watch reach this app while it is open, after a sync.</p>'));
  }

  function importSheet() {
    const choose = element('<button class="wide">Choose the ZIP file</button>'), request = element('<button class="wide quiet">Open Garmin\'s website</button>');
    choose.onclick = () => { closeSheet(); showSample(false); phone('chooseExport'); };
    request.onclick = () => { closeSheet(); phone('requestExport'); };
    openSheet('Import Garmin history', element(`<ol class="steps"><li>Sign in on Garmin's website and ask for <b>Export Your Data</b>.</li><li>Garmin emails you a link, often within two days. Download the ZIP file to this phone and leave it zipped.</li>
      <li>Choose it here. Reading years of data can take several minutes.</li></ol>`), choose, request,
      element('<p class="note">The file is read on this phone and stored encrypted. Afterwards, delete the ZIP file, because that one is not encrypted.</p>'));
  }

  // Frame

  function showSample(on) {
    sample = on ? sampleData() : null;
    nightDate = detail = null;
    render();
  }

  function render(keepScroll) {
    const page = $('page'), top = page.scrollTop;
    $('back').hidden = !detail;
    $('title').textContent = detail ? (detail.span === 'day' && METRICS[detail.key].dayTitle || METRICS[detail.key].title) : tab === 'today' && data()?.days[0] ? nameOfDay(data().days[0].date) : TABS.find(t => t[0] === tab)[1];
    [...$('tabs').children].forEach((button, i) => { if (TABS[i][0] === tab) button.setAttribute('aria-current', 'page'); else button.removeAttribute('aria-current'); });
    if (!data()) {
      page.replaceChildren(...(problem === 'locked' ? [empty('lock', 'Your health data is locked', 'Use your fingerprint, face or PIN to open it.', 'Unlock', () => phone('retry'))]
        : problem ? [empty('lock', 'Could not read your data', 'Nothing was deleted. Try again, and if it keeps failing, share the technical log from the menu above.', 'Try again', () => phone('retry'))] : []));
      return;
    }
    const parts = detail ? detailPage() : { today: todayPage, sleep: sleepPage, trends: trendsPage, insights: insightsPage }[tab]();
    if (sample) {
      const banner = element('<div class="banner"><span><b>Sample data.</b> These are invented numbers, not yours.</span><button class="link">Show mine</button></div>');
      banner.lastChild.onclick = () => showSample(false);
      parts.unshift(banner);
    }
    if (!sample && real.waiting) parts.unshift(element(`<div class="banner"><span><b>${real.waiting} older ${real.waiting === 1 ? 'entry is' : 'entries are'} still locked.</b> Lock your phone, unlock it with your PIN and open the app again.</span></div>`));
    page.replaceChildren(...parts);
    page.scrollTop = keepScroll ? top : 0;
  }

  function start() {
    $('sync').innerHTML = icon('sync');
    $('more').innerHTML = icon('more');
    $('back').innerHTML = icon('back');
    $('back').onclick = closeDetail;
    $('sync').onclick = () => phone('sync');
    $('more').onclick = moreSheet;
    $('shade').onclick = closeSheet;
    for (const [id, name] of TABS) {
      const button = element(`<button><span>${icon(id)}</span>${name}</button>`);
      button.onclick = () => { tab = id; detail = null; render(); };
      $('tabs').append(button);
    }
    render();
    phone('ready');
  }
  start();

  return {
    setData(value) { real = value; problem = null; render(true); phone('setWatchTips', JSON.stringify(WatchTips.from(value))); },
    /** 'locked' or 'error': says why there is no data. */
    setProblem(kind) { real = null; problem = kind; render(); },
    setStatus(text, busy) { $('status').textContent = text; $('sync').disabled = busy; $('sync').classList.toggle('busy', busy); },
    /** Removes health data from the page when the app leaves the screen. */
    clear() { real = null; problem = null; closeSheet(); if (!sample) $('page').replaceChildren(); },
    /** Returns true when the back gesture was used up here. */
    back() {
      if (!$('sheet').hidden) { closeSheet(); return true; }
      if (detail) { closeDetail(); return true; }
      if (tab !== 'today') { tab = 'today'; render(); return true; }
      return false;
    },
    showSample, show(name) { tab = name; detail = null; render(); },
  };
})();
