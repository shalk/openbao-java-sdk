package io.github.shalk.openbao;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;

final class UrlConnectionTransport implements HttpTransport {
    static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private final String origin;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;
    private final SSLContext sslContext;

    UrlConnectionTransport(String origin, int connectTimeoutMillis, int readTimeoutMillis, SSLContext sslContext) {
        this.origin = origin;
        this.connectTimeoutMillis = connectTimeoutMillis;
        this.readTimeoutMillis = readTimeoutMillis;
        this.sslContext = sslContext;
    }

    @Override
    public Response execute(String method, String path, String token, String namespace, byte[] body, boolean readBody)
            throws OpenBaoException {
        HttpURLConnection connection = null;
        int status = -1;
        try {
            connection = (HttpURLConnection) new URL(origin + path).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(connectTimeoutMillis);
            connection.setReadTimeout(readTimeoutMillis);
            connection.setRequestMethod(method);
            if (sslContext != null && connection instanceof HttpsURLConnection) {
                ((HttpsURLConnection) connection).setSSLSocketFactory(sslContext.getSocketFactory());
            }
            connection.setRequestProperty("Accept", "application/json");
            if (token != null) {
                connection.setRequestProperty("X-Vault-Token", token);
            }
            if (namespace != null) {
                connection.setRequestProperty("X-Vault-Namespace", namespace);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                connection.setFixedLengthStreamingMode(body.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body);
                }
            }
            int receivedStatus = connection.getResponseCode();
            if (receivedStatus < 100 || receivedStatus > 599) {
                throw new OpenBaoException(OpenBaoException.Kind.RESPONSE_FORMAT, -1, "Invalid HTTP response status");
            }
            status = receivedStatus;
            if (status < 200 || status >= 300) {
                throw new OpenBaoException(OpenBaoException.Kind.HTTP, status, "Server returned HTTP " + status);
            }
            return new Response(status, readBody ? readBounded(connection, status) : null);
        } catch (SocketTimeoutException e) {
            throw new OpenBaoException(OpenBaoException.Kind.TRANSPORT, status, "HTTP request timed out");
        } catch (IOException | SecurityException e) {
            throw new OpenBaoException(OpenBaoException.Kind.TRANSPORT, status, "HTTP communication failed");
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static byte[] readBounded(HttpURLConnection connection, int status) throws IOException, OpenBaoException {
        if (connection.getContentLengthLong() > MAX_RESPONSE_BYTES) {
            throw tooLarge(status);
        }
        try (InputStream in = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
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
    }

    private static OpenBaoException tooLarge(int status) {
        return new OpenBaoException(OpenBaoException.Kind.RESPONSE_FORMAT, status, "HTTP response exceeds size limit");
    }
}
