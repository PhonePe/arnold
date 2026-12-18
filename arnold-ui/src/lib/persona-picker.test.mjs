import assert from 'node:assert/strict';
import test from 'node:test';
import { previewForTarget, subscribedPassCounts } from './persona-picker.mjs';

test('configure can render before its first preview and never shows another target’s preview', () => {
  const selection = { passes: [], violations: [] };
  const previous = { targetId: 'mr1', selection };
  assert.equal(previewForTarget(undefined, null, 'mr1'), null);
  assert.equal(previewForTarget(undefined, previous, 'mr2'), null);
  assert.equal(previewForTarget(undefined, previous, 'mr1'), selection);
});

test('identifies subscriptions by pass, not by manual picks or number of matching sources', () => {
  const pick = { id: 'api', sources: ['manual'] };
  const shared = { id: 'security', sources: ['personal', 'namespace: team'], excluded: true };
  const counts = subscribedPassCounts({ passes: [
    { reviewers: [shared, pick, { id: 'member-only', sources: ['manual', 'project: repo'] }] },
    { reviewers: [shared, pick, { id: 'member-only', sources: ['manual'] }] },
  ] });
  assert.deepEqual([...counts], [['security', 2], ['member-only', 1]]);
});
