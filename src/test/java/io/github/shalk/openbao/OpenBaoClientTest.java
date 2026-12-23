package io.github.shalk.openbao;

import static java.util.Collections.singletonMap;
import static org.junit.jupiter.api.Assertions.*;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

public class OpenBaoClientTest {
  private final List<HttpServer> servers = new ArrayList<>();
  private final BlockingQueue<Request> requests = new LinkedBlockingQueue<>();

  @AfterEach
  public void stopServers() {
    servers.forEach(server -> server.stop(0));
  }

  @Test
  public void kvV1ReadsWritesListsAndDeletes() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              record(exchange);
              if (!exchange.getRequestMethod().equals("GET")) {
                reply(exchange, 204, "");
              } else if ("list=true".equals(exchange.getRequestURI().getRawQuery())) {
                reply(exchange, 200, "{\"data\":{\"keys\":[\"one\",\"nested/\"]}}");
              } else {
                reply(exchange, 200, "{\"data\":{\"values\":[1.25,true,null,\"测试\"]}}");
              }
            });
    KvClient kv = OpenBaoClient.builder(endpoint).token("test-token").build().kvV1("team/kv");
    Map<String, Object> secret = kv.read("nested/测试 ?#+%");
    Request read = request("GET", "/v1/team/kv/nested/%E6%B5%8B%E8%AF%95%20%3F%23%2B%25");
    assertEquals("test-token", read.token);
    assertNull(read.namespace);
    assertEquals(Arrays.asList(new BigDecimal("1.25"), true, null, "测试"), secret.get("values"));
    assertThrows(UnsupportedOperationException.class, secret::clear);
    assertThrows(UnsupportedOperationException.class, ((List<?>) secret.get("values"))::clear);
    kv.write("one", secret);
    Request write = request("POST", "/v1/team/kv/one");
    assertEquals(secret, decode(write.body));
    assertEquals("application/json; charset=UTF-8", write.contentType);
    assertEquals(Arrays.asList("one", "nested/"), kv.list(""));
    request("GET", "/v1/team/kv/?list=true");
    kv.delete("one");
    request("DELETE", "/v1/team/kv/one");
  }

  @Test
  public void kvV2UsesDataAndMetadataSeparately() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              record(exchange);
              String path = exchange.getRequestURI().getPath();
              if (path.contains("/metadata/")) {
                reply(exchange, 200, "{\"data\":{\"keys\":[\"app\"]}}");
              } else if (exchange.getRequestMethod().equals("GET")) {
                reply(
                    exchange,
                    200,
                    "{\"data\":{\"data\":{\"enabled\":true},\"metadata\":{\"version\":2}}}");
              } else {
                reply(exchange, 204, "");
              }
            });
    KvClient kv = OpenBaoClient.builder(endpoint).namespace("team/sub").build().kvV2("custom");
    assertEquals(singletonMap("enabled", true), kv.read("nested/app"));
    assertEquals("team/sub", request("GET", "/v1/custom/data/nested/app").namespace);
    kv.write("nested/app", singletonMap("enabled", true));
    assertEquals(
        singletonMap("data", singletonMap("enabled", true)),
        decode(request("POST", "/v1/custom/data/nested/app").body));
    assertEquals(Collections.singletonList("app"), kv.list("nested/"));
    request("GET", "/v1/custom/metadata/nested/?list=true");
    kv.list("");
    request("GET", "/v1/custom/metadata/?list=true");
    kv.delete("nested/app");
    request("DELETE", "/v1/custom/data/nested/app");
  }

  @Test
  public void appRoleDoesNotSendOldTokenAndRetainsNamespace() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              record(exchange);
              if (exchange.getRequestMethod().equals("POST")) {
                reply(
                    exchange,
                    200,
                    "{\"auth\":{\"client_token\":\"fresh-token\",\"lease_duration\":300,\"renewable\":true}}");
              } else {
                reply(exchange, 200, "{\"data\":{}}");
              }
            });
    OpenBaoClient original =
        OpenBaoClient.builder(endpoint).namespace("team").token("old-token").build();
    AppRoleLogin login = original.auth().loginAppRole("role-id", "role-secret");
    Request request = request("POST", "/v1/auth/approle/login");
    assertEquals("team", request.namespace);
    assertNull(request.token);
    assertEquals("role-id", decode(request.body).get("role_id"));
    assertEquals("role-secret", decode(request.body).get("secret_id"));
    assertEquals(300, login.getLeaseDurationSeconds());
    assertTrue(login.isRenewable());
    assertFalse(login.toString().contains(login.getClientToken()));
    original.withToken(login.getClientToken()).kvV1("kv").read("key");
    Request authorized = request("GET", "/v1/kv/key");
    assertEquals("fresh-token", authorized.token);
    assertEquals("team", authorized.namespace);
    original.kvV1("kv").read("key");
    assertEquals("old-token", request("GET", "/v1/kv/key").token);
  }

  @Test
  public void renewsTokensThroughAllThreeEndpoints() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              record(exchange);
              if (exchange.getRequestURI().getPath().endsWith("renew-accessor")) {
                reply(
                    exchange,
                    200,
                    "{\"auth\":{\"client_token\":\"\",\"lease_duration\":900,\"renewable\":true}}");
              } else {
                reply(
                    exchange,
                    200,
                    "{\"auth\":{\"client_token\":\"renewed-token\",\"lease_duration\":3600,\"renewable\":true}}");
              }
            });
    OpenBaoClient client =
        OpenBaoClient.builder(endpoint).namespace("team").token("current-token").build();

    TokenRenewal self = client.auth().renewSelf("1h");
    Request selfRequest = request("POST", "/v1/auth/token/renew-self");
    assertEquals("current-token", selfRequest.token);
    assertEquals("team", selfRequest.namespace);
    assertEquals("1h", decode(selfRequest.body).get("increment"));
    assertEquals("renewed-token", self.getClientToken());
    assertEquals(3600, self.getLeaseDurationSeconds());
    assertTrue(self.isRenewable());
    assertFalse(self.toString().contains(self.getClientToken()));

    client.auth().renewSelf();
    Request selfDefault = request("POST", "/v1/auth/token/renew-self");
    assertEquals("current-token", selfDefault.token);
    assertEquals(0, selfDefault.body.length);

    client.auth().renew("other-token", "30m");
    Request renewRequest = request("POST", "/v1/auth/token/renew");
    assertEquals("current-token", renewRequest.token);
    assertEquals("team", renewRequest.namespace);
    assertEquals("other-token", decode(renewRequest.body).get("token"));
    assertEquals("30m", decode(renewRequest.body).get("increment"));

    client.auth().renew("other-token");
    Request renewDefault = request("POST", "/v1/auth/token/renew");
    assertEquals(singletonMap("token", "other-token"), decode(renewDefault.body));

    TokenRenewal accessor = client.auth().renewAccessor("accessor-1", "5m");
    Request accessorRequest = request("POST", "/v1/auth/token/renew-accessor");
    assertEquals("current-token", accessorRequest.token);
    assertEquals("team", accessorRequest.namespace);
    assertEquals("accessor-1", decode(accessorRequest.body).get("accessor"));
    assertEquals("5m", decode(accessorRequest.body).get("increment"));
    assertEquals("", accessor.getClientToken());
    assertEquals(900, accessor.getLeaseDurationSeconds());
    assertTrue(accessor.isRenewable());

    client.auth().renewAccessor("accessor-1");
    Request accessorDefault = request("POST", "/v1/auth/token/renew-accessor");
    assertEquals(singletonMap("accessor", "accessor-1"), decode(accessorDefault.body));

    AuthClient auth = client.auth();
    assertThrows(IllegalArgumentException.class, () -> auth.renewSelf(" "));
    assertThrows(IllegalArgumentException.class, () -> auth.renew(""));
    assertThrows(IllegalArgumentException.class, () -> auth.renew("token", ""));
    assertThrows(IllegalArgumentException.class, () -> auth.renewAccessor(null));
    assertThrows(IllegalArgumentException.class, () -> auth.renewAccessor("accessor", " "));
  }

  @Test
  public void redirectsAreNeverFollowedForReadsOrAppRole() throws Exception {
    AtomicInteger hits = new AtomicInteger();
    URI target =
        mock(
            exchange -> {
              hits.incrementAndGet();
              reply(exchange, 200, "{}");
            });
    URI source =
        mock(
            exchange -> {
              record(exchange);
              exchange.getResponseHeaders().set("Location", target + "/other");
              reply(exchange, 307, "");
            });
    OpenBaoClient client = OpenBaoClient.builder(source).token("example-token").build();
    failure(OpenBaoException.Kind.HTTP, 307, () -> client.kvV1("kv").read("key"));
    failure(OpenBaoException.Kind.HTTP, 307, () -> client.auth().loginAppRole("role", "secret"));
    failure(OpenBaoException.Kind.HTTP, 307, () -> client.auth().renewSelf());
    request("GET", "/v1/kv/key");
    request("POST", "/v1/auth/approle/login");
    request("POST", "/v1/auth/token/renew-self");
    assertEquals(0, hits.get());
  }

  @Test
  public void doesNotRetryServiceUnavailable() throws Exception {
    AtomicInteger hits = new AtomicInteger();
    URI endpoint =
        mock(
            exchange -> {
              int attempt = hits.incrementAndGet();
              exchange.getResponseHeaders().set("Retry-After", "0");
              reply(exchange, attempt == 1 ? 503 : 200, "{\"data\":{}}");
            });
    KvClient kv = OpenBaoClient.builder(endpoint).build().kvV1("kv");
    failure(OpenBaoException.Kind.HTTP, 503, () -> kv.read("key"));
    assertEquals(1, hits.get());
  }

  @Test
  public void errorsDoNotExposeCredentialsOrResponseBodies() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              record(exchange);
              String path = exchange.getRequestURI().getPath();
              int code = path.endsWith("missing") ? 404 : path.endsWith("malformed") ? 200 : 403;
              reply(exchange, code, "private-response app-secret test-token");
            });
    OpenBaoClient client = OpenBaoClient.builder(endpoint).token("test-token").build();
    OpenBaoException[] errors = {
      failure(
          OpenBaoException.Kind.HTTP, 403, () -> client.auth().loginAppRole("role", "app-secret")),
      failure(OpenBaoException.Kind.HTTP, 404, () -> client.kvV1("kv").list("missing")),
      failure(OpenBaoException.Kind.RESPONSE_FORMAT, 200, () -> client.kvV1("kv").read("malformed"))
    };
    for (OpenBaoException error : errors) {
      assertFalse(error.toString().contains("private-response"));
      assertFalse(error.toString().contains("app-secret"));
      assertFalse(error.toString().contains("test-token"));
      assertNull(error.getCause());
    }
  }

  @Test
  public void rejectsWrongShapeAndExcessiveJsonDepth() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              String path = exchange.getRequestURI().getPath();
              if (path.endsWith("deep")) {
                String inner = "true";
                for (int i = 0; i < 64; i++) {
                  inner = "[" + inner + "]";
                }
                reply(exchange, 200, "{\"data\":{\"deep\":" + inner + "}}");
              } else if (path.endsWith("login")) {
                reply(
                    exchange,
                    200,
                    "{\"auth\":{\"client_token\":\"value\",\"lease_duration\":1.9,\"renewable\":true}}");
              } else if (path.endsWith("renew-self")) {
                reply(
                    exchange,
                    200,
                    "{\"auth\":{\"client_token\":\"value\",\"lease_duration\":-1,\"renewable\":true}}");
              } else {
                reply(exchange, 200, "{\"data\":{\"keys\":[\"string\",4]}}");
              }
            });
    OpenBaoClient client = OpenBaoClient.builder(endpoint).build();
    failure(OpenBaoException.Kind.RESPONSE_FORMAT, 200, () -> client.kvV1("kv").read("deep"));
    failure(OpenBaoException.Kind.RESPONSE_FORMAT, 200, () -> client.kvV1("kv").list("bad"));
    failure(
        OpenBaoException.Kind.RESPONSE_FORMAT,
        200,
        () -> client.auth().loginAppRole("role", "secret"));
    failure(OpenBaoException.Kind.RESPONSE_FORMAT, 200, () -> client.auth().renewSelf());
  }

  @Test
  public void rejectsOversizedChunkedResponse() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              exchange.sendResponseHeaders(200, 0);
              try (OutputStream out = exchange.getResponseBody()) {
                byte[] chunk = new byte[8192];
                for (int pos = 0;
                    pos <= ApacheHttpTransport.MAX_RESPONSE_BYTES;
                    pos += chunk.length) {
                  out.write(chunk);
                }
              }
            });
    KvClient kv = OpenBaoClient.builder(endpoint).build().kvV1("kv");
    failure(OpenBaoException.Kind.RESPONSE_FORMAT, 200, () -> kv.read("large"));
  }

  @Test
  public void honorsReadTimeout() throws Exception {
    URI endpoint =
        mock(
            exchange -> {
              try {
                Thread.sleep(300);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
              } finally {
                exchange.close();
              }
            });
    KvClient kv = OpenBaoClient.builder(endpoint).readTimeoutMillis(40).build().kvV1("kv");
    OpenBaoException failure = failure(OpenBaoException.Kind.TRANSPORT, -1, () -> kv.read("slow"));
    assertEquals("HTTP request timed out", failure.getMessage());
  }

  @Test
  public void tlsRequiresTrustAndHostnameEvenWithCustomContext() throws Exception {
    final String alias = "localhost";
    char[] password = "changeit".toCharArray();
    KeyStore keys = KeyStore.getInstance("JKS");
    try (InputStream in = getClass().getResourceAsStream("/localhost-test.jks")) {
      keys.load(in, password);
    }
    KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
    kmf.init(keys, password);
    SSLContext serverTls = SSLContext.getInstance("TLS");
    serverTls.init(kmf.getKeyManagers(), null, null);
    KeyStore anchors = KeyStore.getInstance("JKS");
    anchors.load(null, null);
    anchors.setCertificateEntry(alias, keys.getCertificate(alias));
    TrustManagerFactory tmf =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
    tmf.init(anchors);
    SSLContext clientTls = SSLContext.getInstance("TLS");
    clientTls.init(null, tmf.getTrustManagers(), null);
    HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setHttpsConfigurator(new HttpsConfigurator(serverTls));
    start(server, exchange -> reply(exchange, 200, "{\"data\":{\"trusted\":true}}"));
    int port = server.getAddress().getPort();
    URI local = URI.create("https://localhost:" + port);
    failure(
        OpenBaoException.Kind.TRANSPORT,
        -1,
        () -> OpenBaoClient.builder(local).build().kvV1("kv").read("key"));
    assertEquals(
        singletonMap("trusted", true),
        OpenBaoClient.builder(local).sslContext(clientTls).build().kvV1("kv").read("key"));
    URI wrongName = URI.create("https://127.0.0.1:" + port);
    failure(
        OpenBaoException.Kind.TRANSPORT,
        -1,
        () ->
            OpenBaoClient.builder(wrongName).sslContext(clientTls).build().kvV1("kv").read("key"));
  }

  @Test
  public void rejectsInvalidConfigurationAndPayloadBeforeNetwork() {
    assertThrows(
        IllegalArgumentException.class, () -> OpenBaoClient.builder(URI.create("https://x/base")));
    assertThrows(
        IllegalArgumentException.class, () -> OpenBaoClient.builder(URI.create("https://u:p@x")));
    OpenBaoClient.Builder builder = OpenBaoClient.builder(URI.create("http://localhost:1/"));
    assertThrows(IllegalArgumentException.class, () -> builder.namespace("n\r\nInjected: value"));
    assertThrows(IllegalArgumentException.class, () -> builder.connectTimeoutMillis(0));
    OpenBaoClient client = builder.build();
    KvClient kv = client.kvV1("kv");
    assertThrows(IllegalArgumentException.class, () -> kv.read("./x"));
    assertThrows(IllegalArgumentException.class, () -> kv.read("x//y"));
    assertThrows(IllegalArgumentException.class, () -> kv.read(""));
    assertThrows(
        IllegalArgumentException.class, () -> kv.write("x", singletonMap("value", Double.NaN)));
    assertThrows(
        IllegalArgumentException.class, () -> kv.write("x", singletonMap("value", "\uD800")));
    List<Object> cycle = new ArrayList<>();
    cycle.add(cycle);
    assertThrows(IllegalArgumentException.class, () -> kv.write("x", singletonMap("cycle", cycle)));
  }

  private void start(HttpServer server, HttpHandler handler) {
    servers.add(server);
    server.createContext("/", handler);
    server.start();
  }

  private URI mock(HttpHandler handler) throws IOException {
    HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    start(server, handler);
    return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
  }

  private static void reply(HttpExchange exchange, int code, String body) throws IOException {
    byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
    exchange.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
    try (OutputStream out = exchange.getResponseBody()) {
      out.write(bytes);
    }
  }

  private void record(HttpExchange exchange) throws IOException {
    try (InputStream in = exchange.getRequestBody();
        ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[1024];
      int n;
      while ((n = in.read(buffer)) != -1) {
        out.write(buffer, 0, n);
      }
      requests.add(new Request(exchange, out.toByteArray()));
    }
  }

  private Request request(String method, String path) throws InterruptedException {
    Request request = requests.poll(2, TimeUnit.SECONDS);
    assertNotNull(request);
    assertEquals(method, request.method);
    assertEquals(path, request.path);
    return request;
  }

  private static Map<String, Object> decode(byte[] body) throws OpenBaoException {
    return JsonCodec.decode(new HttpTransport.Response(200, body));
  }

  private static OpenBaoException failure(
      OpenBaoException.Kind kind, int status, Executable action) {
    OpenBaoException error = assertThrows(OpenBaoException.class, action);
    assertEquals(kind, error.getKind());
    assertEquals(status, error.getStatusCode());
    return error;
  }

  private static final class Request {
    final String method, path, token, namespace, contentType;
    final byte[] body;

    Request(HttpExchange exchange, byte[] body) {
      this.method = exchange.getRequestMethod();
      this.path = exchange.getRequestURI().toASCIIString();
      this.token = exchange.getRequestHeaders().getFirst("X-Vault-Token");
      this.namespace = exchange.getRequestHeaders().getFirst("X-Vault-Namespace");
      this.contentType = exchange.getRequestHeaders().getFirst("Content-Type");
      this.body = body;
    }
  }
}
