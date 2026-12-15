package com.checkout.payment.gateway.model;

import com.checkout.payment.gateway.enums.PaymentStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

@Schema(requiredProperties = {"status", "message"})
public record RejectedPaymentResponse(
    @Schema(implementation = String.class, allowableValues = "Rejected")
    PaymentStatus status,
    String message,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<ValidationError> errors) {

  public RejectedPaymentResponse {
    errors = List.copyOf(errors);
  }
}