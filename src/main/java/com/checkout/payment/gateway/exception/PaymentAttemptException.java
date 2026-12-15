package com.checkout.payment.gateway.exception;

import com.checkout.payment.gateway.bank.BankClientException;
import com.checkout.payment.gateway.bank.BankClientException.Reason;
import java.io.Serial;
import java.util.UUID;

public final class PaymentAttemptException extends RuntimeException {

  @Serial
  private static final long serialVersionUID = 1L;

  private final UUID attemptId;
  private final Reason reason;

  public PaymentAttemptException(UUID attemptId, BankClientException failure) {
    super(failure.getMessage());
    this.attemptId = attemptId;
    this.reason = failure.reason();
  }

  public UUID attemptId() {
    return attemptId;
  }

  public Reason reason() {
    return reason;
  }
}