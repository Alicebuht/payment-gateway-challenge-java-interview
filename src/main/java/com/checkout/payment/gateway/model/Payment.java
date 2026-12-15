package com.checkout.payment.gateway.model;

import com.checkout.payment.gateway.enums.PaymentStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.UUID;

@Schema(requiredProperties = {"id", "status", "cardNumberLastFour", "expiryMonth", "expiryYear",
    "currency", "amount"})
public record Payment(
    UUID id,
    @Schema(implementation = String.class, allowableValues = {"Authorized", "Declined"})
    PaymentStatus status,
    @Schema(pattern = "^[0-9]{4}$", example = "0001")
    String cardNumberLastFour,
    int expiryMonth,
    int expiryYear,
    String currency,
    long amount) {

  public Payment {
    if (status != PaymentStatus.AUTHORIZED && status != PaymentStatus.DECLINED) {
      throw new IllegalArgumentException("A stored payment must be Authorized or Declined");
    }
    if (cardNumberLastFour == null || !cardNumberLastFour.matches("[0-9]{4}")) {
      throw new IllegalArgumentException("Last four card digits must contain exactly four digits");
    }
  }
}