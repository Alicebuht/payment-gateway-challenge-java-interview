package com.checkout.payment.gateway.bank;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
record BankPaymentResponse(Boolean authorized,
    @JsonProperty("authorization_code") String authorizationCode) {

  @Override
  public String toString() {
    return "BankPaymentResponse[redacted]";
  }
}