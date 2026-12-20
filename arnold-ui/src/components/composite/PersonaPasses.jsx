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

import { Button } from '@/components/ui/Button';
import { Badge } from '@/components/ui/Badge';
import { parseChangeRequestId } from '@/lib/contracts';

export function PersonaPasses({ selection, members = [], onToggle, updating = false, className = '', ...props }) {
  const group = selection.passes.some(({ passId }) => passId === 'combined');
  if (!onToggle) {
    const applied = new Map(selection.passes.flatMap(pass => pass.reviewers.filter(p => !p.excluded).map(p => [p.id, p])));
    return <details className={`group/personas ${className}`} {...props}>
      <summary className="w-fit cursor-pointer list-none text-muted focus-visible:outline-accent" title="Show or hide recorded persona details">
        <span className="font-mono text-[10px] uppercase tracking-[0.08em]">Review personas</span>
        <span className="mt-1 flex flex-wrap gap-1.5 group-open/personas:hidden">{applied.size ? Array.from(applied.values(), p =>
          <Badge key={p.id} variant="info">{p.name}</Badge>) : <span className="text-xs">General review only</span>}</span>
      </summary>
      {group && <p className="mt-2 text-xs text-muted">{selection.assignments} persona assignments across member and combined reviews.</p>}
      {selection.passes.map(({ passId, reviewers }) => {
        const member = members.find(item => item.mergeRequestId === passId);
        const change = member && parseChangeRequestId(passId);
        const rows = new Map();
        for (const reviewer of reviewers) {
          const sources = reviewer.sources.map(source => source === 'manual' ? 'Manual pick' : source === 'personal' ? 'Personal' : source.charAt(0).toUpperCase() + source.slice(1)).sort().join(' · ');
          const label = reviewer.excluded ? 'Skipped' : sources || 'Applied';
          if (!rows.has(label)) rows.set(label, []);
          rows.get(label).push({...reviewer, skippedSources: reviewer.excluded && sources});
        }
        return <div key={passId} className="mt-3">
          {group && <h4 className="text-sm font-semibold">{change ? `${member.repositoryPath} ${change.provider === 'GITHUB' ? '#' : '!'}${change.number}` : passId === 'combined' ? 'Combined review' : 'Member review'}</h4>}
          {!reviewers.length && <p className="text-xs text-muted">General review only</p>}
          <dl>{Array.from(rows, ([label, entries]) => <div key={label} className="grid gap-1 py-1 sm:grid-cols-[minmax(7rem,1fr)_3fr] sm:items-baseline sm:gap-3">
            <dt className="break-words text-xs text-muted">{label}</dt>
            <dd className="flex min-w-0 flex-wrap gap-1.5">{entries.map(p => <span className="max-w-full break-words border border-border bg-surface-2 px-2 py-1 text-sm" key={p.id}>{p.name} <span className="text-xs text-muted">v{p.version}{p.skippedSources && ` (${p.skippedSources})`}</span></span>)}</dd>
          </div>)}</dl>
        </div>;
      })}
    </details>;
  }
  const passes = <>
    {onToggle && group ? <p className="text-sm text-muted">Skipping a persona removes it from every pass in this run, not from your subscriptions.</p> : null}
    {group ? <p className="text-sm"><strong>{selection.assignments} / {selection.assignmentLimit}</strong> persona assignments across member and combined reviews.</p> : null}
    {selection.passes.map(({ passId, reviewers, count, limit }) => {
      const member = members.find((item) => (item.mergeRequestId || item.id) === passId);
      const label = passId === 'combined' ? 'Combined review' : member ? `${member.repositoryPath} · ${member.title}` : passId;
      return <div key={passId} className="border-t border-border pt-2">
        <h4 className="text-sm font-semibold">{label} · {count} / {limit} personas</h4>
        {reviewers.length === 0 ? <p className="mt-1 text-sm text-muted">General review only. No specialist personas selected.</p> : null}
        <ul className="divide-y divide-border">{reviewers.map(({ id, name, version, sources, excluded }) => <li key={id} className="flex flex-wrap items-center justify-between gap-2 py-2">
          <div className="min-w-0 space-y-1 text-sm"><strong className={excluded ? 'text-muted line-through' : 'text-fg'}>{name}</strong> <span className="font-mono text-xs text-muted">v{version}</span>{excluded && <Badge className="ml-1">Skipped</Badge>}
            <p className="break-words text-xs text-muted">{sources.map(source => source === 'manual' ? 'Picked for this run' : source === 'personal' ? 'Your subscription' : source.charAt(0).toUpperCase() + source.slice(1)).join(' · ')}</p>
          </div>
          {onToggle && !sources.includes('manual') ? <Button size="sm" variant="secondary" disabled={updating} aria-label={`${excluded ? 'Restore' : 'Skip'} ${name} for this run`} onClick={() => onToggle(id)}>{excluded ? 'Restore' : 'Skip this run'}</Button> : null}
        </li>)}</ul>
      </div>;
    })}
    {selection.warnings?.length ? <div role="status" className="border border-warn p-3 text-sm text-fg">
      {selection.warnings.map((message) => <p key={message}>{message}</p>)}
    </div> : null}
    {selection.violations.length ? <div role="alert" className="border border-bad p-3 text-sm text-bad">
      {selection.violations.map((message) => <p key={message}>{message}</p>)}
      <p>Skip an automatic persona or remove a manual pick to fit the limit.</p>
    </div> : null}
  </>;

  return <section className={`space-y-3 border border-border bg-surface p-4 ${className}`} {...props}>
    <div className="flex flex-wrap items-baseline justify-between gap-2"><h3 className="font-display text-lg font-bold">Personas for this run</h3>
      <span role="status" className="font-mono text-xs text-muted">{updating ? 'Updating preview…' : `${selection.assignments} persona assignment${selection.assignments === 1 ? '' : 's'}`}</span></div>
    {passes}
  </section>;
}
