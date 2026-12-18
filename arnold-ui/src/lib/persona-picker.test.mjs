import assert from 'node:assert/strict';
import test from 'node:test';
import { subscribedPassCounts } from './persona-picker.mjs';

test('identifies subscriptions by pass, not by manual picks or number of matching sources', () => {
  const pick = { id: 'api', sources: ['manual'] };
  const shared = { id: 'security', sources: ['personal', 'namespace: team'], excluded: true };
  const counts = subscribedPassCounts({ passes: [
    { reviewers: [shared, pick, { id: 'member-only', sources: ['manual', 'project: repo'] }] },
    { reviewers: [shared, pick, { id: 'member-only', sources: ['manual'] }] },
  ] });
  assert.deepEqual([...counts], [['security', 2], ['member-only', 1]]);
});
