# UI configuration

`arnold-ui` reads YAML through [node-config](https://github.com/node-config/node-config) from `NODE_CONFIG_DIR`
(`/app/config` in the image). The container loads `production.yaml` and validates it before starting.

| File | Use |
|---|---|
| `arnold-ui/config/development.yaml` | `pnpm dev` |
| `arnold-ui/config/production.example.yaml` | Template for deployments |
| `deploy/ui/development.yaml` | Docker Compose quick start (mounted as `production.yaml`) |
| `arnold-ui/config/custom-environment-variables.yaml` | Environment overrides (below) |

## Keys

| Key | Default | Meaning |
|---|---|---|
| `application.devMode` | | Must be `false` in the container |
| `server.host`, `server.port` | `0.0.0.0`, `3000` | Listen address |
| `api.host` | | Backend base URL, e.g. `http://server:8090`. `ARNOLD_API_URL` overrides it |
| `api.domain`, `api.port` | | Backend host and port |
| `auth.*` | | Sign-in; see [Sign-in](../setup/sign-in.md#2-ui-configuration) |

## Environment overrides

| Variable | Overrides |
|---|---|
| `ARNOLD_API_URL` | `api.host` |
| `ARNOLD_AUTH_MODE` | `auth.mode` |
| `ARNOLD_UI_URL` | `auth.publicUrl` |
| `ARNOLD_UI_JWT_SECRET` | `auth.sessionSecret` |
| `ARNOLD_ALLOW_DEV_AUTH` | Permits `auth.mode: dev` in the container |
| `ARNOLD_UI_CONFIG_PROVIDER` | Loads configuration from a module instead of `production.yaml` (below) |
| `ARNOLD_DEV_ORIGINS` | Hostnames other than `localhost` that may load dev-server assets, for `pnpm dev` behind a custom host |

## Extending the UI

For an identity provider that the built-in GitHub and OpenID Connect sign-in cannot cover, set `auth.mode: adapter`:

```yaml
auth:
  mode: adapter
  adapter: /app/auth-adapter/index.cjs     # absolute path
  adapterConfig: { ... }                    # passed to the adapter
```

The module exports `(adapterConfig) => ({ routes(app), guardPage(req, res, next), guardApi(req, res, next) })`:
`routes` mounts the sign-in routes on the Express app, `guardPage` protects pages and `guardApi` protects `/api`, setting
`Authorization: Bearer <token>` for the backend. Pair it with a backend [plugin](../development/plugins.md) that verifies
that token.

`ARNOLD_UI_CONFIG_PROVIDER` names a module exporting an async function that returns YAML text (or `null` to use
`production.yaml`), for example to read configuration from a configuration service. It runs once at container startup and
the result is validated like `production.yaml`. Provider output is used in memory; the mounted fallback file is never
rewritten and can be read-only.

## Endpoints served by the UI server

| Path | Purpose |
|---|---|
| `/healthcheck` | Liveness |
| `/auth/login`, `/auth/logout`, `/auth/callback/<id>` | Sign-in |
| `/api/*` | Proxied to the backend with the session as bearer token; returns 401 without a session |
| everything else | The Next.js app (redirects to `/auth/login` without a session) |

## Example

```yaml title="config/production.yaml"
--8<-- "arnold-ui/config/production.example.yaml"
```
