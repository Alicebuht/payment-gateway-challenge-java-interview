package com.checkout.payment.gateway.bank;

import com.fasterxml.jackson.annotation.JsonProperty;

record BankPaymentRequest(
    @JsonProperty("card_number") String cardNumber,
    @JsonProperty("expiry_date") String expiryDate,
    String currency,
    long amount,
    String cvv) {

  @Override
  public String toString() {
    return "BankPaymentRequest[redacted]";
  }
}