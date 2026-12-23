# Arnold Backend

Java 17, Dropwizard, Guice, JUnit 5. Aerospike is the source of truth; Elasticsearch holds analytics projections.

| Module          | Contents                                                                    |
|-----------------|-----------------------------------------------------------------------------|
| `arnold-server` | Dropwizard application; wires `ArnoldBundle`. Config in `config/`.          |
| `arnold-core`   | Resources, services, forge clients, auth, runner dispatch, storage.         |
| `arnold-plugin-api` | Plugin contract (`ArnoldPlugin`, `PluginContext`, `ConfigurationSourcePlugin`). |
| `plugins/*` | Reference plugins, built and tested with the reactor. |
| `arnold-models` | Request, response and document models (`com.phonepe.arnold.models`).        |

## Build, run, debug

```bash
export JAVA_HOME=$(/usr/libexec/java_home -v 17)
mvn test                                   # from arnold-backend/
cd arnold-server && sh run.sh d            # run locally, debugger on port 5005
```

Attach IntelliJ with a *Remote JVM Debug* configuration on port 5005.

## Conventions

### Code

- Use Java 17 constructs (`final var`, records, switch expressions). Keep code concise and reuse existing utilities.
- Comment only non-obvious logic, written for a first-time reader.
- Every Aerospike set (Copilot's included) is config-driven: add a field to `AerospikeStorageConfiguration`, an `AerospikeSets` binding and a
  `DBModule` provider, and inject the `NamespaceSet` into the store. Never hardcode a set name in a store. Optional sets
  expose an `...OrDefault()` that keeps the legacy name and the namespace of a related set, so existing configs still
  load. Add the set to `local.yml`.
- New APIs follow existing resources in `com.phonepe.arnold.core`; their models go in `arnold-models`.

### Auth

- `AuthFeature` tries credential verifiers in order: API keys (`auth.apiKeys`), JWTs from `auth.jwt.issuers` (UI shared
  secret or OIDC/JWKS), Guice-contributed verifiers, then the dev user (`auth.dev.enabled`).
- Annotate resources with `@PermitAll` or `@RolesAllowed("<role>")`. `superadmin` implies every role. Roles come from
  `auth.roleMappings`, `auth.admins` and API key config. Swagger annotations document; they do not enforce.
- For user-scoped APIs inject `@Auth ArnoldPrincipal` and use `AuthenticatedUser.id(...)`. Never take the owner id
  from the request.
- Runner API keys need `runner_execute`, `analysis_callback_write`, `smart_diff_callback_write` and
  `review_feedback_write`.

### Errors

- Return `ArnoldResponse.ok(...)`. Raise expected failures with `ArnoldError.raise(ArnoldErrorCode...)` (or
  `propagate(...)` to keep a cause) and let `AppExceptionMapper` map them; do not catch in resources.
- Add an `ArnoldErrorCode` (unique integer, client-facing message, HTTP status) only when no existing code fits. Never
  expose internal messages or stack traces.
- Fixed mappings: validation `3000`, JSON processing `500/1002`, unhandled `500/1000`, auth `401` with a
  `WWW-Authenticate: Bearer` challenge.

### Tests

- Name tests `test<Method>_should<Outcome>_when<Context>`, e.g. `testGetListing_shouldReturnListing_whenUnitValid`.
- Group related cases with `@Nested`. Use `final var`.
- Extend the existing base tests for resources; reuse data generators under `/data` (`DataGenerator`, `DataSets`, …).
- Do not invent models that are not in the codebase; ask.

## Architecture

### State machine

- `statemachine.StateMachine` is a generic, table-driven engine; flows declare transitions with `StateMachineBuilder`.
  The MR review flow is built by `ReviewStateMachineFactory` in the `review` package.
- Specific edges are keyed on `(from, event)`; global edges fire from any non-terminal state (e.g. forge
  merge/close/reopen). Specific wins over global.
- `fire()` is strict (throws, maps to 4xx) for commands; `tryFire()` is lenient for syncs and callbacks that may be
  stale.
- Commits use CAS on an opaque version (`StateStore`, Aerospike-backed by `ConcurrentStoreStateStore`) and retry on
  contention. Actions must be idempotent.

### Storage and retention

Elasticsearch projections are written asynchronously through `ProjectionQueue`/`ProjectionServiceImpl`. Sync writes
enqueue strictly; analytics-only writes use `enqueueBestEffort` and never fail the business write.

| Aerospike record                                    | TTL (sliding) | ES index                                                    |
|-----------------------------------------------------|---------------|-------------------------------------------------------------|
| Webhook deliveries                                  | 7 days        | none                                                        |
| Analysis runs                                       | 90 days       | `arnold.analysis.runs` (`analysis_run`, `analysis_finding`) |
| Smart diffs                                         | 90 days       | `arnold.analysis.runs` (`smart_diff`)                       |
| Review progress                                     | 90 days       | `arnold.review.engagement`                                  |
| Flow-job token usage                                | 90 days       | `arnold.analysis.runs` (`flow_job_usage`, `flow_job_model_usage`) |
| Change requests, comments, review state, group runs | none          | `arnold.merge.requests`, `arnold.comments`                  |

Elasticsearch is optional (`ELASTIC_ENABLED`, default `false`). When disabled, `ESStorageManager` skips writes and
searches raise `ANALYTICS_DISABLED` (503), and no health check is registered.

Production namespaces must not use `nsup-period 0` (TTLs would never apply). Apply an ILM policy to analytics indices.

### Forges and webhooks

- GitLab uses per-user OAuth or PAT credentials; webhooks at `/gitlab-callbacks/v1/events` (merge request, comment and
  pipeline events) are verified against `X-Gitlab-Token`.
- GitHub uses a GitHub App: user-to-server tokens for user actions, installation tokens for runner jobs. Webhooks at
  `/github-callbacks/v1/events` are verified with `X-Hub-Signature-256` and deduplicated on `X-GitHub-Delivery`.
- Completed deliveries are deduplicated; failed ones can be retried; stuck `processing` deliveries are reclaimable
  after five minutes.
- Forge tokens are stored AES-256-GCM encrypted. Set `ARNOLD_CREDENTIAL_ENCRYPTION_KEY`
  (`openssl rand -base64 32`), identical on every replica. Changing it forces users to reconnect.

### Repository sync

`RepositorySyncServiceImpl` imports every open change request the deployment can see, on the `repository-sync` leader
every `repositorySync.intervalSeconds` (default 300).

- GitHub: all installations of the App (archived repositories skipped).
- GitHub reviewer associations from `reviewed-by` onboarding results or submitted review webhooks survive later
  syncs. A review request alone no longer qualifies the user once GitHub removes it.
- GitLab: projects in `repositorySync.gitlabGroups`, else projects the service token is a member of.
- Imports go through `VersionControlSyncService` (same path as webhooks). Stored open requests missing from the list
  are re-fetched (up to `maxReconcilePerRun`, default 200) to record merges and closes.
- Rate-limited runs import what they fetched and report `FAILED`.

Endpoints: `GET /repository-syncs/v1/status`, `GET|POST /admin/v1/repository-sync` (superadmin). Env:
`ARNOLD_REPOSITORY_SYNC_ENABLED`, `ARNOLD_REPOSITORY_SYNC_INTERVAL_SECONDS`, `ARNOLD_GITLAB_SYNC_GROUPS`.

### Historical forge catalog migration

Deploy the additive catalog storage and live observation code to **all** MR writers first. Then set
`ARNOLD_FORGE_CATALOG_BACKFILL_ENABLED=true` (`forgeCatalogBackfillEnabled` in core configuration, default `false`)
on at least one backend replica. The elected worker scans the local Aerospike change-request set, including closed
and merged changes, without importing MRs or sending notifications. Cluster control record
`migration:forge-catalog-backfill-v1` holds the next partition; value `4096` means the local scan finished. A restart
resumes at the last durable checkpoint. The flag can be disabled afterwards. Enrichment runs independently of the flag:
local scan completion does not mean all current project/group relationships could be resolved. Without a GitLab
service token, the scan looks up an Arnold user already associated with that MR and records only their ID as a hint
for an authorized lookup. It does not search unrelated users or copy credentials.

### Built-in personas

At startup Arnold inserts the four bundled personas into Aerospike by ID (`mamori`, `hayai`, `kozo`, `shinrai`).
Existing records are never overwritten or republished. The catalog and analysis selection read only from Aerospike.
Contributors can edit, publish and unpublish system personas, but cannot delete them.

### Persona subscriptions

`/persona-subscriptions/v1` exposes `GET /mine`, `PUT|DELETE /mine/{persona}` and
`GET /counts/{persona}` (aggregate counts only). Superadmins use `GET /targets`, `GET /shared/{key}` and
`PUT|DELETE /shared/{key}/{persona}`; use the opaque key returned by `/targets`, not a path.
Shared changes retain actor, time, action and scope version in `arnold-persona-sub-audit-v1`.
Deleting a draft removes its indexed memberships; unpublishing keeps them paused.

Set `serviceCoreConfiguration.personaSubscriptions.maxManualPicks` directly in the backend YAML and restart the backend to apply it.
The default is `3`; `0` disables manual selection without disabling subscriptions.
The same block accepts positive `maxPerScope` (12),
`maxPerPass` (12), and `maxGroupAssignments` (60). A shared addition exceeding a limit returns HTTP 409
with `details.limit` and `details.affected` (path or scope to projected count). A concurrent provider-wide
edit also returns 409 and can be retried. Memberships, audit and ancestor links are durable Aerospike data;
the backend needs permission to create list indexes on the subscription and forge-project sets. Upgrade all
catalog writers before configuring shared defaults. The first namespace addition indexes pre-existing
projects from the local catalog; it does not scan change requests. At preview/start, missing or day-old
project ancestry is refreshed from the forge and a verification failure returns a retryable 503.

### Plugins

Organisation-specific code (identity, configuration, catalogs, exporters) is a plugin jar, never a fork. Loading is in
`server.plugin`: `Plugins` finds `ArnoldPlugin`s with `ServiceLoader`; `PluginModule` installs their modules once
configuration is loaded. When adding a seam for a plugin, bind the core default with `OptionalBinder#setDefault`
(or a `Multibinder` for sets) and cover the override in a test. See `docs/docs/development/plugins.md`.

### Runner dispatch

Improve, Smart Diff and group review go through `RunnerDispatcher`. `runner.mode`: `LOCAL` (Aerospike queue claimed via
`/runner/v1/jobs`), `GITLAB` (pipeline trigger) or `GITHUB` (`workflow_dispatch`). The legacy
`gitlabConfiguration.clio` block is read as `GITLAB`.

Deploy the backend before a runner that sends new callback fields: usage records reject unknown fields.

### Analysis

Pipeline callers can use `GET /analyses/v1/{projectId}/{iid}/status` with a bearer key granted `runner_execute`.
For GitHub, use the numeric repository ID and pull request number with `?provider=GITHUB`; the default is GitLab.
The response includes `hasAnalysisRun`, Arnold review `state`, the last synced `headSha` (not necessarily the revision
analyzed), and `outcome` (`NONE`, `RUNNING`, `SUCCEEDED`, `PARTIAL`, or `FAILED`). Untracked requests return `UNKNOWN`,
no run, and a null head SHA. Check `outcome`, not `state`, to distinguish failures from successful runs.

- **Single MR.** The Improve callback (`POST /analysis-callbacks/v1/persona-completed`) carries the run's findings with
  note id, revision, position and publication status. `findings` is optional for rolling upgrades.
- **Personas.** Improve runs a general pass plus one per selected persona. `analysisConfiguration.personaDelivery`:
  `INLINE` (default, sends `REVIEW_PERSONAS_JSON`) or `FETCH` (sends refs; runner calls
  `GET /analysis-callbacks/v1/runs/{runId}/personas`). Findings and notes carry `personaId`/`personaVersion`; notes
  also carry `<!-- arnold-persona:{runId}:{personaId}@{version} -->`. The run's snapshot version is authoritative.
  Inline mode switches to version refs if the serialized UTF-8 persona array exceeds
  `analysisConfiguration.maxInlinePersonaBytes` (`ARNOLD_MAX_INLINE_PERSONA_BYTES`, default 8192).
  This leaves headroom below a 10,000-character CI variable limit; use a smaller budget or `FETCH`
  if your deployment imposes tighter restrictions.
- **Subscription rollout.** Leave `runner.supportsResolvedPersonas`
  off until the configured CI ref supports member-specific policies and larger lists. In LOCAL mode,
  stop old workers claiming jobs and drain their active jobs before enabling the setting. To roll back,
  disable new-format dispatch and drain all queued and running new-format jobs before admitting old workers.
- **Groups.** `POST /merge-request-groups/v1/mine/{groupId}/analyses` pins member revisions and dispatches
  `WORKFLOW=group_review`. Callbacks under `/group-analysis-callbacks/v1/{runId}` checkpoint per-member results so
  retries (`POST /group-analyses/v1/{runId}/retry`) skip finished work. Publication states are `pending`, `posted`,
  `failed`, `unknown`; unconfirmed writes are reconciled, never blindly reposted. Executions expire after three hours.
  Requires `groupAnalysisRunSet`.
- **Selection preview.** POST the start body to `/analyses/v1/preview` or
  `/merge-request-groups/v1/{groupId}/analyses/preview`. `reviewPersonaIds` are manual picks (bounded by `maxManualPicks`);
  `excludedReviewPersonaIds` skips automatic matches for this run. Passes report effective counts, versions and
  sources, including skipped matches. Send `selectionDigest` back on start to detect policy changes (409,
  `details.preview`). A mismatched active start returns 409 with `details.runId`; matching starts reuse the run.
  Selection snapshots in `personaSelection` retain the intent and versioned provenance, independent of later edits.
  Group manifests expose combined definitions in `reviewPersonas`, and each member's definitions under
  `memberReviewPersonas[mergeRequestId]`. A missing mapping denotes a legacy shared list.

### Review feedback and metrics

- `POST /review-feedback/v1/ingest` (`review_feedback_write`) stores each `ReviewComment` as a
  `ReviewFeedbackDocument` (id `projectId:mrId:noteId`), enriched via `ScmMetadataService`.
- Notes written by Arnold end with a hidden `<!-- arnold -->` marker. `origin` is `arnold` when the feedback has an
  `analysis_run_id` or the note has the marker, otherwise `workflow`. Legacy documents without `origin` are classified
  by `origin.keyword:arnold OR _exists_:analysisRunId`. Older notes missing both fields are not attributed to
  Arnold unless re-ingested with attribution.
- `GET /admin/v1/metrics/review-feedback` (superadmin, max 366 days) defaults to `view=ALL`. Pass
  `view=EFFECTIVENESS` for inline feedback by note date (`from` and `to` in epoch milliseconds). Exact-match
  filters are `project`, `model`, `personaId`, `status`, `priority`, `commentType`, `category` and `hasSuggestion`.
  Each facet is computed with the other selected filters applied. Comment resolution is measured separately over
  published, resolvable comments on merged changes.
- Pass `view=USAGE` for run and reviewer activity. `usageRepositoryId` filters single runs, Smart Diff and reviewer
  focus; `usageStatus` filters single and group runs and Smart Diff. Set `includeUsageOptions=false` if the client
  already has the project and status options for the same dates.
- `GET /admin/v1/metrics/token-usage` (superadmin, max 90 days): per-flow and per-model token totals from the job
  ledger (`flowJobUsageSet`). `cacheReadTokens` is a subset of `inputTokens`.
- `GET /personas/v1/{personaId}/metrics` and `/personas/v1/metrics/summary`: per-persona runs, findings and acceptance.

### GitHub Copilot

Off by default. Users connect Copilot through device authorization (`/copilot-integrations/v1`); the analysis UI then
lists models from their live catalog (`GET /analysis-execution/v1`).

- Enable `copilotConfiguration.enabled` with `COPILOT_ENCRYPTION_KEY` (base64, 32 bytes, identical on every replica) and
  `clientId` for your own OAuth app with device flow enabled.
- Allow outbound `github.com`, `api.github.com` and `*.githubcopilot.com`. The client honors `https_proxy`,
  `http_proxy`, `all_proxy` and `no_proxy`; proxy credentials are not supported.
- Copilot access checks and the model catalog use internal GitHub APIs. Smoke-test with a real account after each
  deployment.
- `copilotConfiguration.jobTokenExchangeEnabled` (deploy the runner first) lets runner jobs fetch the user's token via
  `POST /copilot-integrations/v1/execution-token` using a per-execution `ARNOLD_COPILOT_KEY` (hashed at rest, three-hour
  expiry). Treat that key as a secret: restrict pipeline variables, disable CI debug tracing, and redact the
  `X-Arnold-Copilot-Key` header and response body in proxies and APM.
