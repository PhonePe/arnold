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
import { Button } from '@/components/ui/Button';
import { ErrorState } from '@/components/ui/ErrorState';
import { LoadingState } from '@/components/ui/LoadingState';
import { Badge } from '@/components/ui/Badge';
import { Input } from '@/components/ui/Input';
import { changeSubscription, fetchPersonas, fetchSubscriptions, fetchSubscriptionTargets } from '@/lib/api';

export const contributorNotice = 'Subscriptions use the latest published version at start. Contributors can change instructions or pause automatic use by unpublishing, without admin approval or notifications. Existing runs keep their recorded instructions.';
const selectClass = 'max-w-full border border-border bg-surface-2 p-2 text-sm text-fg';

export function usePersonaMembership(target) {
  const [membership, setMembership] = useState(null);
  const [busy, setBusy] = useState(null);
  const [error, setError] = useState(null);
  const [message, setMessage] = useState('');
  const [reload, setReload] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    fetchSubscriptions(target, { signal: controller.signal }).then((result) => {
      if (!controller.signal.aborted) setMembership(result);
    }).catch((failure) => { if (!controller.signal.aborted) setError(failure); });
    return () => controller.abort();
  }, [target, reload]);

  async function change(id, add, name) {
    setBusy(id);
    setError(null);
    setMessage('');
    try {
      setMembership(await changeSubscription(target, id, add));
      setMessage(`${name || 'Persona'} ${add ? 'subscribed' : 'unsubscribed'}.`);
    } catch (failure) { setError(failure); }
    finally { setBusy(null); }
  }

  return { membership, busy, error, message, change, retry: () => { setError(null); setReload(n => n + 1); } };
}

function MembershipEditor({ target, personas, state }) {
  const { membership, busy, error, message, change, retry } = state;
  const [query, setQuery] = useState('');
  const ids = target ? membership?.personaIds : membership;
  const inherited = membership?.inherited || {};
  const included = [...new Set([...(ids || []), ...Object.keys(inherited)])];
  const candidates = personas.filter(p => p.status === 'PUBLISHED' && !ids?.includes(p.id));
  const matches = candidates.filter(p => `${p.name} ${p.summary}`.toLowerCase().includes(query.trim().toLowerCase()));
  const affected = error?.details?.details?.affected;
  return <>
    {error ? <ErrorState title={ids ? 'Subscription not changed' : 'Could not load subscriptions'} error={error}
      action={affected ? <ul>{Object.entries(affected).map(([path, count]) => <li key={path}>{path}: {count} reviewers (limit {error.details.details.limit})</li>)}</ul> : null}
      onRetry={!ids ? retry : null} /> : null}
    {!ids && !error ? <LoadingState label="Loading subscriptions" /> : null}
    {ids ? <>
      <div className="border border-border bg-surface-2">
      <h3 className="flex items-center justify-between border-b border-border px-4 py-3 font-display font-semibold">
        Included by default <Badge>{included.length}</Badge>
      </h3>
      {!included.length ? <p className="p-4 text-sm text-muted">{target ? 'No default reviewers for this scope.' : 'No personal defaults yet.'} {candidates.length ? 'Subscribe below to include a reviewer automatically.' : ''}</p> : null}
      <ul className="divide-y divide-border">{included.map((id) => {
        const persona = personas.find((item) => item.id === id);
        return <li key={id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-sm">
          <div className="min-w-0 break-words"><strong>{persona?.name || 'Unavailable persona'}</strong>{persona?.status !== 'PUBLISHED' && <Badge className="ml-2" variant="warning">Paused</Badge>}
            {inherited[id]?.length ? <p className="text-xs text-muted">Inherited from {inherited[id].join(', ')}</p> : null}
          </div>
          {ids.includes(id) ? <Button variant="ghost" size="sm" disabled={!!busy} aria-label={`Unsubscribe from ${persona?.name || id}`} onClick={() => change(id, false, persona?.name)}>{busy === id ? 'Saving…' : 'Unsubscribe'}</Button> : <Badge>Inherited</Badge>}
        </li>;
      })}</ul></div>
      <div className="space-y-2"><h3 className="font-display font-semibold">Add a reviewer</h3>
        {candidates.length || query ? <Input aria-label="Find a reviewer" placeholder="Find a persona by name or focus" value={query} onChange={e => setQuery(e.target.value)} /> : null}
        {matches.length ? <ul className="divide-y divide-border border border-border">{matches.map(p =>
          <li key={p.id} className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
            <div className="min-w-0 flex-1"><strong className="text-sm">{p.name}</strong><p className="text-xs leading-5 text-muted">{p.summary}</p></div>
            <Button size="sm" variant="secondary" disabled={!!busy} aria-label={`Subscribe to ${p.name}`} onClick={() => change(p.id, true, p.name)}>{busy === p.id ? 'Saving…' : 'Subscribe'}</Button>
          </li>)}</ul> : <p className="text-sm text-muted">{query ? 'No matches. Try another name or focus.' : personas.some(p => p.status === 'PUBLISHED') ? 'You have added every published persona.' : 'No published personas yet. A persona must be published before it can be subscribed to.'}</p>}
      </div><span className="sr-only" role="status">{message}</span>
    </> : null}
  </>;
}

function SharedEditor({ target, personas }) {
  const state = usePersonaMembership(target);
  return <MembershipEditor target={target} personas={personas} state={state} />;
}

export function PersonaSubscriptions({ shared = false, personas, personalState, className = '', ...props }) {
  const [catalog, setCatalog] = useState(null);
  const [target, setTarget] = useState('');
  const [error, setError] = useState(null);
  const [reload, setReload] = useState(0);
  useEffect(() => {
    if (!shared) return;
    const controller = new AbortController();
    const options = { signal: controller.signal };
    Promise.all([fetchPersonas(options), fetchSubscriptionTargets(options)]).then(([personas, targets]) => {
      if (!controller.signal.aborted) setCatalog({ personas, targets });
    }).catch((failure) => { if (!controller.signal.aborted) setError(failure); });
    return () => controller.abort();
  }, [shared, reload]);
  const choices = shared ? catalog?.personas : personas;
  return <section className={`space-y-4 border border-border bg-surface p-5 ${className}`} {...props}>
    <h2 className="font-display text-lg font-bold">{shared ? 'Shared persona subscriptions' : 'My persona subscriptions'}</h2>
    <p className="max-w-prose text-sm text-muted">{shared ? 'Choose where reviewers apply. Namespace subscriptions also apply to projects underneath them.' : 'These personas join reviews you start. You can skip them for a single run without unsubscribing.'}</p>
    {shared ? <details className="text-sm text-muted"><summary className="cursor-pointer text-fg">Who controls these policies?</summary><p className="mt-2 max-w-prose">{contributorNotice}</p></details> : null}
    {error ? <ErrorState title="Could not load subscription options" error={error} onRetry={() => { setError(null); setReload(reload + 1); }} /> : null}
    {!choices && !error ? <LoadingState label="Loading subscription options" /> : null}
    {catalog && shared ? <label className="grid gap-1 text-sm font-medium">Project or namespace<select className={selectClass} value={target} onChange={(e) => setTarget(e.target.value)}>
      <option value="">{catalog.targets.length ? 'Select project or namespace' : 'No synchronized targets'}</option>
      {catalog.targets.map(({ key, path, kind }) => <option value={key} key={key}>{path} · {kind} · {key.split(':')[0]}</option>)}
    </select></label> : null}
    {choices && (shared ? target && <SharedEditor key={target} target={target} personas={choices} /> : <MembershipEditor personas={choices} state={personalState} />)}
  </section>;
}
