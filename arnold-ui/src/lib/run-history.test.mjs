import assert from 'node:assert/strict';
import test from 'node:test';
import { loadRunPages } from './run-history.mjs';

function source(createdAts) {
  return async ({ before, limit }) => createdAts
    .filter((createdAt) => before === undefined || createdAt < before)
    .sort((a, b) => b - a)
    .slice(0, limit)
    .map((createdAt) => ({ createdAt }));
}

test('keeps paging a dense source when the other source is sparse', async () => {
  const singles = source([10, 9, 8, 7, 6]);
  const groups = source([5]);
  const { runs, hasMore } = await loadRunPages([singles, groups], undefined, { pageSize: 2, maxPages: 10 });
  assert.deepEqual(runs.map((run) => run.createdAt), [10, 9, 8, 7, 6, 5]);
  assert.equal(hasMore, false);
});

test('does not skip runs of one source that fall between the other source\'s pages', async () => {
  const singles = source([100, 99, 98, 97]);
  const groups = source([50, 1]);
  const first = await loadRunPages([singles, groups], undefined, { pageSize: 2 });
  assert.deepEqual(first.runs.map((run) => run.createdAt), [100, 99, 50, 1]);
  assert.equal(first.hasMore, true);
  const next = await loadRunPages([singles, groups], first.cursors, { pageSize: 2 });
  assert.deepEqual(next.runs.map((run) => run.createdAt), [98, 97]);
});
