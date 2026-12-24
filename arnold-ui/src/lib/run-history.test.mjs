/*
 * Copyright (c) 2026 Original Author(s), PhonePe Limited
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

import assert from 'node:assert/strict';
import test from 'node:test';
import { advanceHistoryPage, detailRetryDelay, historyPageCursors, loadRunPages, mergeRunHistory, recentPageGap, sameRecentPage } from './run-history.mjs';

function source(createdAts) {
  return async ({ before, limit }) => createdAts
    .filter((createdAt) => before === undefined || createdAt < before)
    .sort((a, b) => b - a)
    .slice(0, limit)
    .map((createdAt) => ({ createdAt }));
}

test('first load requests one page per source, then only pages sources with more runs', async () => {
  const singles = source([10, 9, 8, 7, 6]);
  const groups = source([5]);
  const calls = [];
  const sources = [singles, groups].map((fetchPage, index) => (options) => {
    calls.push([index, options.before]);
    return fetchPage(options);
  });
  const pages = [];
  const onPage = (index, page) => { pages[index] = page; };
  await loadRunPages(sources, [null, null], { pageSize: 2, onPage });
  assert.deepEqual(calls, [[0, undefined], [1, undefined]]);
  assert.deepEqual(pages.flatMap((page) => page.runs.map((run) => run.createdAt)), [10, 9, 5]);
  await loadRunPages(sources, pages.map((page) => page.before), { pageSize: 2, onPage });
  assert.deepEqual(calls.slice(2), [[0, 9]]);
  assert.deepEqual(pages[0].runs.map((run) => run.createdAt), [8, 7]);
});

test('publishes the fast source while the other is pending and preserves the failed cursor for retry', async () => {
  const error = new Error('Backend timeout');
  const slow = Promise.withResolvers();
  const fast = Promise.withResolvers();
  const pages = [];
  const onPage = (index, page) => {
    pages.push({ index, ...page });
    if (index === 0) fast.resolve(page);
  };
  const load = loadRunPages([source([100, 99]), () => slow.promise], [null, 50], { pageSize: 2, onPage });
  assert.deepEqual(await fast.promise, { runs: [{ createdAt: 100 }, { createdAt: 99 }], before: 99 });
  assert.equal(pages.length, 1);
  slow.reject(error);
  await load;
  assert.deepEqual(pages[1], { index: 1, error, before: 50 });
  await loadRunPages([() => assert.fail('must not refetch the successful source'), source([50, 49])],
    [false, pages[1].before], { pageSize: 2, onPage });
  assert.deepEqual(pages[2], { index: 1, runs: [{ createdAt: 49 }], before: false });
});

test('keeps older linked runs and newer status updates when list pages overlap', () => {
  const older = { runId: 'old', createdAt: 1, updatedAt: 4, runStatus: 'completed' };
  const recent = { runId: 'recent', createdAt: 3, updatedAt: 3 };
  const outdated = { ...older, updatedAt: 2, runStatus: 'running' };
  assert.deepEqual(mergeRunHistory([older], [recent, outdated]), [recent, older]);
  assert.deepEqual(mergeRunHistory([recent, outdated], [older]), [recent, older]);
});

test('equal-timestamp group refreshes update list staleness without discarding other detail', () => {
  const current = [{ runId: 'group', groupId: 'g', createdAt: 1, updatedAt: 2, stale: false, detail: 'saved' }];
  const list = [{ ...current[0], stale: true, detail: null }];
  const options = { preferCurrentOnTie: true };
  assert.equal(sameRecentPage(current, list), false);
  const merged = mergeRunHistory(current, list, options);
  assert.deepEqual(merged, [{ ...current[0], stale: true }]);
  assert.equal(sameRecentPage(merged, list), true);
  assert.equal(mergeRunHistory(merged, list, options), merged);
  const updated = { ...list[0], updatedAt: 3 };
  assert.deepEqual(mergeRunHistory(current, [updated], options), [updated]);
});

test('fills a non-overlapping refresh gap before resuming the saved older cursor', async () => {
  const fetchPage = source([10, 9, 8, 7, 6, 5, 4, 3, 2, 1]);
  const gap = recentPageGap([{ createdAt: 5 }, { createdAt: 4 }], 9);
  let page = { before: 3, gaps: [gap], autoPages: 0 };
  const load = async () => {
    let runs;
    const [before] = historyPageCursors([page]);
    page = { ...page, loadingGap: Boolean(page.gaps.length) };
    await loadRunPages([fetchPage], [before], { pageSize: 2, onPage: (_, result) => {
      page = advanceHistoryPage(page, result);
      runs = result.runs.map((run) => run.createdAt);
    } });
    return runs;
  };
  assert.deepEqual(await load(), [8, 7]);
  assert.deepEqual(await load(), [6, 5]);
  assert.deepEqual(await load(), [2, 1]);
  assert.equal(recentPageGap([{ createdAt: 5 }], 4), null);
  assert.deepEqual(recentPageGap([], 9), { before: 9, through: null });
  assert.equal(recentPageGap(undefined, 9), null);
});

test('automatic paging can advance a ready source while another first page is pending', () => {
  const pages = [{ before: 51, autoPages: 0 }, { before: null, autoPages: 0, loading: true }];
  assert.deepEqual(historyPageCursors(pages, { autoLimit: 3 }), [51, false]);
  pages[0].autoPages = 3;
  assert.deepEqual(historyPageCursors(pages, { autoLimit: 3 }), [false, false]);
  assert.deepEqual(historyPageCursors(pages), [51, false]);
});

test('detail polling stops for permanent client errors and backs off for transient errors', () => {
  assert.equal(detailRetryDelay(403, 4000, 60_000), null);
  assert.equal(detailRetryDelay(404, 4000, 60_000), null);
  assert.equal(detailRetryDelay(429, 4000, 60_000), 8000);
  assert.equal(detailRetryDelay(503, 8000, 60_000), 16_000);
  assert.equal(detailRetryDelay(undefined, 32_000, 60_000), 60_000);
});
