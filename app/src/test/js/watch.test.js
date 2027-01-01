/* MyHealthApp. Licensed under the GNU Affero General Public License v3 or later, see LICENSE. */
'use strict';
process.env.TZ = 'Europe/Madrid';
const test = require('node:test');
const assert = require('node:assert');
globalThis.Insights = require('../../main/assets/ui/insights.js');
const sampleData = require('../../main/assets/ui/sample.js');
const WatchTips = require('../../main/assets/ui/watch.js');

test('sends clear patterns first, in a form the watch can draw', () => {
  const tips = WatchTips.from(sampleData(Date.parse('2026-12-31T19:00:00Z'))), compared = tips.filter(t => !t.text);
  assert.ok(tips.length > 0 && tips.length <= 6);
  assert.equal(compared[0].sure, 2);
  for (const tip of compared) {
    assert.ok(Number.isInteger(tip.x) && Number.isInteger(tip.y));
    assert.deepEqual(compared.map(t => t.sure), compared.map(t => t.sure).sort().reverse());
  }
});

test('works without any data', () => {
  assert.deepEqual(WatchTips.from({ nights: [], days: [], curves: {}, activities: [], entries: [] }), []);
});
