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
  const data = () => sample ?? real;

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

  /** A chart card. rows gives the same values as a table, for everyone who prefers numbers. */
  function chartCard({ title, value, sub, chart, legend, rows, columns, note }) {
    const card = element(`<section class="card"><div class="card-head"><div><h2>${title}</h2>${value ? `<p class="figure">${value}</p>` : ''}${sub ? `<p class="sub">${sub}</p>` : ''}</div>
      ${rows ? '<button class="link">Numbers</button>' : ''}</div><div class="body"></div>${legend || ''}${note ? `<p class="note">${note}</p>` : ''}</section>`);
    const body = card.querySelector('.body');
    body.append(chart);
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
  function hourly(values) {
    return Array.from({ length: 24 }, (_, hour) => {
      const known = values.slice(hour * 12, hour * 12 + 12).filter(v => v != null);
      return known.length ? [`${String(hour).padStart(2, '0')}:00`, Math.round(Insights.mean(known))] : null;
    }).filter(Boolean);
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

    const curve = d.curves[latest.date];
    const battery = curve ? curve.bb.findLast(v => v != null) : null;
    parts.push(element(`<section class="card hero"><div class="ring">${Charts.ring(battery ?? latest.bbHigh, 'blue')}<div><b>${battery ?? '–'}</b><span>Body Battery</span></div></div>
      <div class="facts"><p><b>${latest.steps == null ? '–' : number(latest.steps)}</b>steps</p><p><b>${latest.resting ?? '–'} <small class="sub">bpm</small></b>resting heart rate</p><p><b>${latest.stress ?? '–'}</b>average stress</p></div></section>`));
    parts.push(log);
    for (const item of Insights.today(d)) parts.push(element(`<section class="card"><h2>${escape(item.title)}</h2><p class="sub">${escape(item.text)}</p></section>`));

    if (curve) {
      const labels = Array.from({ length: 288 }, (_, i) => slotTime(i));
      const extent = values => { const known = values.filter(v => v != null); return known.length ? [Math.min(...known), Math.max(...known)] : null; };
      const day = (key, options) => {
        const span = extent(curve[key]);
        if (!span) return;
        parts.push(chartCard({ ...options, value: `${span[0]}–${span[1]}${options.unit ? ` <small>${options.unit}</small>` : ''}`, columns: ['Hour', 'Average'], rows: hourly(curve[key]),
          chart: Charts.line({ series: [{ color: options.color, values: curve[key] }], labels, x: DAY_TICKS, unit: options.unit ? ` ${options.unit}` : '', bridge: 6, label: options.title, ...options.chart }) }));
      };
      day('hr', { title: 'Heart rate', unit: 'bpm', color: 'red', chart: latest.resting ? { reference: { value: latest.resting, label: `Resting ${latest.resting}` } } : {} });
      day('bb', { title: 'Body Battery', color: 'blue', chart: { low: 0, high: 100, area: true } });
      day('stress', { title: 'Stress', color: 'orange', sub: 'Garmin counts under 26 as rest and over 75 as high.', chart: { low: 0, high: 100, area: true } });
      const placed = curve.steps.reduce((a, b) => a + b, 0), missing = (latest.steps ?? 0) - placed;
      if (placed) parts.push(chartCard({
        title: 'Steps by hour', value: number(latest.steps ?? placed), columns: ['Hour', 'Steps'], rows: curve.steps.map((v, h) => [`${String(h).padStart(2, '0')}:00`, number(v)]).filter((_, h) => curve.steps[h]),
        chart: Charts.bars({ values: curve.steps, labels: curve.steps.map((_, h) => `${String(h).padStart(2, '0')}:00`), x: [[0, '00'], [6, '06'], [12, '12'], [18, '18'], [23, '23']], color: 'green', label: 'Steps by hour' }),
        note: missing > 100 ? `${number(missing)} earlier steps have no time, because another app collected those details first.` : '',
      }));
    }
    const sports = d.activities.filter(a => Insights.localDate(a.start) === latest.date);
    if (sports.length) parts.push(heading('Activities'), activityCard(sports));
    if (recent.length) parts.push(heading('Logged in the last 24 hours'), entryRows(recent));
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
    if (night.stages.length) {
      const list = [...Charts.STAGES].reverse().filter(([key]) => night[key]);
      parts.push(chartCard({
        title: 'Sleep stages', chart: Charts.hypnogram(night, clock), columns: ['Stage', 'Time', 'Share'],
        rows: list.map(([key, name]) => [name, hours(night[key]), `${Math.round(night[key] / (night.asleep + (night.awake ?? 0)) * 100)}%`]),
        legend: `<div class="split">${list.map(([key, , color]) => `<i style="flex:${night[key]};background:var(--${color})"></i>`).join('')}</div>
          <div class="legend">${list.map(([key, name, color]) => `<span><i style="background:var(--${color})"></i>${name} <b>${hours(night[key])}</b></span>`).join('')}</div>`,
      }));
    }
    const before = d.nights.slice(index + 1, index + 29);
    const usual = (key, unit) => {
      const known = before.map(n => n[key]).filter(v => v != null);
      return known.length >= 3 ? `usually ${number(Insights.mean(known))}${unit}` : '';
    };
    parts.push(element(`<div class="tiles">${[['hr', 'Heart rate', 'bpm'], ['hrLow', 'Lowest heart rate', 'bpm'], ['hrv', 'HRV', 'ms'], ['deep', 'Deep sleep', 'min']].map(([key, name, unit]) =>
      `<div class="tile"><p>${name}</p><p class="figure">${figure(night[key] == null ? null : Math.round(night[key]), unit)}</p><p>${usual(key, ` ${unit}`) || '&nbsp;'}</p></div>`).join('')}</div>`));
    if (d.nights.length > 1) {
      const recent = d.nights.slice(0, 14).reverse();
      parts.push(chartCard({
        title: 'Last nights', value: `${hours(Insights.mean(recent.map(n => n.asleep)))} <small>on average</small>`, columns: ['Night', 'Asleep', 'Score', 'Alcohol'],
        rows: [...recent].reverse().map(n => [short(n.date), hours(n.asleep), n.score, alcohol[n.date] ? `${number(alcohol[n.date].grams)} g` : '–']),
        chart: Charts.bars({ values: recent.map(n => n.asleep / 60), labels: recent.map(n => short(n.date)), format: v => hours(v * 60), color: 'violet', marked: recent.map(n => !!alcohol[n.date]),
          x: [[0, short(recent[0].date), 'start'], [recent.length - 1, short(recent.at(-1).date), 'end']], label: 'Hours asleep in the last nights' }),
        legend: recent.some(n => alcohol[n.date]) ? '<div class="legend"><span><i style="background:var(--violet)"></i>Hours asleep</span><span><i style="background:var(--orange);border-radius:5px"></i>Drinks that evening</span></div>' : '',
      }));
    }
    return parts;
  }

  // Trends

  function trendsPage() {
    const d = data(), parts = [], end = today();
    const dates = Array.from({ length: range }, (_, i) => Insights.shift(end, i - range + 1));
    const chips = element(`<div class="chips">${[7, 30, 90].map(n => `<button class="chip" aria-pressed="${n === range}">${n} days</button>`).join('')}</div>`);
    [...chips.children].forEach((chip, i) => { chip.onclick = () => { range = [7, 30, 90][i]; render(true); }; });
    parts.push(chips);
    const days = Object.fromEntries(d.days.map(x => [x.date, x])), nights = Object.fromEntries(d.nights.map(n => [n.date, n]));
    const x = [[0, short(dates[0]), 'start'], [range - 1, 'Today', 'end']], labels = dates.map(short);
    const water = {}, grams = {}, pressure = {};
    for (const e of d.entries) {
      const date = Insights.localDate(e.time);
      if (e.kind === 'water') water[date] = (water[date] ?? 0) + e.ml / 1000;
      if (e.kind === 'pressure') (pressure[date] ??= []).push(e);
    }
    for (const [night, { grams: g }] of Object.entries(Insights.alcoholByNight(d.entries))) grams[Insights.shift(night, -1)] = g;
    const add = (title, values, kind, color, unit, show = v => number(v), what = 'days') => {
      const known = values.filter(v => v != null);
      if (!known.length) return;
      const average = Insights.mean(known);
      const common = { labels, x, label: title };
      parts.push(chartCard({
        title, value: `${show(average)}${unit ? ` <small>${unit}</small>` : ''}`, sub: known.length > 1 ? `average of ${known.length} ${what}` : 'only one day so far', columns: ['Day', title],
        rows: dates.map((date, i) => values[i] == null ? null : [short(date), show(values[i])]).filter(Boolean).reverse(),
        chart: kind === 'bars' ? Charts.bars({ ...common, values, color, format: v => `${show(v)}${unit ? ` ${unit}` : ''}`, reference: known.length > 2 ? { value: average } : null })
          : Charts.line({ ...common, series: [{ color, values }], unit: unit ? ` ${unit}` : '', dots: true, bridge: 3 }),
      }));
    };
    const ofDay = key => dates.map(date => days[date]?.[key] ?? null), ofNight = key => dates.map(date => nights[date]?.[key] ?? null);
    add('Steps', ofDay('steps'), 'bars', 'green', '');
    add('Sleep', ofNight('asleep').map(v => v == null ? null : v / 60), 'bars', 'violet', '', v => hours(v * 60));
    add('Sleep score', ofNight('score'), 'line', 'violet', '');
    add('Resting heart rate', ofDay('resting'), 'line', 'red', 'bpm');
    add('Overnight HRV', ofNight('hrv'), 'line', 'aqua', 'ms');
    add('Stress', ofDay('stress'), 'line', 'orange', '');
    const measured = dates.map(date => pressure[date]);
    if (measured.some(Boolean)) {
      const average = key => measured.map(list => list ? Math.round(Insights.mean(list.map(e => e[key]))) : null);
      const sys = average('sys'), dia = average('dia'), known = v => v.filter(n => n != null);
      parts.push(chartCard({
        title: 'Blood pressure', value: `${number(Insights.mean(known(sys)))}/${number(Insights.mean(known(dia)))}`, sub: `average of ${known(sys).length} ${known(sys).length === 1 ? 'day' : 'days'}`, columns: ['Day', 'Upper', 'Lower'],
        rows: dates.map((date, i) => sys[i] == null ? null : [short(date), sys[i], dia[i]]).filter(Boolean).reverse(),
        chart: Charts.line({ series: [{ color: 'blue', values: sys }, { color: 'aqua', values: dia }], labels, x, dots: true, bridge: 10, label: 'Blood pressure' }),
        legend: '<div class="legend"><span><i style="background:var(--blue)"></i>Upper (systolic)</span><span><i style="background:var(--aqua)"></i>Lower (diastolic)</span></div>',
      }));
    }
    add('Alcohol', Object.keys(grams).length ? dates.map(date => grams[date] ?? null) : [], 'bars', 'orange', 'g', undefined, 'days with drinks');
    add('Water', dates.map(date => water[date] ?? null), 'bars', 'blue', 'L', v => number(v, 1));
    const from = dates[0], sports = d.activities.filter(a => Insights.localDate(a.start) >= from);
    if (sports.length) parts.push(heading('Activities'), activityCard(sports.slice(0, 20)));
    if (parts.length === 1) parts.push(empty('trends', 'Trends build up day by day', 'Sync your watch or log something, and it appears here.', 'See an example', () => showSample(true)));
    return parts;
  }

  // Insights

  const STATUS = { clear: 'Clear pattern', possible: 'Possible pattern', none: 'No difference found' };

  function sentence(c) {
    const size = number(Math.abs(c.difference)), more = c.difference > 0 ? 'higher' : 'lower';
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
      ['Choose another watch', '', () => { closeSheet(); phone('chooseWatch'); }],
      ['Share technical log', 'No health values', () => { closeSheet(); phone('shareLog'); }],
    ]));
  }

  // Frame

  function showSample(on) {
    sample = on ? sampleData() : null;
    nightDate = null;
    render();
  }

  function render(keepScroll) {
    const page = $('page'), top = page.scrollTop;
    $('title').textContent = tab === 'today' && data()?.days[0] ? nameOfDay(data().days[0].date) : TABS.find(t => t[0] === tab)[1];
    [...$('tabs').children].forEach((button, i) => { if (TABS[i][0] === tab) button.setAttribute('aria-current', 'page'); else button.removeAttribute('aria-current'); });
    if (!data()) {
      page.replaceChildren(...(problem === 'locked' ? [empty('lock', 'Your health data is locked', 'Use your fingerprint, face or PIN to open it.', 'Unlock', () => phone('retry'))]
        : problem ? [empty('lock', 'Could not read your data', 'Nothing was deleted. Try again, and if it keeps failing, share the technical log from the menu above.', 'Try again', () => phone('retry'))] : []));
      return;
    }
    const parts = { today: todayPage, sleep: sleepPage, trends: trendsPage, insights: insightsPage }[tab]();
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
    $('sync').onclick = () => phone('sync');
    $('more').onclick = moreSheet;
    $('shade').onclick = closeSheet;
    for (const [id, name] of TABS) {
      const button = element(`<button><span>${icon(id)}</span>${name}</button>`);
      button.onclick = () => { tab = id; render(); };
      $('tabs').append(button);
    }
    render();
    phone('ready');
  }
  start();

  return {
    setData(value) { real = value; problem = null; render(true); },
    /** 'locked' or 'error': says why there is no data. */
    setProblem(kind) { real = null; problem = kind; render(); },
    setStatus(text, busy) { $('status').textContent = text; $('sync').disabled = busy; $('sync').classList.toggle('busy', busy); },
    /** Removes health data from the page when the app leaves the screen. */
    clear() { real = null; problem = null; closeSheet(); if (!sample) $('page').replaceChildren(); },
    /** Returns true when the back gesture was used up here. */
    back() {
      if (!$('sheet').hidden) { closeSheet(); return true; }
      if (tab !== 'today') { tab = 'today'; render(); return true; }
      return false;
    },
    showSample, show(name) { tab = name; render(); },
  };
})();
