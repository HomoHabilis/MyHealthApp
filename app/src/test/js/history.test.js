/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
process.env.TZ = 'Europe/Madrid';
const test = require('node:test');
const assert = require('node:assert');
globalThis.Insights = require('../../main/assets/ui/insights.js');
const History = require('../../main/assets/ui/history.js');

test('weeks start on Monday and cross the new year', () => {
  const week = History.period('week', '2027-01-01');
  assert.deepEqual([week.start, week.end, week.dates.length], ['2026-12-28', '2027-01-03', 7]);
  assert.equal(History.period('week', '2027-01-03').start, '2026-12-28');
});

test('months have the right length', () => {
  assert.equal(History.period('month', '2028-02-10').dates.length, 29);
  assert.equal(History.period('month', '2026-12-31').end, '2026-12-31');
});

test('moving never goes past today', () => {
  assert.equal(History.step('month', '2027-01-01', -1, '2027-01-01'), '2026-12-31');
  assert.equal(History.step('month', '2026-12-31', 1, '2027-01-01'), '2027-01-01');
  assert.equal(History.step('week', '2026-12-20', 1, '2027-01-01'), '2026-12-27');
  assert.equal(History.step('day', '2026-12-31', 1, '2027-01-01'), '2027-01-01');
});

test('a drink after midnight counts for the evening before', () => {
  const entries = [{ kind: 'alcohol', time: Date.parse('2027-01-01T00:30:00Z'), grams: 12 }, { kind: 'water', time: Date.parse('2027-01-01T00:30:00Z'), ml: 250 }];
  assert.deepEqual(History.values({ entries }, 'alcohol'), { '2026-12-31': 12 });
  assert.deepEqual(History.values({ entries }, 'water'), { '2027-01-01': 0.25 });
});

test('fitness and sleep values come by date', () => {
  assert.deepEqual(History.values({ days: [{ date: 'a', vo2max: 47.2 }, { date: 'b' }] }, 'vo2max'), { a: 47.2 });
  assert.deepEqual(History.values({ nights: [{ date: 'a', breathing: 14.5 }, { date: 'b' }] }, 'breathing'), { a: 14.5 });
});

test('days without heart rate are left out', () => {
  const hr = { low: 60, high: 90, mean: 75 };
  assert.deepEqual(History.values({ days: [{ date: 'a', hr }, { date: 'b' }] }, 'hr'), { a: hr });
});

test('vigorous minutes count twice', () => {
  assert.deepEqual(History.values({ days: [{ date: 'a', moderate: 10, vigorous: 5 }, { date: 'b' }] }, 'intensity'), { a: 20 });
});

test('water adds up over Garmin and this app', () => {
  const entries = [{ kind: 'water', time: Date.parse('2027-01-01T10:00:00Z'), ml: 250 }];
  assert.deepEqual(History.values({ entries, days: [{ date: '2027-01-01', water: 500 }, { date: '2026-12-31', water: 1000 }, { date: '2026-12-30' }] }, 'water'), { '2027-01-01': 0.75, '2026-12-31': 1 });
});
