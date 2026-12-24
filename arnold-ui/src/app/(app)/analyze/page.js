'use client';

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

import React, { Suspense, useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { useRouter, useSearchParams } from 'next/navigation';
import { ArrowLeft, ArrowRight, Cpu, FileText, GitPullRequest, Layers3, LockKeyhole, RotateCcw, Search, Users, X } from 'lucide-react';
import { ExecutionPicker } from '@/components/composite/ExecutionPicker';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { GroupComposer } from '@/components/composite/GroupComposer';
import { PersonaPasses } from '@/components/composite/PersonaPasses';
import { ErrorState } from '@/components/ui/ErrorState';
import { Input } from '@/components/ui/Input';
import { Label } from '@/components/ui/Label';
import { LoadingState } from '@/components/ui/LoadingState';
import { Markdown } from '@/components/ui/Markdown';
import { Overline } from '@/components/ui/Overline';
import { ProgressBar } from '@/components/ui/ProgressBar';
import { UnavailableState } from '@/components/ui/UnavailableState';
import { addMergeRequestReviewer, fetchAnalysis, fetchAnalysisExecutionOptions, fetchMergeRequest, fetchMergeRequestGroup, fetchMergeRequestGroups, fetchPersonas, fetchTargetAnalysisRuns, previewPersonas, removeMergeRequestReviewer, resolveMergeRequest, searchMergeRequestReviewers, startAnalysis, startGroupAnalysis } from '@/lib/api';
import { parseChangeRequestId } from '@/lib/contracts';
import { matchChangeRequestUrl, providerForUrl, providerLabel } from '@/lib/change-request-url.mjs';
import { executionBlocker, pickDefaultExecution } from '@/lib/execution-options.mjs';
import { analysisTargetBlocker, groupStartHistoryHref, historyRunHref, runPersonaIds } from '@/lib/analysis-navigation.mjs';
import { previewForTarget, subscribedPassCounts } from '@/lib/persona-picker.mjs';
import { useUser } from '@/components/layout/AppLayout';
import { loadRunPage, mergeRunHistory } from '@/lib/run-history.mjs';
import { changeReference } from '@/lib/setup-guide.mjs';

const IMPROVE_PERSONA = 'improve';
const AUTO_RESOLVE_DELAY_MS = 400;
const delayForAttempt = (attempt) => attempt <= 5 ? 2000 : attempt <= 20 ? 5000 : 10000;

function Step({ number, icon: Icon, title, description, children }) {
  return (
    <section className="min-w-0 border border-border bg-surface p-5 sm:p-6">
      <div className="mb-5 flex gap-4">
        <span className="grid h-8 w-8 shrink-0 place-items-center bg-fg font-mono text-xs font-bold text-surface">{number}</span>
        <div className="min-w-0">
          <h2 className="flex items-center gap-2 font-display text-lg font-bold text-fg">
            <Icon className="h-4 w-4 text-accent" aria-hidden="true" />
            {title}
          </h2>
          <p className="mt-1 text-[13px] leading-5 text-muted">{description}</p>
        </div>
      </div>
      {children}
    </section>
  );
}

function EarlierRuns({ scope, targetId, onOpen, onReuse, onStartFresh }) {
  const [history, setHistory] = useState({ runs: [], before: null, loading: true });
  const request = useRef(null);
  const loadPage = useCallback(async (before, signal) => {
    try {
      const page = await loadRunPage((options) => fetchTargetAnalysisRuns(scope, targetId, options), before, { signal });
      if (!signal.aborted) setHistory((current) => ({ ...page, runs: mergeRunHistory(current.runs, page.runs), loading: false }));
    } catch (error) {
      if (!signal.aborted) setHistory((current) => ({ ...current, error, loading: false }));
    }
  }, [scope, targetId, setHistory]);

  useEffect(() => {
    const controller = new AbortController();
    request.current = controller;
    loadPage(null, controller.signal);
    return () => controller.abort();
  }, [loadPage]);

  function loadOlder() {
    if (history.loading || history.before === false) return;
    setHistory({ ...history, loading: true, error: null });
    loadPage(history.before, request.current.signal);
  }

  return <>
    {history.error ? <ErrorState className="mt-4" title="Could not load earlier runs" error={history.error} onRetry={loadOlder} /> : null}
    {history.runs.length ? (
      <div className="mt-5 border border-border bg-surface-2 p-4">
        <Label className="block">{scope === 'group' ? 'Earlier runs for this group' : 'Earlier runs for this merge request'}</Label>
        <p className="mt-1 text-xs text-muted">{onReuse ? 'Open an existing run, reuse its settings, or start fresh.' : 'Open an existing run to view its results.'}</p>
        <div className="mt-3 max-h-96 divide-y divide-border overflow-y-auto border-y border-border">
          {history.runs.map((run) => (
            <div key={run.runId} className="flex flex-wrap items-center justify-between gap-3 py-2.5">
              <span className="min-w-0"><span className="block truncate text-sm font-semibold capitalize text-fg">{run.runStatus}</span><span className="block truncate font-mono text-[10px] text-muted">{new Date(run.createdAt).toLocaleString()} · {run.runId}</span></span>
              <span className="flex items-center gap-2">
                <Button size="sm" variant="secondary" onClick={() => onOpen(run.runId)}>Open</Button>
                {onReuse && <Button size="sm" variant="secondary" onClick={() => onReuse(run)}><RotateCcw className="h-4 w-4" aria-hidden="true" />Reuse settings</Button>}
              </span>
            </div>
          ))}
        </div>
        <div className="mt-3 flex flex-wrap gap-2">
          {onStartFresh && <Button size="sm" variant="ghost" onClick={onStartFresh}>Start fresh</Button>}
          {history.before !== false && !history.error ? (
            <Button size="sm" variant="secondary" disabled={history.loading} onClick={loadOlder}>
              {history.loading ? 'Loading…' : 'Load older runs'}
            </Button>
          ) : null}
        </div>
      </div>
    ) : null}
  </>;
}

function AnalyzeContent() {
  const router = useRouter();
  const currentUser = useUser();
  const searchParams = useSearchParams();
  const initialRunId = searchParams.get('runId');
  const initialMergeRequestId = searchParams.get('mergeRequestId');
  const initialGroupId = searchParams.get('groupId');
  const [step, setStep] = useState(1);
  const [reusedRunId, setReusedRunId] = useState(null);
  const [scope, setScope] = useState(initialGroupId ? 'group' : 'single');
  const [groups, setGroups] = useState(null);
  const [groupId, setGroupId] = useState(initialGroupId || '');
  const [groupError, setGroupError] = useState(null);
  const [composerOpen, setComposerOpen] = useState(false);
  const group = groups?.find((item) => item.id === groupId);
  const [url, setUrl] = useState(() => searchParams.get('url') || '');
  const [mergeRequest, setMergeRequest] = useState(null);
  const selectedTarget = scope === 'group' ? group : mergeRequest;
  // The backend analyses a group on one forge at a time.
  const unsupportedGroup = scope === 'group' && new Set(group?.members.map((member) => member.mergeRequest.provider)).size > 1;
  const targetId = selectedTarget?.id;
  const targetProvider = scope === 'group' ? group?.members[0]?.mergeRequest.provider : mergeRequest?.provider;
  const targetIssue = analysisTargetBlocker(scope === 'group' ? group?.members : mergeRequest ? [{ mergeRequest }] : []);
  const targetReady = Boolean(selectedTarget && !targetIssue);
  const [runId, setRunId] = useState(initialRunId);
  const [analysis, setAnalysis] = useState(null);
  const [status, setStatus] = useState(initialRunId ? 'polling' : initialMergeRequestId ? 'resolving' : 'idle');
  const [error, setError] = useState(null);
  const [pollToken, setPollToken] = useState(0);
  const [reviewerInput, setReviewerInput] = useState('');
  const [reviewerMutation, setReviewerMutation] = useState(null);
  const [reviewerError, setReviewerError] = useState(null);
  const [reviewerCandidates, setReviewerCandidates] = useState([]);
  const [reviewerSearching, setReviewerSearching] = useState(false);
  const [rfcInput, setRfcInput] = useState('');
  const [jiraInput, setJiraInput] = useState('');
  const [contextLinks, setContextLinks] = useState([]);
  const [contextError, setContextError] = useState(null);
  const [reviewContext, setReviewContext] = useState('');
  const [execution, setExecution] = useState(() => ({ harness: searchParams.get('harness') || '', model: searchParams.get('model') || '' }));
  const { harness, model } = execution;
  const [executionOptions, setExecutionOptions] = useState(null);
  const [executionError, setExecutionError] = useState(null);
  const [catalogVersion, setCatalogVersion] = useState(0);
  const selectedHarness = executionOptions?.find((option) => option.id === harness);
  const executionIssue = executionError ? 'Harnesses could not be loaded' : executionBlocker(executionOptions, execution);
  const executionReady = !executionIssue;

  useEffect(() => {
    const controller = new AbortController();
    fetchAnalysisExecutionOptions({ signal: controller.signal }).then((options) => {
      if (controller.signal.aborted) return;
      setExecutionOptions(options);
      setExecution((previous) => pickDefaultExecution(options, previous));
    }).catch((error) => {
      if (!controller.signal.aborted) setExecutionError(error);
    });
    return () => controller.abort();
  }, [catalogVersion]);

  function refreshModels() {
    setExecutionOptions(null);
    setExecutionError(null);
    setCatalogVersion((version) => version + 1);
  }

  // Settings opens in a new tab; reload the catalog when the user returns after fixing the connection.
  const executionUnavailable = Boolean(executionError) || (executionOptions && !selectedHarness?.available);
  useEffect(() => {
    if (!executionUnavailable) return undefined;
    const onFocus = () => {
      if (document.visibilityState !== 'visible') return;
      setExecutionOptions(null);
      setExecutionError(null);
      setCatalogVersion((version) => version + 1);
    };
    document.addEventListener('visibilitychange', onFocus);
    return () => document.removeEventListener('visibilitychange', onFocus);
  }, [executionUnavailable]);

  const [showStepIssues, setShowStepIssues] = useState(false);
  const executionPanelRef = useRef(null);
  // A restored or stale summary step cannot start without a model, so send the user back to fix it.
  useEffect(() => {
    if (step < 4 || !executionUnavailable) return;
    setStep(3);
    setShowStepIssues(true);
    window.requestAnimationFrame(() => executionPanelRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' }));
  }, [step, executionUnavailable]);

  const [personas, setPersonas] = useState(null);
  const [personaError, setPersonaError] = useState(null);
  const [personaQuery, setPersonaQuery] = useState('');
  const [selectedPersonaIds, setSelectedPersonaIds] = useState(() => new Set(
    (searchParams.get('personas') || '').split(',').filter(Boolean),
  ));
  const [excludedIds, setExcludedIds] = useState(() => (searchParams.get('excluded') || '').split(',').filter(Boolean));
  const [previewState, setPreviewState] = useState(null);
  const [previewAttempt, setPreviewAttempt] = useState(0);
  const previewEnabled = !runId && step >= 3 && targetReady;
  const selectionBody = useMemo(() => ({
    ...(scope === 'single' && { mergeRequestId: targetId, personaIds: [IMPROVE_PERSONA] }),
    reviewPersonaIds: [...selectedPersonaIds], excludedReviewPersonaIds: excludedIds,
  }), [scope, targetId, selectedPersonaIds, excludedIds]);
  const currentPreview = previewState?.body === selectionBody ? previewState : null;
  const preview = currentPreview?.selection;
  const previewReady = Boolean(preview?.selectionDigest && !preview.violations.length);
  useEffect(() => {
    if (!previewEnabled) return;
    const controller = new AbortController();
    previewPersonas(scope === 'group' ? targetId : null, selectionBody, {
      signal: controller.signal, provider: targetProvider,
    }).then((selection) => {
      if (!controller.signal.aborted) setPreviewState({ body: selectionBody, targetId, selection });
    }).catch((failure) => {
      if (!controller.signal.aborted) setPreviewState({ body: selectionBody, error: failure });
    });
    return () => controller.abort();
  }, [scope, targetId, targetProvider, selectionBody, previewAttempt, previewEnabled]);

  // Keeps the in-progress form across reloads (e.g. after fixing the Copilot connection) for this tab only.
  const draftKey = `arnold:analyze-draft:${initialMergeRequestId || initialGroupId || 'new'}`;
  const draftRestored = useRef(false);
  useEffect(() => {
    if (draftRestored.current) return;
    draftRestored.current = true;
    if (initialRunId) return;
    let draft;
    try {
      draft = JSON.parse(window.sessionStorage.getItem(draftKey) || 'null');
    } catch {
      draft = null;
    }
    if (!draft) return;
    if (!initialGroupId && draft.scope) setScope(draft.scope);
    if (!initialGroupId && draft.groupId) setGroupId(draft.groupId);
    if (Array.isArray(draft.contextLinks)) setContextLinks(draft.contextLinks);
    if (typeof draft.reviewContext === 'string') setReviewContext(draft.reviewContext);
    if (typeof draft.rfcInput === 'string') setRfcInput(draft.rfcInput);
    if (typeof draft.jiraInput === 'string') setJiraInput(draft.jiraInput);
    setExecution((previous) => ({
      harness: searchParams.get('harness') || draft.harness || previous.harness,
      model: searchParams.get('model') || draft.model || previous.model,
    }));
    if (Array.isArray(draft.personaIds) && !searchParams.has('personas')) setSelectedPersonaIds(new Set(draft.personaIds));
    if (Array.isArray(draft.excludedIds) && !searchParams.has('excluded')) setExcludedIds(draft.excludedIds);
    if (draft.reusedRunId) setReusedRunId(draft.reusedRunId);
    if (Number.isInteger(draft.step) && (initialMergeRequestId || initialGroupId || draft.groupId)) setStep(draft.step);
  }, [draftKey, initialRunId, initialGroupId, initialMergeRequestId, searchParams]);

  const previousDraftKey = useRef(draftKey);
  useEffect(() => {
    if (!draftRestored.current || runId) return;
    try {
      if (previousDraftKey.current !== draftKey) window.sessionStorage.removeItem(previousDraftKey.current);
      previousDraftKey.current = draftKey;
      window.sessionStorage.setItem(draftKey, JSON.stringify({
        step, scope, groupId, contextLinks, reviewContext, rfcInput, jiraInput, harness, model,
        personaIds: [...selectedPersonaIds], excludedIds, reusedRunId,
      }));
    } catch {
      // Storage can be unavailable (private mode, quota); the form still works without persistence.
    }
  }, [draftKey, runId, step, scope, groupId, contextLinks, reviewContext, rfcInput, jiraInput, harness, model, selectedPersonaIds, excludedIds, reusedRunId]);

  function clearDraft() {
    try {
      window.sessionStorage.removeItem(draftKey);
    } catch {
      // Ignore unavailable storage.
    }
  }

  useEffect(() => {
    if (scope !== 'group') return undefined;
    const controller = new AbortController();
    const { signal } = controller;
    (async () => {
      const result = await fetchMergeRequestGroups({ signal });
      if (signal.aborted) return;
      setGroups(result.groups);
      setGroupError(null);
      // A deep-linked group may not be in the caller's own list (e.g. shared with them).
      if (initialGroupId && !result.groups.some((item) => item.id === initialGroupId)) {
        const linked = await fetchMergeRequestGroup(initialGroupId, { signal });
        if (!signal.aborted) setGroups((current) => current.some((item) => item.id === linked.id) ? current : [...current, linked]);
      }
    })().catch((nextError) => !signal.aborted && setGroupError(nextError));
    return () => controller.abort();
  }, [scope, initialGroupId]);

  useEffect(() => {
    if (runId) return undefined;
    const controller = new AbortController();
    fetchPersonas({ signal: controller.signal }).then((items) => {
      setPersonas(items);
    }).catch((nextError) => !controller.signal.aborted && setPersonaError(nextError));
    return () => controller.abort();
  }, [runId]);

  // Set when resolve() already loaded the MR, so syncing it into the URL does not fetch it again.
  const resolvedMergeRequestId = useRef(null);
  useEffect(() => {
    if (runId || !initialMergeRequestId || resolvedMergeRequestId.current === initialMergeRequestId) return undefined;
    const controller = new AbortController();
    try {
      const reference = parseChangeRequestId(initialMergeRequestId);
      fetchMergeRequest(reference.repositoryId, reference.number, {
        provider: reference.provider,
        signal: controller.signal,
      }).then((nextMergeRequest) => {
        lastResolvedUrlRef.current = nextMergeRequest.webUrl;
        setMergeRequest(nextMergeRequest);
        setUrl(nextMergeRequest.webUrl);
        setStatus('resolved');
      }).catch((nextError) => {
        if (controller.signal.aborted) return;
        setError(nextError);
        setStatus(nextError.status === 404 ? 'unsynchronized' : 'resolve-error');
      });
    } catch (nextError) {
      setError(nextError);
      setStatus('resolve-error');
    }
    return () => controller.abort();
  }, [initialMergeRequestId, runId]);

  useEffect(() => {
    if (!runId || status !== 'polling') return undefined;
    const controller = new AbortController();
    let attempt = 0;
    let failures = 0;
    let timer;

    async function poll() {
      if (controller.signal.aborted) return;
      if (document.hidden) {
        timer = window.setTimeout(poll, 2000);
        return;
      }
      try {
        const nextAnalysis = await fetchAnalysis(runId, { signal: controller.signal });
        setAnalysis(nextAnalysis);
        failures = 0;
        attempt += 1;
        if (['completed', 'failed'].includes(nextAnalysis.runStatus)) {
          setStatus('completed');
        } else if (nextAnalysis.runStatus === 'running') {
          timer = window.setTimeout(poll, delayForAttempt(attempt));
        } else {
          setStatus('unknown');
        }
      } catch (nextError) {
        if (controller.signal.aborted) return;
        if (nextError.status === 404) {
          setError(nextError);
          setStatus('not-found');
          return;
        }
        failures += 1;
        if (failures >= 5) {
          setError(nextError);
          setStatus('interrupted');
        } else {
          timer = window.setTimeout(poll, delayForAttempt(attempt + 1));
        }
      }
    }
    poll();
    return () => { controller.abort(); window.clearTimeout(timer); };
  }, [runId, status, pollToken]);

  useEffect(() => {
    if (!analysis || mergeRequest) return undefined;
    const controller = new AbortController();
    const reference = parseChangeRequestId(analysis.changeRequestId);
    fetchMergeRequest(reference.repositoryId, reference.number, {
      provider: reference.provider,
      signal: controller.signal,
    }).then(setMergeRequest).catch(() => {});
    return () => controller.abort();
  }, [analysis, mergeRequest]);

  useEffect(() => {
    const query = reviewerInput.trim().replace(/^@/, '');
    if (!mergeRequest || query.length < 2 || reviewerMutation !== null) return undefined;
    const controller = new AbortController();
    const timer = window.setTimeout(async () => {
      setReviewerSearching(true);
      try {
        setReviewerCandidates(await searchMergeRequestReviewers(mergeRequest.repositoryId, query, {
          provider: mergeRequest.provider,
          signal: controller.signal,
        }));
      } catch (nextError) {
        if (!controller.signal.aborted) setReviewerCandidates([]);
      } finally {
        if (!controller.signal.aborted) setReviewerSearching(false);
      }
    }, 250);
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [mergeRequest, reviewerInput, reviewerMutation]);

  const resolveControllerRef = useRef(null);
  const lastResolvedUrlRef = useRef(null);

  const resolveUrl = useCallback(async (target) => {
    resolveControllerRef.current?.abort();
    const controller = new AbortController();
    resolveControllerRef.current = controller;
    lastResolvedUrlRef.current = target;
    setStatus('resolving');
    setError(null);
    try {
      const nextMergeRequest = await resolveMergeRequest(target, providerForUrl(target), { signal: controller.signal });
      if (controller.signal.aborted) return;
      setMergeRequest(nextMergeRequest);
      if (nextMergeRequest.id !== initialMergeRequestId || searchParams.has('groupId')) {
        resolvedMergeRequestId.current = nextMergeRequest.id;
        const params = new URLSearchParams(searchParams.toString());
        params.delete('groupId');
        params.set('mergeRequestId', nextMergeRequest.id);
        router.replace(`/analyze?${params}`, { scroll: false });
      }
      setReviewerInput('');
      setReviewerError(null);
      setContextLinks([]);
      setRfcInput('');
      setJiraInput('');
      setContextError(null);
      setReviewContext('');
      setStatus('resolved');
    } catch (nextError) {
      if (controller.signal.aborted) return;
      setError(nextError);
      setStatus(nextError.status === 404 ? 'unsynchronized' : 'resolve-error');
    }
  }, [initialMergeRequestId, router, searchParams]);

  useEffect(() => () => resolveControllerRef.current?.abort(), []);

  useEffect(() => {
    const match = scope === 'single' && !runId && !initialMergeRequestId ? matchChangeRequestUrl(url) : null;
    if (!match || match.url === lastResolvedUrlRef.current) return undefined;
    const timer = window.setTimeout(() => resolveUrl(match.url), AUTO_RESOLVE_DELAY_MS);
    return () => window.clearTimeout(timer);
  }, [initialMergeRequestId, resolveUrl, runId, scope, url]);

  function resolve(event) {
    event.preventDefault();
    if (url.trim()) resolveUrl(url.trim());
  }

  async function start() {
    if (!executionReady || !targetReady || unsupportedGroup || !previewReady) return;
    setStatus('starting');
    setError(null);
    try {
      const request = {
        ...selectionBody, selectionDigest: preview.selectionDigest,
        rfcUrl: contextLinks.find((item) => item.type === 'rfc')?.value || null,
        jiraTickets: contextLinks.filter((item) => item.type === 'jira').map((item) => item.value),
        reviewContext: reviewContext.trim() || null,
        execution: { harness, model },
      };
      if (scope === 'group') {
        const run = await startGroupAnalysis(groupId, request, { provider: targetProvider });
        clearDraft();
        router.replace(groupStartHistoryHref(run, currentUser?.id));
        return;
      }
      const nextAnalysis = await startAnalysis(request, { provider: targetProvider });
      setAnalysis(nextAnalysis);
      setRunId(nextAnalysis.runId);
      setStatus(['completed', 'failed'].includes(nextAnalysis.runStatus) ? 'completed' : 'polling');
      clearDraft();
      router.replace(historyRunHref(nextAnalysis.runId, nextAnalysis.invokedBy === currentUser?.id));
    } catch (nextError) {
      const refreshed = nextError.details?.details?.preview;
      if (refreshed) {
        setPreviewState({ body: selectionBody, targetId, selection: refreshed });
        setError(new Error('The persona selection changed. Review the refreshed preview and confirm again.'));
        setStatus('start-error');
        return;
      }
      setError(nextError);
      setStatus('start-error');
    }
  }

  async function saveReviewer(username) {
    if (!mergeRequest || !username) return;
    setReviewerMutation('adding');
    setReviewerError(null);
    setReviewerCandidates([]);
    try {
      setMergeRequest(await addMergeRequestReviewer(mergeRequest.repositoryId, mergeRequest.changeNumber, username, { provider: mergeRequest.provider }));
      setReviewerInput('');
    } catch (nextError) {
      setReviewerError(nextError);
    } finally {
      setReviewerMutation(null);
    }
  }

  function addReviewer(event) {
    event.preventDefault();
    saveReviewer(reviewerInput.trim().replace(/^@/, ''));
  }

  function addContext(event, type) {
    event.preventDefault();
    const raw = (type === 'rfc' ? rfcInput : jiraInput).trim();
    const normalized = type === 'jira'
      ? raw.toUpperCase().match(/[A-Z]{2,10}-\d+/)?.[0]
      : raw;
    if (!normalized) {
      setContextError(type === 'jira' ? 'Enter a Jira ticket key or URL containing a ticket key.' : 'Enter the RFC URL.');
      return;
    }
    setContextLinks((items) => {
      if (type === 'jira' && items.some((item) => item.type === 'jira' && item.value === normalized)) return items;
      if (items.some((item) => item.type === type && item.value === normalized)) return items;
      return type === 'rfc'
        ? [...items.filter((item) => item.type !== 'rfc'), { type, value: normalized }]
        : [...items, { type, value: normalized }];
    });
    if (type === 'rfc') setRfcInput('');
    else setJiraInput('');
    setContextError(null);
  }

  function removeContext(item) {
    setContextLinks((items) => items.filter((candidate) => candidate !== item));
  }

  async function removeReviewer(reviewerId) {
    setReviewerMutation(reviewerId);
    setReviewerError(null);
    try {
      setMergeRequest(await removeMergeRequestReviewer(mergeRequest.repositoryId, mergeRequest.changeNumber, reviewerId, { provider: mergeRequest.provider }));
    } catch (nextError) {
      setReviewerError(nextError);
    } finally {
      setReviewerMutation(null);
    }
  }

  function togglePersona(personaId) {
    setSelectedPersonaIds((current) => {
      const next = new Set(current);
      if (next.has(personaId)) next.delete(personaId);
      else if (next.size < manualPickLimit) next.add(personaId);
      return next;
    });
  }

  function reuseRun(run) {
    setSelectedPersonaIds(new Set(runPersonaIds(run)));
    setExcludedIds(run.personaSelection?.excludedReviewPersonaIds || []);
    if (run.execution?.model) {
      const previous = { harness: run.execution.harness || harness, model: run.execution.model };
      setExecution(executionOptions ? pickDefaultExecution(executionOptions, previous) : previous);
    }
    setReusedRunId(run.runId);
    setStep(3);
  }

  function startFresh() {
    setSelectedPersonaIds(new Set());
    setExcludedIds([]);
    setReusedRunId(null);
    setStep(2);
  }

  if (runId) {
    const failed = analysis?.runStatus === 'failed' || analysis?.analysisOutcome === 'FAILED';
    const finished = analysis?.runStatus === 'completed' || failed;
    return (
      <div className="mx-auto max-w-[1000px]">
        <div className="mb-6">
          <Overline>Improve</Overline>
          <h1 className="mt-1 font-display text-[clamp(30px,4vw,42px)] font-bold leading-[1.05] tracking-[-0.02em] text-fg">Analysis run</h1>
          <p className="mt-2 text-[15px] text-muted">Inline code suggestions are generated and posted to the merge request or pull request.</p>
        </div>

        {status === 'polling' && !analysis ? <LoadingState label="Loading analysis run" /> : null}
        {status === 'not-found' ? <ErrorState title="Analysis run not found" error={error} /> : null}
        {status === 'interrupted' ? (
          <ErrorState title="Analysis polling interrupted" error={error} onRetry={() => { setError(null); setStatus('polling'); setPollToken((value) => value + 1); }} />
        ) : null}
        {status === 'unknown' ? <UnavailableState title="Unknown analysis status" description={`Arnold returned ${analysis?.runStatus || 'an unknown status'}.`} /> : null}

        {analysis ? (
          <section className={`border border-border border-l-[3px] bg-surface p-5 sm:p-6 ${failed ? 'border-l-bad' : finished ? 'border-l-ok' : 'border-l-accent'}`}>
            <div className="flex flex-wrap items-start justify-between gap-4">
              <div>
                <Overline tone="faint">{mergeRequest?.repositoryPath || analysis.changeRequestId}</Overline>
                <h2 className="mt-1 font-display text-2xl font-bold text-fg">{mergeRequest?.title || 'Improve analysis'}</h2>
                {mergeRequest ? <p className="mt-2 font-mono text-xs text-muted">{mergeRequest.provider === 'GITHUB' ? '#' : '!'}{mergeRequest.changeNumber} · {mergeRequest.sourceBranch} → {mergeRequest.targetBranch}</p> : null}
              </div>
              <Badge variant={failed ? 'error' : finished ? 'success' : 'warning'}>{failed ? 'Failed' : finished ? 'Completed' : 'Running'}</Badge>
            </div>

            <div className="mt-7 grid gap-px border border-border bg-border sm:grid-cols-3">
              <div className="bg-surface-2 p-4"><span className="font-mono text-[10px] uppercase tracking-[0.08em] text-faint">Arnold run</span><p className="mt-1 break-all font-mono text-xs text-fg">{analysis.runId}</p></div>
              <div className="bg-surface-2 p-4"><span className="font-mono text-[10px] uppercase tracking-[0.08em] text-faint">Runner job</span><p className="mt-1 font-mono text-xs text-fg">{analysis.pipelineUrl ? <a href={analysis.pipelineUrl} className="text-accent-ink hover:underline" target="_blank" rel="noreferrer">{analysis.pipelineId} ↗</a> : (analysis.pipelineId || 'Starting…')}</p></div>
              <div className="bg-surface-2 p-4"><span className="font-mono text-[10px] uppercase tracking-[0.08em] text-faint">Review state</span><p className="mt-1 font-mono text-xs text-fg">{analysis.reviewState.replaceAll('_', ' ')}</p></div>
            </div>

            <div className="mt-6">
              <div className="mb-2 flex justify-between font-mono text-[11px] text-muted"><span>{finished ? 'Workflow finished' : 'The runner is reviewing the change'}</span><span>{finished ? '100%' : 'In progress'}</span></div>
              <ProgressBar value={finished ? 1 : 0} max={1} color={failed ? 'error' : finished ? 'success' : 'primary'} />
            </div>
            {analysis.outcomeDetail ? <Markdown className={`mt-5 border border-border bg-surface-2 p-3 ${failed ? 'text-bad' : 'text-muted'}`}>{analysis.outcomeDetail}</Markdown> : null}
            <p className="mt-5 font-mono text-[10px] text-faint">Created {new Date(analysis.createdAt).toLocaleString()} · Updated {new Date(analysis.updatedAt).toLocaleString()}</p>
          </section>
        ) : null}
      </div>
    );
  }

  const providerName = providerLabel(mergeRequest?.provider);
  const reviewers = (mergeRequest?.reviewerIds || []).map((id, index) => ({
    id,
    name: mergeRequest.reviewerNames[index] || `${providerName} user ${id}`,
  }));
  const availableReviewerCandidates = reviewerCandidates.filter((candidate) =>
    !mergeRequest?.reviewerIds.includes(candidate.id));
  const stepOrder = ['target', 'context', 'configure', 'summary'];
  const maxStep = stepOrder.length;
  const currentStep = targetReady ? Math.min(step, maxStep) : 1;
  const stepKey = stepOrder[currentStep - 1];
  const stepBlocked = (key) => (key === 'target' && !targetReady) || (key === 'configure' && !executionReady);
  const executionMissing = showStepIssues && !executionReady;
  const displayedPreview = previewForTarget(preview, previewState, targetId);
  const manualPickLimit = displayedPreview?.manualPickLimit ?? (displayedPreview ? 3 : null);
  const subscribedPasses = subscribedPassCounts(displayedPreview);
  function toggleSubscription(id) {
    setExcludedIds((previous) => previous.includes(id) ? previous.filter((item) => item !== id) : [...previous, id]);
  }
  const previewStatus = currentPreview?.error ? <ErrorState title="Could not preview personas" error={currentPreview.error}
    onRetry={() => { setPreviewState(null); setPreviewAttempt((n) => n + 1); }} /> : <LoadingState label="Resolving review personas" />;
  const previewPanel = displayedPreview ? <PersonaPasses selection={displayedPreview} updating={!preview} members={scope === 'group' ? group?.members.map((entry) => entry.mergeRequest) : [mergeRequest]} onToggle={toggleSubscription} /> : previewStatus;

  function goToStep(target) {
    const destination = Math.max(1, Math.min(maxStep, target));
    for (let index = currentStep; index < destination; index += 1) {
      if (stepBlocked(stepOrder[index - 1])) {
        setStep(index);
        setShowStepIssues(true);
        if (stepOrder[index - 1] === 'configure') {
          window.requestAnimationFrame(() => executionPanelRef.current?.scrollIntoView({ behavior: 'smooth', block: 'center' }));
        }
        return;
      }
    }
    setStep(destination);
  }
  const visiblePersonas = (personas || []).filter((persona) => {
    const query = personaQuery.trim().toLowerCase();
    return !query || `${persona.name} ${persona.summary}`.toLowerCase().includes(query);
  });
  return (
    <div className="mx-auto max-w-[1280px]">
      <div className="mb-6">
        <Overline>New analysis</Overline>
        <h1 className="mt-1 font-display text-[clamp(30px,4vw,42px)] font-bold leading-[1.05] tracking-[-0.02em] text-fg">Run analysis on your code</h1>
        <p className="mt-2 max-w-[76ch] text-[15px] text-muted">Review a merge request, a pull request or a connected group. Findings are posted to the merge request or pull request.</p>
      </div>

      <ol className="mb-5 flex flex-wrap items-center gap-x-2 gap-y-2 font-mono text-[11px]">
        {stepOrder.map((key, index) => (
          <li key={key} className="flex items-center gap-2">
            <button type="button" disabled={index + 1 > currentStep && !targetReady} onClick={() => goToStep(index + 1)} aria-current={currentStep === index + 1 ? 'step' : undefined} className={`grid h-6 w-6 place-items-center border transition-colors focus-visible:outline focus-visible:outline-accent disabled:cursor-not-allowed ${currentStep === index + 1 ? 'border-fg bg-fg text-surface' : currentStep > index + 1 ? 'border-ok text-ok' : 'border-border text-faint'}`}>{index + 1}</button>
            {index + 1 < maxStep ? <span className="h-px w-5 bg-border" aria-hidden="true" /> : null}
          </li>
        ))}
      </ol>

      <div className="grid min-w-0 gap-4">
        {stepKey === 'target' ? <Step number="1" icon={GitPullRequest} title="What are you analysing?" description="Select a synchronized merge request or pull request, or an existing review group.">
            <div className="mb-5 grid grid-cols-2 border border-border-2 bg-surface-2 p-1 font-mono text-xs">
              {['single', 'group'].map((value) => <button key={value} type="button" aria-pressed={scope === value} onClick={() => { setScope(value); setReusedRunId(null); }} className={`px-3 py-2 focus-visible:outline focus-visible:outline-accent ${scope === value ? 'bg-fg font-semibold text-surface' : 'text-muted'}`}>{value === 'single' ? 'Single change' : 'Change group'}</button>)}
            </div>
            {scope === 'group' ? <div className="grid gap-3">
              {!groups && !groupError ? <LoadingState label="Loading review groups" /> : null}
              {groupError ? <ErrorState title={groups ? 'Could not open linked group' : 'Could not load review groups'} error={groupError} /> : null}
              {groups ? <select aria-label="Review group" className="h-10 border border-border-2 bg-surface-2 px-3 text-sm text-fg" value={groupId} onChange={(event) => { setGroupId(event.target.value); setReusedRunId(null); }}><option value="">Select a group</option>{groups.map((item) => <option key={item.id} value={item.id}>{item.name} · {item.members.length} MRs</option>)}</select> : null}
              {groups?.length === 0 ? <p className="text-sm text-muted">No review groups yet. Create one below.</p> : null}
              {groups ? composerOpen ? <GroupComposer onClose={() => setComposerOpen(false)} onCreated={(result) => {
                setGroups(result.groups);
                setGroupId(result.groups[0]?.id || '');
                setReusedRunId(null);
                setComposerOpen(false);
              }} /> : <Button type="button" variant="secondary" className="justify-self-start" onClick={() => setComposerOpen(true)}><Layers3 className="h-4 w-4" aria-hidden="true" />Create group</Button> : null}
              {group?.members.map((member) => <div key={member.mergeRequest.id} className="border border-border bg-surface-2 p-3"><p className="font-semibold text-fg">{member.mergeRequest.title}</p><p className="font-mono text-xs text-muted">{member.mergeRequest.repositoryPath} · !{member.mergeRequest.changeNumber}</p></div>)}
              <p className="text-xs text-muted">Reviews all member changes and their interactions at the revisions captured when analysis starts.</p>
            </div> : <>
            <form onSubmit={resolve} className="grid min-w-0 gap-2 sm:grid-cols-[minmax(0,1fr)_auto]">
              <Input className="min-w-0 font-mono" value={url} onChange={(event) => setUrl(event.target.value)} placeholder="https://gitlab.example/team/repo/-/merge_requests/123 or https://github.com/org/repo/pull/123" aria-label="Merge request or pull request URL" disabled={status === 'resolving'} />
              <Button type="submit" variant="secondary" disabled={!url.trim() || status === 'resolving'}><Search className="h-4 w-4" aria-hidden="true" />{status === 'resolving' ? 'Fetching…' : 'Fetch details'}</Button>
            </form>
            {status === 'unsynchronized' ? <ErrorState className="mt-4" title="Change not synchronized" error={{ message: 'Sync this merge request or pull request into Arnold before running analysis.' }} /> : null}
            {status === 'resolve-error' ? <ErrorState className="mt-4" title="Could not resolve merge request or pull request" error={error} /> : null}
            {mergeRequest ? (
              <div className="mt-4 min-w-0 border border-ok bg-surface-2 p-4">
                <div className="flex min-w-0 flex-wrap items-start justify-between gap-3"><div className="min-w-0 flex-1"><h3 className="break-words font-display text-lg font-bold text-fg">{mergeRequest.title}</h3><p className="mt-1 break-words font-mono text-[11px] text-muted">{mergeRequest.repositoryPath} · {changeReference(mergeRequest)} · {mergeRequest.sourceBranch} → {mergeRequest.targetBranch}</p></div><Badge variant="success">Synchronized</Badge></div>
                <Label className="mt-4 block">Description</Label>
                <div className="mt-2 max-h-64 overflow-y-auto border border-border bg-surface p-3">
                  {mergeRequest.description ? <Markdown>{mergeRequest.description}</Markdown> : <p className="text-sm text-faint">No description provided.</p>}
                </div>
              </div>
            ) : null}
            </>}
            {targetIssue && <p className="mt-3 text-sm text-bad" role="alert">{targetIssue}</p>}
            {targetId ? <EarlierRuns key={`${scope}:${targetId}`} scope={scope} targetId={targetId}
              onOpen={(id) => router.push(historyRunHref(id))} onReuse={targetReady ? reuseRun : null} onStartFresh={targetReady ? startFresh : null} /> : null}
          </Step> : null}

          {stepKey === 'context' ? <Step number="2" icon={FileText} title="Context for the review" description="Attach an RFC or Jira tickets so Improve can validate the implementation against its requirements.">
            <div className="grid gap-6">
              <div>
                <Label htmlFor="rfc-input" className="block">RFC document</Label>
                <form onSubmit={(event) => addContext(event, 'rfc')} className="mt-2 grid gap-2 sm:grid-cols-[minmax(0,1fr)_auto]">
                  <Input id="rfc-input" type="url" value={rfcInput} onChange={(event) => { setRfcInput(event.target.value); setContextError(null); }} placeholder="https://docs.example/rfc" aria-label="RFC URL" disabled={!selectedTarget} required />
                  <Button type="submit" variant="secondary" disabled={!selectedTarget || !rfcInput.trim()}>Attach</Button>
                </form>
                {contextLinks.some((item) => item.type === 'rfc') ? <div className="mt-2 grid gap-2">{contextLinks.filter((item) => item.type === 'rfc').map((item) => (
                  <div key={item.value} className="flex min-w-0 items-center gap-3 border border-border bg-surface-2 px-3 py-2">
                    <Badge variant="info">RFC</Badge>
                    <a className="min-w-0 flex-1 truncate font-mono text-xs text-accent-ink underline" href={item.value} target="_blank" rel="noreferrer">{item.value}</a>
                    <button type="button" className="grid h-7 w-7 place-items-center text-faint hover:text-bad focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring" onClick={() => removeContext(item)} aria-label={`Remove ${item.value}`}><X className="h-4 w-4" aria-hidden="true" /></button>
                  </div>
                ))}</div> : <p className="mt-2 text-xs text-muted">Optional. The design doc the implementation should be validated against.</p>}
              </div>
              <div>
                <Label htmlFor="jira-input" className="block">Jira tickets</Label>
                <form onSubmit={(event) => addContext(event, 'jira')} className="mt-2 grid gap-2 sm:grid-cols-[minmax(0,1fr)_auto]">
                  <Input id="jira-input" type="text" value={jiraInput} onChange={(event) => { setJiraInput(event.target.value); setContextError(null); }} placeholder="PROJ-123 or Jira URL" aria-label="Jira ticket" disabled={!selectedTarget} required />
                  <Button type="submit" variant="secondary" disabled={!selectedTarget || !jiraInput.trim()}>Attach</Button>
                </form>
                {contextLinks.some((item) => item.type === 'jira') ? <div className="mt-2 grid gap-2">{contextLinks.filter((item) => item.type === 'jira').map((item) => (
                  <div key={item.value} className="flex min-w-0 items-center gap-3 border border-border bg-surface-2 px-3 py-2">
                    <Badge variant="critical">JIRA</Badge>
                    <span className="min-w-0 flex-1 truncate font-mono text-xs font-bold uppercase text-fg">{item.value}</span>
                    <button type="button" className="grid h-7 w-7 place-items-center text-faint hover:text-bad focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring" onClick={() => removeContext(item)} aria-label={`Remove ${item.value}`}><X className="h-4 w-4" aria-hidden="true" /></button>
                  </div>
                ))}</div> : <p className="mt-2 text-xs text-muted">Optional, up to 10. Tickets the change is meant to resolve.</p>}
              </div>
            </div>
            {contextError ? <p className="mt-2 text-xs text-bad" role="alert">{contextError}</p> : null}
            <p className="mt-4 text-xs text-muted">RFC and Jira references in the MR title, description, or branch may also be detected automatically.</p>
            <Label htmlFor="review-context" className="mt-5 block">Extra context for the review</Label>
            <textarea id="review-context" className="mt-2 min-h-24 w-full resize-y border border-border-2 bg-surface-2 p-3 text-sm text-fg focus:border-accent focus:outline-none focus:ring-[3px] focus:ring-[var(--accent-soft)] disabled:opacity-50" value={reviewContext} onChange={(event) => setReviewContext(event.target.value)} placeholder="Describe requirements, risk areas, or anything Improve should pay special attention to." disabled={!selectedTarget} maxLength={4000} />
          </Step> : null}

          {stepKey === 'configure' ? <Step number="3" icon={LockKeyhole} title="Configure the review" description="Choose the AI model and optional personas. For a single change, you can also assign people to review it.">
            <div className="grid gap-4">
              <section className="border border-border bg-surface-2 p-4">
                <h3 className="flex items-center gap-2 font-display font-bold text-fg"><LockKeyhole className="h-4 w-4 text-accent" aria-hidden="true" />Review personas</h3>
                <p className="my-3 text-sm text-muted">{selectedPersonaIds.size}{manualPickLimit != null && `/${manualPickLimit}`} manual picks. Subscribed personas are preselected; deselect one to skip it for this run.</p>
            {reusedRunId ? <p className="mb-3 border border-accent bg-[var(--accent-soft)] p-2.5 font-mono text-[10px] text-accent-ink">Prefilled from run {reusedRunId}</p> : null}
            {!personas && !personaError ? <LoadingState label="Loading review personas" /> : null}
            {personaError ? <ErrorState title="Could not load review personas" error={personaError} /> : null}
            {personas ? <>
              <label className="relative mb-3 block">
                <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-faint" aria-hidden="true" />
                <Input className="pl-9" value={personaQuery} onChange={(event) => setPersonaQuery(event.target.value)} placeholder="Search personas by name or summary" aria-label="Search review personas" />
              </label>
              {selectedPersonaIds.size ? <div className="mb-4 flex flex-wrap items-center gap-2">
                {[...selectedPersonaIds].map((id) => (
                  <button key={id} type="button" className="inline-flex items-center gap-2 border border-accent bg-[var(--accent-soft)] px-3 py-1 text-sm font-semibold text-fg" onClick={() => togglePersona(id)} aria-label={`Remove ${id}`}>
                    {personas.find((persona) => persona.id === id)?.name || id}<X className="h-3.5 w-3.5" aria-hidden="true" />
                  </button>
                ))}
              </div> : null}
              {visiblePersonas.length ? <div className="grid gap-2 sm:grid-cols-2">{visiblePersonas.map((persona) => {
                const manual = selectedPersonaIds.has(persona.id);
                const passes = subscribedPasses.get(persona.id) || 0;
                const selected = manual || (passes > 0 && !excludedIds.includes(persona.id));
                const disabled = !manual && (!displayedPreview || (!passes && selectedPersonaIds.size >= manualPickLimit));
                return <div key={persona.id} className={`border ${selected ? 'border-accent bg-[var(--accent-soft)]' : 'border-border bg-surface-2'}`}>
                  <button type="button" disabled={disabled} aria-pressed={selected} onClick={() => {
                    if (manual || !passes) togglePersona(persona.id);
                    if (passes && manual) setExcludedIds(previous => [...new Set([...previous, persona.id])]);
                    else if (passes) toggleSubscription(persona.id);
                  }} className="flex w-full items-start gap-3 p-3 text-left hover:bg-[var(--ink-wash)] disabled:opacity-50">
                    <span className="grid h-9 w-9 shrink-0 place-items-center bg-fg font-display font-bold text-surface">{persona.name[0]}</span>
                    <span className="min-w-0 flex-1"><span className="flex flex-wrap items-center gap-2 text-sm font-semibold text-fg">{persona.name}
                      {persona.status === 'DRAFT' && <Badge variant="warning">Draft</Badge>}
                      {passes > 0 && <Badge variant={selected ? 'success' : 'default'}>Subscribed</Badge>}
                      {manual && <Badge variant="success">Selected</Badge>}
                      {passes > 0 && !selected && <Badge>Skipped</Badge>}
                    </span><span className="mt-1 block text-xs leading-5 text-muted">{persona.summary}</span></span>
                  </button>
                  {scope === 'group' && passes > 0 && passes < displayedPreview.passes.length && !manual && <div className="flex flex-wrap items-center justify-between gap-1 border-t border-border px-3 py-1 text-xs text-muted">
                    Subscribed in {passes} of {displayedPreview.passes.length} passes
                    <Button size="xs" variant="link" disabled={selectedPersonaIds.size >= manualPickLimit} onClick={() => togglePersona(persona.id)}>Pick for all passes</Button>
                  </div>}
                </div>;
              })}</div> : <p className="text-sm text-muted">{personaQuery.trim() ? `No personas match “${personaQuery.trim()}”.` : 'No personas available to add.'}</p>}
            </> : null}
                {!displayedPreview && previewStatus}
                {displayedPreview?.violations.map(message => <p role="alert" key={message} className="mt-2 text-sm text-bad">{message}</p>)}
              </section>
              <div ref={executionPanelRef} className={`border bg-surface-2 p-4 ${executionMissing ? 'border-bad' : 'border-border'}`}>
                <h3 className="mb-3 flex items-center gap-2 font-display text-base font-bold text-fg"><Cpu className="h-4 w-4 text-accent" aria-hidden="true" />AI execution</h3>
            <div className="flex items-center justify-end">
              <Button variant="ghost" size="sm" onClick={refreshModels} disabled={!executionOptions && !executionError}>Refresh models</Button>
            </div>
            {executionError ? <ErrorState className="mt-3" title="Could not load harnesses and models" error={executionError} onRetry={refreshModels} /> : !executionOptions ? <LoadingState label="Loading available models" /> : <>
              <ExecutionPicker className="mt-3" idPrefix="analysis" options={executionOptions} harness={harness} model={model} onChange={setExecution} disabled={status === 'starting'} />
              {harness === 'copilot' && selectedHarness && !selectedHarness.available ? <a className="mt-2 inline-block text-xs text-accent-ink underline" href="/settings">Manage Copilot connection</a> : null}
            </>}
            {executionMissing ? <p className="mt-3 text-xs font-semibold text-bad" role="alert">{executionOptions && !selectedHarness?.available ? 'This harness is unavailable. Fix the connection or pick another harness to continue.' : 'Select a model to continue.'}</p> : null}
              </div>

              {scope === 'single' ? <div className="border border-border bg-surface-2 p-4">
                <h3 className="mb-3 flex items-center gap-2 font-display text-base font-bold text-fg"><Users className="h-4 w-4 text-accent" aria-hidden="true" />Reviewers</h3>
            {mergeRequest ? (reviewers.length ? <div className="flex flex-wrap gap-2">{reviewers.map((reviewer) => (
              <span key={reviewer.id} className="inline-flex items-center gap-2 border border-border-2 bg-surface-2 py-1.5 pl-3 pr-1.5 text-sm font-semibold text-fg">
                {reviewer.name}<Badge>{providerName}</Badge>
                <button type="button" className="grid h-7 w-7 place-items-center text-faint transition-colors hover:text-bad focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50" onClick={() => removeReviewer(reviewer.id)} disabled={reviewerMutation !== null} aria-label={`Remove ${reviewer.name}`}><X className="h-4 w-4" aria-hidden="true" /></button>
              </span>
            ))}</div> : <p className="text-sm text-muted">No reviewers are assigned on {providerName}.</p>) : <p className="text-sm text-faint">Fetch a merge request or pull request to manage its reviewers.</p>}
            <form className="mt-4 flex gap-2" onSubmit={addReviewer}>
              <div className="relative min-w-0 flex-1">
                <Input value={reviewerInput} onChange={(event) => { setReviewerInput(event.target.value); if (event.target.value.trim().length < 2) setReviewerCandidates([]); }} onBlur={() => window.setTimeout(() => setReviewerCandidates([]), 100)} placeholder="Search reviewer by name or handle" aria-label="Search reviewers" autoComplete="off" disabled={!mergeRequest || reviewerMutation !== null} />
                {reviewerSearching ? <span className="absolute right-3 top-1/2 -translate-y-1/2 font-mono text-[10px] text-faint">Searching…</span> : null}
                {availableReviewerCandidates.length ? <div className="absolute z-20 mt-1 max-h-64 w-full overflow-y-auto border border-border-2 bg-surface-2 shadow-[0_14px_38px_rgba(28,26,22,0.16)]" role="listbox" aria-label={`${providerName} reviewer suggestions`}>
                  {availableReviewerCandidates.map((candidate) => (
                    <button key={candidate.id} type="button" className="flex w-full items-center gap-3 border-b border-border px-3 py-2.5 text-left last:border-b-0 hover:bg-[var(--accent-soft)] focus-visible:outline-none focus-visible:bg-[var(--accent-soft)]" onMouseDown={(event) => event.preventDefault()} onClick={() => saveReviewer(candidate.username)} role="option" aria-selected="false">
                      <span className="grid h-8 w-8 shrink-0 place-items-center rounded-full bg-fg font-mono text-[10px] font-bold text-surface">{candidate.name.slice(0, 2).toUpperCase()}</span>
                      <span className="min-w-0"><span className="block truncate text-sm font-semibold text-fg">{candidate.name}</span><span className="block truncate font-mono text-[10px] text-muted">@{candidate.username}</span></span>
                    </button>
                  ))}
                </div> : null}
              </div>
              <Button type="submit" variant="secondary" disabled={!mergeRequest || !reviewerInput.trim() || reviewerMutation !== null}>{reviewerMutation === 'adding' ? 'Adding…' : 'Add'}</Button>
            </form>
            {mergeRequest ? <p className="mt-3 font-mono text-[10px] text-muted">Reviewer changes are saved to {providerName} immediately.</p> : null}
            {reviewerError ? <ErrorState className="mt-4" title="Could not update reviewers" error={reviewerError} /> : null}
              </div> : null}
            </div>
          </Step> : null}

          {stepKey === 'summary' ? (
            <section className="min-w-0 border border-border bg-surface p-5 sm:p-6">
              <div className="mb-5 flex gap-4">
                <span className="grid h-9 w-9 shrink-0 place-items-center bg-fg font-mono text-sm font-semibold text-surface">{maxStep}</span>
                <div>
                  <h2 className="font-display text-lg font-bold text-fg">Review and start</h2>
                  <p className="mt-1 text-xs text-muted">Confirm the selection below, then start the analysis.</p>
                </div>
              </div>
              <dl className="divide-y divide-border border-y border-border">
                <div className="py-3"><dt className="font-mono text-xs text-muted">Scope</dt><dd className="mt-1 text-sm font-semibold text-fg">{scope === 'group' ? group?.name || 'MR group' : mergeRequest ? `${mergeRequest.title}` : 'Single MR'}</dd>{scope === 'single' && mergeRequest ? <p className="mt-0.5 font-mono text-[10px] text-muted">{mergeRequest.repositoryPath} · {changeReference(mergeRequest)}</p> : null}</div>
                <div className="py-3"><dt className="font-mono text-xs text-muted">Workflow</dt><dd className="mt-1 text-sm font-semibold text-fg">{scope === 'group' ? 'Combined review' : 'Improve'}</dd></div>
                <div className="py-3"><dt className="font-mono text-xs text-muted">Harness</dt><dd className="mt-1 text-sm font-semibold text-fg">{selectedHarness?.name || harness}</dd></div>
                <div className="py-3"><dt className="font-mono text-xs text-muted">Model</dt><dd className="mt-1 break-all text-sm font-semibold text-fg">{executionReady ? selectedHarness?.models.find((option) => option.id === model)?.name || model || '—' : executionIssue}</dd></div>
                <div className="py-3"><dt className="font-mono text-xs text-muted">RFC</dt><dd className="mt-1 text-sm font-semibold text-fg">{contextLinks.some((item) => item.type === 'rfc') ? <a className="break-all font-mono text-xs text-accent-ink underline" href={contextLinks.find((item) => item.type === 'rfc').value} target="_blank" rel="noreferrer">{contextLinks.find((item) => item.type === 'rfc').value}</a> : <span className="text-muted">Not attached</span>}</dd></div>
                <div className="py-3"><dt className="font-mono text-xs text-muted">Jira tickets</dt><dd className="mt-1 text-sm font-semibold text-fg">{contextLinks.some((item) => item.type === 'jira') ? <div className="flex flex-wrap gap-1.5">{contextLinks.filter((item) => item.type === 'jira').map((item) => <span key={item.value} className="border border-border bg-surface-2 px-2 py-0.5 font-mono text-[10px] font-bold uppercase text-fg">{item.value}</span>)}</div> : <span className="text-muted">None attached</span>}</dd></div>
                <div className="py-3"><dt className="font-mono text-xs text-muted">Notes</dt><dd className="mt-1 text-sm font-semibold text-fg">{reviewContext.trim() ? <p className="line-clamp-3 whitespace-pre-wrap text-xs leading-5 text-muted">{reviewContext.trim()}</p> : <span className="text-muted">—</span>}</dd></div>
                {scope === 'single' ? <div className="py-3"><dt className="font-mono text-xs text-muted">Reviewers</dt><dd className="mt-1 text-sm font-semibold text-fg">{mergeRequest ? reviewers.length ? <div className="flex flex-wrap gap-1.5">{reviewers.map((reviewer) => <span key={reviewer.id} className="border border-border bg-surface-2 px-2 py-0.5 text-xs font-semibold text-fg">{reviewer.name}</span>)}</div> : `None assigned on ${providerName}` : '—'}</dd></div> : null}
              </dl>
              {previewPanel}
              <p className="mt-4 font-mono text-[10px] leading-4 text-muted">{scope === 'group' ? 'All member reviews and the combined review finish before findings are posted to each merge request or pull request.' : `Improve starts immediately and posts progress and suggestions directly on the ${providerName} ${mergeRequest?.provider === 'GITHUB' ? 'pull request' : 'merge request'}.`}</p>
              {status === 'start-error' ? <ErrorState className="mt-4" title="Could not start analysis" error={startErrorMessage(error)} action={runningRunId(error) ? <a className="mt-3 inline-block text-sm text-accent-ink hover:underline" href={historyRunHref(runningRunId(error))}>View running analysis</a> : null} /> : null}
            </section>
          ) : null}

          <div className="flex flex-wrap items-center justify-between gap-3">
            <Button variant="secondary" onClick={() => setStep((value) => Math.max(1, Math.min(value, maxStep) - 1))} disabled={currentStep === 1}><ArrowLeft className="h-4 w-4" aria-hidden="true" />Back</Button>
            {stepKey !== 'summary' ? <Button onClick={() => goToStep(currentStep + 1)} disabled={!targetReady}>Next<ArrowRight className="h-4 w-4" aria-hidden="true" /></Button> : (
              <div className="flex items-center gap-2">
                <Button variant="ghost" onClick={() => router.push('/queue')}>Cancel</Button>
                {unsupportedGroup ? <p className="font-mono text-xs text-bad">Group analysis needs every member on the same forge. Keep only GitLab merge requests or only GitHub pull requests in this group.</p> : null}
                <Button size="lg" onClick={start} disabled={!previewReady || !executionReady || !targetReady || unsupportedGroup || (scope === 'group' && group.members.length < 2) || status === 'starting'}>{status === 'starting' ? 'Starting analysis…' : 'Analyse'}</Button>
              </div>
            )}
          </div>
      </div>
    </div>
  );
}

const RUN_ID_PATTERN = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/i;

function runningRunId(error) {
  return error?.details?.details?.runId ?? (Number(error?.errorCode) === 3004 ? error.message?.match(RUN_ID_PATTERN)?.[0] : null);
}

function startErrorMessage(error) {
  if (error?.status >= 500 && (!error.message || error.message === 'Internal Server Error')) {
    return { message: 'Arnold hit an unexpected error while starting the analysis. Please try again; if it keeps failing, contact the Arnold team.' };
  }
  return error;
}

export default function AnalyzePage() {
  return <Suspense fallback={<LoadingState label="Loading analysis" />}><AnalyzeContent /></Suspense>;
}
