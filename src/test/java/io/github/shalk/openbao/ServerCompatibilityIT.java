package io.github.shalk.openbao;

import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

public class ServerCompatibilityIT {
  private static final String ROOT_TOKEN = "sdk-test-root";
  private static final String V1 = "sdk/team-kv1";
  private static final String V2 = "sdk-kv2";
  private static final String AUTH = "sdk-approle";
  private static final String POLICY = "sdk-read";

  @Test
  public void openBaoKvAndAppRole() throws Exception {
    checkSharedSubset(endpoint("OPENBAO_IT_URL"));
  }

  @Test
  public void vaultKvAndAppRole() throws Exception {
    checkSharedSubset(endpoint("VAULT_IT_URL"));
  }

  @Test
  public void openBaoNamespaceIsUsedForBothAppRoleAndKv() throws Exception {
    URI endpoint = endpoint("OPENBAO_IT_URL");
    admin(
        endpoint,
        null,
        "POST",
        "sys/namespaces/sdk-team",
        singletonMap("custom_metadata", singletonMap("suite", "sdk")));
    mount(endpoint, "sdk-team", "isolated-kv", 2);
    mount(endpoint, null, "isolated-kv", 2);
    OpenBaoClient root = OpenBaoClient.builder(endpoint).token(ROOT_TOKEN).build();
    OpenBaoClient adminInTeam =
        OpenBaoClient.builder(endpoint).namespace("sdk-team").token(ROOT_TOKEN).build();
    root.kvV2("isolated-kv").write("same", singletonMap("value", "root"));
    adminInTeam.kvV2("isolated-kv").write("same", singletonMap("value", "team"));
    adminInTeam.kvV2("isolated-kv").write("team-only", singletonMap("value", "team"));
    String[] login = appRole(endpoint, "sdk-team", "isolated-kv/data/*");
    OpenBaoClient scoped = OpenBaoClient.builder(endpoint).namespace("sdk-team").build();
    AppRoleLogin auth = scoped.auth().loginAppRole(AUTH, login[0], login[1]);
    KvClient team = scoped.withToken(auth.getClientToken()).kvV2("isolated-kv");
    assertEquals("team", team.read("same").get("value"));
    assertEquals("root", root.kvV2("isolated-kv").read("same").get("value"));
    assertHttp(404, () -> root.kvV2("isolated-kv").read("team-only"));
  }

  private void checkSharedSubset(URI endpoint) throws Exception {
    mount(endpoint, null, V1, 1);
    mount(endpoint, null, V2, 2);
    OpenBaoClient root = OpenBaoClient.builder(endpoint).token(ROOT_TOKEN).build();
    KvClient v1 = root.kvV1(V1);
    KvClient v2 = root.kvV2(V2);
    checkKv(v1);
    checkKv(v2);

    v2.write("versioned", singletonMap("state", "first"));
    v2.write("versioned", singletonMap("state", "second"));
    assertEquals("second", v2.read("versioned").get("state"));
    v2.delete("versioned");
    assertHttp(404, () -> v2.read("versioned"));
    assertTrue(v2.list("").contains("versioned"));
    Map<String, Object> first =
        object(admin(endpoint, null, "GET", V2 + "/data/versioned?version=1", null).get("data"));
    assertEquals("first", object(first.get("data")).get("state"));
    Map<String, Object> versions =
        object(
            object(admin(endpoint, null, "GET", V2 + "/metadata/versioned", null).get("data"))
                .get("versions"));
    Map<String, Object> latest = object(versions.get("2"));
    assertEquals(false, latest.get("destroyed"));
    assertFalse(((String) latest.get("deletion_time")).isEmpty());

    v2.write("allowed", singletonMap("value", "ok"));
    String[] login = appRole(endpoint, null, V2 + "/data/allowed");
    AppRoleLogin auth = root.auth().loginAppRole(AUTH, login[0], login[1]);
    assertTrue(auth.getLeaseDurationSeconds() > 0);
    assertTrue(auth.isRenewable());
    KvClient limited = root.withToken(auth.getClientToken()).kvV2(V2);
    assertEquals("ok", limited.read("allowed").get("value"));
    assertHttp(403, () -> limited.write("allowed", singletonMap("value", "denied")));
    assertEquals("ok", root.kvV2(V2).read("allowed").get("value"));

    TokenRenewal selfRenewal = root.withToken(auth.getClientToken()).auth().renewSelf("10m");
    assertEquals(auth.getClientToken(), selfRenewal.getClientToken());
    assertTrue(selfRenewal.getLeaseDurationSeconds() > 0);
    assertTrue(selfRenewal.isRenewable());

    Map<String, Object> tokenSettings = new LinkedHashMap<>();
    tokenSettings.put("policies", Arrays.asList("default"));
    tokenSettings.put("ttl", "10m");
    tokenSettings.put("renewable", true);
    Map<String, Object> created =
        object(
            object(admin(endpoint, null, "POST", "auth/token/create", tokenSettings).get("auth")));
    TokenRenewal renewed = root.auth().renew((String) created.get("client_token"), "20m");
    assertEquals(created.get("client_token"), renewed.getClientToken());
    assertTrue(renewed.getLeaseDurationSeconds() > 0);
    assertTrue(renewed.isRenewable());
    TokenRenewal renewedAccessor =
        root.auth().renewAccessor((String) created.get("accessor"), "20m");
    assertNotNull(renewedAccessor.getClientToken());
    assertTrue(renewedAccessor.getLeaseDurationSeconds() > 0);
    assertTrue(renewedAccessor.isRenewable());
  }

  private void checkKv(KvClient kv) throws Exception {
    Map<String, Object> data = new LinkedHashMap<>();
    data.put(
        "config", singletonMap("items", Arrays.asList(true, new BigDecimal("1.5"), null, "你好")));
    kv.write("nested/app config", data);
    assertEquals(data, kv.read("nested/app config"));
    assertTrue(kv.list("").contains("nested/"));
    assertEquals(Arrays.asList("app config"), kv.list("nested/"));
    kv.delete("nested/app config");
    assertHttp(404, () -> kv.read("nested/app config"));
  }

  private static void mount(URI endpoint, String ns, String mount, int version) throws Exception {
    Map<String, Object> settings = new LinkedHashMap<>();
    settings.put("type", "kv");
    settings.put("options", singletonMap("version", String.valueOf(version)));
    admin(endpoint, ns, "POST", "sys/mounts/" + mount, settings);
  }

  private static String[] appRole(URI endpoint, String ns, String allowedPath) throws Exception {
    admin(endpoint, ns, "POST", "sys/auth/" + AUTH, singletonMap("type", "approle"));
    admin(
        endpoint,
        ns,
        "PUT",
        "sys/policies/acl/" + POLICY,
        singletonMap("policy", "path \"" + allowedPath + "\" { capabilities = [\"read\"] }"));
    admin(
        endpoint, ns, "POST", "auth/" + AUTH + "/role/sdk", singletonMap("token_policies", POLICY));
    String prefix = "auth/" + AUTH + "/role/sdk/";
    Map<String, Object> role =
        object(admin(endpoint, ns, "GET", prefix + "role-id", null).get("data"));
    Map<String, Object> secret =
        object(
            admin(endpoint, ns, "POST", prefix + "secret-id", singletonMap("num_uses", 1))
                .get("data"));
    return new String[] {(String) role.get("role_id"), (String) secret.get("secret_id")};
  }

  // Fixture setup and independent verification use raw HTTP, not SDK routing or auth.
  private static Map<String, Object> admin(
      URI endpoint, String ns, String method, String path, Map<String, ?> body) throws Exception {
    HttpURLConnection connection =
        (HttpURLConnection) endpoint.resolve("/v1/" + path).toURL().openConnection();
    connection.setConnectTimeout(5000);
    connection.setReadTimeout(5000);
    connection.setInstanceFollowRedirects(false);
    connection.setRequestMethod(method);
    connection.setRequestProperty("X-Vault-Token", ROOT_TOKEN);
    if (ns != null) {
      connection.setRequestProperty("X-Vault-Namespace", ns);
    }
    try {
      if (body != null) {
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "application/json");
        try (OutputStream out = connection.getOutputStream()) {
          out.write(JsonCodec.encode(body));
        }
      }
      int code = connection.getResponseCode();
      assertTrue(code >= 200 && code < 300, "Fixture " + method + " " + path + ": HTTP " + code);
      if (code == 204) {
        return java.util.Collections.emptyMap();
      }
      try (InputStream in = connection.getInputStream();
          ByteArrayOutputStream out = new ByteArrayOutputStream()) {
        byte[] buffer = new byte[4096];
        int n;
        while ((n = in.read(buffer)) != -1) {
          out.write(buffer, 0, n);
        }
        return JsonCodec.decode(new HttpTransport.Response(code, out.toByteArray()));
      }
    } finally {
      connection.disconnect();
    }
  }

  private static Map<String, Object> object(Object value) throws OpenBaoException {
    return JsonCodec.object(value, 200);
  }

  private static URI endpoint(String var) {
    String value = System.getenv(var);
    assertNotNull(value, "Missing " + var + "; run scripts/test-integration.sh");
    return URI.create(value);
  }

  private static void assertHttp(int status, Executable operation) {
    OpenBaoException e = assertThrows(OpenBaoException.class, operation);
    assertEquals(OpenBaoException.Kind.HTTP, e.getKind());
    assertEquals(status, e.getStatusCode());
  }
}
