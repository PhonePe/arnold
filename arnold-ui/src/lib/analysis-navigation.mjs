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

import { changeReference } from './setup-guide.mjs';

export function analysisTargetBlocker(members = []) {
  const unavailable = members.flatMap(({ mergeRequest, reviewState }) => {
    const state = [mergeRequest.state, reviewState].map(value => value?.toLowerCase())
      .find(value => value === 'merged' || value === 'closed');
    return state ? [`${mergeRequest.repositoryPath}${changeReference(mergeRequest)} (${state})`] : [];
  });
  return unavailable.length ? `Analysis requires open changes. Choose another target: ${unavailable.join(', ')}.` : '';
}

export function reviewHref({ provider = 'GITLAB', projectId, iid, runId } = {}) {
  const base = `/review/${encodeURIComponent(provider).toUpperCase()}/${encodeURIComponent(projectId)}/${encodeURIComponent(iid)}`;
  return runId ? `${base}/runs/${encodeURIComponent(runId)}` : base;
}

export function reviewHrefFromChangeRequestId(changeRequestId, runId) {
  const [provider, repositoryId, number] = String(changeRequestId).split(':');
  return reviewHref({ provider, projectId: repositoryId, iid: number, runId });
}

export function analysisHref(changeRequestId, personaIds = [], execution = null) {
  const params = new URLSearchParams({ mergeRequestId: changeRequestId });
  const personas = personaIds.filter(Boolean);
  if (personas.length) params.set('personas', personas.join(','));
  if (execution?.harness) params.set('harness', execution.harness);
  if (execution?.model) params.set('model', execution.model);
  return `/analyze?${params}`;
}

export function historyRunHref(runId, mineOnly = false) {
  const params = new URLSearchParams({ runId });
  if (mineOnly) params.set('invoker', 'me');
  return `/history?${params}`;
}

export function groupStartHistoryHref(run, userId) {
  return historyRunHref(run.runId, Boolean(userId && run.invokedBy === userId));
}

export function defaultHistoryInvoker({ mineOnly, openedViaLink, userId }) {
  if (mineOnly) return userId ?? null;
  return openedViaLink ? 'all' : userId ?? 'all';
}

export function analysisEntry(reviewState, changeRequestId) {
  const state = String(reviewState || '').toUpperCase();
  if (['CLOSED', 'MERGED'].includes(state)) return null;
  if (state === 'ANALYSING') {
    return {
      href: `/history?${new URLSearchParams({ changeRequestId })}`,
      label: 'View analysis',
    };
  }
  return {
    href: analysisHref(changeRequestId),
    label: ['ANALYSED', 'REVIEW_READY'].includes(state) ? 'Run again' : 'Run analysis',
  };
}

export function runPersonaIds(run) {
  if (run.personaSelection) return run.personaSelection.manualReviewPersonaIds;
  const ids = run.reviewPersonas?.length ? run.reviewPersonas.map((persona) => persona.id) : run.personaIds || [];
  return ids.filter((id) => id !== 'improve');
}

export function reuseAnalysisHref(run) {
  const params = new URLSearchParams(run.groupId ? { groupId: run.groupId } : { mergeRequestId: run.changeRequestId });
  params.set('personas', runPersonaIds(run).join(','));
  params.set('excluded', (run.personaSelection?.excludedReviewPersonaIds || []).join(','));
  if (run.execution?.harness) params.set('harness', run.execution.harness);
  if (run.execution?.model) params.set('model', run.execution.model);
  return `/analyze?${params}`;
}
