# OpenBao Java SDK

[English](README.md) | [简体中文](README.zh.md)

A synchronous **Java 8+** client for the OpenBao and Vault KV APIs. It supports
KV v1 and v2 (read, write, list, delete), static tokens, AppRole login, and
optional namespace headers.

> The first version is under development (`0.1.0-SNAPSHOT`). Build it locally
> with `mvn install` before depending on it.

## Installation

Build and install the snapshot into your local Maven repository:

```sh
mvn install
```

Then declare the dependency:

```xml
<dependency>
  <groupId>io.github.shalk</groupId>
  <artifactId>openbao-java-sdk</artifactId>
  <version>0.1.0-SNAPSHOT</version>
</dependency>
```

The SDK declares Apache HttpClient 5 Classic and minimal-json as normal runtime
dependencies. `slf4j-api` is declared as `provided`; add an SLF4J binding in
your application to capture HTTP client logs (otherwise SLF4J falls back to a
no-op logger).

## Quick start: use a token

```java
import io.github.shalk.openbao.KvClient;
import io.github.shalk.openbao.OpenBaoClient;
import java.net.URI;
import java.util.Collections;
import java.util.Map;

OpenBaoClient client = OpenBaoClient.builder(URI.create("https://bao.example.com"))
        .token(System.getenv("BAO_TOKEN"))
        .build();
KvClient kv = client.kvV2("secret"); // Use kvV1("secret") for a v1 mount.
kv.write("app/config", Collections.singletonMap("enabled", true));
Map<String, Object> config = kv.read("app/config");
System.out.println(config.get("enabled"));
kv.list(""); // list the mount root; keys ending in / are directories
kv.delete("app/config"); // KV v2 soft-deletes the latest version only
```

Pass the server origin without a path. The SDK never reads environment variables
itself. `read` returns an immutable map with JSON types preserved, including
`BigDecimal` for numbers. An absent secret or list may return HTTP 404;
`OpenBaoException` preserves that status instead of returning an empty result.

## Use AppRole (optionally within a namespace)

```java
import io.github.shalk.openbao.AppRoleLogin;

OpenBaoClient client = OpenBaoClient.builder(URI.create("https://bao.example.com"))
        .namespace("team-a") // Omit for the root namespace.
        .build();
AppRoleLogin login = client.auth().loginAppRole(roleId, secretId);
KvClient kv = client.withToken(login.getClientToken()).kvV2("secret");
```

For a custom AppRole mount, use `loginAppRole(mount, roleId, secretId)`. `login`
also returns the lease duration in seconds and the `renewable` flag.

## Renew a token

The SDK exposes the three token renewal endpoints. Renewal is always explicit;
the SDK does not schedule or renew tokens automatically. Each method has an
overload taking an optional `increment` duration string (for example `"30s"` or
`"1h"`); the server may ignore the requested increment.

```java
import io.github.shalk.openbao.TokenRenewal;

// Renew the token configured on this client (POST /v1/auth/token/renew-self).
TokenRenewal renewed = client.withToken(login.getClientToken()).auth().renewSelf("1h");

// Renew another token by token ID (POST /v1/auth/token/renew); the caller
// token must be allowed to update auth/token/renew.
TokenRenewal byToken = client.auth().renew(otherToken, "1h");

// Renew a token by accessor (POST /v1/auth/token/renew-accessor); the caller
// token must be allowed to update auth/token/renew-accessor.
TokenRenewal byAccessor = client.auth().renewAccessor(accessor, "1h");
```

`TokenRenewal` returns the renewed token value (`clientToken` is empty for
accessor renewal), the granted lease duration in seconds, and the `renewable`
flag.

## Configuration

| Builder option | Default | Description |
| --- | --- | --- |
| `token(String)` | none | Static token sent as `X-Vault-Token` |
| `namespace(String)` | none | Namespace sent as `X-Vault-Namespace` |
| `connectTimeoutMillis(int)` | `5000` | Connect timeout in milliseconds |
| `readTimeoutMillis(int)` | `15000` | Read timeout in milliseconds |
| `sslContext(SSLContext)` | JVM default | Custom TLS trust roots for this client only |

Clients are immutable and reusable across threads. `withToken` returns a new
client with the same endpoint, namespace, timeouts, and TLS settings.

## Error handling

Remote failures are checked `OpenBaoException`s with a `Kind`:

- `HTTP` — non-2xx response; `getStatusCode()` returns the HTTP status.
- `TRANSPORT` — network or TLS failure; status is `-1`.
- `RESPONSE_FORMAT` — unexpected or malformed response body.

Invalid local arguments fail with `IllegalArgumentException`. Error messages do
not include URLs, credentials, server bodies, or low-level exception messages.

## Behavior and limitations

- The SDK does not automatically renew tokens, follow HTTP redirects, or
  actively retry.
- Use HTTPS and a node or gateway that can process requests or forward them
  transparently. Optionally configure `sslContext` for private trust roots.
- Mounts and paths are relative, with each segment independently encoded as
  UTF-8. Empty internal segments, dot segments, and backslashes are rejected.
- There is no mount discovery or inferred KV version; pick the mount and
  version explicitly.
- The transport opens and closes its connection per call; there is no exposed
  connection pool or close lifecycle.
- Out of scope: other authentication methods, HA redirects, administration,
  CAS, historical reads, undelete, and permanent destruction.

## BetterCloud migration

Replace `vault.logical().read("secret/app")` with
`client.kvV1("secret").read("app")` (or `kvV2` for a v2 mount). Pick the actual
mount and version explicitly; there is no default version or mount discovery.
The HTTP subset is compatible, but this is not a source- or binary-compatible
replacement for the BetterCloud driver.

## Verify locally

```sh
mvn clean package                 # HTTP and TLS unit tests, no Docker needed
mvn spotless:apply                # Format Java sources with google-java-format
./scripts/smoke-jar.sh            # Smoke test of the packaged JAR with its runtime dependencies
./scripts/test-integration.sh     # Requires Docker Compose v2 and curl
```

The integration script starts and stops temporary dev-mode containers with
random loopback ports and a test-only root token. Never deploy that Compose
file for production. A successful run prints one readiness line per server
and a pass summary; diagnostic output is shown if a step fails. Compatibility
baselines verified by the suite:

| Server | Coverage |
| --- | --- |
| OpenBao 2.4.0 | KV v1/v2 and AppRole in root; AppRole and KV v2 isolation in a child namespace |
| Vault Community 1.20.0 | KV v1/v2 and AppRole in root |

These pinned versions are test fixtures, not deployment recommendations. Vault
Enterprise namespaces have not been verified. See the [HTTP contract](openapi.yaml)
and the [design](DESIGN.md) for the full scope and failure behavior.

## License

Licensed under the [Apache License, Version 2.0](LICENSE).
