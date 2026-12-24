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
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import vm from 'node:vm';
import { loadRunPage, mergeRunHistory } from './run-history.mjs';

const source = (await readFile(new URL('./api.js', import.meta.url), 'utf8'))
  .replace(/^import[\s\S]*?;\n/gm, '')
  .replace(/^export \{[^}]*\} from [^;]*;\n/gm, '')
  .replace(/^export /gm, '');
const errorSource = (await readFile(new URL('./errors.js', import.meta.url), 'utf8'))
  .replace(/^export /gm, '');
const scmAuthSource = (await readFile(new URL('./scm-auth.mjs', import.meta.url), 'utf8'))
  .replace(/^export /gm, '');
const prelude = `${errorSource}\n${scmAuthSource}`;

test('group preview and start keep the same manual picks and skips; a stale start exposes the fresh preview', async () => {
  const requests = [];
  const selection = { selectionDigest: 'new', assignments: 8, violations: [] };
  const body = { reviewPersonaIds: ['performance'], excludedReviewPersonaIds: ['security'] };
  const context = vm.createContext({ Headers, fetch: async (url, options) => {
    requests.push([url, JSON.parse(options.body)]);
    return url.endsWith('/preview') ? Response.json({ success: true, response: selection })
      : Response.json({ details: { preview: selection } }, { status: 409 });
  } });
  vm.runInContext(`${prelude}\n${source}`, context);
  assert.deepEqual(await context.previewPersonas('a/b', body), selection);
  const start = { ...body, selectionDigest: 'old' };
  await assert.rejects(context.startGroupAnalysis('a/b', start),
    (error) => error.status === 409 && error.details.details.preview.selectionDigest === 'new');
  assert.deepEqual(requests, [
    ['/api/merge-request-groups/v1/a%2Fb/analyses/preview', body],
    ['/api/merge-request-groups/v1/a%2Fb/analyses', start],
  ]);
});

test('removing a direct subscription targets the selected scope, not an inherited namespace', async () => {
  const requests = [];
  const context = vm.createContext({ Headers, fetch: async (url, options) => {
    requests.push([url, options.method]);
    return Response.json({ personaIds: [], inherited: { security: ['namespace: payments'] } });
  } });
  vm.runInContext(`${prelude}\n${source}`, context);
  const result = await context.changeSubscription('gitlab:42', 'security', false);
  assert.deepEqual(result.inherited.security, ['namespace: payments']);
  await context.changeSubscription(null, 'security', false);
  assert.deepEqual(requests, [
    ['/api/persona-subscriptions/v1/shared/gitlab%3A42/security', 'DELETE'],
    ['/api/persona-subscriptions/v1/mine/security', 'DELETE'],
  ]);
});

test('group preview sends a legacy GitLab authorization error to reconnect only for GitLab', async () => {
  for (const [provider, expectedEvents] of [['GITLAB', 2], ['GITHUB', 0]]) {
    const events = [];
    const context = vm.createContext({
      Headers, Event, CustomEvent,
      fetch: async () => Response.json({ errorCode: 2000 }, { status: 401 }),
      window: { dispatchEvent: (event) => events.push(event.type) },
    });
    vm.runInContext(`${prelude}\n${source}`, context);
    await assert.rejects(context.previewPersonas('group', {}, { provider }), (error) => error.status === 401);
    assert.equal(events.length, expectedEvents);
  }
});

test('group polling opts out of live verification without changing the normal detail URL', async () => {
  const requests = [];
  const context = vm.createContext({ Headers, fetch: async (url) => {
    requests.push(url);
    return Response.json({});
  } });
  vm.runInContext(`${errorSource}\n${source}\nglobalThis.fetchGroupAnalysis = fetchGroupAnalysis;`, context);
  await context.fetchGroupAnalysis('run');
  await context.fetchGroupAnalysis('run', { verifyRevisions: false });
  assert.deepEqual(requests, ['/api/group-analyses/v1/run', '/api/group-analyses/v1/run?verifyRevisions=false']);
});

test('only an expired UI session redirects to sign-in', async () => {
  for (const [errorCode, gitLabAuthorization, expectedRedirects, expectedEvents] of [
    ['SESSION_EXPIRED', false, 1, 0],
    ['PR004', false, 1, 0],
    ['OIM004', false, 1, 0],
    ['OIM011', false, 1, 0],
    [2000, true, 0, 2],
    [2000, false, 0, 0],
    [undefined, false, 0, 0],
  ]) {
    const redirects = [];
    const events = [];
    const context = vm.createContext({
      Headers, URL, Event, CustomEvent,
      fetch: async () => Response.json({ errorCode, message: 'Unauthorized' }, { status: 401 }),
      window: {
        location: {
          pathname: '/review', search: '?projectId=1&iid=2', origin: 'https://arnold.example',
          replace: (url) => redirects.push(url),
        },
        dispatchEvent: (event) => events.push(event.type),
      },
    });
    vm.runInContext(`${prelude}\n${source}\nglobalThis.request = request;`, context);
    await assert.rejects(context.request('/app/v1/bootstrap', { gitLabAuthorization }),
      (error) => error.status === 401 && error.errorCode === errorCode);
    assert.equal(redirects.length, expectedRedirects, String(errorCode));
    assert.equal(events.length, expectedEvents, String(errorCode));
    if (expectedRedirects) {
      assert.equal(new URL(redirects[0], 'https://arnold.example').searchParams.get('successRedirect'),
        'https://arnold.example/review?projectId=1&iid=2');
    }
  }
});


test('merged history follows every cursor and deduplicates overlapping pages', async () => {
  const requests = [];
  const pages = [
    { items: [{ mergeRequest: { id: 'a' } }], nextCursor: 'next-page' },
    { items: [{ mergeRequest: { id: 'a' } }, { mergeRequest: { id: 'b' } }], nextCursor: null },
  ];
  const controller = new AbortController();
  const context = vm.createContext({
    Headers, URLSearchParams,
    mapUserMergeRequestPageResponse: (page) => page,
    fetch: async (url, options) => {
      requests.push(url);
      assert.equal(options.signal, controller.signal);
      return Response.json(pages.shift());
    },
  });
  vm.runInContext(`${prelude}\n${source}\nglobalThis.load = fetchMergedMergeRequests;`, context);
  const items = await context.load({ signal: controller.signal });
  assert.equal(items.map((item) => item.mergeRequest.id).join(','), 'a,b');
  assert.equal(requests.length, 2);
  assert.equal(new URL(requests[1], 'https://arnold.example').searchParams.get('cursor'), 'next-page');
  assert.equal(new URL(requests[0], 'https://arnold.example').searchParams.get('state'), 'merged');
});


test('priority ordering sends MR ids and queue version to the personal endpoint', async () => {
  const reorder = { orderedItemIds: ['gitlab:10:2', 'gitlab:10:1'], version: 4 };
  const context = vm.createContext({
    Headers,
    mapEnrichedQueueResponse: (queue) => queue,
    fetch: async (url, options) => {
      assert.equal(url, '/api/merge-queues/v2/mine/priority');
      assert.equal(options.method, 'PUT');
      assert.deepEqual(JSON.parse(options.body), reorder);
      return Response.json({ priorityOrder: reorder.orderedItemIds, version: 5 });
    },
  });
  vm.runInContext(`${prelude}\n${source}\nglobalThis.reorder = reorderPriorityQueue;`, context);
  const result = await context.reorder(reorder);
  assert.deepEqual(result.priorityOrder, reorder.orderedItemIds);
  assert.equal(result.version, 5);
});

test('provider-scoped review calls carry the provider and only GitLab triggers the GitLab connection gate', async () => {
  const urls = [];
  const events = [];
  const context = vm.createContext({
    Headers, URL, Event, CustomEvent,
    fetch: async (url) => { urls.push(url); return Response.json({ errorCode: 2000 }, { status: 401 }); },
    window: { location: { pathname: '/', search: '', origin: 'https://arnold.example', replace() {} },
      dispatchEvent: (event) => events.push(event.type) },
  });
  vm.runInContext(`${prelude}\n${source}\nglobalThis.request = request;`, context);
  await assert.rejects(context.request('/merge-requests/v1/42/7/diff', { provider: 'GITHUB', gitLabAuthorization: true }));
  await assert.rejects(context.request('/discussions/v1?project_id=42&mr_iid=7', { provider: 'GITHUB' }));
  await assert.rejects(context.request('/merge-requests/v1/42/7?provider=GITHUB', { provider: 'GITHUB' }));
  await assert.rejects(context.request('/merge-requests/v1/1/2/diff', { provider: 'GITLAB', gitLabAuthorization: true }));
  assert.deepEqual(urls, [
    '/api/merge-requests/v1/42/7/diff?provider=GITHUB',
    '/api/discussions/v1?project_id=42&mr_iid=7&provider=GITHUB',
    '/api/merge-requests/v1/42/7?provider=GITHUB',
    '/api/merge-requests/v1/1/2/diff?provider=GITLAB',
  ]);
  assert.deepEqual(events, ['arnold:scm-reconnect-required', 'arnold:gitlab-auth-required']);
});

test('any 401 carrying the reconnect signal opens the reconnect flow for that provider', async () => {
  for (const [body, flagged, expected, redirects] of [
    [{ errorCode: 2000, details: { reason: 'SCM_RECONNECT_REQUIRED', provider: 'GITHUB', reconnect: true } }, false, [['arnold:scm-reconnect-required', 'GITHUB']], 0],
    [{ errorCode: 2000, details: { reason: 'SCM_RECONNECT_REQUIRED', provider: 'GITLAB', reconnect: true } }, false, [['arnold:scm-reconnect-required', 'GITLAB'], ['arnold:gitlab-auth-required', undefined]], 0],
    [{ errorCode: 2000, details: { provider: 'GITHUB', reconnect: false } }, false, [], 0],
    [{ errorCode: 'SESSION_EXPIRED', details: { provider: 'GITHUB', reconnect: true } }, false, [], 1],
  ]) {
    const events = [];
    const replaced = [];
    const context = vm.createContext({
      Headers, URL, Event, CustomEvent,
      fetch: async () => Response.json(body, { status: 401 }),
      window: {
        location: { pathname: '/queue', search: '', origin: 'https://arnold.example', replace: (url) => replaced.push(url) },
        dispatchEvent: (event) => events.push([event.type, event.detail?.provider]),
      },
    });
    vm.runInContext(`${prelude}\n${source}\nglobalThis.request = request;`, context);
    await assert.rejects(context.request('/merge-requests/v1/1/2/diff', { provider: 'GITHUB', gitLabAuthorization: flagged }),
      (error) => error.status === 401 && error.errorCode === body.errorCode);
    assert.deepEqual(events, expected, JSON.stringify(body));
    assert.equal(replaced.length, redirects, JSON.stringify(body));
  }
});

test('earlier runs page through the full history for the selected target', async () => {
  for (const [scope, targetId, path, filter] of [
    ['single', 'gitlab:42:7', '/api/analyses/v1', 'mergeRequestId'],
    ['group', 'group-1', '/api/group-analyses/v1', 'groupId'],
  ]) {
    const controller = new AbortController();
    const runs = Array.from({ length: 52 }, (_, index) => ({ runId: `run-${index}`, createdAt: 52 - index }));
    const cursors = [];
    const context = vm.createContext({
      Headers, URLSearchParams,
      mapAnalysisListResponse: (runs) => runs,
      fetch: async (url, options) => {
        const request = new URL(url, 'https://arnold.example');
        assert.equal(request.pathname, path);
        assert.equal(request.searchParams.get(filter), targetId);
        const before = request.searchParams.get('before');
        cursors.push(before);
        assert.equal(request.searchParams.get('limit'), '50');
        assert.equal(options.signal, controller.signal);
        return Response.json(runs.filter((run) => before === null || run.createdAt < Number(before)).slice(0, 50));
      },
    });
    vm.runInContext(`${errorSource}\n${source}\nglobalThis.load = fetchTargetAnalysisRuns;`, context);
    const fetchPage = (options) => context.load(scope, targetId, options);
    const first = await loadRunPage(fetchPage, null, { signal: controller.signal });
    const last = await loadRunPage(fetchPage, first.before, { signal: controller.signal });
    assert.deepEqual(cursors, [null, '3']);
    assert.deepEqual(mergeRunHistory(first.runs, last.runs), runs);
    assert.equal(last.before, false);
  }
});

test('history deep links use a direct lookup instead of paging through global history', async () => {
  const requests = [];
  const run = { runId: 'old' };
  const context = vm.createContext({
    Headers, URLSearchParams,
    mapAnalysisResponse: (value) => value,
    mapAnalysisListResponse: (runs) => runs,
    fetch: async (url) => {
      requests.push(url);
      if (url === '/api/analyses/v1/old') return Response.json({}, { status: 404 });
      return Response.json(url.startsWith('/api/group-analyses/') ? run : [run]);
    },
  });
  vm.runInContext(`${prelude}\n${source}\nglobalThis.load = fetchHistoryRun;`, context);
  assert.deepEqual(await context.load({ runId: 'old' }), run);
  assert.deepEqual(requests.splice(0), ['/api/analyses/v1/old', '/api/group-analyses/v1/old']);
  assert.deepEqual(await context.load({ changeRequestId: 'gitlab:42:7' }), run);
  assert.deepEqual(requests, ['/api/analyses/v1?mergeRequestId=gitlab%3A42%3A7&limit=1']);
});

test('model policy writes preserve the default model and use the loaded revision', async () => {
  const policy = {
    copilot: { disabled: false, enabledModels: ['opus', 'sol'], defaultModelId: 'sol' },
    opencode: { disabled: false, enabledModels: [], defaultModelId: null },
  };
  const context = vm.createContext({
    Headers,
    fetch: async (url, options) => {
      assert.equal(url, '/api/admin/v1/execution-models');
      assert.equal(options.method, 'PUT');
      assert.deepEqual(JSON.parse(options.body), { ...policy, revision: 'loaded' });
      return Response.json({ success: true, response: { policy, revision: 'saved' } });
    },
  });
  vm.runInContext(`${errorSource}\n${source}\nglobalThis.save = saveExecutionModelPolicy;`, context);
  assert.deepEqual(await context.save(policy, 'loaded'), { policy, revision: 'saved' });
});
