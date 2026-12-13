# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [1.0.1]

### Added

- Server plugins: `arnold-plugin-api` and jars loaded from `/app/lib`, configured under `plugins.<name>`. Plugins can add
  credential verifiers, replace `ScmMetadataService` or `ModelCatalog`, subscribe to `ExportEvent`s and supply the
  configuration source. Includes the `auth-example` reference plugin.
- `ExportEvent` `arnold.analysis.completed` when an analysis run completes.
- UI extension points: `auth.mode: adapter` for custom sign-in, and `ARNOLD_UI_CONFIG_PROVIDER` to load configuration
  from a module.
- `AEROSPIKE_PORT`, and `ARNOLD_DEV_ORIGINS` for running the UI dev server behind a hostname other than `localhost`.

### Changed

- The server image now has an entrypoint plus a default command (`server /app/config/arnold.yml`) and loads plugin jars
  from `/app/lib`. Deployments that override the container command must pass the full Dropwizard command, e.g.
  `server /app/config/arnold.yml` or `check /app/config/arnold.yml`; in Kubernetes use `args`, not `command`.

## [1.0.0]

First public release.

### Added

- Merge-request workspace for GitLab and GitHub: diffs, discussions, draft reviews, suggestions and thread resolution.
- Personal merge queue with review groups, priority ordering and repository sync of all open merge/pull requests.
- AI review workflows (improve, review, describe, smart diff, group review, impact) with personas, executed by
  `arnold-runner` locally, on GitLab CI or on GitHub Actions.
- LLM harnesses: OpenCode against any OpenAI-compatible endpoint, and an opt-in GitHub Copilot harness.
- GitHub App integration (installation tokens, user OAuth, signed webhooks) and GitLab OAuth integration with webhooks.
- Pluggable authentication: API keys, JWT (shared secret or JWKS), UI sign-in via GitHub or OpenID Connect.
- Review statistics and feedback metrics backed by optional Elasticsearch.
- Docker Compose quick start and container images `ghcr.io/phonepe/arnold-{server,ui,runner}`.
- `ARNOLD_ADMINS`: grant `superadmin` to a comma-separated list of emails or user ids.

### Changed since the v0.1.0 preview

- Elasticsearch is off unless `ELASTIC_ENABLED=true`. When off, the backend creates no client, `/healthcheck` no
  longer fails, analytics writes are skipped and analytics endpoints return `503` (error `4002`). Deployments that use
  Elasticsearch must set `ELASTIC_ENABLED=true`.

[Unreleased]: https://github.com/PhonePe/arnold/compare/v1.0.1...HEAD
[1.0.1]: https://github.com/PhonePe/arnold/compare/v1.0.0...v1.0.1
[1.0.0]: https://github.com/PhonePe/arnold/releases/tag/v1.0.0
