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

import { useCallback, useEffect, useId, useRef, useState } from 'react';
import { Button } from '@/components/ui/Button';
import { ErrorState } from '@/components/ui/ErrorState';
import { Input } from '@/components/ui/Input';
import { LoadingState } from '@/components/ui/LoadingState';
import { Overline } from '@/components/ui/Overline';
import { fetchExecutionModelSettings, saveExecutionModelPolicy } from '@/lib/api';

const ACCESS_MODES = [
  { disabled: false, label: 'Allow selected models', detail: 'Check models to approve them. New models start unchecked.' },
  { disabled: true, label: 'Disable provider', detail: 'Users cannot run workflows with this provider.' },
];
const MODEL_ID = /^[A-Za-z0-9][A-Za-z0-9._:/-]{0,199}$/;

export function ExecutionModelsPanel({ className = '', ...props }) {
  const formId = useId();
  const [settings, setSettings] = useState(null);
  const [draft, setDraft] = useState(null);
  const [loadError, setLoadError] = useState(null);
  const [loading, setLoading] = useState(true);
  const [saveError, setSaveError] = useState(null);
  const [saving, setSaving] = useState(false);
  const [notice, setNotice] = useState('');
  const [copilotModel, setCopilotModel] = useState('');
  const loadController = useRef(null);

  const load = useCallback(async () => {
    loadController.current?.abort();
    const controller = new AbortController();
    loadController.current = controller;
    const { signal } = controller;
    setLoading(true);
    setLoadError(null);
    try {
      const response = await fetchExecutionModelSettings({ signal });
      if (signal.aborted) return;
      setSettings(response);
      setDraft(response.policy);
      setCopilotModel('');
      setSaveError(null);
      setNotice('');
    } catch (error) {
      if (!signal.aborted) setLoadError(error);
    } finally {
      if (!signal.aborted) setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
    return () => loadController.current?.abort();
  }, [load]);

  function edit(harness, update) {
    setNotice('');
    setSaveError((error) => error?.status === 409 ? error : null);
    setDraft((previous) => ({ ...previous, [harness]: { ...previous[harness], ...update } }));
  }

  function discard() {
    setDraft(settings.policy);
    setCopilotModel('');
    setSaveError((error) => error?.status === 409 ? error : null);
    setNotice('');
  }

  async function save(event) {
    event.preventDefault();
    if (!changed || saving || stale) return;
    setSaving(true);
    setSaveError(null);
    setNotice('');
    try {
      const saved = await saveExecutionModelPolicy(draft, settings.revision);
      setSettings({ ...settings, ...saved });
      setDraft(saved.policy);
      setNotice('Model policy updated.');
    } catch (error) {
      setSaveError(error);
    } finally {
      setSaving(false);
    }
  }

  if (loadError) return <ErrorState className={className} title="Could not load execution models" error={loadError} onRetry={() => load()} />;
  if (loading || !settings) return <LoadingState className={className} label="Loading execution models" />;

  const stale = saveError?.status === 409;
  const modelId = copilotModel.trim();
  const canAddCopilotModel = MODEL_ID.test(modelId) && !draft.copilot.enabledModels.includes(modelId);
  function addCopilotModel() {
    if (!canAddCopilotModel) return;
    edit('copilot', { enabledModels: [...draft.copilot.enabledModels, modelId] });
    setCopilotModel('');
  }

  const changed = Object.entries(draft).some(([id, { disabled, enabledModels, defaultModelId }]) => {
    const saved = settings.policy[id];
    if (disabled !== saved.disabled || (defaultModelId ?? null) !== (saved.defaultModelId ?? null) ||
      enabledModels.length !== saved.enabledModels.length) return true;
    const savedModels = new Set(saved.enabledModels);
    return enabledModels.some((model) => !savedModels.has(model));
  });

  return (
    <form onSubmit={save} className={`space-y-5 rounded-none border border-border bg-surface p-4 sm:p-5 ${className}`} {...props}>
      <header className="space-y-1">
        <Overline>Cluster policy</Overline>
        <h2 className="font-display text-xl font-bold text-fg">Execution model policy</h2>
        <p className="text-sm text-muted">Choose which models users can run and which model is preselected in AI analysis and Smart Diff.</p>
      </header>
      {settings.harnesses.map(({ id, name, models, message, available }) => {
        const { disabled, enabledModels, defaultModelId } = draft[id];
        const approved = new Set(enabledModels);
        const groupId = `${formId}-${id}`;
        const choices = new Map(models.map((model) => [model.id, model.name]));
        for (const model of [...settings.policy[id].enabledModels, ...enabledModels]) {
          if (!choices.has(model)) choices.set(model, null);
        }
        const allowedCount = models.filter((model) => approved.has(model.id)).length;
        return (
          <fieldset key={id} disabled={saving} className="min-w-0 space-y-4 rounded-none border border-border p-3 sm:p-4">
            <legend className="px-1 font-display text-lg font-bold text-fg">{name}</legend>
            {!available && <p className="text-sm text-muted">{message}</p>}
            <div className="grid gap-2 sm:grid-cols-2">
              {ACCESS_MODES.map(({ disabled: option, label, detail }) => (
                <label key={label}
                  className={`flex items-start gap-2.5 rounded-none border p-3 has-[:disabled]:opacity-55 ${
                    disabled === option ? 'border-accent bg-[var(--accent-soft)]' : 'border-border bg-surface-2 hover:border-border-2'
                  }`}>
                  <input type="radio" name={groupId} checked={disabled === option} value={option ? 'disabled' : 'selected'}
                    aria-labelledby={`${groupId}-${option}-label`}
                    aria-describedby={`${groupId}-${option}-detail`}
                    className="focus-ring mt-1 shrink-0 accent-accent"
                    onChange={() => edit(id, { disabled: option })} />
                  <span className="min-w-0">
                    <span id={`${groupId}-${option}-label`} className="block text-sm font-semibold text-fg">{label}</span>
                    <span id={`${groupId}-${option}-detail`} className="mt-0.5 block text-xs leading-5 text-muted">{detail}</span>
                  </span>
                </label>
              ))}
            </div>
            {!disabled && (
              <fieldset className="min-w-0 space-y-2 border-t border-border pt-2">
                <legend className="pr-2 text-sm font-semibold text-fg">Allowed models</legend>
                <p className="text-xs text-muted" role="status">
                  {models.length ? `${allowedCount} of ${models.length} catalog models allowed.`
                    : 'No catalog models are currently available.'}
                </p>
                <div className="space-y-1">
                  <label htmlFor={`${groupId}-default`} className="text-xs font-semibold text-fg">Default model</label>
                  <select id={`${groupId}-default`} value={defaultModelId ?? ''} disabled={!enabledModels.length}
                    aria-describedby={`${groupId}-default-help`}
                    className="focus-ring block h-9 w-full rounded-none border border-border-2 bg-surface-2 px-3 text-sm text-fg disabled:opacity-50"
                    onChange={(event) => edit(id, { defaultModelId: event.target.value || null })}>
                    <option value="">Use provider default</option>
                    {[...choices].filter(([model]) => approved.has(model)).map(([model, label]) => (
                      <option key={model} value={model}>{label && label !== model ? `${label} · ${model}` : model}</option>
                    ))}
                  </select>
                  <p id={`${groupId}-default-help`} className="text-xs text-muted">
                    Approve a model to make it selectable here. If the chosen default isn&apos;t available to a user, Arnold uses the provider&apos;s default if available, or the first available approved model.
                  </p>
                </div>
                {id === 'copilot' && (
                  <div className="space-y-1">
                    <label htmlFor={`${groupId}-model`} className="text-xs font-semibold text-fg">Add Copilot model by ID</label>
                    <div className="flex items-center gap-2">
                      <Input id={`${groupId}-model`} aria-describedby={`${groupId}-model-help`} value={copilotModel}
                        className="font-mono" maxLength={200} onChange={(event) => setCopilotModel(event.target.value)}
                        onKeyDown={(event) => { if (event.key === 'Enter') { event.preventDefault(); addCopilotModel(); } }} />
                      <Button variant="secondary" type="button" disabled={!canAddCopilotModel} onClick={addCopilotModel}>Add</Button>
                    </div>
                    <p id={`${groupId}-model-help`} className="text-xs text-muted">
                      Enter an ID from another Copilot account. Approval only applies to users whose own catalog includes it.
                    </p>
                    {modelId && !MODEL_ID.test(modelId) && <p className="text-xs text-bad">Enter a valid model ID.</p>}
                  </div>
                )}
                <div className="grid gap-2 md:grid-cols-2">
                  {[...choices].map(([model, label]) => (
                    <label key={model}
                      className="flex items-start gap-2.5 rounded-none border border-border bg-surface-2 p-2.5 text-sm text-fg hover:border-border-2">
                      <input type="checkbox" className="focus-ring mt-1 shrink-0 accent-accent" checked={approved.has(model)}
                        onChange={(event) => edit(id, event.target.checked
                          ? { enabledModels: [...enabledModels, model] }
                          : { enabledModels: enabledModels.filter((item) => item !== model),
                            defaultModelId: model === defaultModelId ? null : defaultModelId })} />
                      <span className="min-w-0 [overflow-wrap:anywhere]">
                        <span className={`block font-semibold ${label ? '' : 'font-mono'}`}>{label || model}</span>
                        {label && label !== model && <span className="block font-mono text-xs text-muted">{model}</span>}
                        {!label && <span className="block text-xs text-muted">Not listed in your current catalog</span>}
                      </span>
                    </label>
                  ))}
                </div>
              </fieldset>
            )}
          </fieldset>
        );
      })}
      {saveError ? <ErrorState title="Could not save model policy" error={saveError} action={stale
        ? <Button className="mt-4" variant="secondary" type="button" onClick={() => load()}>Reload policy and discard edits</Button>
        : null} /> : null}
      <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-border pt-4">
        <p className="text-sm text-muted" role="status">{notice || (changed ? 'Unsaved changes' : 'No unsaved changes')}</p>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" type="button" onClick={discard} disabled={!changed || saving}>Discard changes</Button>
          <Button variant="primary" type="submit" disabled={!changed || saving || stale}>
            {saving ? 'Saving…' : 'Save model policy'}
          </Button>
        </div>
      </footer>
    </form>
  );
}
