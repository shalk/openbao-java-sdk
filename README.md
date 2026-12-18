# OpenBao Java SDK

A synchronous **Java 8+** client with **no external runtime dependencies** for the
OpenBao and Vault KV APIs. It supports KV v1 and v2 (read, write, list, delete),
static tokens, AppRole login, and optional namespace headers. The first
version is under development (`0.1.0-SNAPSHOT`); build it locally with
`mvn install` and use `io.github.shalk:openbao-java-sdk:0.1.0-SNAPSHOT`.
Apache HttpClient 5 Classic and minimal-json are resolved at build time and
relocated into the main JAR. Applications do not need to supply either library.

## Use a token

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

For a custom AppRole mount, use `loginAppRole(mount, roleId, secretId)`. The SDK
never automatically renews tokens, follows HTTP redirects, or actively retries.
Use HTTPS and a node or gateway that can process requests or forward them
transparently. Optionally configure `sslContext` for private trust roots.

## BetterCloud migration

Replace `vault.logical().read("secret/app")` with
`client.kvV1("secret").read("app")` (or `kvV2` for a v2 mount). Pick the actual
mount and version explicitly; there is no default version or mount discovery.
The HTTP subset is compatible, but this is not a source- or binary-compatible
replacement for the BetterCloud driver.

## Verify locally

```sh
mvn clean package                 # HTTP and TLS unit tests, no Docker needed
./scripts/smoke-jar.sh            # Smoke test of the JAR with no other dependencies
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
# openbao-java-sdk

## License

Licensed under the [Apache License, Version 2.0](LICENSE). Third-party
licenses and notices are included under `META-INF/` in the SDK JAR.
