package com.checkout.payment.gateway.configuration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "gateway")
public record GatewayCapacityProperties(int maxConcurrentPayments) {

  public GatewayCapacityProperties {
    if (maxConcurrentPayments < 1) {
      throw new IllegalArgumentException(
          "gateway.max-concurrent-payments must be a positive integer");
    }
  }
}