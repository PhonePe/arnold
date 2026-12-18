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
import { changeSubscription, fetchPersonas, fetchSubscriptions, fetchSubscriptionTargets } from '@/lib/api';

export const contributorNotice = 'Subscriptions use the latest published version at start. Contributors can change instructions or pause automatic use by unpublishing, without admin approval or notifications. Existing runs keep their recorded instructions.';
const selectClass = 'max-w-full border border-border bg-surface-2 p-2 text-sm text-fg';

function MembershipEditor({ target, personas }) {
  const [membership, setMembership] = useState(null);
  const [choice, setChoice] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(null);
  const [reload, setReload] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    fetchSubscriptions(target, { signal: controller.signal }).then((result) => {
      if (!controller.signal.aborted) setMembership(result);
    }).catch((failure) => { if (!controller.signal.aborted) setError(failure); });
    return () => controller.abort();
  }, [target, reload]);

  async function change(id, add) {
    setBusy(true);
    setError(null);
    try {
      setMembership(await changeSubscription(target, id, add));
      setChoice('');
    } catch (failure) { setError(failure); }
    finally { setBusy(false); }
  }

  const ids = target ? membership?.personaIds : membership;
  const inherited = membership?.inherited || {};
  const candidates = personas.filter((persona) => persona.status === 'PUBLISHED' && !ids?.includes(persona.id));
  const affected = error?.details?.details?.affected;
  return <>
    {error ? <ErrorState title="Could not update subscriptions" error={error}
      action={affected ? <ul>{Object.entries(affected).map(([path, count]) => <li key={path}>{path}: {count} reviewers (limit {error.details.details.limit})</li>)}</ul> : null}
      onRetry={!ids ? () => { setError(null); setReload(reload + 1); } : null} /> : null}
    {!ids && !error ? <LoadingState label="Loading subscriptions" /> : null}
    {ids ? <>
      <ul className="divide-y divide-border border-y border-border">{[...new Set([...ids, ...Object.keys(inherited)])].map((id) => {
        const persona = personas.find((item) => item.id === id);
        return <li key={id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm">
          <div><strong>{persona?.name || id}</strong>{persona?.status !== 'PUBLISHED' && ' · Paused or unavailable'}
            {inherited[id]?.length ? <p className="text-xs text-muted">Inherited from {inherited[id].join(', ')}</p> : null}
          </div>
          {ids.includes(id) ? <Button variant="secondary" size="sm" disabled={busy} onClick={() => change(id, false)}>Remove direct subscription</Button> : null}
        </li>;
      })}</ul>
      <p className="text-xs text-muted">{ids.length} direct subscriptions</p>
      <div className="flex flex-wrap items-center gap-2">
        <select className={selectClass} aria-label="Published persona to subscribe" value={choice} onChange={(e) => setChoice(e.target.value)}>
          <option value="">Choose a published persona</option>
          {candidates.map((persona) => <option key={persona.id} value={persona.id}>{persona.name}</option>)}
        </select>
        <Button size="sm" disabled={busy || !choice} onClick={() => change(choice, true)}>Subscribe</Button>
      </div>
    </> : null}
  </>;
}

export function PersonaSubscriptions({ shared = false, personas, className = '', ...props }) {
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
    <p className="text-sm text-muted">{shared ? `Project and namespace subscriptions are review defaults, not enforced policies. Namespace defaults apply to descendant repositories. ${contributorNotice}` : 'Automatically include these reviewers in analyses you start, including combined group reviews. Subscribing does not start a run.'}</p>
    {error ? <ErrorState title="Could not load subscription options" error={error} onRetry={() => { setError(null); setReload(reload + 1); }} /> : null}
    {!choices && !error ? <LoadingState label="Loading subscription options" /> : null}
    {catalog && shared ? <select aria-label="Project or namespace" className={selectClass} value={target} onChange={(e) => setTarget(e.target.value)}>
      <option value="">{catalog.targets.length ? 'Select project or namespace' : 'No synchronized targets'}</option>
      {catalog.targets.map(({ key, path, kind }) => <option value={key} key={key}>{path} · {kind} · {key}</option>)}
    </select> : null}
    {choices && (!shared || target) ? <MembershipEditor key={target} target={target} personas={choices} /> : null}
  </section>;
}
