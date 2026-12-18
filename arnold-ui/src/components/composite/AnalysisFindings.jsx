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
import { Markdown } from '@/components/ui/Markdown';

function groupFindings(findings, personas) {
  const names = new Map(personas.map((persona) => [persona.id, persona.name]));
  const groups = new Map();
  for (const finding of findings) {
    const key = finding.personaId || '';
    if (!groups.has(key)) groups.set(key, { key, name: key ? names.get(key) || key : 'General (Arnold)', findings: [] });
    groups.get(key).findings.push(finding);
  }
  return [...groups.values()].sort((left, right) => (!left.key) - (!right.key) || left.name.localeCompare(right.name));
}

export function AnalysisFindings({
  findings,
  personas = [],
  contextForFinding,
  className = '',
  ...props
}) {
  const groups = groupFindings(findings, personas);

  return (
    <div className={`mt-5 ${className}`} {...props}>
      <h3 className="font-display text-base font-semibold">Review comments</h3>
      {groups.map((group) => (
        <section key={group.key || 'general'} className="mt-4">
          <h4 className="text-sm font-semibold">{group.name} <span className="ml-1 font-mono text-xs text-muted">{group.findings.length}</span></h4>
          <div className="mt-2 grid gap-3">{group.findings.map((finding) => (
            <section key={finding.id} className="min-w-0 border border-border bg-surface-2 p-3">
              <p className="mb-2 break-all font-mono text-xs text-muted">{contextForFinding && `${contextForFinding(finding)} · `}{finding.filePath || 'General discussion'}{finding.newLine ? `:${finding.newLine}` : ''}</p>
              {finding.body?.length > 240 ? <details className="group/finding">
                <summary className="list-none cursor-pointer text-sm focus-visible:outline-accent">
                  <span className="mb-1 block whitespace-pre-line break-words group-open/finding:hidden">{finding.body.slice(0, 240).trimEnd()}…</span>
                  <span className="text-xs text-accent-ink group-open/finding:hidden">Read full finding</span>
                  <span className="hidden text-xs text-accent-ink group-open/finding:inline">Show preview</span>
                </summary>
                <Markdown>{finding.body}</Markdown>
              </details> : <Markdown>{finding.body}</Markdown>}
              <div className="mt-2 flex items-center gap-3">
                <Badge variant={finding.publicationStatus === 'posted' ? 'success' : 'warning'}>{finding.publicationStatus === 'unknown' ? 'Unconfirmed' : finding.publicationStatus}</Badge>
                {finding.commentUrl ? <a href={finding.commentUrl} className="text-sm text-accent-ink" target="_blank" rel="noreferrer">View comment</a> : null}
              </div>
            </section>
          ))}</div>
        </section>
      ))}
    </div>
  );
}
