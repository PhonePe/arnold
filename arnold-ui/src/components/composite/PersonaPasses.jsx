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

export function PersonaPasses({ selection, members = [], onToggle, className = '', ...props }) {
  const group = selection.passes.some(({ passId }) => passId === 'combined');
  return <section className={`space-y-3 border border-border bg-surface p-4 ${className}`} {...props}>
    <h3 className="font-display font-bold">{onToggle ? 'Reviewers for this run' : 'Recorded reviewers'}</h3>
    {group ? <p className="text-sm"><strong>{selection.assignments} / {selection.assignmentLimit}</strong> specialist assignments across member and combined reviews.</p> : null}
    {selection.passes.map(({ passId, reviewers, count, limit }) => {
      const member = members.find((item) => (item.mergeRequestId || item.id) === passId);
      const label = passId === 'combined' ? 'Combined review' : member ? `${member.repositoryPath} · ${member.title}` : passId;
      return <div key={passId} className="border-t border-border pt-2">
        <h4 className="text-sm font-semibold">{label} · {count} / {limit} reviewers</h4>
        {reviewers.length === 0 ? <p className="text-xs text-muted">No specialist reviewers</p> : null}
        <ul className="divide-y divide-border">{reviewers.map(({ id, name, version, sources, excluded }) => <li key={id} className="flex flex-wrap items-center justify-between gap-2 py-2">
          <div className="text-sm">{name} <span className="font-mono text-xs">v{version}</span>{excluded ? ' · Skipped' : ''}
            <p className="text-xs text-muted">{sources.join(' · ')}</p>
          </div>
          {onToggle && !sources.includes('manual') ? <Button size="xs" variant="secondary" onClick={() => onToggle(id)}>{excluded ? 'Restore for this run' : 'Skip for this run'}</Button> : null}
        </li>)}</ul>
      </div>;
    })}
    {selection.violations.length ? <div role="alert" className="border border-bad p-3 text-sm text-bad">
      {selection.violations.map((message) => <p key={message}>{message}</p>)}
      <p>Skip an automatic reviewer or remove a manual pick to fit the limit.</p>
    </div> : null}
  </section>;
}
