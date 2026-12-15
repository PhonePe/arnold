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

export async function loadRunPage(fetchPage, before, { pageSize = 50, signal } = {}) {
  const runs = await fetchPage({ before: before ?? undefined, limit: pageSize, signal });
  return { runs, before: runs.length < pageSize ? false : Math.min(...runs.map((run) => run.createdAt)) };
}

// Each source is paginated with its own cursor; a shared cursor would skip runs of the sparser source.
// A cursor of `false` marks an exhausted source.
export async function loadRunPages(sources, cursors, { pageSize = 50, signal, onPage }) {
  await Promise.all(sources.map(async (fetchPage, index) => {
    const before = cursors[index];
    if (before === false) return;
    let page;
    try {
      page = await loadRunPage(fetchPage, before, { pageSize, signal });
    } catch (error) {
      page = { error, before };
    }
    if (!signal?.aborted) onPage(index, page);
  }));
}

export function mergeRunHistory(current, incoming, { preferCurrentOnTie = false } = {}) {
  const runs = new Map((current || []).map((run) => [run.runId, run]));
  let changed = !current;
  for (const run of incoming) {
    const previous = runs.get(run.runId);
    if (!previous || run.updatedAt > previous.updatedAt || (!preferCurrentOnTie && run.updatedAt === previous.updatedAt && run !== previous)) {
      runs.set(run.runId, run);
      changed = true;
    } else if (preferCurrentOnTie && run.updatedAt === previous.updatedAt && run.groupId && run.stale !== previous.stale) {
      runs.set(run.runId, { ...previous, stale: run.stale });
      changed = true;
    }
  }
  return changed ? [...runs.values()].sort((a, b) => b.createdAt - a.createdAt) : current;
}

export function recentPageGap(previous, before) {
  if (!previous || typeof before !== 'number') return null;
  const through = previous[0]?.createdAt ?? null;
  return through === null || before > through ? { before, through } : null;
}

export function sameRecentPage(previous, incoming) {
  return previous?.length === incoming.length && incoming.every((run, i) =>
    run.runId === previous[i].runId && run.updatedAt === previous[i].updatedAt && run.stale === previous[i].stale);
}

export function historyPageCursor(page) {
  return page.gaps?.[0]?.before ?? page.before;
}

export function historyPageCursors(pages, { retry = false, autoLimit = Infinity } = {}) {
  return pages.map((page) => !page.loading && Boolean(page.error) === retry && page.autoPages < autoLimit
    ? historyPageCursor(page) : false);
}

export function advanceHistoryPage(page, { before, error, runs }) {
  if (error) return { ...page, error, loading: false };
  const [gap, ...remaining] = page.gaps || [];
  if (gap && page.loadingGap) {
    const pending = before !== false && !(gap.through !== null && runs.some((run) => run.createdAt <= gap.through));
    return { ...page, gaps: pending ? [{ ...gap, before }, ...remaining] : remaining, error: null, loading: false };
  }
  return { ...page, before, error: null, loading: false };
}

export function detailRetryDelay(status, delay, maxDelay) {
  if (status >= 400 && status < 500 && status !== 408 && status !== 429) return null;
  return Math.min(delay * 2, maxDelay);
}
