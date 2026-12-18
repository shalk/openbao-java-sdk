package io.github.shalk.openbao;

import javax.net.ssl.SSLContext;
import java.net.URI;
import java.util.Map;

/** Immutable, thread-safe synchronous client for OpenBao and compatible Vault endpoints. */
public final class OpenBaoClient {
    private final HttpTransport transport;
    private final String token;
    private final String namespace;

    private OpenBaoClient(HttpTransport transport, String token, String namespace) {
        this.transport = transport;
        this.token = token;
        this.namespace = namespace;
    }

    /** Starts configuration for an HTTP(S) origin, without a path prefix. */
    public static Builder builder(URI endpoint) {
        return new Builder(endpoint);
    }

    /** Returns a client with a replacement token and otherwise identical configuration. */
    public OpenBaoClient withToken(String token) {
        return new OpenBaoClient(transport, headerValue(token), namespace);
    }

    public KvClient kvV1(String mount) {
        return new KvClient(this, Paths.encode(mount, false), false);
    }

    public KvClient kvV2(String mount) {
        return new KvClient(this, Paths.encode(mount, false), true);
    }

    public AuthClient auth() {
        return new AuthClient(this);
    }

    HttpTransport.Response request(String method, String path, Map<String, ?> body, boolean authenticated,
                                   boolean readBody) throws OpenBaoException {
        return transport.execute(method, path, authenticated ? token : null, namespace,
                body == null ? null : JsonCodec.encode(body), readBody);
    }

    private static String headerValue(String value) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("Expected a non-empty header value");
        }
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) < 0x21 || value.charAt(i) > 0x7e) {
                throw new IllegalArgumentException("Header value must contain only visible ASCII");
            }
        }
        return value;
    }

    public static final class Builder {
        private final String origin;
        private String token;
        private String namespace;
        private int connectTimeoutMillis = 5000;
        private int readTimeoutMillis = 15000;
        private SSLContext sslContext;

        private Builder(URI endpoint) {
            if (endpoint == null || endpoint.getHost() == null || endpoint.getRawUserInfo() != null
                    || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null
                    || !("http".equalsIgnoreCase(endpoint.getScheme()) || "https".equalsIgnoreCase(endpoint.getScheme()))
                    || !("".equals(endpoint.getRawPath()) || "/".equals(endpoint.getRawPath()))
                    || endpoint.getPort() == 0 || endpoint.getPort() > 65535) {
                throw new IllegalArgumentException("Expected an HTTP(S) origin without credentials or a path prefix");
            }
            String ascii = endpoint.toASCIIString();
            this.origin = ascii.endsWith("/") ? ascii.substring(0, ascii.length() - 1) : ascii;
        }

        public Builder token(String token) {
            this.token = headerValue(token);
            return this;
        }

        public Builder namespace(String namespace) {
            this.namespace = headerValue(namespace);
            return this;
        }

        public Builder connectTimeoutMillis(int millis) {
            this.connectTimeoutMillis = positiveTimeout(millis);
            return this;
        }

        public Builder readTimeoutMillis(int millis) {
            this.readTimeoutMillis = positiveTimeout(millis);
            return this;
        }

        /** Uses this context for TLS; the transport still verifies the server hostname. */
        public Builder sslContext(SSLContext sslContext) {
            this.sslContext = sslContext;
            return this;
        }

        public OpenBaoClient build() {
            HttpTransport transport = new ApacheHttpTransport(origin, connectTimeoutMillis, readTimeoutMillis, sslContext);
            return new OpenBaoClient(transport, token, namespace);
        }

        private static int positiveTimeout(int millis) {
            if (millis <= 0) {
                throw new IllegalArgumentException("Timeout must be positive");
            }
            return millis;
        }
    }
}
