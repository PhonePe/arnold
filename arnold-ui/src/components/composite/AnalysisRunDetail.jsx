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
import { ProgressBar } from '@/components/ui/ProgressBar';
import { TokenUsageDetails } from '@/components/composite/TokenUsageDetails';
import { PersonaPasses } from '@/components/composite/PersonaPasses';

export function AnalysisRunDetail({
  title,
  state,
  progressLabel,
  progressValue,
  progressMax,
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
  return (
    <aside className={`flex min-h-0 flex-col border border-border border-l-[3px] bg-surface p-5 lg:overflow-y-auto ${state.border} ${className}`} {...props}>
      <div className="flex items-start justify-between gap-3">
        <div><Overline tone="faint">Selected run</Overline><h2 className="mt-1 font-display text-xl font-bold text-fg">{title}</h2></div>
        <Badge variant={state.variant}>{state.label}</Badge>
      </div>

      {notice}

      <div className="mt-5">
        <div className="mb-2 flex justify-between font-mono text-[11px] text-muted"><span>{progressLabel}</span><span>{progressValue}/{progressMax}</span></div>
        <ProgressBar value={progressValue} max={Math.max(progressMax, 1)} color={state.progress} />
      </div>

      {selection ? <PersonaPasses className="mt-4" selection={selection} members={members} /> : personas.length ? <div className="mt-4">
        <p className="mb-2 font-mono text-[10px] uppercase tracking-[0.08em] text-faint">Review personas</p>
        <div className="flex flex-wrap gap-2">{personas.map((persona) => <Badge key={`${persona.id}:${persona.version}`} variant="info">{persona.name} v{persona.version}</Badge>)}</div>
      </div> : null}

      <dl className="mt-5 divide-y divide-border border-y border-border">
        {metadata.map(([label, value]) => (
          <div key={label} className="grid grid-cols-[90px_minmax(0,1fr)] gap-3 py-3">
            <dt className="font-mono text-[10px] uppercase tracking-[0.06em] text-faint">{label}</dt>
            <dd className="break-all font-mono text-xs text-fg">{value}</dd>
          </div>
        ))}
      </dl>

      <TokenUsageDetails className="mt-4" usage={usage} />

      {children}
      {actions ? <div className="mt-5 grid gap-2">{actions}</div> : null}
    </aside>
  );
}
