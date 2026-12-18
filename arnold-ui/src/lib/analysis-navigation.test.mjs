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
import { analysisEntry, analysisHref, analysisTargetBlocker, defaultHistoryInvoker, groupStartHistoryHref, historyRunHref, reuseAnalysisHref, reviewHref, reviewHrefFromChangeRequestId, runPersonaIds } from './analysis-navigation.mjs';

test('builds canonical review links', () => {
  assert.equal(reviewHref({ projectId: '42', iid: 7 }), '/review/GITLAB/42/7');
  assert.equal(reviewHref({ provider: 'gitlab', projectId: '42', iid: 7, runId: 'run-1' }), '/review/GITLAB/42/7/runs/run-1');
  assert.equal(reviewHrefFromChangeRequestId('gitlab:42:7'), '/review/GITLAB/42/7');
  assert.equal(reviewHrefFromChangeRequestId('gitlab:42:7', 'run-1'), '/review/GITLAB/42/7/runs/run-1');
});

test('builds prefilled analysis links', () => {
  assert.equal(analysisHref('gitlab:12:34'), '/analyze?mergeRequestId=gitlab%3A12%3A34');
  assert.equal(
    analysisHref('gitlab:12:34', ['security', 'reliability']),
    '/analyze?mergeRequestId=gitlab%3A12%3A34&personas=security%2Creliability',
  );
});

test('selects the action for each review state', () => {
  assert.deepEqual(analysisEntry('CREATED', 'gitlab:12:34'), {
    href: '/analyze?mergeRequestId=gitlab%3A12%3A34',
    label: 'Run analysis',
  });

  assert.deepEqual(analysisEntry('ANALYSING', 'gitlab:12:34'), {
    href: '/history?changeRequestId=gitlab%3A12%3A34',
    label: 'View analysis',
  });
  assert.equal(analysisEntry('ANALYSED', 'gitlab:12:34').label, 'Run again');
  assert.equal(analysisEntry('MERGED', 'gitlab:12:34'), null);
});

test('one terminal member blocks the whole group and identifies each unavailable change', () => {
  const member = (changeNumber, state) => ({ mergeRequest: { repositoryPath: 'team/api', changeNumber, state } });
  const open = member(1, 'opened');
  assert.equal(analysisTargetBlocker([open]), '');
  assert.match(analysisTargetBlocker([open, member(2, 'merged'), member(3, 'closed')]), /team\/api!2 \(merged\), team\/api!3 \(closed\)/);
});

test('retry link preserves the harness and selected model', () => {
  const href = analysisHref('gitlab:12:34', ['security'], { harness: 'copilot', model: 'available-model' });
  const params = new URL(href, 'https://arnold.example').searchParams;
  assert.equal(params.get('harness'), 'copilot');
  assert.equal(params.get('model'), 'available-model');
});

test('new analysis redirects default to the signed-in user without changing ordinary deep links', () => {
  assert.equal(historyRunHref('new/run', true), '/history?runId=new%2Frun&invoker=me');
  assert.equal(historyRunHref('shared-run'), '/history?runId=shared-run');
  assert.equal(defaultHistoryInvoker({ mineOnly: true, openedViaLink: true, userId: 'user-42' }), 'user-42');
  assert.equal(defaultHistoryInvoker({ mineOnly: true, openedViaLink: true }), null);
  assert.equal(defaultHistoryInvoker({ openedViaLink: true, userId: 'user-42' }), 'all');
  assert.equal(defaultHistoryInvoker({ openedViaLink: false, userId: 'user-42' }), 'user-42');
});

test('extracts reusable persona ids without the improve baseline', () => {
  assert.deepEqual(runPersonaIds({ personaIds: ['improve'] }), []);
  assert.deepEqual(runPersonaIds({ personaIds: ['improve', 'security', 'a', 'b', 'c'] }), ['security', 'a', 'b', 'c']);
  assert.deepEqual(runPersonaIds({ reviewPersonas: [{ id: 'reliability', name: 'R', version: 1 }] }), ['reliability']);
});

test('group start keeps a reused run visible to a second user', () => {
  const run = { runId: 'shared-run', invokedBy: 'alice' };
  assert.equal(groupStartHistoryHref(run, 'alice'), '/history?runId=shared-run&invoker=me');
  assert.equal(groupStartHistoryHref(run, 'bob'), '/history?runId=shared-run');
});

test('reuse restores only manual intent and skips, including an explicit empty manual selection', () => {
  const run = { reviewPersonas: [{ id: 'automatic' }], personaSelection: {
    manualReviewPersonaIds: [], excludedReviewPersonaIds: ['skipped'],
  } };
  for (const [field, param] of [['groupId', 'groupId'], ['changeRequestId', 'mergeRequestId']]) {
    const url = new URL(reuseAnalysisHref({ ...run, [field]: 'target' }), 'https://arnold.example');
    assert.equal(url.searchParams.get(param), 'target');
    assert.equal(url.searchParams.get('personas'), '');
    assert.equal(url.searchParams.get('excluded'), 'skipped');
  }
});
