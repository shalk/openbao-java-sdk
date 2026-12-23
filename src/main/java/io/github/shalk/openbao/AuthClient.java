package io.github.shalk.openbao;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

/** Authentication and token renewal operations, independent of any token already configured. */
public final class AuthClient {
  private final OpenBaoClient client;

  AuthClient(OpenBaoClient client) {
    this.client = client;
  }

  public AppRoleLogin loginAppRole(String roleId, String secretId) throws OpenBaoException {
    return loginAppRole("approle", roleId, secretId);
  }

  public AppRoleLogin loginAppRole(String mount, String roleId, String secretId)
      throws OpenBaoException {
    if (roleId == null || roleId.isEmpty() || secretId == null || secretId.isEmpty()) {
      throw new IllegalArgumentException("Role ID and secret ID are required");
    }
    Map<String, String> body = new LinkedHashMap<>();
    body.put("role_id", roleId);
    body.put("secret_id", secretId);
    HttpTransport.Response response =
        client.request(
            "POST", "/v1/auth/" + Paths.encode(mount, false) + "/login", body, false, true);
    Map<String, Object> auth = authObject(response);
    String token = clientToken(auth, response.status);
    if (token.isEmpty()) {
      throw JsonCodec.invalidResponse(response.status);
    }
    return new AppRoleLogin(
        token, leaseDuration(auth, response.status), renewable(auth, response.status));
  }

  /** Renews the token configured on this client using the default TTL. */
  public TokenRenewal renewSelf() throws OpenBaoException {
    return renewSelf(null);
  }

  /**
   * Renews the token configured on this client.
   *
   * @param increment requested lease increment such as {@code "30s"} or {@code "1h"}, or null for
   *     the default TTL. The server may ignore the requested increment.
   */
  public TokenRenewal renewSelf(String increment) throws OpenBaoException {
    Map<String, String> body = new LinkedHashMap<>();
    putIncrement(body, increment);
    return parseRenewal(post("/v1/auth/token/renew-self", body.isEmpty() ? null : body));
  }

  /** Renews another token by token ID using the default TTL. */
  public TokenRenewal renew(String token) throws OpenBaoException {
    return renew(token, null);
  }

  /**
   * Renews another token by token ID.
   *
   * @param increment requested lease increment such as {@code "30s"} or {@code "1h"}, or null for
   *     the default TTL. The server may ignore the requested increment.
   */
  public TokenRenewal renew(String token, String increment) throws OpenBaoException {
    requireNonEmpty(token, "Token is required");
    Map<String, String> body = new LinkedHashMap<>();
    body.put("token", token);
    putIncrement(body, increment);
    return parseRenewal(post("/v1/auth/token/renew", body));
  }

  /** Renews a token by accessor using the default TTL. */
  public TokenRenewal renewAccessor(String accessor) throws OpenBaoException {
    return renewAccessor(accessor, null);
  }

  /**
   * Renews a token by accessor.
   *
   * @param increment requested lease increment such as {@code "30s"} or {@code "1h"}, or null for
   *     the default TTL. The server may ignore the requested increment.
   */
  public TokenRenewal renewAccessor(String accessor, String increment) throws OpenBaoException {
    requireNonEmpty(accessor, "Accessor is required");
    Map<String, String> body = new LinkedHashMap<>();
    body.put("accessor", accessor);
    putIncrement(body, increment);
    return parseRenewal(post("/v1/auth/token/renew-accessor", body));
  }

  private HttpTransport.Response post(String path, Map<String, String> body)
      throws OpenBaoException {
    return client.request("POST", path, body, true, true);
  }

  private static void putIncrement(Map<String, String> body, String increment) {
    if (increment != null) {
      requireNonEmpty(increment, "Increment must be non-empty");
      body.put("increment", increment);
    }
  }

  private static void requireNonEmpty(String value, String message) {
    if (value == null || value.trim().isEmpty()) {
      throw new IllegalArgumentException(message);
    }
  }

  private static TokenRenewal parseRenewal(HttpTransport.Response response)
      throws OpenBaoException {
    Map<String, Object> auth = authObject(response);
    return new TokenRenewal(
        clientToken(auth, response.status),
        leaseDuration(auth, response.status),
        renewable(auth, response.status));
  }

  private static Map<String, Object> authObject(HttpTransport.Response response)
      throws OpenBaoException {
    Map<String, Object> decoded = JsonCodec.decode(response);
    return JsonCodec.object(decoded.get("auth"), response.status);
  }

  private static String clientToken(Map<String, Object> auth, int status) throws OpenBaoException {
    Object token = auth.get("client_token");
    if (!(token instanceof String)) {
      throw JsonCodec.invalidResponse(status);
    }
    return (String) token;
  }

  private static long leaseDuration(Map<String, Object> auth, int status) throws OpenBaoException {
    Object duration = auth.get("lease_duration");
    if (!(duration instanceof BigDecimal)) {
      throw JsonCodec.invalidResponse(status);
    }
    long seconds;
    try {
      seconds = ((BigDecimal) duration).longValueExact();
    } catch (ArithmeticException e) {
      throw JsonCodec.invalidResponse(status);
    }
    if (seconds < 0) {
      throw JsonCodec.invalidResponse(status);
    }
    return seconds;
  }

  private static boolean renewable(Map<String, Object> auth, int status) throws OpenBaoException {
    Object renewable = auth.get("renewable");
    if (!(renewable instanceof Boolean)) {
      throw JsonCodec.invalidResponse(status);
    }
    return (Boolean) renewable;
  }
}
