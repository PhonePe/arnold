import assert from 'node:assert/strict';
import test from 'node:test';
import { metricDateRange, metricTimestampRange } from './metrics-date-range.mjs';

test('90 days includes the current IST date, starting and ending at IST midnight', () => {
  const dates = metricDateRange('90', Date.parse('2026-11-25T18:30:00Z'));
  assert.deepEqual(dates, { from: '2026-08-29', to: '2026-11-26' });
  assert.deepEqual(metricTimestampRange(dates), {
    from: Date.parse('2026-08-29T00:00:00+05:30'),
    to: Date.parse('2026-11-27T00:00:00+05:30'),
  });
});
