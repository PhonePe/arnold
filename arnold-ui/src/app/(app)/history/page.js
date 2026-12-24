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
import { Play, RefreshCw, Search, SlidersHorizontal } from 'lucide-react';
import { Badge } from '@/components/ui/Badge';
import { Button } from '@/components/ui/Button';
import { ErrorState } from '@/components/ui/ErrorState';
import { Input } from '@/components/ui/Input';
import { LoadingState } from '@/components/ui/LoadingState';
import { Overline } from '@/components/ui/Overline';
import { UnavailableState } from '@/components/ui/UnavailableState';
import { fetchAnalyses, fetchAnalysis, fetchGroupAnalyses, fetchGroupAnalysis, fetchHistoryRun, fetchUsers } from '@/lib/api';
import { AnalysisFindings } from '@/components/composite/AnalysisFindings';
import { AnalysisRunDetail } from '@/components/composite/AnalysisRunDetail';
import { GroupAnalysisDetail } from '@/components/composite/GroupAnalysisDetail';
import { parseChangeRequestId } from '@/lib/contracts';
import { analysisHref, defaultHistoryInvoker, historyRunHref, reviewHrefFromChangeRequestId } from '@/lib/analysis-navigation.mjs';
import { advanceHistoryPage, detailRetryDelay, historyPageCursor, historyPageCursors, loadRunPages, mergeRunHistory, recentPageGap, sameRecentPage } from '@/lib/run-history.mjs';
import { useUser } from '@/components/layout/AppLayout';

const terminalStatuses = new Set(['completed', 'failed', 'partial', 'stale']);

function presentation(run) {
  if (run.stale || run.runStatus === 'stale') return { label: 'Stale', variant: 'warning', border: 'border-l-tertiary', progress: 'tertiary' };
  if (run.runStatus === 'partial') return { label: 'Partial', variant: 'warning', border: 'border-l-tertiary', progress: 'tertiary' };
  if (run.runStatus === 'failed' || run.analysisOutcome === 'FAILED') {
    return { label: 'Failed', variant: 'error', border: 'border-l-bad', progress: 'error' };
  }
  if (run.runStatus === 'completed') {
    return { label: 'Completed', variant: 'success', border: 'border-l-ok', progress: 'success' };
  }
  return { label: 'Running', variant: 'warning', border: 'border-l-tertiary', progress: 'tertiary' };
}

function mergeRequestLabel(run) {
  if (run.repositoryPath) return `${run.repositoryPath} !${parseChangeRequestId(run.changeRequestId).number}`;
  const { repositoryId, number } = parseChangeRequestId(run.changeRequestId);
  return `Project ${repositoryId} · MR !${number}`;
}

function runTitle(run) {
  if (run.groupId) return `${run.groupName} · ${run.members.length} MRs`;
  return run.title || mergeRequestLabel(run);
}

function runSearchText(run) {
  return `${run.runId} ${run.groupId ? run.groupName : `${run.title || ''} ${mergeRequestLabel(run)} ${run.changeRequestId}`} ${run.invokedBy || ''} ${run.pipelineId || ''}`.toLowerCase();
}

const RUN_SOURCES = [fetchAnalyses, fetchGroupAnalyses];
const SOURCE_LABELS = ['single MR', 'MR group'];
const RECENT_REFRESH_MS = 15_000;
const MAX_RECENT_REFRESH_MS = 120_000;
const DETAIL_REFRESH_MS = 4_000;
const MAX_DETAIL_REFRESH_MS = 60_000;
const MAX_AUTO_PAGES = 3;
const LIST_MERGE = { preferCurrentOnTie: true };

function matchesInvoker(run, invokerId) {
  return invokerId === 'all' || (invokerId !== null && run.invokedBy === invokerId);
}

function HistoryContent() {
  const router = useRouter();
  const searchParams = useSearchParams();
  const selectedRunId = searchParams.get('runId');
  const selectedChangeRequestId = searchParams.get('changeRequestId');
  const mineOnly = searchParams.get('invoker') === 'me';
  const [runs, setRuns] = useState(null);
  const [pages, setPages] = useState(() => RUN_SOURCES.map(() => ({ before: null, loading: true, autoPages: 0 })));
  const historyRequest = useRef(null);
  const snapshots = useRef([]);
  const loadingHistory = pages.some((page) => page.loading);
  const hasMore = pages.some((page) => !page.error && !page.loading && historyPageCursor(page) !== false);
  const failedSources = SOURCE_LABELS.filter((_, index) => pages[index].error);
  const [linkError, setLinkError] = useState(null);
  const [detailError, setDetailError] = useState(null);
  const [verifiedGroup, setVerifiedGroup] = useState(null);
  const linkedGroupDetail = useRef(null);
  const linkedTarget = selectedRunId || selectedChangeRequestId;
  const hasLinkedRun = (runs || []).some((run) => selectedRunId
    ? run.runId === selectedRunId
    : selectedChangeRequestId && run.changeRequestId === selectedChangeRequestId);
  const [query, setQuery] = useState('');
  const [status, setStatus] = useState('all');
  const currentUser = useUser();
  const [selectedInvokerId, setInvokerId] = useState(null);
  // Ordinary deep links may belong to anyone; the start flow explicitly requests the personal filter.
  const [openedViaLink] = useState(() => Boolean(selectedRunId || selectedChangeRequestId));
  const invokerId = selectedInvokerId ?? defaultHistoryInvoker({ mineOnly, openedViaLink, userId: currentUser?.id });
  const [users, setUsers] = useState(null);
  const [invokerOpen, setInvokerOpen] = useState(false);
  const [invokerQuery, setInvokerQuery] = useState('');
  const invokerDropdown = useRef(null);
  const [refreshToken, setRefreshToken] = useState(0);

  useEffect(() => {
    let cancelled = false;
    fetchUsers().then((list) => !cancelled && setUsers(list)).catch(() => !cancelled && setUsers([]));
    return () => { cancelled = true; };
  }, []);

  useEffect(() => {
    if (!invokerOpen) return undefined;
    function onDocClick(event) {
      if (invokerDropdown.current && !invokerDropdown.current.contains(event.target)) setInvokerOpen(false);
    }
    document.addEventListener('mousedown', onDocClick);
    return () => document.removeEventListener('mousedown', onDocClick);
  }, [invokerOpen]);

  const usersById = useMemo(() => new Map((users || []).map((user) => [user.id, user])), [users]);
  const invokerName = useCallback((run) => {
    const user = usersById.get(run.invokedBy);
    return user?.displayName || user?.email || run.invokedBy || 'Unknown';
  }, [usersById]);
  const normalizedInvokerQuery = invokerQuery.trim().toLowerCase();
  const matchingUsers = useMemo(() => (users || []).filter((user) => !normalizedInvokerQuery
    || `${user.displayName} ${user.email} ${user.username}`.toLowerCase().includes(normalizedInvokerQuery)), [users, normalizedInvokerQuery]);

  const loadPages = useCallback((cursors, signal) => {
    return loadRunPages(RUN_SOURCES, cursors, {
      signal,
      onPage: (index, { runs: incoming, before, error }) => {
        if (incoming) {
          if (cursors[index] === null) snapshots.current[index] = incoming;
          setRuns((current) => mergeRunHistory(current, incoming, LIST_MERGE));
        }
        setPages((current) => current.map((page, source) => source === index
          ? advanceHistoryPage(page, { before, error, runs: incoming }) : page));
      },
    });
  }, [setRuns, setPages]);

  useEffect(() => {
    const controller = new AbortController();
    historyRequest.current = controller;
    const firstPages = RUN_SOURCES.map(() => null);
    let delay = RECENT_REFRESH_MS;
    let timer;
    function schedule() {
      if (controller.signal.aborted) return;
      timer = window.setTimeout(async () => {
        if (!document.hidden) {
          let changed = false;
          await loadRunPages(RUN_SOURCES, firstPages, {
            signal: controller.signal,
            onPage: (index, { runs: incoming, before }) => {
              if (!incoming) return;
              const previous = snapshots.current[index];
              snapshots.current[index] = incoming;
              if (!sameRecentPage(previous, incoming)) {
                changed = true;
                setRuns((current) => mergeRunHistory(current, incoming, LIST_MERGE));
              }
              const gap = recentPageGap(previous, before);
              setPages((current) => {
                const page = current[index];
                const recovered = page.before === null && page.error;
                if (!gap && !recovered) return current;
                return current.map((entry, source) => source !== index ? entry : {
                  ...page,
                  ...(recovered ? { before, error: null } : null),
                  ...(gap ? { gaps: [...(page.gaps || []), gap] } : null),
                });
              });
            },
          });
          delay = changed ? RECENT_REFRESH_MS : Math.min(delay * 2, MAX_RECENT_REFRESH_MS);
        }
        schedule();
      }, delay);
    }
    loadPages(firstPages, controller.signal).then(schedule);
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [loadPages]);

  useEffect(() => {
    if (!linkedTarget || hasLinkedRun) return undefined;
    const controller = new AbortController();
    fetchHistoryRun({ runId: selectedRunId, changeRequestId: selectedChangeRequestId }, { signal: controller.signal })
      .then((run) => {
        if (controller.signal.aborted) return;
        if (run) {
          if (run.groupId) {
            linkedGroupDetail.current = run;
            setVerifiedGroup(run);
          }
          setRuns((current) => mergeRunHistory(current, [run]));
        } else setLinkError({ target: linkedTarget, error: { message: 'No analysis runs found for this change request.' } });
      })
      .catch((error) => {
        if (!controller.signal.aborted) setLinkError({ target: linkedTarget, error });
      });
    return () => controller.abort();
  }, [linkedTarget, hasLinkedRun, selectedRunId, selectedChangeRequestId, refreshToken]);

  const loadMore = useCallback((retry = false, auto = false) => {
    const cursors = historyPageCursors(pages, { retry, autoLimit: auto ? MAX_AUTO_PAGES : Infinity });
    if (cursors.every((before) => before === false)) return;
    setPages((current) => current.map((page, index) => cursors[index] === false ? page : {
      ...page, error: null, loading: true, loadingGap: Boolean(pages[index].gaps?.length), autoPages: page.autoPages + Number(auto),
    }));
    loadPages(cursors, historyRequest.current.signal);
  }, [loadPages, pages]);

  const filteredRuns = useMemo(() => {
    const normalizedQuery = query.trim().toLowerCase();
    return (runs || []).filter((run) => {
      const runStatus = presentation(run).label.toLowerCase();
      return (status === 'all' || runStatus === status)
        && matchesInvoker(run, invokerId)
        && (!normalizedQuery || `${runSearchText(run)} ${invokerName(run)}`.toLowerCase().includes(normalizedQuery));
    });
  }, [query, runs, status, invokerId, invokerName]);
  const autoEligible = pages.some((page) => !page.error && page.autoPages < MAX_AUTO_PAGES && historyPageCursor(page) !== false);
  const autoReady = historyPageCursors(pages, { autoLimit: MAX_AUTO_PAGES }).some((before) => before !== false);
  const autoLoading = !openedViaLink && selectedInvokerId === null && Boolean(currentUser?.id)
    && !query.trim() && status === 'all' && !filteredRuns.length && autoEligible;
  useEffect(() => {
    if (!autoLoading || !autoReady) return undefined;
    const timer = window.setTimeout(() => loadMore(false, true), 0);
    return () => window.clearTimeout(timer);
  }, [autoLoading, autoReady, loadMore]);

  const resolvingLink = linkedTarget && !hasLinkedRun;
  const selectedRun = resolvingLink ? null : filteredRuns.find((run) => run.runId === selectedRunId)
    || filteredRuns.find((run) => run.changeRequestId === selectedChangeRequestId)
    || filteredRuns[0];
  const selectedIsGroup = Boolean(selectedRun?.groupId);
  const selectedExecutionId = selectedIsGroup ? selectedRun.executionId : null;
  const matchingVerification = selectedIsGroup && verifiedGroup?.runId === selectedRun.runId
    && verifiedGroup.executionId === selectedExecutionId ? verifiedGroup : null;
  const selectedGroupDetail = matchingVerification
    ? { ...(matchingVerification.updatedAt > selectedRun.updatedAt ? matchingVerification : selectedRun),
        stale: selectedRun.stale || matchingVerification.stale,
        detail: matchingVerification.updatedAt >= selectedRun.updatedAt ? matchingVerification.detail : selectedRun.detail }
    : selectedRun;
  const detailRunId = selectedRun && (selectedIsGroup || !terminalStatuses.has(selectedRun.runStatus)) ? selectedRun.runId : null;
  const currentLinkError = resolvingLink && linkError?.target === linkedTarget ? linkError.error : null;
  const currentDetailError = detailError?.runId === detailRunId ? detailError?.error : null;
  const activeFilterCount = (status !== 'all' ? 1 : 0) + (invokerId !== 'all' ? 1 : 0);

  useEffect(() => {
    if (!detailRunId) return undefined;
    const controller = new AbortController();
    let verify = selectedIsGroup;
    let delay = DETAIL_REFRESH_MS;
    let timer;
    const schedule = () => { timer = window.setTimeout(refresh, delay); };
    async function refresh() {
      if (!document.hidden) {
        try {
          const options = { signal: controller.signal };
          if (selectedIsGroup) {
            if (!verify) {
              const summary = await fetchGroupAnalysis(detailRunId, { ...options, verifyRevisions: false });
              if (controller.signal.aborted) return;
              setRuns((current) => mergeRunHistory(current, [summary], LIST_MERGE));
              if (summary.executionId !== selectedExecutionId) return;
              verify = terminalStatuses.has(summary.runStatus);
            }
            if (verify) {
              const run = await fetchGroupAnalysis(detailRunId, options);
              if (controller.signal.aborted) return;
              setVerifiedGroup(run);
              verify = false;
              if (terminalStatuses.has(run.runStatus)) {
                setDetailError(null);
                return;
              }
            }
          } else {
            const run = await fetchAnalysis(detailRunId, options);
            if (controller.signal.aborted) return;
            setRuns((current) => mergeRunHistory(current, [run]));
            if (terminalStatuses.has(run.runStatus)) return;
          }
          delay = DETAIL_REFRESH_MS;
          setDetailError(null);
        } catch (error) {
          if (controller.signal.aborted) return;
          setDetailError({ runId: detailRunId, error });
          delay = detailRetryDelay(error?.status, delay, MAX_DETAIL_REFRESH_MS);
          if (delay === null) return;
        }
      }
      schedule();
    }
    const linkedDetail = linkedGroupDetail.current;
    if (selectedIsGroup && linkedDetail?.runId === detailRunId && linkedDetail.executionId === selectedExecutionId) {
      linkedGroupDetail.current = null;
      verify = false;
      if (!terminalStatuses.has(linkedDetail.runStatus)) schedule();
    } else if (selectedIsGroup) void refresh();
    else schedule();
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [detailRunId, selectedIsGroup, selectedExecutionId]);

  function selectRun(runId) {
    router.replace(historyRunHref(runId, mineOnly), { scroll: false });
  }

  function retryLink() {
    setLinkError(null);
    setRefreshToken((value) => value + 1);
  }

  return (
    <div className="mx-auto flex max-w-[1400px] flex-1 flex-col min-h-0 lg:h-full">
      <div className="mb-6 flex flex-wrap items-end justify-between gap-4">
        <div>
          <Overline>Analysis records</Overline>
          <h1 className="mt-1 font-display text-[clamp(30px,4vw,42px)] font-bold leading-[1.05] tracking-[-0.02em] text-fg">Analysis history</h1>
          <p className="mt-2 text-[15px] text-muted">Track Improve runs and open completed reviews.</p>
        </div>
        <Button onClick={() => router.push('/analyze')}><Play className="h-4 w-4" aria-hidden="true" />Run analysis</Button>
      </div>

      {!runs?.length && !currentLinkError && (loadingHistory || resolvingLink) ? <LoadingState label={resolvingLink ? 'Loading linked analysis' : 'Loading analysis history'} /> : null}
      {failedSources.length ? (
        <ErrorState
          className="mb-4 shrink-0"
          title={!runs?.length && failedSources.length === RUN_SOURCES.length ? 'Could not load analysis history' : 'Some analysis runs could not be loaded'}
          error={{ message: `Unavailable: ${failedSources.join(' and ')} history.` }}
          onRetry={() => loadMore(true)}
        />
      ) : null}
      {currentLinkError && !runs?.length ? <ErrorState title="Could not open linked analysis" error={currentLinkError} onRetry={retryLink} /> : null}
      {runs?.length === 0 && !resolvingLink && !loadingHistory && !failedSources.length ? <UnavailableState title="No analysis runs yet" description="Run Clio Improve on a synchronized change request to create the first record." /> : null}

      {runs?.length ? (
        <div className="grid min-h-0 flex-1 items-stretch gap-5 self-start lg:grid-cols-[minmax(0,1.45fr)_minmax(300px,0.75fr)] lg:self-stretch">
          {resolvingLink ? (
            currentLinkError ? <ErrorState title="Could not open linked analysis" error={currentLinkError} onRetry={retryLink} /> : <LoadingState label="Loading linked analysis" />
          ) : null}
          {selectedIsGroup ? <GroupAnalysisDetail key={selectedRun.runId} run={selectedGroupDetail}
            detailError={currentDetailError}
            onRefresh={(run) => setRuns((current) => mergeRunHistory(current, [run]))} /> : selectedRun ? <RunDetail run={selectedRun} detailError={currentDetailError} onRunAgain={() => router.push(analysisHref(
            selectedRun.changeRequestId,
            selectedRun.reviewPersonas.map((persona) => persona.id),
            selectedRun.execution,
          ))} onOpenReview={() => {
            router.push(reviewHrefFromChangeRequestId(selectedRun.changeRequestId, selectedRun.runId));
          }} /> : null}
          <section className="flex min-h-0 flex-col border border-border bg-surface lg:overflow-hidden">
            <div className="flex shrink-0 items-center gap-3 border-b border-border p-4">
              <label className="relative min-w-0 flex-1">
                <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-faint" aria-hidden="true" />
                <Input className="pl-9" value={query} onChange={(event) => setQuery(event.target.value)} placeholder="Search run, project, title, group, or user" aria-label="Search analysis history" />
              </label>
              <div ref={invokerDropdown} className="relative">
                <Button variant="secondary" size="sm" aria-expanded={invokerOpen} aria-haspopup="dialog" onClick={() => { setInvokerOpen((open) => !open); setInvokerQuery(''); }}>
                  <SlidersHorizontal className="h-4 w-4" aria-hidden="true" />Filters{activeFilterCount ? ` · ${activeFilterCount}` : ''}
                </Button>
                {invokerOpen ? (
                  <div role="dialog" aria-label="Filters" className="absolute right-0 z-20 mt-1 w-72 border border-border-2 bg-surface-2 p-3 shadow-lg">
                    <p className="font-mono text-[10px] uppercase tracking-[0.08em] text-faint">Status</p>
                    <select className="mt-1 mb-4 h-9 w-full border border-border bg-surface px-3 font-mono text-xs text-fg focus-visible:border-accent focus-visible:outline-none" value={status} onChange={(event) => setStatus(event.target.value)} aria-label="Filter analysis status">
                      <option value="all">All statuses</option>
                      <option value="running">Running</option>
                      <option value="completed">Completed</option>
                      <option value="failed">Failed</option>
                      <option value="partial">Partial</option>
                      <option value="stale">Stale</option>
                    </select>
                    <p className="font-mono text-[10px] uppercase tracking-[0.08em] text-faint">Triggered by</p>
                    <input type="text" className="mt-1 h-9 w-full border border-border bg-surface px-3 text-[13px] text-fg placeholder:text-faint focus-visible:border-accent focus-visible:outline-none" placeholder="Search people…" value={invokerQuery} autoComplete="off" aria-label="Search users" onChange={(event) => setInvokerQuery(event.target.value)} />
                    <div className="mt-1 max-h-48 overflow-y-auto">
                      <button type="button" className={`block w-full px-2 py-1.5 text-left font-mono text-xs text-fg hover:bg-surface ${invokerId === 'all' ? 'bg-surface' : ''}`} onClick={() => setInvokerId('all')}>All users</button>
                      {matchingUsers.map((user) => (
                        <button key={user.id} type="button" className={`block w-full px-2 py-1.5 text-left hover:bg-surface ${invokerId === user.id ? 'bg-surface' : ''}`} onClick={() => setInvokerId(user.id)}>
                          <span className="block truncate text-sm text-fg">{user.displayName || user.username || user.email}</span>
                          <span className="block truncate font-mono text-[10px] text-muted">{user.email}</span>
                        </button>
                      ))}
                      {matchingUsers.length === 0 ? <p role="status" className="px-2 py-1.5 text-sm text-muted">No matching people.</p> : null}
                    </div>
                  </div>
                ) : null}
              </div>
            </div>
            <div className="grid shrink-0 grid-cols-[minmax(0,1fr)_110px] border-b border-border bg-surface-2 px-4 py-2 font-mono text-[10px] uppercase tracking-[0.08em] text-faint sm:grid-cols-[minmax(0,1fr)_95px_85px]">
              <span>Merge request / run</span><span>Status</span><span className="hidden sm:block">Started</span>
            </div>
            <div className="min-h-0 flex-1 divide-y divide-border lg:overflow-y-auto">
              {filteredRuns.map((run) => {
                const state = presentation(run);
                const started = new Date(run.createdAt);
                return (
                  <button key={run.runId} type="button" onClick={() => selectRun(run.runId)} className={`grid w-full grid-cols-[minmax(0,1fr)_110px] items-center border-l-[3px] px-4 py-3 text-left transition-colors hover:bg-surface-2 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ring sm:grid-cols-[minmax(0,1fr)_95px_85px] ${state.border} ${selectedRun?.runId === run.runId ? 'bg-[var(--accent-soft)]' : ''}`}>
                    <span className="min-w-0"><span className="block truncate text-sm font-semibold text-fg">{runTitle(run)}</span><span className="mt-1 flex items-center gap-2 truncate font-mono text-[10px] text-faint"><span className="truncate">{run.runId}</span>{run.invokedBy ? <span className="text-muted">by {invokerName(run)}</span> : null}</span></span>
                    <Badge className="w-fit" variant={state.variant}>{state.label}</Badge>
                    <span className="hidden font-mono text-[11px] leading-tight text-muted sm:block">{started.toLocaleDateString()}<br />{started.toLocaleTimeString()}</span>
                  </button>
                );
              })}
              {autoLoading ? <LoadingState label="Looking for your analysis runs" /> : filteredRuns.length === 0 ? <p className="p-8 text-center text-sm text-muted">{invokerId === null
                ? 'Your account is not available yet. Choose All users to see every run.'
                : hasMore ? 'No loaded runs match these filters. Load more to check older runs.' : 'No runs match these filters.'}</p> : null}
            </div>
            {hasMore || loadingHistory ? (
              <div className="shrink-0 border-t border-border p-3">
                <Button className="w-full" variant="secondary" disabled={!hasMore} onClick={() => loadMore()}>
                  {hasMore ? 'Load more' : 'Loading…'}
                </Button>
              </div>
            ) : null}
          </section>
        </div>
      ) : null}
    </div>
  );
}

function RunDetail({ run, detailError, onOpenReview, onRunAgain }) {
  const state = presentation(run);
  const complete = terminalStatuses.has(run.runStatus);
  const publishedFindings = run.findings.filter((finding) => finding.publicationStatus === 'posted').length;
  const pipeline = run.pipelineUrl
    ? <a href={run.pipelineUrl} className="text-accent-ink hover:underline" target="_blank" rel="noreferrer">{run.pipelineId} ↗</a>
    : (run.pipelineId || 'Starting…');
  return (
    <AnalysisRunDetail
      title={mergeRequestLabel(run)}
      state={state}
      progressLabel="Findings published"
      progressValue={publishedFindings}
      progressMax={run.findings.length}
      personas={run.reviewPersonas}
      usage={run.usage}
      metadata={[
        ['Type', 'Single MR'],
        ['Run ID', run.runId],
        ['Pipeline', pipeline],
        ['Harness', run.execution?.harness || 'Deployment default'],
        ['Model', run.execution?.model || 'Deployment default'],
        ['Scope', '1 MR'],
        ['Personas', `${run.completedPersonas}/${run.personaIds.length} completed`],
        ['Review state', run.reviewState.replaceAll('_', ' ')],
        ['Started', new Date(run.createdAt).toLocaleString()],
        ['Updated', new Date(run.updatedAt).toLocaleString()],
      ]}
      actions={<>
        <Button className="w-full" variant={complete ? 'primary' : 'secondary'} onClick={onOpenReview}>{complete ? 'Open review' : <><RefreshCw className="h-4 w-4" aria-hidden="true" />View live review</>}</Button>
        {complete ? <Button className="w-full" variant="secondary" onClick={onRunAgain}><Play className="h-4 w-4" aria-hidden="true" />{state.label === 'Failed' ? 'Retry analysis' : 'Run analysis again'}</Button> : null}
      </>}
    >
      {run.outcomeDetail ? <p className={`mt-4 border border-border bg-surface-2 p-3 text-sm leading-5 ${state.variant === 'error' ? 'text-bad' : 'text-muted'}`}>{run.outcomeDetail}</p> : null}
      <AnalysisFindings findings={run.findings} personas={run.reviewPersonas} contextForFinding={() => mergeRequestLabel(run)} />
      {detailError ? <ErrorState className="mt-4" title="Could not update analysis" error={detailError} /> : null}
    </AnalysisRunDetail>
  );
}

export default function HistoryPage() {
  return <Suspense fallback={<LoadingState label="Loading history" />}><HistoryContent /></Suspense>;
}
