/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
process.env.TZ = 'Europe/Madrid';
const test = require('node:test');
const assert = require('node:assert');
const sampleData = require('../../main/assets/ui/sample.js');
const Insights = require('../../main/assets/ui/insights.js');

const empty = { nights: [], days: [], curves: {}, activities: [], entries: [] };
const find = (data, id) => Insights.comparisons(data).find(c => c.id === id);

test('drinks belong to the night they come before', () => {
  assert.equal(Insights.nightOf(Date.parse('2026-12-31T21:00:00Z')), '2027-01-01');
  assert.equal(Insights.nightOf(Date.parse('2027-01-01T01:00:00Z')), '2027-01-01');
  assert.equal(Insights.nightOf(Date.parse('2027-01-01T11:00:00Z')), '2027-01-02');
});

test('waits for enough nights, and works without any data', () => {
  assert.equal(find(empty, 'alcohol-score').status, 'waiting');
  assert.deepEqual(Insights.today(empty), []);
});

test('nights before the first logged drink are left out', () => {
  const nights = ['2027-01-03', '2027-01-02', '2027-01-01'].map(date => ({ date, score: 80, asleep: 450 }));
  const entries = [{ kind: 'alcohol', grams: 10, time: Date.parse('2027-01-01T20:00:00Z') }];
  const result = find({ ...empty, nights, entries }, 'alcohol-score');
  assert.equal(result.a.values.length, 1);
  assert.equal(result.b.values.length, 1);
});

test('a real difference is clear and noise is not', () => {
  assert.ok(Insights.chance([50, 52, 51, 53, 50, 52], [60, 62, 61, 63, 60, 61]) < 0.02);
  assert.ok(Insights.chance([50, 60, 55, 58], [51, 59, 56, 57]) > 0.15);
  // Three nights against three can never be called clear.
  assert.ok(Insights.chance([1, 2, 3], [10, 11, 12]) > 0.02);
});

test('finds the effect that the sample data was made with', () => {
  const result = find(sampleData(Date.parse('2026-12-31T19:00:00Z')), 'alcohol-score');
  assert.equal(result.status, 'clear');
  assert.ok(result.difference < -5);
});
