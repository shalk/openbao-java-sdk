package io.github.shalk.openbao;

interface HttpTransport {
    Response execute(String method, String path, String token, String namespace, byte[] body, boolean readBody)
            throws OpenBaoException;

    final class Response {
        final int status;
        final byte[] body;

        Response(int status, byte[] body) {
            this.status = status;
            this.body = body;
        }
    }
}
