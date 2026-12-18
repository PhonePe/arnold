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

import { Badge } from '@/components/ui/Badge';
import { Overline } from '@/components/ui/Overline';
import { TokenUsageDetails } from '@/components/composite/TokenUsageDetails';
import { PersonaPasses } from '@/components/composite/PersonaPasses';
import { ProgressBar } from '@/components/ui/ProgressBar';
import { AnalysisFindings } from '@/components/composite/AnalysisFindings';

export function AnalysisRunDetail({
  title,
  state,
  findings,
  contextForFinding,
  outcome,
  elapsedSeconds,
  personas = [],
  selection,
  members,
  metadata = [],
  usage = null,
  notice,
  children,
  actions,
  className = '',
  ...props
}) {
  const published = findings.filter(finding => finding.publicationStatus === 'posted').length;
  return (
    <aside className={`flex min-h-0 flex-col border border-border border-l-[3px] bg-surface p-5 lg:overflow-y-auto ${state.border} ${className}`} {...props}>
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2"><Overline tone="faint">Selected run</Overline><Badge variant={state.variant}>{state.label}</Badge></div>
          <h2 className="mt-1 break-words font-display text-xl font-bold text-fg">{title}</h2>
        </div>
        {actions && <div className="flex max-w-[55%] flex-wrap items-center justify-end gap-2 text-right">{actions}</div>}
      </div>

      {notice}

      <div className="mt-5">
        <p className="mb-2 flex justify-between font-mono text-xs text-muted"><span>Findings published</span><span>{published}/{findings.length}</span></p>
        <ProgressBar aria-label="Findings published" value={published} max={Math.max(findings.length, 1)} color={state.progress} />
      </div>

      {selection ? <PersonaPasses className="mt-4" selection={selection} members={members} /> : personas.length ? <div className="mt-4">
        <Overline tone="faint">Review personas</Overline>
        <div className="mt-1 flex flex-wrap gap-1.5">{personas.map((persona) => <Badge key={`${persona.id}:${persona.version}`} variant="info" title={`${persona.name} v${persona.version}`}>{persona.name}</Badge>)}</div>
      </div> : null}

      <section className="mt-6 border-t border-border pt-4">
      <h3 className="font-display text-base font-semibold">Run details</h3>
      <dl className="mt-3 grid grid-cols-[repeat(auto-fit,minmax(min(100%,9rem),1fr))] gap-x-4 gap-y-3">
        {[...metadata, ...(Number.isFinite(elapsedSeconds) && elapsedSeconds >= 0 ? [['Duration', `${Math.floor(elapsedSeconds / 60)}m ${Math.floor(elapsedSeconds % 60)}s`]] : [])].map(([label, value]) => (
          <div key={label} className="min-w-0">
            <dt className="text-xs text-muted">{label}</dt>
            <dd className="mt-0.5 break-words text-sm text-fg">{value}</dd>
          </div>
        ))}
      </dl>
      </section>

      <TokenUsageDetails className="mt-5" usage={usage} hideSingleModel />

      {children}
      {outcome}
      {findings.length > 0 && <AnalysisFindings findings={findings} personas={personas} contextForFinding={contextForFinding} />}
    </aside>
  );
}
