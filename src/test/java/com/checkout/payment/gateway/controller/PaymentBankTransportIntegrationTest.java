package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.service.PaymentGatewayService;
import com.checkout.payment.gateway.support.CapturingAppender;
import com.checkout.payment.gateway.support.PaymentTestConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@Import(PaymentTestConfiguration.class)
@SpyBean(PaymentsRepository.class)
class PaymentBankTransportIntegrationTest {

  private static final String CARD_NUMBER = "0000000000000001";
  private static final String CVV = "012";
  private static final String SECRET = "bank-secret " + CARD_NUMBER + " " + CVV;
  private static final AtomicInteger BANK_CALLS = new AtomicInteger();
  private static final AtomicLong BANK_BYTES = new AtomicLong();
  private static final AtomicReference<BankBehavior> BEHAVIOR =
      new AtomicReference<>(BankBehavior.INVALID_HEADER);
  private static final AtomicReference<CountDownLatch> RELEASE = new AtomicReference<>();
  private static final HttpServer BANK = startBank();

  private final MockMvc mvc;
  private final ObjectMapper objectMapper;
  private final PaymentsRepository repository;

  @Autowired
  PaymentBankTransportIntegrationTest(MockMvc mvc, ObjectMapper objectMapper,
      PaymentsRepository repository) {
    this.mvc = mvc;
    this.objectMapper = objectMapper;
    this.repository = repository;
  }

  @DynamicPropertySource
  static void bankProperties(DynamicPropertyRegistry registry) {
    registry.add("bank.base-url", () -> "http://127.0.0.1:" + BANK.getAddress().getPort());
    registry.add("bank.read-timeout", () -> "500ms");
  }

  @BeforeEach
  void resetObservations() {
    BANK_CALLS.set(0);
    BANK_BYTES.set(0);
    RELEASE.set(new CountDownLatch(1));
    clearInvocations(repository);
  }

  @AfterEach
  void releaseBank() {
    RELEASE.get().countDown();
  }

  @AfterAll
  static void stopBank() {
    BANK.stop(0);
  }

  @ParameterizedTest(name = "root={0}, bank={1}")
  @MethodSource("failureCases")
  void reportsUnknownOutcomesWithSafeDiagnostics(String levelName, BankBehavior behavior)
      throws IOException {
    BEHAVIOR.set(behavior);
    int expectedStatus = behavior == BankBehavior.READ_TIMEOUT ? 504 : 502;
    Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    Level previousLevel = root.getLevel();
    Level level = Level.toLevel(levelName);
    CapturingAppender events = new CapturingAppender();
    events.start();
    root.addAppender(events);
    root.setLevel(level);
    try {
      MvcResult result = assertTimeout(Duration.ofSeconds(4), () ->
          mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
                  .accept(MediaType.APPLICATION_JSON).content("""
                      {"card_number":"0000000000000001","expiry_month":1,"expiry_year":2030,
                       "currency":"GBP","amount":100,"cvv":"012"}
                      """))
              .andExpect(status().is(expectedStatus)).andReturn());

      String body = result.getResponse().getContentAsString();
      JsonNode json = objectMapper.readTree(body);
      assertThat(json.size()).isEqualTo(4);
      assertThat(json.path("message").asText()).isEqualTo(expectedStatus == 504
          ? "Acquiring bank request timed out" : "Acquiring bank returned an invalid response");
      UUID attemptId = UUID.fromString(json.path("attemptId").asText());
      assertThat(attemptId.version()).isEqualTo(4);
      assertThat(json.path("outcomeUnknown").booleanValue()).isTrue();
      assertThat(json.path("retryable").isBoolean()).isTrue();
      assertThat(json.path("retryable").booleanValue()).isFalse();
      assertThat(body).doesNotContain(CARD_NUMBER, "bank-secret")
          .doesNotContainPattern("(?<![A-Za-z0-9])" + CVV + "(?![A-Za-z0-9])");
      assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isNull();
      assertThat(BANK_CALLS.get()).isEqualTo(1);
      assertThat(BANK_BYTES.get()).isPositive();
      verifyNoInteractions(repository);

      List<ILoggingEvent> captured = events.snapshot();
      List<ILoggingEvent> failures = captured.stream()
          .filter(event -> event.getLoggerName().equals(PaymentGatewayService.class.getName())
              && event.getLevel() == Level.WARN).toList();
      assertThat(failures).singleElement().satisfies(event -> {
        assertThat(event.getFormattedMessage()).contains("attemptId=" + attemptId,
            "reason=" + (expectedStatus == 504 ? "TIMEOUT" : "INVALID_RESPONSE"))
            .containsPattern("elapsedMs=[0-9]+");
        assertThat(event.getThrowableProxy()).isNull();
      });
      if (level != Level.INFO) {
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
            .doesNotContain(CARD_NUMBER, "bank-secret")
            .doesNotContainPattern("(?<![A-Za-z0-9])" + CVV + "(?![A-Za-z0-9])");
      }
    } finally {
      root.setLevel(previousLevel);
      root.detachAppender(events);
      events.stop();
    }
  }

  static Stream<Arguments> failureCases() {
    return Stream.of("INFO", "DEBUG", "TRACE").flatMap(level ->
        Stream.of(BankBehavior.values()).map(behavior -> Arguments.of(level, behavior)));
  }

  private static HttpServer startBank() {
    try {
      // MockRestServiceServer bypasses the JDK transport's response-header logging.
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext("/payments", exchange -> {
        try (exchange) {
          BANK_BYTES.set(exchange.getRequestBody().transferTo(OutputStream.nullOutputStream()));
          BANK_CALLS.incrementAndGet();
          if (BEHAVIOR.get() == BankBehavior.DROP_RESPONSE) {
            return;
          }
          if (BEHAVIOR.get() == BankBehavior.READ_TIMEOUT) {
            try {
              if (!RELEASE.get().await(5, TimeUnit.SECONDS)) {
                throw new IOException("Timed bank fixture was not released");
              }
            } catch (InterruptedException exception) {
              Thread.currentThread().interrupt();
            }
            return;
          }
          exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, SECRET);
          byte[] body = "{\"authorized\":true,\"authorization_code\":\"bank-code\"}"
              .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
        }
      });
      server.start();
      return server;
    } catch (IOException exception) {
      throw new ExceptionInInitializerError(exception);
    }
  }

  private enum BankBehavior {
    INVALID_HEADER,
    DROP_RESPONSE,
    READ_TIMEOUT
  }
}