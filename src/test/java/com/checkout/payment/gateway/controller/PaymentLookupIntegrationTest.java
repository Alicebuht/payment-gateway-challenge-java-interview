package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.support.CapturingAppender;
import com.checkout.payment.gateway.support.PaymentTestConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "server.address=127.0.0.1",
    // The test caller's wire diagnostics are separate from gateway/server logging.
    "logging.level.jdk.internal.httpclient.debug=INFO"})
@Import(PaymentTestConfiguration.class)
@SpyBean(PaymentsRepository.class)
class PaymentLookupIntegrationTest {

  private static final String CARD_NUMBER = "0000000000000001";
  private static final HttpClient CLIENT = HttpClient.newBuilder()
      .connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build();

  @LocalServerPort
  private int port;
  private final ObjectMapper objectMapper;
  private final RestTemplate restTemplate;
  private final PaymentsRepository repository;

  private MockRestServiceServer bank;

  @Autowired
  PaymentLookupIntegrationTest(ObjectMapper objectMapper, RestTemplate restTemplate,
      PaymentsRepository repository) {
    this.objectMapper = objectMapper;
    this.restTemplate = restTemplate;
    this.repository = repository;
  }

  @BeforeEach
  void setUp() {
    bank = MockRestServiceServer.bindTo(restTemplate).build();
    clearInvocations(repository);
  }

  @AfterEach
  void verifyNoBankCallsOrWrites() {
    bank.verify();
    verify(repository, never()).add(any());
  }

  @ParameterizedTest(name = "{0}, Accept={1}")
  @MethodSource("unsupportedFormats")
  void rejectsUnsupportedFormatsBeforeIdConversionOrRepositoryAccess(String outcome, String accept)
      throws IOException, InterruptedException {
    Lookup lookup = lookup(outcome);

    HttpResponse<String> response = getWithSafeLogs(lookup.id(), accept,
        org.slf4j.Logger.ROOT_LOGGER_NAME, Level.INFO);

    assertThat(response.statusCode()).isEqualTo(406);
    assertThat(response.body()).doesNotContain(CARD_NUMBER);
    assertThat(response.headers().firstValue(HttpHeaders.LOCATION)).isEmpty();
    verifyNoInteractions(repository);
  }

  static Stream<Arguments> unsupportedFormats() {
    return outcomes().flatMap(outcome -> Stream.of("application/xml", "text/plain",
        "application/pdf").map(accept -> Arguments.of(outcome, accept)));
  }

  @ParameterizedTest(name = "{0}, Accept={1}")
  @MethodSource("supportedFormats")
  void preservesLookupResultsForSupportedFormats(String outcome, String accept)
      throws IOException, InterruptedException {
    Lookup lookup = lookup(outcome);

    HttpResponse<String> response = getWithSafeLogs(lookup.id(), accept,
        org.slf4j.Logger.ROOT_LOGGER_NAME, Level.INFO);

    assertThat(response.statusCode()).isEqualTo(lookup.status());
    assertThat(MediaType.parseMediaType(response.headers().firstValue(HttpHeaders.CONTENT_TYPE)
        .orElseThrow()).isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
    assertThat(response.headers().firstValue(HttpHeaders.LOCATION)).isEmpty();
    JsonNode json = objectMapper.readTree(response.body());
    if (lookup.payment() == null) {
      assertThat(json.size()).isEqualTo(1);
      assertThat(json.path("message").asText()).isEqualTo(lookup.message());
    } else {
      assertThat(json.size()).isEqualTo(7);
      assertThat(json).isEqualTo(objectMapper.valueToTree(lookup.payment()));
    }
    if (lookup.status() == 400) {
      verifyNoInteractions(repository);
    } else {
      verify(repository).get(UUID.fromString(lookup.id()));
    }
  }

  static Stream<Arguments> supportedFormats() {
    return outcomes().flatMap(outcome -> Stream.of(null, "application/json", "*/*")
        .map(accept -> Arguments.of(outcome, accept)));
  }

  @ParameterizedTest(name = "{0}={1}, Accept={2}")
  @MethodSource("verboseLoggingLevels")
  void keepsMalformedIdsOutOfRealServerDiagnostics(String parent, Level level, String accept)
      throws IOException, InterruptedException {
    HttpResponse<String> response = getWithSafeLogs(CARD_NUMBER, accept, parent, level);

    boolean json = accept.equals("application/json");
    assertThat(response.statusCode()).isEqualTo(json ? 400 : 406);
    assertThat(response.body()).doesNotContain(CARD_NUMBER);
    if (json) {
      assertThat(response.body()).isEqualTo("{\"message\":\"Payment ID is invalid\"}");
    }
    verifyNoInteractions(repository);
  }

  static Stream<Arguments> verboseLoggingLevels() {
    return Stream.of("org.springframework.web", org.slf4j.Logger.ROOT_LOGGER_NAME)
        .flatMap(parent -> Stream.of(Level.DEBUG, Level.TRACE)
            .flatMap(level -> Stream.of("application/json", "application/xml", "text/plain")
                .map(accept -> Arguments.of(parent, level, accept))));
  }

  private static Stream<String> outcomes() {
    return Stream.of("malformed", "blank", "unknown", "authorized", "declined");
  }

  private Lookup lookup(String outcome) {
    return switch (outcome) {
      case "malformed" -> new Lookup(CARD_NUMBER, null, 400, "Payment ID is invalid");
      case "blank" -> new Lookup("%20", null, 400, "Payment ID is invalid");
      case "unknown" -> new Lookup(UUID.randomUUID().toString(), null, 404, "Page not found");
      case "authorized", "declined" -> {
        PaymentStatus status = outcome.equals("authorized")
            ? PaymentStatus.AUTHORIZED : PaymentStatus.DECLINED;
        Payment payment = new Payment(UUID.randomUUID(), status, "0001", 1, 2030,
            "EUR", 2147483648L);
        repository.add(payment);
        clearInvocations(repository);
        yield new Lookup(payment.id().toString(), payment, 200, null);
      }
      default -> throw new IllegalArgumentException("Unknown lookup scenario");
    };
  }

  private HttpResponse<String> getWithSafeLogs(String id, String accept, String parent, Level level)
      throws IOException, InterruptedException {
    Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    Logger logger = (Logger) LoggerFactory.getLogger(parent);
    Level previousLevel = logger.getLevel();
    CapturingAppender events = new CapturingAppender();
    events.start();
    root.addAppender(events);
    logger.setLevel(level);
    try {
      HttpRequest.Builder request = HttpRequest.newBuilder(
          URI.create("http://127.0.0.1:" + port + "/payment/" + id))
          .timeout(Duration.ofSeconds(5)).GET();
      if (accept != null) {
        request.header(HttpHeaders.ACCEPT, accept);
      }
      HttpResponse<String> response = CLIENT.send(request.build(),
          HttpResponse.BodyHandlers.ofString());
      List<ILoggingEvent> captured = events.snapshot();
      if (level == Level.DEBUG || level == Level.TRACE) {
        assertThat(captured).anySatisfy(event -> {
          assertThat(event.getLoggerName()).startsWith("org.springframework.web");
          assertThat(event.getLevel()).isIn(Level.DEBUG, Level.TRACE);
        });
      }
      for (ILoggingEvent event : captured) {
        String exception = event.getThrowableProxy() == null ? ""
            : ThrowableProxyUtil.asString(event.getThrowableProxy());
        assertThat(event.getFormattedMessage() + exception)
            .as("Safe diagnostics from %s", event.getLoggerName())
            .doesNotContain(CARD_NUMBER, "Failure in @ExceptionHandler");
      }
      return response;
    } finally {
      logger.setLevel(previousLevel);
      root.detachAppender(events);
      events.stop();
    }
  }

  private record Lookup(String id, Payment payment, int status, String message) {
  }
}