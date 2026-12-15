package com.checkout.payment.gateway.exception;

import java.io.Serial;
import java.util.UUID;

public final class GatewayCapacityException extends RuntimeException {

  @Serial
  private static final long serialVersionUID = 1L;

  private final UUID attemptId;

  public GatewayCapacityException(UUID attemptId) {
    super("Gateway payment processing is busy");
    this.attemptId = attemptId;
  }

  public UUID attemptId() {
    return attemptId;
  }
}