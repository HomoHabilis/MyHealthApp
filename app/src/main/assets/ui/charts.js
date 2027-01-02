/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
/** Small SVG charts. Each returns an element that shows exact values while a finger or pointer is on it. */
const Charts = (() => {
  const WIDTH = 340, LEFT = 30, RIGHT = 6;
  const escape = text => String(text).replace(/[&<>"']/g, c => `&#${c.charCodeAt(0)};`);
  const number = (value, digits = 0) => value.toLocaleString(undefined, { maximumFractionDigits: digits });

  function ticks(low, high, count = 3) {
    const rough = (high - low) / count || 1, power = 10 ** Math.floor(Math.log10(rough));
    const step = [1, 2, 2.5, 5, 10].map(m => m * power).find(s => s >= rough);
    const from = Math.floor(low / step) * step, result = [];
    for (let v = from; v < high + step * 0.999; v += step) result.push(Math.round(v * 1000) / 1000);
    // When every value is the same there is only one mark, and a scale needs two.
    if (result.length === 1) result.push(from + step);
    if (low === high && low === from && from > 0) result.unshift(from - step);
    return result;
  }
  const compact = v => v >= 10000 ? `${number(v / 1000)}k` : number(v, 1);

  function frame(height, marks, scale, x, plotHeight) {
    const lines = marks.map(v => `<line x1="${LEFT}" x2="${WIDTH - RIGHT}" y1="${scale(v)}" y2="${scale(v)}" stroke="var(--${v === marks[0] ? 'axis' : 'grid'})"/>
      <text x="${LEFT - 6}" y="${scale(v) + 4}" text-anchor="end">${compact(v)}</text>`).join('');
    const labels = x.map(([at, label, anchor]) => `<text x="${at}" y="${plotHeight + 26}" text-anchor="${anchor || 'middle'}">${escape(label)}</text>`).join('');
    return lines + labels;
  }

  function mount(height, body, label, points) {
    const plot = document.createElement('div');
    plot.className = 'plot';
    plot.innerHTML = `<svg viewBox="0 0 ${WIDTH} ${height}" role="img" aria-label="${escape(label)}">${body}<line class="cursor" y1="8" y2="${height - 22}" stroke="var(--ink-2)" hidden/></svg><div class="tip" hidden></div>`;
    const svg = plot.firstChild, tip = plot.lastChild, cursor = svg.querySelector('.cursor');
    cursor.style.display = 'none';
    const show = event => {
      if (!points.length) return;
      const box = svg.getBoundingClientRect(), x = (event.clientX - box.left) / box.width * WIDTH;
      const point = points.reduce((a, b) => Math.abs(b.x - x) < Math.abs(a.x - x) ? b : a);
      cursor.setAttribute('x1', point.x); cursor.setAttribute('x2', point.x);
      cursor.style.display = '';
      tip.innerHTML = `${escape(point.label)} <b>${escape(point.value)}</b>`;
      tip.hidden = false;
      const half = tip.offsetWidth / 2;
      tip.style.left = `${Math.min(box.width - half, Math.max(half, point.x / WIDTH * box.width))}px`;
    };
    const hide = () => { tip.hidden = true; cursor.style.display = 'none'; };
    plot.addEventListener('pointerdown', show);
    plot.addEventListener('pointermove', show);
    for (const name of ['pointerleave', 'pointercancel', 'pointerup']) plot.addEventListener(name, hide);
    return plot;
  }

  /** series: [{color, values: [number|null]}]. bridge joins points across that many missing values. */
  function line({ series, labels, x, unit = '', low, high, area, reference, bridge = 0, dots, height = 150, label }) {
    const plotHeight = height - 32, all = series.flatMap(s => s.values).filter(v => v != null);
    if (reference) all.push(reference.value);
    const marks = ticks(low ?? Math.min(...all), high ?? Math.max(...all));
    const from = marks[0], to = marks[marks.length - 1], count = series[0].values.length;
    const sx = i => count === 1 ? (LEFT + WIDTH - RIGHT) / 2 : LEFT + 4 + i / (count - 1) * (WIDTH - RIGHT - LEFT - 8);
    const sy = v => 8 + (1 - (v - from) / (to - from)) * (plotHeight - 0);
    let body = frame(height, marks, sy, x.map(([i, text, anchor]) => [sx(i), text, anchor]), plotHeight);
    if (reference) body += `<line x1="${LEFT}" x2="${WIDTH - RIGHT}" y1="${sy(reference.value)}" y2="${sy(reference.value)}" stroke="var(--ink-2)" stroke-width="1.5" stroke-dasharray="6 4"/>
      <text x="${WIDTH - RIGHT}" y="${sy(reference.value) - 6}" text-anchor="end">${escape(reference.label)}</text>`;
    const last = [];
    for (const { color, values } of series) {
      const runs = [];
      let run = null, previous = -Infinity;
      values.forEach((v, i) => {
        if (v == null) return;
        if (!run || i - previous > bridge + 1) runs.push(run = []);
        run.push([sx(i), sy(v)]);
        previous = i;
      });
      for (const points of runs) {
        const path = points.map(p => p.map(n => n.toFixed(1)).join(' ')).join('L');
        if (area && points.length > 1) body += `<path d="M${points[0][0]} ${sy(from)}L${path}L${points[points.length - 1][0]} ${sy(from)}Z" fill="var(--${color})" opacity=".12"/>`;
        if (points.length > 1) body += `<path d="M${path}" fill="none" stroke="var(--${color})" stroke-width="2" stroke-linejoin="round" stroke-linecap="round"/>`;
        if (dots || points.length === 1) for (const [px, py] of points) body += `<circle cx="${px}" cy="${py}" r="${count > 31 ? 2.5 : 4}" fill="var(--${color})" stroke="var(--card)" stroke-width="${count > 31 ? 0 : 2}"/>`;
      }
      if (runs.length && !dots) last.push([runs[runs.length - 1].at(-1), color]);
    }
    for (const [[px, py], color] of last) body += `<circle cx="${px}" cy="${py}" r="5" fill="var(--${color})" stroke="var(--card)" stroke-width="2"/>`;
    const points = labels.map((text, i) => ({ x: sx(i), label: text, value: series.map(s => s.values[i]).filter(v => v != null).map(v => number(v, 1)).join(' / ') + unit }))
      .filter((_, i) => series.some(s => s.values[i] != null));
    return mount(height, body, label, points);
  }

  /** marked: true for each bar that gets a dot under it. */
  function bars({ values, labels, x, unit = '', color, reference, marked, format, height = 150, label }) {
    const plotHeight = height - 32, marks = ticks(0, Math.max(1, ...values.map(v => v ?? 0), reference?.value ?? 0));
    const to = marks[marks.length - 1], step = (WIDTH - RIGHT - LEFT) / values.length, width = Math.min(24, Math.max(1.5, step - 2));
    const sx = i => LEFT + step * (i + 0.5), sy = v => 8 + (1 - v / to) * plotHeight;
    let body = frame(height, marks, sy, x.map(([i, text, anchor]) => [sx(i), text, anchor]), plotHeight);
    values.forEach((v, i) => {
      if (v) {
        const top = sy(v), bottom = sy(0), left = sx(i) - width / 2, r = Math.min(4, width / 2, bottom - top);
        body += `<path d="M${left} ${bottom}V${top + r}q0 ${-r} ${r} ${-r}h${width - 2 * r}q${r} 0 ${r} ${r}V${bottom}Z" fill="var(--${color})"/>`;
      }
      if (marked?.[i]) body += `<circle cx="${sx(i)}" cy="${sy(0) - 8}" r="${Math.min(4, Math.max(2, step / 3))}" fill="var(--orange)" stroke="var(--card)" stroke-width="1.5"/>`;
    });
    if (reference) body += `<line x1="${LEFT}" x2="${WIDTH - RIGHT}" y1="${sy(reference.value)}" y2="${sy(reference.value)}" stroke="var(--ink-2)" stroke-width="1.5" stroke-dasharray="6 4"/>`;
    const points = values.map((v, i) => ({ x: sx(i), label: labels[i], value: v == null ? 'no data' : format ? format(v) : number(v) + unit }));
    return mount(height, body, label, points);
  }

  /** One bar per day from its lowest to its highest value, with a tick at the average. values: [{low, high, mean}|null] */
  function ranges({ values, labels, x, unit = '', color, height = 150, label }) {
    const plotHeight = height - 32, known = values.filter(Boolean);
    const marks = ticks(Math.min(...known.map(v => v.low)), Math.max(...known.map(v => v.high)));
    const from = marks[0], to = marks[marks.length - 1], step = (WIDTH - RIGHT - LEFT) / values.length, width = Math.min(16, Math.max(3, step - 3));
    const sx = i => LEFT + step * (i + 0.5), sy = v => 8 + (1 - (v - from) / (to - from)) * plotHeight;
    let body = frame(height, marks, sy, x.map(([i, text, anchor]) => [sx(i), text, anchor]), plotHeight);
    values.forEach((v, i) => {
      if (!v) return;
      const size = Math.max(width, sy(v.low) - sy(v.high)), middle = (sy(v.low) + sy(v.high)) / 2;
      body += `<rect x="${sx(i) - width / 2}" y="${middle - size / 2}" width="${width}" height="${size}" rx="${width / 2}" fill="var(--${color})"/>
        <line x1="${sx(i) - width / 2}" x2="${sx(i) + width / 2}" y1="${sy(v.mean)}" y2="${sy(v.mean)}" stroke="var(--card)" stroke-width="2"/>`;
    });
    const points = values.map((v, i) => ({ x: sx(i), label: labels[i], value: v ? `${v.low}–${v.high}${unit}` : 'no data' }));
    return mount(height, body, label, points);
  }

  const STAGES = [['awake', 'Awake', 'orange'], ['rem', 'REM', 'violet'], ['light', 'Light', 'aqua'], ['deep', 'Deep', 'blue']];

  function hypnogram(night, clock) {
    const height = 156, lane = 30, left = 44, span = night.end - night.start;
    const sx = time => left + (time - night.start) / span * (WIDTH - RIGHT - left);
    let body = STAGES.map(([, name], i) => `<text x="0" y="${22 + i * lane}">${name}</text><line x1="${left}" x2="${WIDTH - RIGHT}" y1="${18 + i * lane}" y2="${18 + i * lane}" stroke="var(--grid)"/>`).join('');
    const points = [];
    night.stages.forEach(([start, end, stage], n) => {
      const row = STAGES.findIndex(s => s[0] === stage), y = 18 + row * lane, before = night.stages[n - 1];
      if (before) { const from = 18 + STAGES.findIndex(s => s[0] === before[2]) * lane; body += `<line x1="${sx(start)}" x2="${sx(start)}" y1="${from}" y2="${y}" stroke="var(--axis)"/>`; }
      points.push({ x: sx((start + end) / 2), label: `${clock(start)} to ${clock(end)}`, value: STAGES[row][1] });
    });
    for (const [start, end, stage] of night.stages) {
      const row = STAGES.findIndex(s => s[0] === stage);
      body += `<rect x="${sx(start)}" y="${11 + row * lane}" width="${Math.max(2, sx(end) - sx(start))}" height="14" rx="4" fill="var(--${STAGES[row][2]})"/>`;
    }
    body += `<text x="${left}" y="${height - 6}">${clock(night.start)}</text><text x="${WIDTH - RIGHT}" y="${height - 6}" text-anchor="end">${clock(night.end)}</text>`;
    return mount(height, body, 'Sleep stages through the night', points);
  }

  /** Two rows of dots, one per night or day, with a line at each average. */
  function strip({ a, b, unit }) {
    const height = 118, all = [...a.values, ...b.values], marks = ticks(Math.min(...all), Math.max(...all));
    const from = marks[0], to = marks[marks.length - 1], left = 10, sx = v => left + (v - from) / (to - from) * (WIDTH - 20);
    let body = marks.map(v => `<line x1="${sx(v)}" x2="${sx(v)}" y1="8" y2="${height - 22}" stroke="var(--grid)"/><text x="${sx(v)}" y="${height - 6}" text-anchor="middle">${compact(v)}</text>`).join('');
    const points = [];
    [[a, 'orange', 34], [b, 'blue', 78]].forEach(([group, color, y]) => {
      const average = group.values.reduce((s, v) => s + v, 0) / group.values.length;
      group.values.forEach((v, i) => { body += `<circle cx="${sx(v)}" cy="${y + (i % 3 - 1) * 5}" r="4" fill="var(--${color})" fill-opacity=".55"/>`; });
      body += `<line x1="${sx(average)}" x2="${sx(average)}" y1="${y - 14}" y2="${y + 14}" stroke="var(--ink)" stroke-width="2.5" stroke-linecap="round"/>`;
      points.push({ x: sx(average), label: `${group.label}, average`, value: number(average, 1) + unit });
    });
    return mount(height, body, `${a.label} against ${b.label}`, points);
  }

  function ring(value, color) {
    const r = 56, around = 2 * Math.PI * r, share = Math.max(0, Math.min(100, value ?? 0)) / 100;
    return `<svg viewBox="0 0 128 128" aria-hidden="true"><circle cx="64" cy="64" r="${r}" fill="none" stroke="var(--raised)" stroke-width="11"/>
      ${share ? `<circle cx="64" cy="64" r="${r}" fill="none" stroke="var(--${color})" stroke-width="11" stroke-linecap="round" stroke-dasharray="${share * around} ${around}" transform="rotate(-90 64 64)"/>` : ''}</svg>`;
  }

  return { line, bars, ranges, hypnogram, strip, ring, number, escape, STAGES };
})();
