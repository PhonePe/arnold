# Server plugins

Plugins add organisation-specific code to the backend without changing Arnold: an identity provider, a configuration
service, a model catalog or an event exporter. A plugin is a jar placed in `/app/lib` of the server image.

## Write a plugin

Depend on `arnold-plugin-api` and `arnold-core` with `provided` scope, implement `ArnoldPlugin`, and list the class in
`META-INF/services/com.phonepe.arnold.plugin.ArnoldPlugin`.

```java
public class MyAuthPlugin implements ArnoldPlugin {

    public record Settings(@NotBlank String issuer) { }

    @Override
    public String name() {
        return "myauth";                       // reads plugins.myauth
    }

    @Override
    public Collection<Module> modules(PluginContext context) {
        return context.config(Settings.class)
                .<Collection<Module>>map(settings -> List.of(binder -> Multibinder
                        .newSetBinder(binder, CredentialVerifier.class).addBinding()
                        .toInstance(new MyVerifier(settings))))
                .orElse(List.of());
    }
}
```

`arnold-backend/plugins/auth-example` is a complete, tested example.

## Extension points

| To | Do |
|---|---|
| Authenticate callers | Add a `CredentialVerifier` with a `Multibinder` |
| Replace a core service (`ScmMetadataService`, `ModelCatalog`) | `OptionalBinder.newOptionalBinder(binder, Type.class).setBinding()` |
| Export events | Subscribe to `ExportEvent` through `ArnoldSignalSubscriber`; enqueue locally and never block |
| Load configuration from a service | Also implement `ConfigurationSourcePlugin`; environment variables are substituted in what it returns |
| Run background work or health checks | Use `context.environment()` (lifecycle, metrics, health checks) |

## Configure and run

```yaml title="arnold.yml"
plugins:
  myauth:
    issuer: https://id.example.com
```

```bash
docker run -v $PWD/my-auth.jar:/app/lib/my-auth.jar:ro \
  -v $PWD/arnold.yml:/app/config/arnold.yml:ro ghcr.io/phonepe/arnold-server:<version>
```

Or build an image: `FROM ghcr.io/phonepe/arnold-server:<version>` and `COPY my-auth.jar /app/lib/`.

- Each plugin's section is validated at startup; invalid settings stop the server with `Invalid configuration for
  plugins.<name>`.
- The server logs every loaded plugin, and warns about `plugins.<name>` sections with no matching plugin.
- Configuration-source plugins run in ascending plugin-name order. Each receives the source returned by the previous plugin.
- Plugins run with the server's privileges. Only install jars you trust.

The UI has matching extension points: a sign-in adapter and a configuration provider. See
[UI configuration](../configuration/ui.md#extending-the-ui).
