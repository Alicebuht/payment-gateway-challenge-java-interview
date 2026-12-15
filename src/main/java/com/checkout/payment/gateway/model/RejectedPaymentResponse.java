package com.checkout.payment.gateway.model;

import com.checkout.payment.gateway.enums.PaymentStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public record RejectedPaymentResponse(PaymentStatus status, String message,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ValidationError> errors) {

  public RejectedPaymentResponse {
    errors = List.copyOf(errors);
  }
}