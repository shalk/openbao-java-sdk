# OpenBao Java SDK v0.1 design

The SDK targets Java 8+. It implements a subset
of the OpenBao and Vault HTTP APIs ([openapi.yaml](openapi.yaml)); it is neither
a BetterCloud API/ABI replacement nor a generated client. BetterCloud 5.1.0
informs the synchronous design, not the public types or routing heuristics.

## Public interface

- `OpenBaoClient.builder(URI)` accepts an HTTP(S) origin (no path prefix, query,
  fragment, or user info). Configure `token`, `namespace`,
  `connectTimeoutMillis` (default 5000), `readTimeoutMillis` (default 15000),
  and `sslContext`. No configuration is read from environment variables.
- Clients are immutable and reusable across threads. `withToken` returns a
  new client with the same endpoint, namespace, timeouts and TLS settings.
- `kvV1(mount)` and `kvV2(mount)` return `KvClient`, with `read`, `write`,
  `list`, and `delete`. `read` returns an immutable `Map<String, Object>`;
  nested objects and lists are immutable and numbers use `BigDecimal`.
  Writes take maps with string keys and JSON values (maps, lists, strings,
  booleans, numbers, and null). `list("")` addresses the mount root. A final
  slash is accepted on non-root list paths so returned directory keys can be
  passed back to `list`.
- `auth().loginAppRole(roleId, secretId)` and
  `auth().loginAppRole(mount, roleId, secretId)` return an `AppRoleLogin` with
  the token, lease duration in seconds and renewable flag. Login sends the
  namespace, if set, but not an existing token. No automatic renewal.
- `auth().renewSelf()` / `renewSelf(increment)` renew the configured token;
  `renew(token)` / `renew(token, increment)` renew another token by token ID;
  `renewAccessor(accessor)` / `renewAccessor(accessor, increment)` renew by
  accessor. They return a `TokenRenewal` with the token value (empty for
  accessor renewal), lease duration in seconds and renewable flag. `increment`
  is an optional duration string such as `"30s"` or `"1h"` passed through
  unchanged; null omits it. All three send the configured token and namespace;
  `renew` and `renewAccessor` put the target token or accessor in the body.
- Remote failures are checked `OpenBaoException`s: `HTTP`, `TRANSPORT`, or
  `RESPONSE_FORMAT`; `getStatusCode()` returns the HTTP status when known,
  otherwise `-1`. Invalid local arguments fail with `IllegalArgumentException`.

## Request flow and failure behavior

`KvClient` / `AuthClient` → `HttpTransport` → Apache HttpClient 5 (classic,
synchronous) → bounded UTF-8 JSON codec.

The transport closes its connection and HTTP client after each call. It does
not expose connection pooling or a public close lifecycle. HttpClient 5 and
minimal-json are regular Maven dependencies; `slf4j-api` is `provided` and uses
the consumer's SLF4J binding when present. The JAR retains the SDK license
under `META-INF/`.

Mounts and paths are relative, with each segment independently encoded as
UTF-8. Empty internal segments, dot segments and backslashes are rejected.
There is no mount discovery, no inferred KV version, and no fallback request.
List uses `GET ?list=true`; v2 delete soft-deletes the latest version only.

The transport verifies the server certificate chain and hostname. A custom
`SSLContext` applies only to that client; no global defaults are changed.
The SDK does not follow 3xx responses or actively retry. A network failure
while writing does not prove the operation did not happen. The read timeout
is not an overall deadline; the SDK does not expose a separate write
timeout. Use a single node, the active node, or an entry
point that forwards requests transparently. Use HTTPS outside local tests.

Read/list/login require a JSON success response with the expected fields;
write/delete accept any 2xx without requiring a response body. A 404 is not
converted to an empty value or list. HTTP errors are not parsed for their
message; URLs, credentials, server bodies and low-level exception messages
are not included in SDK error messages. The codec uses upstream minimal-json
0.9.5 (MIT) without source changes. The SDK caps responses at 4 MiB and
checks the 64-container nesting limit before invoking the parser.

## Verification and scope

Mock-server tests cover HTTP/TLS and failure cases. Docker Compose integration
runs the same real-service use cases against OpenBao and Vault Community, with
sub-namespace coverage on OpenBao. Java 8 and 21 each run the packaged-JAR smoke
test. Vault Enterprise namespaces are not verified. Other authentication
methods, HA redirects, administration, CAS, historical reads, undelete and
permanent destruction are out of scope.
