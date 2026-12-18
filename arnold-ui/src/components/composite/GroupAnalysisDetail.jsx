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

import { useEffect, useState } from 'react';
import { useRouter } from 'next/navigation';
import { Play, RefreshCw } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { ErrorState } from '@/components/ui/ErrorState';
import { AnalysisFindings } from '@/components/composite/AnalysisFindings';
import { AnalysisRunDetail } from '@/components/composite/AnalysisRunDetail';
import { retryGroupAnalysis } from '@/lib/api';
import { mapTokenUsage } from '@/lib/contracts';
import { reuseAnalysisHref } from '@/lib/analysis-navigation.mjs';

function presentation(runStatus) {
  if (runStatus === 'partial') return { label: 'Partial', variant: 'warning', border: 'border-l-tertiary', progress: 'tertiary' };
  if (runStatus === 'stale') return { label: 'Stale', variant: 'warning', border: 'border-l-tertiary', progress: 'tertiary' };
  if (runStatus === 'failed') return { label: 'Failed', variant: 'error', border: 'border-l-bad', progress: 'error' };
  if (runStatus === 'completed') return { label: 'Completed', variant: 'success', border: 'border-l-ok', progress: 'success' };
  return { label: 'Running', variant: 'warning', border: 'border-l-tertiary', progress: 'tertiary' };
}

export function GroupAnalysisDetail({ run: current, onRefresh, detailError, className = '', ...props }) {
  const router = useRouter();
  const [error, setError] = useState(null);
  const [retrying, setRetrying] = useState(false);
  const finished = !['queued', 'running'].includes(current.runStatus);
  const state = presentation(current.runStatus);
  const publishedFindings = current.findings.filter((finding) => finding.publicationStatus === 'posted').length;
  const canRetry = ['partial', 'failed'].includes(current.runStatus) && !current.stale;

  async function retry() {
    setRetrying(true);
    setError(null);
    try {
      const retried = await retryGroupAnalysis(current.runId);
      onRefresh({ ...retried, invokedBy: retried.invokedBy ?? current.invokedBy });
    } catch (nextError) {
      setError(nextError);
    } finally {
      setRetrying(false);
    }
  }

  const pipeline = current.pipelineUrl
    ? <a href={current.pipelineUrl} className="text-accent-ink hover:underline" target="_blank" rel="noreferrer">{current.pipelineId} ↗</a>
    : (current.pipelineId || 'Starting…');

  return (
    <AnalysisRunDetail
      title={current.groupName}
      state={state}
      progressLabel="Findings published"
      progressValue={publishedFindings}
      progressMax={current.findings.length}
      personas={current.reviewPersonas}
      selection={current.personaSelection}
      members={current.members}
      usage={mapTokenUsage(current.usage)}
      metadata={[
        ['Type', 'MR group'],
        ['Run ID', current.runId],
        ['Pipeline', pipeline],
        ['Harness', current.execution?.harness || 'Deployment default'],
        ['Model', current.execution?.model || 'Deployment default'],
        ['Scope', `${current.members.length} MRs`],
        ['Started', new Date(current.createdAt).toLocaleString()],
        ['Updated', new Date(current.updatedAt).toLocaleString()],
      ]}
      notice={current.stale ? <p role="status" className="mt-4 border border-warn p-3 text-sm text-warn">These results are stale or could not be verified against the current group. They describe the saved revisions; start a new analysis for the current group.</p> : null}
      actions={<>
        {finished ? <Button className="w-full" variant="primary" onClick={() => router.push(reuseAnalysisHref(current))}><Play className="h-4 w-4" aria-hidden="true" />Reuse settings</Button> : null}
        {canRetry ? <>
          <Button className="w-full" variant="secondary" disabled={retrying} onClick={retry}><RefreshCw className="h-4 w-4" aria-hidden="true" />{retrying ? 'Starting…' : 'Retry analysis'}</Button>
          <p className="text-xs text-muted">Uses the original context and resumes saved reviews.</p>
        </> : null}
      </>}
      className={className}
      {...props}
    >
      <div className="mt-5">
        <p className="mb-2 font-mono text-[10px] uppercase tracking-[0.08em] text-faint">Merge requests</p>
        <div className="divide-y divide-border border-y border-border">{current.members.map((member) => <div key={member.mergeRequestId} className="py-3">
          <a className="text-sm font-semibold text-accent-ink" href={member.webUrl} target="_blank" rel="noreferrer">{member.repositoryPath} !{member.iid}</a>
          <p className="mt-1 text-sm text-fg">{member.title}</p>
          <p className="mt-1 font-mono text-xs text-muted">{member.headSha.slice(0, 8)} · {current.memberStatuses[member.mergeRequestId] || 'queued'}</p>
        </div>)}</div>
      </div>

      {current.detail ? <p className="mt-4 text-sm text-muted" role="status">{current.detail}</p> : null}

      <AnalysisFindings findings={current.findings} personas={current.reviewPersonas} contextForFinding={(finding) => {
        const member = current.members.find((item) => item.mergeRequestId === finding.mergeRequestId);
        return `${member.repositoryPath} !${member.iid}`;
      }} />

      {error || detailError ? <ErrorState className="mt-4" title="Could not update group analysis" error={error || detailError} /> : null}
    </AnalysisRunDetail>
  );
}
