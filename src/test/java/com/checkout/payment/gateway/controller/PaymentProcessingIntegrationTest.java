package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.aMapWithSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.web.client.RestTemplate;

@SpringBootTest(properties = "bank.base-url=http://localhost:8080")
@AutoConfigureMockMvc
@Import(PaymentProcessingIntegrationTest.FixedTimeConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class PaymentProcessingIntegrationTest {

  private static final String CARD_NUMBER = "0000000000000001";
  private static final String NUMERIC_CARD_NUMBER = "2222405343240001";
  private static final String CVV = "012";
  private static final String BANK_CODE = "e05425ed-370e-4e16-a4cf-798c458bb7b4";
  private static final String VALID_REQUEST = """
      {"card_number":"0000000000000001","expiry_month":1,"expiry_year":2030,
       "currency":"EUR","amount":2147483648,"cvv":"012"}
      """;

  @Autowired
  private MockMvc mvc;
  @Autowired
  private ObjectMapper objectMapper;
  @Autowired
  private RestTemplate restTemplate;
  @SpyBean
  private PaymentsRepository repository;

  private MockRestServiceServer bank;

  @BeforeEach
  void setUp() {
    bank = MockRestServiceServer.bindTo(restTemplate).build();
    clearInvocations(repository);
  }

  @AfterEach
  void verifyBankCalls() {
    bank.verify();
  }

  @ParameterizedTest
  @MethodSource("finalOutcomesAndResponseFormats")
  void createsThenRetrievesTheSameSafePaymentWithoutAnotherBankCall(PaymentStatus expected,
      String accept) throws Exception {
    boolean authorized = expected == PaymentStatus.AUTHORIZED;
    bank.expect(ExpectedCount.once(), requestTo("http://localhost:8080/payments"))
        .andExpect(method(HttpMethod.POST))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(content().json("""
            {"card_number":"0000000000000001","expiry_date":"01/2030",
             "currency":"EUR","amount":2147483648,"cvv":"012"}
            """, true))
        .andRespond(withSuccess("{\"authorized\":" + authorized
            + ",\"authorization_code\":\"" + (authorized ? BANK_CODE : "") + "\"}",
            MediaType.APPLICATION_JSON));

    MockHttpServletRequestBuilder request = post("/payment")
        .contentType(MediaType.APPLICATION_JSON).content(VALID_REQUEST);
    if (!accept.isEmpty()) {
      request.accept(accept);
    }
    MvcResult created = mvc.perform(request)
        .andExpect(status().isCreated())
        .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(
            MediaType.APPLICATION_JSON))
        .andExpect(jsonPath("$", aMapWithSize(7)))
        .andExpect(jsonPath("$.status").value(expected.getName()))
        .andExpect(jsonPath("$.cardNumberLastFour").value("0001"))
        .andExpect(jsonPath("$.expiryMonth").value(1))
        .andExpect(jsonPath("$.expiryYear").value(2030))
        .andExpect(jsonPath("$.currency").value("EUR"))
        .andExpect(jsonPath("$.amount").value(2147483648L))
        .andReturn();

    String createdBody = created.getResponse().getContentAsString();
    JsonNode json = objectMapper.readTree(createdBody);
    UUID id = UUID.fromString(json.get("id").asText());
    String location = created.getResponse().getHeader(HttpHeaders.LOCATION);
    assertThat(id.version()).isEqualTo(4);
    assertThat(id.toString()).isNotEqualTo(BANK_CODE);
    assertThat(location).isEqualTo("/payment/" + id);
    assertThat(createdBody).doesNotContain(CARD_NUMBER, BANK_CODE);
    Payment payment = new Payment(id, expected, "0001", 1, 2030, "EUR", 2147483648L);
    assertThat(repository.get(id)).contains(payment);
    bank.verify();
    bank.reset();

    mvc.perform(get(location))
        .andExpect(status().isOk())
        .andExpect(MockMvcResultMatchers.content().json(createdBody, true));

    verify(repository).add(payment);
  }

  static Stream<Arguments> finalOutcomesAndResponseFormats() {
    return Stream.of(PaymentStatus.AUTHORIZED, PaymentStatus.DECLINED)
        .flatMap(outcome -> Stream.of("", MediaType.APPLICATION_JSON_VALUE, MediaType.ALL_VALUE)
            .map(accept -> Arguments.of(outcome, accept)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"application/xml", "text/plain", "application/pdf"})
  void rejectsUnsupportedResponseFormatsBeforeCallingTheBankOrSaving(String accept)
      throws Exception {
    mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
            .accept(accept).content(VALID_REQUEST))
        .andExpect(status().isNotAcceptable())
        .andExpect(MockMvcResultMatchers.header().doesNotExist(HttpHeaders.LOCATION));

    verify(repository, never()).add(any());
  }

  @ParameterizedTest
  @MethodSource("verboseLoggingFailures")
  void keepsRejectedCardDataOutOfFrameworkDiagnostics(Level level, String body,
      CapturedOutput output) throws Exception {
    Logger webLogger = (Logger) LoggerFactory.getLogger("org.springframework.web");
    Level previousLevel = webLogger.getLevel();
    boolean previousAdditive = webLogger.isAdditive();
    ListAppender<ILoggingEvent> events = new ListAppender<>();
    events.start();
    webLogger.addAppender(events);
    webLogger.setAdditive(false);
    webLogger.setLevel(level);
    try {
      assertRejected(body, output, NUMERIC_CARD_NUMBER, CVV + "x");

      assertThat(events.list).anySatisfy(event ->
          assertThat(event.getLevel()).isIn(Level.DEBUG, Level.TRACE));
      for (ILoggingEvent event : events.list) {
        String exception = event.getThrowableProxy() == null ? ""
            : ThrowableProxyUtil.asString(event.getThrowableProxy());
        assertThat(event.getFormattedMessage() + exception)
            .doesNotContain(CARD_NUMBER, NUMERIC_CARD_NUMBER, CVV + "x")
            .doesNotContainPattern("(?<![0-9])" + CVV + "(?![0-9])");
      }
    } finally {
      webLogger.setLevel(previousLevel);
      webLogger.setAdditive(previousAdditive);
      webLogger.detachAppender(events);
      events.stop();
    }
  }

  static Stream<Arguments> verboseLoggingFailures() {
    String invalidFields = VALID_REQUEST.replace(CARD_NUMBER, CARD_NUMBER + "x")
        .replace("\"" + CVV + "\"", "\"" + CVV + "x\"");
    String numericPan = VALID_REQUEST.replace("\"" + CARD_NUMBER + "\"", NUMERIC_CARD_NUMBER);
    return Stream.of(Level.DEBUG, Level.TRACE)
        .flatMap(level -> Stream.of(invalidFields, numericPan)
            .map(body -> Arguments.of(level, body)));
  }

  @ParameterizedTest
  @CsvSource({"card_number, sensitive-invalid-card", "cvv, 012x"})
  void rejectsInvalidFieldsWithoutBankCallsWritesOrSensitiveOutput(String field, String value,
      CapturedOutput output) throws Exception {
    ObjectNode request = (ObjectNode) objectMapper.readTree(VALID_REQUEST);
    request.put(field, value);

    assertRejected(request.toString(), output, value);
  }

  @Test
  void validatesTheCombinedExpiryBeforeCallingTheBank(CapturedOutput output) throws Exception {
    ObjectNode request = (ObjectNode) objectMapper.readTree(VALID_REQUEST);
    request.put("expiry_month", 12);
    request.put("expiry_year", 2026);

    assertRejected(request.toString(), output);
  }

  @ParameterizedTest
  @MethodSource("invalidJsonBodies")
  void rejectsJsonBindingFailuresWithoutBankCallsWritesOrSensitiveOutput(String body,
      CapturedOutput output) throws Exception {
    assertRejected(body, output, NUMERIC_CARD_NUMBER);
  }

  static Stream<String> invalidJsonBodies() {
    return Stream.of(
        VALID_REQUEST.replace("\"" + CARD_NUMBER + "\"", NUMERIC_CARD_NUMBER),
        VALID_REQUEST + "{}",
        "{\"card_number\":\"" + CARD_NUMBER + "\",\"cvv\":\"" + CVV + "\"");
  }

  private void assertRejected(String body, CapturedOutput output, String... rejectedValues)
      throws Exception {
    int outputStart = output.getAll().length();
    MvcResult result = mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
            .content(body))
        .andExpect(status().isBadRequest())
        .andReturn();

    String response = result.getResponse().getContentAsString();
    assertThat(response).doesNotContain(CARD_NUMBER, CVV, BANK_CODE);
    String requestOutput = output.getAll().substring(outputStart);
    assertThat(requestOutput).doesNotContain(CARD_NUMBER)
        .doesNotContainPattern("(?<![0-9])" + CVV + "(?![0-9])");
    for (String value : rejectedValues) {
      assertThat(response).doesNotContain(value);
      assertThat(requestOutput).doesNotContain(value);
    }
    JsonNode json = objectMapper.readTree(response);
    assertThat(json.get("message").asText()).isEqualTo("Payment request is invalid");
    assertThat(json.has("id")).isFalse();
    verify(repository, never()).add(any());
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class FixedTimeConfiguration {

    @Bean
    @Primary
    Clock paymentProcessingClock() {
      return Clock.fixed(Instant.parse("2026-12-14T12:00:00Z"), ZoneOffset.UTC);
    }
  }
}