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
import { BookmarkCheck, FolderGit2, Layers, Plus, Search } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { ErrorState } from '@/components/ui/ErrorState';
import { LoadingState } from '@/components/ui/LoadingState';
import { Badge } from '@/components/ui/Badge';
import { Input } from '@/components/ui/Input';
import { Overline } from '@/components/ui/Overline';
import { changeSubscription, fetchPersonas, fetchSubscriptions, fetchSubscriptionTargets } from '@/lib/api';

export const contributorNotice = 'Subscriptions use the latest published version at start. Contributors can change instructions or pause automatic use by unpublishing, without admin approval or notifications. Existing runs keep their recorded instructions.';

function SearchBox({ value, onChange, label }) {
  return <label className="relative block">
    <Search aria-hidden="true" className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted" />
    <Input type="search" className="pl-9" aria-label={label} placeholder={label} value={value} onChange={e => onChange(e.target.value)} />
  </label>;
}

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
  const subscribed = <section key="subscribed" className="min-w-0 border border-border bg-surface">
      <h3 className="flex items-center gap-2 border-b border-border px-4 py-3 font-display font-bold">
        <BookmarkCheck aria-hidden="true" className="h-4 w-4 text-accent-ink" /> Subscribed <Badge>{included.length}</Badge>
      </h3>
      {!included.length ? <p className="p-4 text-sm text-muted">{target ? 'No subscriptions for this scope yet.' : 'No personal subscriptions yet.'} Choose an available persona to include it automatically.</p> : null}
      <ul className="divide-y divide-border">{included.map((id) => {
        const persona = personas.find((item) => item.id === id);
        return <li key={id} className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-sm">
          <div className="min-w-0 flex-1 basis-40 break-words"><strong>{persona?.name || 'Unavailable persona'}</strong>{persona?.status !== 'PUBLISHED' && <Badge className="ml-2" variant="warning">Paused</Badge>}
            {persona?.summary && <p className="mt-1 text-xs leading-5 text-muted">{persona.summary}</p>}
            {inherited[id]?.length ? <p className="text-xs text-muted">Inherited from {inherited[id].join(', ')}</p> : null}
          </div>
          {ids.includes(id) ? <Button variant="ghost" size="sm" disabled={!!busy} aria-label={`Unsubscribe from ${persona?.name || id}`} onClick={() => change(id, false, persona?.name)}>{busy === id ? 'Saving…' : 'Unsubscribe'}</Button> : <Badge>Inherited</Badge>}
        </li>;
      })}</ul></section>;
  const available = <section key="available" className="min-w-0 border border-border bg-surface"><h3 className="flex items-center gap-2 border-b border-border px-4 py-3 font-display font-bold"><Layers aria-hidden="true" className="h-4 w-4 text-muted" />Available personas <Badge>{matches.length}</Badge></h3>
        {candidates.length > 0 && <div className="border-b border-border p-3"><SearchBox label="Search by name or focus" value={query} onChange={setQuery} /></div>}
        {matches.length ? <ul className="divide-y divide-border">{matches.map(p =>
          <li key={p.id} className="flex flex-wrap items-center justify-between gap-3 px-4 py-3">
            <div className="min-w-0 flex-1"><strong className="text-sm">{p.name}</strong><p className="text-xs leading-5 text-muted">{p.summary}</p></div>
            <Button size="sm" variant="secondary" disabled={!!busy} aria-label={`Subscribe to ${p.name}${inherited[p.id]?.length ? ' directly at this scope' : ''}`} onClick={() => change(p.id, true, p.name)}><Plus aria-hidden="true" className="h-3.5 w-3.5" />{busy === p.id ? 'Saving…' : inherited[p.id]?.length ? 'Add directly' : 'Subscribe'}</Button>
          </li>)}</ul> : <p className="p-4 text-sm text-muted">{candidates.length ? 'No matches. Try another name or focus.' : personas.some(p => p.status === 'PUBLISHED') ? 'All published personas are subscribed.' : 'No published personas are available yet.'}</p>}
      </section>;
  return <>
    {error ? <ErrorState title={ids ? 'Subscription not changed' : 'Could not load subscriptions'} error={error}
      action={affected ? <ul>{Object.entries(affected).map(([path, count]) => <li key={path}>{path}: {count} personas (limit {error.details.details.limit})</li>)}</ul> : null}
      onRetry={!ids ? retry : null} /> : null}
    {!ids && !error ? <LoadingState label="Loading subscriptions" /> : null}
    {ids ? <div className={`grid items-start gap-4 ${target ? 'xl:grid-cols-2' : 'lg:grid-cols-2'}`}>
      {target ? [subscribed, available] : [available, subscribed]}
    </div> : null}
    <p role="status" className="text-xs text-muted empty:hidden">{message}</p>
  </>;
}

function SharedEditor({ target, personas }) {
  const state = usePersonaMembership(target);
  return <MembershipEditor target={target} personas={personas} state={state} />;
}

export function PersonaSubscriptions({ shared = false, personas, personalState, className = '', ...props }) {
  const [catalog, setCatalog] = useState(null);
  const [target, setTarget] = useState('');
  const [scopeQuery, setScopeQuery] = useState('');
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
  const selected = catalog?.targets.find(t => t.key === target);
  const targets = catalog?.targets.filter(t => `${t.path} ${t.kind} ${t.key.split(':')[0]}`.toLowerCase().includes(scopeQuery.trim().toLowerCase()));
  return <section className={`grid gap-5 ${className}`} {...props}>
    <header>
      <Overline>{shared ? 'Administration / Review defaults' : 'Personal / Review defaults'}</Overline>
      <h2 className="mt-1 font-display text-2xl font-bold">{shared ? 'Shared persona subscriptions' : 'My subscriptions'}</h2>
      <p className="mt-1 max-w-prose text-sm leading-6 text-muted">{shared ? 'Set default personas for a project or a whole namespace.' : 'These personas are preselected for reviews you start. Skip one in Run Analysis without unsubscribing.'}</p>
    </header>
    {error ? <ErrorState title="Could not load subscription options" error={error} onRetry={() => { setError(null); setReload(reload + 1); }} /> : null}
    {!choices && !error ? <LoadingState label="Loading subscription options" /> : null}
    {catalog && shared && <div className="grid items-start gap-4 lg:grid-cols-[minmax(15rem,0.8fr)_minmax(0,2fr)]">
      <section className="min-w-0 border border-border bg-surface">
        <div className="grid gap-3 border-b border-border p-4">
          <h3 className="font-display font-bold">Projects &amp; namespaces</h3>
          <SearchBox label="Find a project or namespace" value={scopeQuery} onChange={setScopeQuery} />
        </div>
        {targets.length ? <ul className="max-h-72 divide-y divide-border overflow-y-auto lg:max-h-96">{targets.map(({ key, path, kind }) => (
          <li key={key}><button type="button" aria-pressed={key === target} onClick={() => setTarget(key)}
            className={`w-full border-l-2 px-4 py-2.5 text-left hover:bg-[var(--ink-wash)] focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-accent ${key === target ? 'border-accent bg-[var(--accent-soft)]' : 'border-transparent'}`}>
            <span className="block break-all text-sm font-semibold">{path}</span>
            <span className="font-mono text-[11px] uppercase text-muted">{key.split(':')[0]} · {kind}</span>
          </button></li>
        ))}</ul> : <p className="p-4 text-sm text-muted">{catalog.targets.length ? 'No matching scopes. Try another name.' : 'No synchronized projects or namespaces yet.'}</p>}
      </section>
      <div className="grid min-w-0 gap-4">
        {selected ? <>
          <header className="border-l-2 border-accent pl-4"><Overline tone="muted">{selected.kind} defaults</Overline><h3 className="break-all font-display text-xl font-bold">{selected.path}</h3></header>
          <SharedEditor key={target} target={target} personas={choices} />
        </> : <div className="flex flex-col items-start gap-2 border border-border bg-surface p-6">
          <FolderGit2 aria-hidden="true" className="h-6 w-6 text-accent-ink" />
          <h3 className="font-display text-lg font-bold">Choose a scope to manage</h3>
          <p className="max-w-prose text-sm leading-6 text-muted">Project defaults apply to one repository. Namespace defaults are inherited by the projects beneath it.</p>
        </div>}
        <details className="border-t border-border pt-3 text-xs leading-5 text-muted"><summary className="w-fit cursor-pointer font-semibold text-fg">Who can change these defaults?</summary><p className="mt-2 max-w-prose">{contributorNotice}</p></details>
      </div>
    </div>}
    {!shared && choices && <MembershipEditor personas={choices} state={personalState} />}
  </section>;
}
