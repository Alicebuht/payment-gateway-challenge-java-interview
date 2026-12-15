package com.checkout.payment.gateway.bank;

import java.io.Serial;

public final class BankClientException extends RuntimeException {

  @Serial
  private static final long serialVersionUID = 1L;

  private final Reason reason;

  public BankClientException(Reason reason) {
    super(reason.message);
    this.reason = reason;
  }

  public Reason reason() {
    return reason;
  }

  public enum Reason {
    CONNECT_FAILED("Acquiring bank is unavailable"),
    UNAVAILABLE("Acquiring bank is unavailable"),
    TIMEOUT("Acquiring bank request timed out"),
    INVALID_RESPONSE("Acquiring bank returned an invalid response");

    private final String message;

    Reason(String message) {
      this.message = message;
    }
  }
}