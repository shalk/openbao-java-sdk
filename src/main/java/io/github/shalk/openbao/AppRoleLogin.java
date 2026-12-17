package io.github.shalk.openbao;

/** Credentials and lease information returned by an AppRole login. */
public final class AppRoleLogin {
    private final String clientToken;
    private final long leaseDurationSeconds;
    private final boolean renewable;

    AppRoleLogin(String clientToken, long leaseDurationSeconds, boolean renewable) {
        this.clientToken = clientToken;
        this.leaseDurationSeconds = leaseDurationSeconds;
        this.renewable = renewable;
    }

    public String getClientToken() {
        return clientToken;
    }

    public long getLeaseDurationSeconds() {
        return leaseDurationSeconds;
    }

    public boolean isRenewable() {
        return renewable;
    }
}
