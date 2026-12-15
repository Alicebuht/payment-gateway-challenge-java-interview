package com.checkout.payment.gateway.model;

import com.checkout.payment.gateway.validation.FutureExpiry;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;

@FutureExpiry
public record PostPaymentRequest(
    @JsonProperty("card_number")
    @NotNull(message = "is required")
    @Pattern(regexp = "[0-9]{14,19}", message = "must contain 14 to 19 digits")
    String cardNumber,
    @JsonProperty("expiry_month")
    @NotNull(message = "is required")
    @Min(value = 1, message = "must be between 1 and 12")
    @Max(value = 12, message = "must be between 1 and 12")
    Integer expiryMonth,
    @JsonProperty("expiry_year")
    @Schema(description = "The expiry month and year must be after the current UTC month.")
    @NotNull(message = "is required")
    @Max(value = 9999, message = "must be no later than 9999")
    Integer expiryYear,
    @NotNull(message = "is required")
    @Pattern(regexp = "GBP|USD|EUR", message = "must be GBP, USD, or EUR")
    String currency,
    @NotNull(message = "is required")
    @Positive(message = "must be positive")
    @Schema(minimum = "1", description = "Amount in minor currency units")
    Long amount,
    @NotNull(message = "is required")
    @Pattern(regexp = "[0-9]{3,4}", message = "must contain 3 to 4 digits")
    String cvv) {

  @Override
  public String toString() {
    return "PostPaymentRequest[redacted]";
  }
}