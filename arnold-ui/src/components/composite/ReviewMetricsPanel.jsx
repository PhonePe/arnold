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

import React, { useEffect, useState } from 'react';
import { BookOpen } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { ErrorState } from '@/components/ui/ErrorState';
import { LoadingState } from '@/components/ui/LoadingState';
import { ProgressBar } from '@/components/ui/ProgressBar';
import { Tabs } from '@/components/ui/Tabs';
import { fetchReviewFeedbackMetrics } from '@/lib/api';
import { barHeight } from '@/lib/bar-height';
import { metricDateRange, metricTimestampRange } from '@/lib/metrics-date-range.mjs';

const PRESETS = [
  { key: '7', label: '7d' },
  { key: '30', label: '30d' },
  { key: '90', label: '90d' },
  { key: '180', label: '180d' },
];
const ORIGINS = [
  { key: 'arnold', label: 'Arnold', bar: 'accent', swatch: 'bg-accent' },
  { key: 'workflow', label: 'Previous workflow (AI)', bar: 'tertiary', swatch: 'bg-tertiary' },
];
const PERSONA_SPLIT = [
  { key: 'persona', label: 'Review personas', bar: 'accent', swatch: 'bg-accent' },
  { key: 'general', label: 'General Arnold', bar: 'tertiary', swatch: 'bg-tertiary' },
];
const TABS = [
  { key: 'usage', label: 'Usage' },
  { key: 'effectiveness', label: 'Effectiveness' },
];
const FOCUS = [
  { key: 'useful', label: 'Useful', swatch: 'bg-ok' },
  { key: 'notUseful', label: 'Not useful', swatch: 'bg-bad' },
];
const STATUSES = [
  { key: 'applied', label: 'Applied', swatch: 'bg-ok', color: 'var(--ok)' },
  { key: 'partially_applied', label: 'Partially applied', swatch: 'bg-warn', color: 'var(--warn)' },
  { key: 'ignored', label: 'Ignored', swatch: 'bg-bad', color: 'var(--bad)' },
  { key: 'not_applicable', label: 'Not applicable', swatch: 'bg-faint', color: 'var(--faint)' },
];
const AUTHORS = [
  { key: 'ai', label: 'AI', bar: 'info', swatch: 'bg-[var(--sev-maint)]' },
  { key: 'human', label: 'Human', bar: 'success', swatch: 'bg-ok' },
];

const ARNOLD_FILTER = 'origin.keyword:arnold or _exists_:analysisRunId';

// Every metric the admin view exposes, where it lives in the CORE_REVIEWS index and how to chart it.
const METRIC_CATALOG = [
  {
    key: 'aiShare', name: 'AI vs human comments', field: 'reviewer.username',
    meaning: 'Inline comments with recorded feedback by the configured AI author versus everyone else, split by outcome.',
    chart: 'Stacked weekly columns of acceptance status per author type',
    kibana: 'Filters reviewer.username.keyword:<AI author> / not · breakdown: terms acceptanceStatus.keyword',
  },
  {
    key: 'volume', name: 'Comment volume', field: 'count, noteCreatedAt',
    meaning: 'Inline review comments with recorded feedback, posted in the period (IST).',
    chart: 'Weekly columns split by origin',
    kibana: 'Vertical bar · X: date histogram on noteCreatedAt (1w) · split series: filters by origin',
  },
  {
    key: 'outcomes', name: 'Outcome mix', field: 'acceptanceStatus',
    meaning: 'Count and share of applied, partially applied, ignored and not applicable comments.',
    chart: '100% stacked bar per origin; stacked weekly columns',
    kibana: 'Bar (percentage) · breakdown: terms acceptanceStatus.keyword',
  },
  {
    key: 'score', name: 'Feedback score', field: 'score',
    meaning: 'Assessor confidence (0–1) that the comment was valid. Average, min and max.',
    chart: 'KPI + weekly average line',
    kibana: 'Metric / line · average of score',
  },
  {
    key: 'priority', name: 'Priority mix', field: 'priority',
    meaning: 'Critical / high / medium / low split of posted comments.',
    chart: 'Stacked or grouped bar',
    kibana: 'Bar · terms priority.keyword · split by origin',
  },
  {
    key: 'commentType', name: 'Comment type', field: 'commentType',
    meaning: 'Inline (on a diff line) versus general MR comments.',
    chart: 'Grouped bar or donut',
    kibana: 'Donut · terms commentType.keyword',
  },
  {
    key: 'suggestion', name: 'Suggestion usage', field: 'hasSuggestion',
    meaning: 'Comments that carried an applicable code suggestion.',
    chart: 'Grouped bar; pair with outcome mix',
    kibana: 'Bar · terms hasSuggestion · split by origin',
  },
  {
    key: 'category', name: 'Category', field: 'commentCategory',
    meaning: 'What the comment was about (style, bug, security…). Top 10.',
    chart: 'Horizontal bar',
    kibana: 'Horizontal bar · terms commentCategory.keyword (size 10)',
  },
  {
    key: 'model', name: 'Model', field: 'sourceModel',
    meaning: 'Which LLM produced the comment. Top 10.',
    chart: 'Horizontal bar; compare outcome mix per model',
    kibana: 'Table · rows: terms sourceModel.keyword · columns: terms acceptanceStatus.keyword',
  },
  {
    key: 'persona', name: 'Persona', field: 'personaId',
    meaning: 'Arnold persona that produced the comment. Top 10.',
    chart: 'Horizontal bar',
    kibana: 'Horizontal bar · terms personaId.keyword',
  },
  {
    key: 'project', name: 'Project', field: 'project.projectName',
    meaning: 'Repositories receiving the most review comments. Top 10.',
    chart: 'Horizontal bar',
    kibana: 'Horizontal bar · terms project.projectName.keyword',
  },
];

const EFFECTIVENESS_FILTERS = [
  { key: 'project', label: 'All projects' },
  { key: 'model', label: 'All models' },
  { key: 'personaId', label: 'All personas' },
  { key: 'status', label: 'All outcomes' },
  { key: 'priority', label: 'All priorities' },
  { key: 'commentType', label: 'All comment types' },
  { key: 'category', label: 'All categories' },
  {
    key: 'hasSuggestion',
    label: 'With or without suggestion',
    format: (value) => value === 'true' ? 'with suggestion' : 'without suggestion',
  },
];
const USAGE_FILTERS = [
  { key: 'usageRepositoryId', label: 'All projects', format: (id, metrics) => metrics?.usageProjectPaths[id] || `Project #${id}` },
  { key: 'usageStatus', label: 'All run statuses' },
];
const EMPTY_FILTERS = {};

const selectClass = 'h-9 min-w-0 border border-border bg-surface px-3 text-[12px] text-fg focus-visible:border-accent focus-visible:outline-none';
const percent = (value) => value == null ? '—' : `${value.toFixed(1)}%`;

function share(count, total) {
  return total ? (count / total) * 100 : 0;
}

function Legend({ series }) {
  return (
    <div className="flex flex-wrap gap-4 font-mono text-[10px] uppercase tracking-[0.1em] text-muted">
      {series.map((origin) => (
        <span key={origin.key} className="flex items-center gap-1.5">
          <span className={`h-2.5 w-2.5 rounded-full ${origin.swatch}`} aria-hidden="true" />
          {origin.label}
        </span>
      ))}
    </div>
  );
}

function Panel({ title, detail, children, className = '' }) {
  return (
    <section className={`border border-border bg-surface ${className}`}>
      <div className="border-b border-border px-4 py-3 sm:px-5">
        <h3 className="font-display text-[16px] font-bold text-fg">{title}</h3>
        {detail ? <p className="mt-0.5 text-[12px] text-muted">{detail}</p> : null}
      </div>
      <div className="p-4 sm:p-5">{children}</div>
    </section>
  );
}

function MetricCatalog() {
  return (
    <details className="group border border-border bg-surface">
      <summary className="flex cursor-pointer items-center gap-2 px-4 py-3 font-display text-[16px] font-bold text-fg focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring sm:px-5">
        <BookOpen className="h-4 w-4 text-accent" strokeWidth={1.8} aria-hidden="true" />
        Available metrics &amp; how to plot them
      </summary>
      <div className="overflow-x-auto border-t border-border">
        <table className="w-full min-w-[860px] text-left text-[12px]">
          <thead className="bg-[var(--ink-wash)] font-mono text-[10px] uppercase tracking-[0.1em] text-faint">
            <tr>
              <th className="px-4 py-2 font-semibold">Metric</th>
              <th className="px-4 py-2 font-semibold">What it measures</th>
              <th className="px-4 py-2 font-semibold">ES field</th>
              <th className="px-4 py-2 font-semibold">Recommended chart</th>
              <th className="px-4 py-2 font-semibold">Kibana recipe</th>
            </tr>
          </thead>
          <tbody>
            {METRIC_CATALOG.map((metric) => (
              <tr key={metric.key} className="border-t border-border align-top">
                <td className="px-4 py-2.5 font-semibold text-fg">{metric.name}</td>
                <td className="px-4 py-2.5 text-muted">{metric.meaning}</td>
                <td className="px-4 py-2.5 font-mono text-[11px] text-fg">{metric.field}</td>
                <td className="px-4 py-2.5 text-muted">{metric.chart}</td>
                <td className="px-4 py-2.5 font-mono text-[11px] text-muted">{metric.kibana}</td>
              </tr>
            ))}
          </tbody>
        </table>
        <p className="border-t border-border px-4 py-3 text-[12px] text-muted sm:px-5">
          Index <span className="font-mono text-fg">arnold.code.reviews</span>. Split origins in Kibana with the filter{' '}
          <span className="font-mono text-fg">{ARNOLD_FILTER}</span> (Arnold) and its negation combined with{' '}
          <span className="font-mono text-fg">reviewer.username.keyword:&lt;AI author&gt;</span> (previous AI workflow).
          Comments posted through Arnold carry a hidden <span className="font-mono text-fg">{'<!-- arnold -->'}</span> marker.
        </p>
      </div>
    </details>
  );
}

function SectionHeading({ title, detail, series }) {
  return (
    <div className="flex flex-wrap items-end justify-between gap-3 border-b border-border pb-2 pt-2">
      <div>
        <h2 className="font-display text-[20px] font-bold text-fg">{title}</h2>
        <p className="mt-0.5 text-[12px] text-muted">{detail}</p>
      </div>
      <Legend series={series} />
    </div>
  );
}

function Breakdown({ title, counts }) {
  const entries = Object.entries(counts || {}).sort((a, b) => b[1] - a[1]);
  const total = entries.reduce((sum, [, count]) => sum + count, 0);
  if (!total) return null;
  return (
    <div className="mt-4 border-t border-border pt-3">
      <div className="font-mono text-[10px] font-semibold uppercase tracking-[0.12em] text-faint">{title}</div>
      <ul className="mt-2 space-y-1.5">
        {entries.map(([name, count]) => (
          <li key={name} className="grid grid-cols-[120px_1fr_90px] items-center gap-2 text-[12px]">
            <span className="truncate text-muted">{name.replaceAll('_', ' ')}</span>
            <ProgressBar value={count} max={total} color="accent" aria-label={name} />
            <span className="text-right font-mono text-fg">{count} · {percent(share(count, total))}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}

function statusCounts(acceptance) {
  const known = STATUSES.map((status) => ({ ...status, count: acceptance?.[status.key] || 0 }));
  const other = Object.entries(acceptance || {})
    .filter(([key]) => !STATUSES.some((status) => status.key === key))
    .reduce((sum, [, count]) => sum + count, 0);
  return other ? [...known, { key: 'other', label: 'Other', swatch: 'bg-muted', color: 'var(--muted)', count: other }] : known;
}

function pieStops(statuses, total) {
  let start = 0;
  return statuses.filter((status) => status.count).map((status) => {
    const end = start + share(status.count, total);
    const stop = `${status.color} ${start}% ${end}%`;
    start = end;
    return stop;
  }).join(', ');
}

function StatusMix({ acceptance }) {
  const statuses = statusCounts(acceptance);
  const total = statuses.reduce((sum, status) => sum + status.count, 0);
  if (!total) return <p className="py-6 text-[12px] text-muted">No acceptance status recorded.</p>;
  return (
    <div className="grid items-center gap-5 sm:grid-cols-[136px_1fr]">
      <div
        className="relative mx-auto h-[136px] w-[136px] rounded-full"
        role="img"
        aria-label={statuses.map((status) => `${status.label} ${status.count}`).join(', ')}
        style={{ background: `conic-gradient(${pieStops(statuses, total)})` }}
      >
        <div className="absolute inset-[18%] flex flex-col items-center justify-center rounded-full bg-surface">
          <span className="font-display text-[22px] font-bold leading-none text-fg">{total.toLocaleString()}</span>
          <span className="mt-1 font-mono text-[9px] uppercase tracking-[0.12em] text-faint">comments</span>
        </div>
      </div>
      <table className="w-full text-[12px]">
        <thead className="font-mono text-[9px] uppercase tracking-[0.12em] text-faint">
          <tr>
            <th className="pb-1.5 text-left font-semibold">Status</th>
            <th className="pb-1.5 text-right font-semibold">Count</th>
            <th className="pb-1.5 text-right font-semibold">Share</th>
          </tr>
        </thead>
        <tbody>
          {statuses.map((status) => (
            <tr key={status.key} className="border-t border-border">
              <td className="py-1.5">
                <span className="flex items-center gap-1.5 text-muted">
                  <span className={`h-2.5 w-2.5 shrink-0 rounded-full ${status.swatch}`} aria-hidden="true" />
                  {status.label}
                </span>
              </td>
              <td className="py-1.5 text-right font-mono text-fg">{status.count.toLocaleString()}</td>
              <td className="py-1.5 text-right font-mono text-muted">{percent(share(status.count, total))}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}

const CHART_HEIGHT = 'h-[200px]';
const BAR_LABEL_PX = 16;

function WeeklyBars({ group, weekly, maximum }) {
  const ticks = [maximum, Math.round(maximum / 2), 0];
  return (
    <div className="min-w-0">
      <div className="flex items-center gap-1.5 font-mono text-[10px] font-semibold uppercase tracking-[0.12em] text-faint">
        <span className={`h-2.5 w-2.5 rounded-full ${group.swatch}`} aria-hidden="true" />
        {group.label}
      </div>
      {weekly.length === 0 ? (
        <p className="py-8 text-center text-[13px] text-muted">No weeks in range.</p>
      ) : (
        <div className="mt-3 grid grid-cols-[32px_1fr] gap-2">
          <div className={`flex ${CHART_HEIGHT} flex-col justify-between pb-5 pt-4 text-right font-mono text-[9px] text-faint`}>
            {ticks.map((tick, index) => <span key={index} className="leading-none">{tick.toLocaleString()}</span>)}
          </div>
          <div className="overflow-x-auto">
            <div className={`relative ${CHART_HEIGHT} min-w-full`}>
              <div className="pointer-events-none absolute inset-x-0 bottom-5 top-4 flex flex-col justify-between" aria-hidden="true">
                {ticks.map((tick, index) => <span key={index} className="border-t border-dashed border-border" />)}
              </div>
              <div className="relative flex h-full gap-1.5 sm:gap-2.5">
                {weekly.map((week) => {
                  const statuses = statusCounts(week.acceptance).filter((status) => status.count);
                  return (
                    <div key={week.weekStart} className="flex h-full min-w-7 flex-1 flex-col">
                      <div className="flex flex-1 flex-col items-center justify-end">
                        {week.total ? (
                          <span className="mb-0.5 font-mono text-[9px] leading-none text-muted">{week.total.toLocaleString()}</span>
                        ) : null}
                        <div
                          className="flex w-full max-w-7 flex-col-reverse"
                          style={{ height: `calc((100% - ${BAR_LABEL_PX}px) * ${week.total / maximum})` }}
                        >
                          {statuses.map((status) => (
                            <span
                              key={status.key}
                              title={`${weekLabel(week.weekStart)} · ${status.label}: ${status.count} (${percent(share(status.count, week.total))})`}
                              className={status.swatch}
                              style={{ height: `${share(status.count, week.total)}%` }}
                            />
                          ))}
                        </div>
                      </div>
                      <span className="mt-1.5 h-3.5 truncate text-center font-mono text-[9px] uppercase leading-none text-faint">
                        {weekLabel(week.weekStart)}
                      </span>
                    </div>
                  );
                })}
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}

function WeeklyStatus({ metrics, series }) {
  const maximum = Math.max(1, ...series.flatMap((group) => metrics[group.key].weekly.map((week) => week.total)));
  return (
    <Panel title="Weekly acceptance status" detail="Comments per IST week, stacked by status. Both charts share the same scale.">
      <div className="grid gap-6 lg:grid-cols-2">
        {series.map((group) => (
          <WeeklyBars key={group.key} group={group} weekly={metrics[group.key].weekly} maximum={maximum} />
        ))}
      </div>
      <div className="mt-4 border-t border-border pt-3"><Legend series={STATUSES} /></div>
    </Panel>
  );
}

function CommentResolution({ authorship }) {
  const rows = [
    {
      label: 'Avg comments per MR',
      value: (data) => (data.mergeRequests ? (data.total / data.mergeRequests).toFixed(2) : '—'),
    },
    { label: 'Resolvable comments', value: (data) => data.total.toLocaleString() },
    { label: 'Resolution rate', value: (data) => percent(data.resolutionRate) },
    { label: 'Resolved / resolvable', value: (data) => `${data.resolved} / ${data.resolvable}` },
    { label: 'Merge requests', value: (data) => data.mergeRequests.toLocaleString() },
  ];
  return (
    <section className="grid gap-px border border-border bg-border sm:grid-cols-2">
      {AUTHORS.map((author) => {
        const data = authorship[author.key];
        return (
          <div key={author.key} className="bg-surface p-4 sm:p-5">
            <div className="flex items-center gap-2 font-mono text-[10px] font-semibold uppercase tracking-[0.12em] text-faint">
              <span className={`h-2.5 w-2.5 rounded-full ${author.swatch}`} aria-hidden="true" />
              {author.label}
            </div>
            <dl className="mt-4 grid grid-cols-2 gap-x-4 gap-y-2 text-[12px]">
              {rows.map((row) => (
                <React.Fragment key={row.label}>
                  <dt className="text-muted">{row.label}</dt>
                  <dd className="text-right font-mono text-fg">{row.value(data)}</dd>
                </React.Fragment>
              ))}
            </dl>
          </div>
        );
      })}
    </section>
  );
}

function Stat({ label, value }) {
  return (
    <div className="bg-surface p-4">
      <div className="font-mono text-[10px] font-semibold uppercase tracking-[0.12em] text-faint">{label}</div>
      <div className="mt-1 font-display text-[28px] font-bold leading-none text-fg">{value}</div>
    </div>
  );
}

function ActivityMetrics({ runs, groupRuns, smartDiffs, engagement }) {
  const minutes = runs.averageDurationMs == null ? '—' : `${(runs.averageDurationMs / 60000).toFixed(1)} min`;
  return (
    <>
      <SectionHeading
        title="Analysis runs"
        detail="Single merge request analysis runs created in the range."
        series={[]}
      />
      <section className="grid gap-px border border-border bg-border sm:grid-cols-2 lg:grid-cols-4">
        <Stat label="Runs" value={runs.total.toLocaleString()} />
        <Stat label="Avg duration" value={minutes} />
        <Stat label="Findings posted" value={`${runs.postedFindings} / ${runs.findings}`} />
        <Stat label="Tokens" value={runs.totalTokens.toLocaleString()} />
      </section>
      <div className="grid gap-5 lg:grid-cols-2">
        <Panel title="Run outcome"><Breakdown title="Outcome" counts={runs.outcome} /></Panel>
        <Panel title="Run status"><Breakdown title="Status" counts={runs.status} /></Panel>
      </div>
      <SectionHeading
        title="Group analysis runs"
        detail="Merge request group analysis runs created in the range."
        series={[]}
      />
      <section className="grid gap-px border border-border bg-border sm:grid-cols-2 lg:grid-cols-4">
        <Stat label="Group runs" value={groupRuns.total.toLocaleString()} />
        <Stat label="Groups analysed" value={groupRuns.groups.toLocaleString()} />
        <Stat label="Users" value={groupRuns.invokers.toLocaleString()} />
        <Stat
          label="Avg duration"
          value={groupRuns.averageDurationMs == null ? '—' : `${(groupRuns.averageDurationMs / 60000).toFixed(1)} min`}
        />
        <Stat label="Findings posted" value={`${groupRuns.postedFindings} / ${groupRuns.findings}`} />
        <Stat label="Tokens" value={groupRuns.totalTokens.toLocaleString()} />
      </section>
      <Panel title="Group run status"><Breakdown title="Status" counts={groupRuns.status} /></Panel>
      <WeeklyChart
        series={[
          { key: 'runs', label: 'Single MR runs', bar: 'accent', swatch: 'bg-accent' },
          { key: 'groupRuns', label: 'Group runs', bar: 'tertiary', swatch: 'bg-tertiary' },
        ]}
        data={{ runs, groupRuns }}
        title="Weekly runs"
        detail="Single MR vs group analysis runs, per week (IST)"
        value={(week) => week.total}
        format={(value) => (value || 0).toLocaleString()}
      />
      <SectionHeading
        title="Smart diffs"
        detail="Smart diffs requested in the range."
        series={[]}
      />
      <section className="grid gap-px border border-border bg-border sm:grid-cols-2 lg:grid-cols-4">
        <Stat label="Smart diffs" value={smartDiffs.total.toLocaleString()} />
        <Stat label="Succeeded" value={(smartDiffs.status.completed || 0).toLocaleString()} />
        <Stat label="Failed" value={(smartDiffs.status.failed || 0).toLocaleString()} />
        <Stat
          label="Avg duration"
          value={smartDiffs.averageDurationMs == null ? '—' : `${(smartDiffs.averageDurationMs / 60000).toFixed(1)} min`}
        />
      </section>
      <div className="grid gap-5 lg:grid-cols-2">
        <Panel title="Smart diff status"><Breakdown title="Status" counts={smartDiffs.status} /></Panel>
        <Panel title="Comment assessment"><Breakdown title="Assessment" counts={smartDiffs.assessment} /></Panel>
      </div>
      <WeeklyChart
        series={[{ key: 'smartDiffs', label: 'Smart diffs', swatch: 'bg-tertiary' }]}
        data={{ smartDiffs }}
        title="Weekly smart diffs"
        detail="Smart diffs requested, per week (IST)"
        value={(week) => week.total}
        format={(value) => (value || 0).toLocaleString()}
      />
      <SectionHeading
        title="Reviewer focus"
        detail="Reviewer ratings of Arnold focus areas."
        series={FOCUS}
      />
      <section className="grid gap-px border border-border bg-border sm:grid-cols-2 lg:grid-cols-3">
        <Stat label="Reviewers" value={engagement.reviewers.toLocaleString()} />
        <Stat label="Merge requests" value={engagement.mergeRequests.toLocaleString()} />
        <Stat label="Focus areas generated" value={engagement.focusAreasGenerated.toLocaleString()} />
        <Stat label="Rated by reviewers" value={engagement.focusAreasRated.toLocaleString()} />
        <Stat label="Useful" value={engagement.focusAreasUseful.toLocaleString()} />
        <Stat label="Not useful" value={engagement.focusAreasNotUseful.toLocaleString()} />
        <Stat label="Useful rate" value={percent(engagement.focusUsefulRate)} />
      </section>
      <WeeklyChart
        series={FOCUS}
        data={{
          useful: { weekly: engagement.weekly },
          notUseful: { weekly: engagement.weekly },
        }}
        title="Weekly focus-area ratings"
        detail="Useful vs not useful ratings, per week (IST)"
        value={(week, key) => week[key]}
        format={(value) => (value || 0).toLocaleString()}
      />
    </>
  );
}

function Comparison({ metrics, series = ORIGINS, showPersonaMetrics = false, hideAcceptance = false }) {
  const stats = [
    { label: 'Average score', value: (group) => group.score.average == null ? '—' : group.score.average.toFixed(2) },
    {
      label: 'With suggestion',
      value: (group) => percent(group.total ? share(group.suggestion.with_suggestion || 0, group.total) : null),
    },
  ];
  if (showPersonaMetrics) stats.push({ label: 'Comments with feedback', value: (group) => group.total.toLocaleString() });
  if (showPersonaMetrics && !hideAcceptance) stats.push(
    { label: 'Accepted', value: ({ acceptance, total }) => {
      const actionable = total - (acceptance.not_applicable || 0);
      const accepted = (acceptance.applied || 0) + (acceptance.partially_applied || 0);
      return percent(actionable > 0 ? accepted * 100 / actionable : null);
    } },
  );
  return (
    <section className="border border-border bg-surface">
      <div className="grid gap-px bg-border sm:grid-cols-2">
        {series.map((group) => {
          const data = metrics[group.key];
          return (
            <div key={group.key} className="flex flex-col bg-surface">
              <div className="flex items-center gap-2 px-4 pt-4 font-mono text-[10px] font-semibold uppercase tracking-[0.12em] text-faint sm:px-5">
                <span className={`h-2.5 w-2.5 rounded-full ${group.swatch}`} aria-hidden="true" />
                {group.label}
              </div>
              <div className="flex-1 px-4 py-4 sm:px-5"><StatusMix acceptance={data.acceptance} /></div>
              <dl className="grid grid-cols-2 gap-px border-t border-border bg-border">
                {stats.map((stat) => (
                  <div key={stat.label} className="bg-surface px-4 py-3 sm:px-5">
                    <dt className="font-mono text-[9px] font-semibold uppercase tracking-[0.12em] text-faint">{stat.label}</dt>
                    <dd className="mt-1 font-display text-[18px] font-bold leading-none text-fg">{stat.value(data)}</dd>
                  </div>
                ))}
              </dl>
            </div>
          );
        })}
      </div>
    </section>
  );
}

// `weekStart` is already an IST date, so format it without shifting zones.
const weekLabel = (weekStart) => new Date(`${weekStart}T00:00:00Z`)
  .toLocaleDateString(undefined, { month: 'short', day: 'numeric', timeZone: 'UTC' });

function WeeklyChart({ series, data, title, detail, value, format }) {
  const weeks = data[series[0].key].weekly.map((week, index) => ({
    weekStart: week.weekStart,
    ...Object.fromEntries(series.map((item) => [item.key, value(data[item.key].weekly[index] || {}, item.key)])),
  }));
  const maximum = Math.max(1, ...weeks.flatMap((week) => series.map((item) => week[item.key] || 0)));
  return (
    <Panel title={title} detail={detail}>
      {weeks.length === 0 ? (
        <p className="py-8 text-center text-[13px] text-muted">No weeks in range.</p>
      ) : (
        <div className="flex h-[180px] items-end gap-1.5 overflow-x-auto sm:gap-3">
          {weeks.map((week) => (
            <div key={week.weekStart} className="flex h-full min-w-8 flex-1 flex-col justify-end">
              <div className="flex h-full items-end justify-center gap-0.5">
                {series.map((origin) => (
                  <div
                    key={origin.key}
                    title={`${origin.label}: ${format(week[origin.key])}`}
                    className={`w-full max-w-4 ${week[origin.key] ? origin.swatch : 'bg-transparent'} ${barHeight(week[origin.key] || 0, maximum)}`}
                  />
                ))}
              </div>
              <span className="mt-2 truncate text-center font-mono text-[9px] uppercase text-faint">
                {weekLabel(week.weekStart)}
              </span>
            </div>
          ))}
        </div>
      )}
    </Panel>
  );
}

export function ReviewMetricsPanel({ className = '', ...props }) {
  const [tab, setTab] = useState('usage');
  const [preset, setPreset] = useState('30');
  const [range, setRange] = useState(() => metricDateRange(30));
  const [filtersByTab, setFiltersByTab] = useState({});
  const [results, setResults] = useState({});
  const filters = filtersByTab[tab] || EMPTY_FILTERS;
  const result = results[tab];
  const isCurrent = result?.range === range && result.filters === filters;
  const status = !isCurrent ? 'loading' : result.error ? 'error' : 'ready';
  const metrics = result?.metrics;
  const cachedUsageOptions = tab === 'usage' && result?.optionsRange === range ? metrics : null;
  const fields = tab === 'effectiveness' ? EFFECTIVENESS_FILTERS : USAGE_FILTERS;

  useEffect(() => {
    if (isCurrent) return;
    const controller = new AbortController();
    fetchReviewFeedbackMetrics({
      ...metricTimestampRange(range),
      view: tab.toUpperCase(),
      filters,
      includeUsageOptions: !cachedUsageOptions,
      signal: controller.signal,
    }).then((response) => {
      if (controller.signal.aborted) return;
      if (cachedUsageOptions) {
        response.filterOptions = cachedUsageOptions.filterOptions;
        response.usageProjectPaths = cachedUsageOptions.usageProjectPaths;
      }
      setResults((current) => ({ ...current, [tab]: {
        range, filters, metrics: response, optionsRange: tab === 'usage' ? range : null,
      } }));
    }, (error) => {
      if (controller.signal.aborted) return;
      setResults((current) => ({ ...current, [tab]: { ...current[tab], range, filters, error } }));
    });
    return () => controller.abort();
  }, [tab, range, filters, isCurrent, cachedUsageOptions]);

  return (
    <div className={`space-y-5 ${className}`} {...props}>
      <Tabs items={TABS} activeKey={tab} onTabChange={setTab} className="border-b border-border" aria-label="Metric groups" />

      <section className="flex flex-wrap items-end gap-3 border border-border bg-surface p-4 sm:p-5" aria-label="Metric filters">
        <Tabs
          variant="segment"
          items={PRESETS}
          activeKey={preset}
          onTabChange={(key) => {
            setPreset(key);
            setRange(metricDateRange(key));
          }}
        />
        <label className="flex flex-col gap-1 font-mono text-[10px] uppercase tracking-[0.1em] text-faint">
          From
          <input
            type="date"
            className={selectClass}
            value={range.from}
            max={range.to}
            onChange={(event) => {
              if (!event.target.value) return;
              setPreset('');
              setRange({ ...range, from: event.target.value });
            }}
          />
        </label>
        <label className="flex flex-col gap-1 font-mono text-[10px] uppercase tracking-[0.1em] text-faint">
          To
          <input
            type="date"
            className={selectClass}
            value={range.to}
            min={range.from}
            onChange={(event) => {
              if (!event.target.value) return;
              setPreset('');
              setRange({ ...range, to: event.target.value });
            }}
          />
        </label>
        {fields.map(({ key, label, format = (value) => value.replaceAll('_', ' ') }) => {
          const selected = filters[key] || '';
          const optionLabel = (value) => format(value, metrics);
          const values = status === 'loading' ? [] : [...(metrics?.filterOptions[key] || [])]
            .sort((left, right) => optionLabel(left).localeCompare(optionLabel(right)));
          return (
            <select
              key={key}
              aria-label={label}
              className={`${selectClass} max-w-[220px] disabled:opacity-50`}
              value={selected}
              disabled={status === 'loading' || !metrics}
              onChange={(event) => {
                setFiltersByTab({ ...filtersByTab, [tab]: { ...filters, [key]: event.target.value } });
              }}
            >
              <option value="">{label}</option>
              {selected && !values.includes(selected) ? (
                <option value={selected} disabled>{optionLabel(selected)}</option>
              ) : null}
              {values.map((value) => <option key={value} value={value}>{optionLabel(value)}</option>)}
            </select>
          );
        })}
        {fields.some(({ key }) => filters[key]) ? (
          <Button
            variant="ghost"
            onClick={() => {
              setFiltersByTab({ ...filtersByTab, [tab]: EMPTY_FILTERS });
            }}
          >
            Clear filters
          </Button>
        ) : null}
        {tab === 'usage' ? (
          <p className="w-full text-[12px] text-muted">
            Project filters single MR runs, smart diffs and reviewer focus. Run status filters analysis runs and smart diffs.
          </p>
        ) : null}
      </section>

      {status === 'loading' && !metrics ? <LoadingState label="Loading review metrics" /> : null}
      {status === 'error' ? (
        <ErrorState title="Could not load review metrics" error={result.error} onRetry={() => {
          setResults({ ...results, [tab]: { ...result, range: null } });
        }} />
      ) : null}

      {metrics && status !== 'error' ? (
        <div className={`space-y-5 transition-opacity ${status === 'loading' ? 'opacity-60' : ''}`} aria-busy={status === 'loading'}>
          {tab === 'effectiveness' ? (
          <>
          <SectionHeading
            title="AI vs human comments"
            detail={`Inline comments with recorded review feedback, posted in the selected IST dates. ${metrics.authorship.aiAuthor} is AI, everyone else is human.`}
            series={AUTHORS}
          />
          <Comparison metrics={{ ai: metrics.authorship.ai.feedback, human: metrics.authorship.human.feedback }} series={AUTHORS} />
          <WeeklyStatus metrics={{ ai: metrics.authorship.ai.feedback, human: metrics.authorship.human.feedback }} series={AUTHORS} />
          <details className="border border-border bg-surface">
            <summary className="cursor-pointer p-4 text-sm font-semibold">Comment resolution on merged changes</summary>
            <CommentResolution authorship={metrics.authorship} />
          </details>

          <SectionHeading
            title="Review personas vs general Arnold"
            detail={filters.status
              ? 'Showing inline Arnold comments with the selected outcome. Clear the outcome filter to see the acceptance rate.'
              : 'Inline Arnold comments posted in the selected IST dates with recorded feedback. Accepted includes applied and partially applied outcomes and excludes not applicable from the denominator.'}
            series={PERSONA_SPLIT}
          />
          <Comparison metrics={metrics.personaSplit} series={PERSONA_SPLIT} showPersonaMetrics hideAcceptance={!!filters.status || status === 'loading'} />
          <WeeklyStatus metrics={metrics.personaSplit} series={PERSONA_SPLIT} />

          <SectionHeading
            title="Arnold vs previous workflow"
            detail="Inline AI review comments with recorded feedback, split by who produced them."
            series={ORIGINS}
          />
          <Comparison metrics={metrics} />
          <WeeklyStatus metrics={metrics} series={ORIGINS} />
          </>
          ) : (
            <ActivityMetrics runs={metrics.runs} groupRuns={metrics.groupRuns} smartDiffs={metrics.smartDiffs} engagement={metrics.engagement} />
          )}
        </div>
      ) : null}

      <MetricCatalog />
    </div>
  );
}
