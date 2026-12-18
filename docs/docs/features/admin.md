# Admin and insights

## Admin

**Governance → Admin** is visible to users with the `superadmin` role (see
[Roles](../configuration/auth.md#admins-and-role-mappings)).

### Sync controls

- **Merge request sync mode**: *Event driven* (recommended), *Always scheduled* or *Callback only*. See
  [Webhooks and sync](../setup/webhooks-and-sync.md#sync-mode-admin).
- Whether webhooks have been observed, with **Reset callback observation**.
- The current sync leader (backend instance) and its lease.
- Repository sync status, with a manual trigger.

### Shared persona subscriptions

Superadmins can subscribe a project or forge namespace to a published persona. A namespace addition
applies to descendant projects. The default limit is 12 memberships per scope; an addition that would
push a known project's inherited shared reviewers over the per-pass limit is rejected. Contributors
still control the published instructions: edits affect future runs and unpublishing pauses use.

### Execution models

Approve which Copilot and OpenCode models users can select for analysis and Smart Diff, or disable a harness
while keeping its approvals. New models are not enabled automatically. Copilot users must also connect their own
account and have access to the approved model. OpenCode uses the deployment's configured model catalog.

### Review metrics

Needs [Elasticsearch](../setup/storage.md#elasticsearch-optional). Measures whether AI findings are useful:

- **acceptance rate**: share of findings applied or partially applied;
- **resolution rate**: share of AI threads resolved;
- **outcome mix**: applied / partially applied / ignored / not applicable;
- **suggestion usage**: how often suggested changes are applied;
- AI vs human comments; persona vs general findings; weekly trends.

**Effectiveness** filters feedback by project, persona, model, category and outcome. **Usage** filters analysis runs
and Smart Diff by project and run status. Each chart lists the Elasticsearch fields it uses.

### Token usage

Tokens consumed by runs: totals, by workflow, by model, and a list of recent jobs with harness, models and input,
cached and output tokens. Use it to track cost per workflow and compare models.

## Organisation Insights

**Organisation Insights** (`/stats`) is reserved for organisation-wide review analytics (throughput, time to merge,
review load). The page currently shows a *coming soon* placeholder; the backend endpoint `GET /stats/v1/organization`
exists for integrations.

Personal stats appear on [Home](merge-queue.md#home) (`GET /stats/v1/mine`).

## Review feedback API

The acceptance data behind review metrics is available to integrations with an API key holding
`review_feedback_read`:

```bash
curl -X POST https://arnold-api.example.com/review-feedback \
  -H "Authorization: Bearer $ARNOLD_REPORTING_API_KEY" -H 'Content-Type: application/json' \
  -d '{"statuses": ["ignored"], "scope": "PROJECT", "targetPath": "acme/payments", "daysBack": 30}'
```

| Field | Default | Meaning |
|---|---|---|
| `statuses` | all | `applied`, `partially_applied`, `ignored`, `not_applicable` |
| `scope`, `targetPath` | `GROUP` | `GROUP` (group path) or `PROJECT` (full `namespace/project`) |
| `daysBack` | `30` | 1–90 |
| `minScore` | `0.5` | Minimum assessment confidence, 0–1 |
| `minPriority` | | Minimum finding priority |
| `limit`, `offset` | `500`, `0` | Paging (limit ≤ 1000) |
