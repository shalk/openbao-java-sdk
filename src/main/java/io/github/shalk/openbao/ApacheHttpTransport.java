package io.github.shalk.openbao;

import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.BasicHttpClientConnectionManager;
import org.apache.hc.client5.http.ssl.ClientTlsStrategyBuilder;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.http.config.RegistryBuilder;
import org.apache.hc.core5.http.io.SocketConfig;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.io.CloseMode;
import org.apache.hc.core5.io.ModalCloseable;
import org.apache.hc.core5.util.Timeout;

import javax.net.ssl.SSLContext;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.URI;

final class ApacheHttpTransport implements HttpTransport {
    static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private final String origin;
    private final ConnectionConfig connectionConfig;
    private final SocketConfig socketConfig;
    private final RequestConfig requestConfig;
    private final TlsSocketStrategy tlsStrategy;

    ApacheHttpTransport(String origin, int connectTimeoutMillis, int readTimeoutMillis, SSLContext sslContext) {
        this.origin = origin;
        Timeout readTimeout = Timeout.ofMilliseconds(readTimeoutMillis);
        this.connectionConfig = ConnectionConfig.custom()
                .setConnectTimeout(Timeout.ofMilliseconds(connectTimeoutMillis))
                .setSocketTimeout(readTimeout)
                .build();
        this.socketConfig = SocketConfig.custom().setSoTimeout(readTimeout).build();
        this.requestConfig = RequestConfig.custom()
                .setResponseTimeout(readTimeout)
                .setAuthenticationEnabled(false)
                .build();
        this.tlsStrategy = ClientTlsStrategyBuilder.create()
                .useSystemProperties()
                .setSslContext(sslContext)
                .buildClassic();
    }

    @Override
    public Response execute(String method, String path, String token, String namespace, byte[] body, boolean readBody)
            throws OpenBaoException {
        URI uri = URI.create(origin + path);
        HttpUriRequestBase request = new HttpUriRequestBase(method, uri);
        request.setHeader("Accept", "application/json");
        if (token != null) {
            request.setHeader("X-Vault-Token", token);
        }
        if (namespace != null) {
            request.setHeader("X-Vault-Namespace", namespace);
        }
        if (body != null) {
            request.setEntity(new ByteArrayEntity(body, ContentType.APPLICATION_JSON));
        }

        int status = -1;
        try (CloseableHttpClient client = newClient()) {
            ClassicHttpResponse response = client.executeOpen(null, request, null);
            try {
                int receivedStatus = response.getCode();
                if (receivedStatus < 100 || receivedStatus > 599) {
                    throw new OpenBaoException(OpenBaoException.Kind.RESPONSE_FORMAT, -1, "Invalid HTTP response status");
                }
                status = receivedStatus;
                if (status < 200 || status >= 300) {
                    throw new OpenBaoException(OpenBaoException.Kind.HTTP, status, "Server returned HTTP " + status);
                }
                return new Response(status, readBody ? readBounded(response.getEntity(), status) : null);
            } finally {
                // Do not let graceful close drain an ignored or oversized response body.
                if (response instanceof ModalCloseable) {
                    ((ModalCloseable) response).close(CloseMode.IMMEDIATE);
                } else {
                    request.cancel();
                    try {
                        response.close();
                    } catch (IOException ignored) {
                        // The connection is already being discarded.
                    }
                }
            }
        } catch (SocketTimeoutException e) {
            throw new OpenBaoException(OpenBaoException.Kind.TRANSPORT, status, "HTTP request timed out");
        } catch (IOException | SecurityException e) {
            throw new OpenBaoException(OpenBaoException.Kind.TRANSPORT, status, "HTTP communication failed");
        }
    }

    private CloseableHttpClient newClient() {
        // Scope sockets to one request so shared client views never require a close lifecycle.
        BasicHttpClientConnectionManager manager = BasicHttpClientConnectionManager.create(
                RegistryBuilder.<TlsSocketStrategy>create().register("https", tlsStrategy).build());
        manager.setConnectionConfig(connectionConfig);
        manager.setSocketConfig(socketConfig);
        return HttpClients.custom()
                .setConnectionManager(manager)
                .setConnectionReuseStrategy((request, response, context) -> false)
                .setDefaultRequestConfig(requestConfig)
                .disableAutomaticRetries()
                .disableRedirectHandling()
                .disableCookieManagement()
                .disableContentCompression()
                .build();
    }

    private static byte[] readBounded(HttpEntity entity, int status) throws IOException, OpenBaoException {
        if (entity == null) {
            return new byte[0];
        }
        if (entity.getContentLength() > MAX_RESPONSE_BYTES) {
            throw tooLarge(status);
        }
        // The response owns the stream; closing it aborts an unread or oversized body.
        InputStream in = entity.getContent();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) != -1) {
            if (count > MAX_RESPONSE_BYTES - out.size()) {
                throw tooLarge(status);
            }
            out.write(buffer, 0, count);
        }
        return out.toByteArray();
    }

    private static OpenBaoException tooLarge(int status) {
        return new OpenBaoException(OpenBaoException.Kind.RESPONSE_FORMAT, status, "HTTP response exceeds size limit");
    }
}
