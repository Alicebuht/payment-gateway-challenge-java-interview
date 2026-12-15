package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.support.PaymentTestConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class PaymentBankTransportIntegrationTest {

  private static final String CARD_NUMBER = "0000000000000001";
  private static final String CVV = "012";
  private static final String SECRET = "bank-secret " + CARD_NUMBER + " " + CVV;
  private static final AtomicInteger BANK_CALLS = new AtomicInteger();
  private static final HttpServer BANK = startBank();

  @Autowired
  private MockMvc mvc;
  @Autowired
  private ObjectMapper objectMapper;
  @SpyBean
  private PaymentsRepository repository;

  @DynamicPropertySource
  static void bankProperties(DynamicPropertyRegistry registry) {
    registry.add("bank.base-url", () -> "http://127.0.0.1:" + BANK.getAddress().getPort());
  }

  @BeforeEach
  void resetObservations() {
    BANK_CALLS.set(0);
    clearInvocations(repository);
  }

  @AfterAll
  static void stopBank() {
    BANK.stop(0);
  }

  @ParameterizedTest(name = "root={0}")
  @ValueSource(strings = {"INFO", "DEBUG", "TRACE"})
  void excludesSensitiveBankHeadersFromRealTransportDiagnostics(String levelName) throws Exception {
    Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    Level previousLevel = root.getLevel();
    Level level = Level.toLevel(levelName);
    ListAppender<ILoggingEvent> events = new ListAppender<>();
    events.start();
    root.addAppender(events);
    root.setLevel(level);
    try {
      MvcResult result = mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
              .accept(MediaType.APPLICATION_JSON).content("""
                  {"card_number":"0000000000000001","expiry_month":1,"expiry_year":2030,
                   "currency":"GBP","amount":100,"cvv":"012"}
                  """))
          .andExpect(status().isBadGateway()).andReturn();

      String body = result.getResponse().getContentAsString();
      JsonNode json = objectMapper.readTree(body);
      assertThat(json.size()).isEqualTo(1);
      assertThat(json.path("message").asText())
          .isEqualTo("Acquiring bank returned an invalid response");
      assertThat(body).doesNotContain(CARD_NUMBER, CVV, "bank-secret");
      assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isNull();
      assertThat(BANK_CALLS.get()).isEqualTo(1);
      verifyNoInteractions(repository);

      List<ILoggingEvent> captured;
      synchronized (events) {
        captured = List.copyOf(events.list);
      }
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

  private static HttpServer startBank() {
    try {
      // MockRestServiceServer bypasses the JDK transport's response-header logging.
      HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext("/payments", exchange -> {
        try {
          BANK_CALLS.incrementAndGet();
          exchange.getRequestBody().transferTo(OutputStream.nullOutputStream());
          exchange.getResponseHeaders().set(HttpHeaders.CONTENT_TYPE, SECRET);
          byte[] body = "{\"authorized\":true,\"authorization_code\":\"bank-code\"}"
              .getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(200, body.length);
          exchange.getResponseBody().write(body);
        } finally {
          exchange.close();
        }
      });
      server.start();
      return server;
    } catch (IOException exception) {
      throw new ExceptionInInitializerError(exception);
    }
  }
}