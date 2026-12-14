package com.checkout.payment.gateway.configuration;

import java.net.URI;
import java.time.Duration;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "bank")
public record BankClientProperties(URI baseUrl, Duration connectTimeout, Duration readTimeout) {

  private static final Duration MIN_TIMEOUT = Duration.ofMillis(1);
  private static final Duration MAX_TIMEOUT = Duration.ofMillis(Integer.MAX_VALUE);
  private static final Pattern HTTP_SCHEME = Pattern.compile("https?", Pattern.CASE_INSENSITIVE);

  public BankClientProperties {
    if (baseUrl == null || baseUrl.getHost() == null || baseUrl.getScheme() == null
        || !HTTP_SCHEME.matcher(baseUrl.getScheme()).matches()
        || baseUrl.getRawUserInfo() != null || baseUrl.getRawQuery() != null
        || baseUrl.getRawFragment() != null || baseUrl.getPort() == 0
        || baseUrl.getPort() > 65535) {
      throw new IllegalArgumentException(
          "bank.base-url must be an HTTP(S) URL without credentials, query, or fragment");
    }
    requireFiniteTimeout(connectTimeout, "bank.connect-timeout");
    requireFiniteTimeout(readTimeout, "bank.read-timeout");
  }

  private static void requireFiniteTimeout(Duration timeout, String property) {
    if (timeout == null || timeout.compareTo(MIN_TIMEOUT) < 0
        || timeout.compareTo(MAX_TIMEOUT) > 0) {
      throw new IllegalArgumentException(property + " must be between 1ms and 2147483647ms");
    }
  }
}