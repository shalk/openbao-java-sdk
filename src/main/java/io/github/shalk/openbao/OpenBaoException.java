package io.github.shalk.openbao;

/** Failure to complete or decode an OpenBao or Vault operation. */
public final class OpenBaoException extends Exception {
    private static final long serialVersionUID = 1L;

    public enum Kind { HTTP, TRANSPORT, RESPONSE_FORMAT }

    private final Kind kind;
    private final int statusCode;

    OpenBaoException(Kind kind, int statusCode, String message) {
        super(message);
        this.kind = kind;
        this.statusCode = statusCode;
    }

    public Kind getKind() {
        return kind;
    }

    /** Returns the HTTP status code, or -1 if no valid status was received. */
    public int getStatusCode() {
        return statusCode;
    }
}
