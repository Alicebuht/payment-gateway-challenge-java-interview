package com.checkout.payment.gateway.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class GatewayCapacityPropertiesTest {

  private final ApplicationContextRunner runner = new ApplicationContextRunner()
      .withUserConfiguration(PropertiesConfiguration.class)
      .withPropertyValues("gateway.max-concurrent-payments=32");

  @Test
  void bindsTheProcessingLimit() {
    runner.withPropertyValues("gateway.max-concurrent-payments=8")
        .run(context -> {
          assertThat(context).hasNotFailed();
          assertThat(context.getBean(GatewayCapacityProperties.class))
              .isEqualTo(new GatewayCapacityProperties(8));
        });
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "0", "-1", "1.5", "2147483648", "unlimited"})
  void rejectsNonpositiveOrUnrepresentableLimits(String value) {
    runner.withPropertyValues("gateway.max-concurrent-payments=" + value)
        .run(context -> assertThat(context).hasFailed());
  }

  @TestConfiguration(proxyBeanMethods = false)
  @EnableConfigurationProperties(GatewayCapacityProperties.class)
  static class PropertiesConfiguration {
  }
}