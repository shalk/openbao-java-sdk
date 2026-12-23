package io.github.shalk.openbao;

/** Lease information returned by a token renewal request. */
public final class TokenRenewal {
  private final String clientToken;
  private final long leaseDurationSeconds;
  private final boolean renewable;

  TokenRenewal(String clientToken, long leaseDurationSeconds, boolean renewable) {
    this.clientToken = clientToken;
    this.leaseDurationSeconds = leaseDurationSeconds;
    this.renewable = renewable;
  }

  /**
   * Returns the renewed token, or an empty string when renewing by accessor.
   *
   * <p>The server does not return the token value for accessor-based renewal.
   */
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
