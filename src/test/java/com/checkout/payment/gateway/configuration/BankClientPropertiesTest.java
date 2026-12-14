package com.checkout.payment.gateway.configuration;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class BankClientPropertiesTest {

  private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
      .withUserConfiguration(PropertiesConfiguration.class)
      .withPropertyValues("bank.base-url=http://localhost:8080",
          "bank.connect-timeout=2s", "bank.read-timeout=5s");

  @Test
  void bindsTheConfiguredUrlAndTimeoutUnits() {
    contextRunner.withPropertyValues("bank.base-url=https://bank.example/gateway",
        "bank.connect-timeout=250ms", "bank.read-timeout=1m").run(context -> {
          assertThat(context).hasNotFailed();
          BankClientProperties properties = context.getBean(BankClientProperties.class);
          assertThat(properties.baseUrl()).isEqualTo(URI.create("https://bank.example/gateway"));
          assertThat(properties.connectTimeout()).isEqualTo(Duration.ofMillis(250));
          assertThat(properties.readTimeout()).isEqualTo(Duration.ofMinutes(1));
        });
  }

  @Test
  void acceptsTheFiniteTimeoutBoundariesSupportedByTheTransport() {
    contextRunner.withPropertyValues("bank.connect-timeout=1ms",
        "bank.read-timeout=2147483647ms").run(context -> {
          assertThat(context).hasNotFailed();
          BankClientProperties properties = context.getBean(BankClientProperties.class);
          assertThat(properties.connectTimeout()).isEqualTo(Duration.ofMillis(1));
          assertThat(properties.readTimeout()).isEqualTo(Duration.ofMillis(Integer.MAX_VALUE));
        });
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "/relative", "//bank.example", "localhost:8080", "file:///tmp/bank",
      "ftp://bank.example", "http://user:password@bank.example", "http://bank.example?x=1",
      "http://bank.example#fragment", "http://bank.example:0", "http://bank.example:65536"})
  void failsStartupForInvalidOrUnsafeBaseUrls(String baseUrl) {
    contextRunner.withPropertyValues("bank.base-url=" + baseUrl)
        .run(context -> assertThat(context).hasFailed());
  }

  @ParameterizedTest(name = "{0} rejects {1}")
  @MethodSource("invalidTimeouts")
  void failsStartupInsteadOfAllowingInfiniteOrOverflowedTimeouts(String property, String value) {
    contextRunner.withPropertyValues(property + "=" + value)
        .run(context -> assertThat(context).hasFailed());
  }

  static Stream<Arguments> invalidTimeouts() {
    return Stream.of("bank.connect-timeout", "bank.read-timeout")
        .flatMap(property -> Stream.of("", "0ms", "-1ms", "1ns", "2147483648ms", "PT99999999999S")
            .map(value -> Arguments.of(property, value)));
  }

  @TestConfiguration(proxyBeanMethods = false)
  @EnableConfigurationProperties(BankClientProperties.class)
  static class PropertiesConfiguration {
  }
}