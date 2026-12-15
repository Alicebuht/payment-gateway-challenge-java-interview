package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.support.PaymentTestConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.stream.Stream;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.client.RestTemplate;

@SpringBootTest(properties = "bank.base-url=http://localhost:8080")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(PaymentTestConfiguration.class)
@SpyBean(PaymentsRepository.class)
@ExtendWith(OutputCaptureExtension.class)
class PaymentErrorIntegrationTest {

  private static final String CARD_NUMBER = "0000000000000001";
  private static final String CVV = "012";
  private static final String SECRET = "bank-secret " + CARD_NUMBER + " " + CVV;
  private static final String VALID_REQUEST = """
      {"card_number":"0000000000000001","expiry_month":1,"expiry_year":2030,
       "currency":"EUR","amount":2147483648,"cvv":"012"}
      """;
  private static final String AUTHORIZED =
      "{\"authorized\":true,\"authorization_code\":\"bank-code\"}";
  private static final String BANK_URL = "http://localhost:8080/payments";

  private final MockMvc mvc;
  private final ObjectMapper objectMapper;
  private final RestTemplate restTemplate;
  private final PaymentsRepository repository;

  private MockRestServiceServer bank;

  @Autowired
  PaymentErrorIntegrationTest(MockMvc mvc, ObjectMapper objectMapper, RestTemplate restTemplate,
      PaymentsRepository repository) {
    this.mvc = mvc;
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
  void verifyBankCalls() {
    bank.verify();
  }

  @ParameterizedTest
  @MethodSource("requiredFields")
  void rejectsEveryMissingOrNullField(String field, boolean explicitNull, CapturedOutput output)
      throws Exception {
    ObjectNode request = request();
    if (explicitNull) {
      request.putNull(field);
    } else {
      request.remove(field);
    }

    JsonNode rejected = reject(request.toString(), output);

    assertThat(errorFor(rejected, field).path("message").asText()).isEqualTo("is required");
  }

  static Stream<Arguments> requiredFields() {
    return Stream.of("card_number", "expiry_month", "expiry_year", "currency", "amount", "cvv")
        .flatMap(field -> Stream.of(false, true).map(isNull -> Arguments.of(field, isNull)));
  }

  @ParameterizedTest
  @MethodSource("blankFields")
  void rejectsBlankStringFields(String field, String value, CapturedOutput output)
      throws Exception {
    ObjectNode request = request();
    request.put(field, value);

    JsonNode rejected = reject(request.toString(), output);

    assertThat(errorFor(rejected, field).path("message").asText()).isNotBlank();
  }

  static Stream<Arguments> blankFields() {
    return Stream.of("card_number", "currency", "cvv")
        .flatMap(field -> Stream.of("", " ", "\t").map(value -> Arguments.of(field, value)));
  }

  @ParameterizedTest
  @CsvSource(value = {
      "card_number|\"2222405343240\"", "card_number|\"22224053432400010000\"",
      "card_number|\"222240534324000a\"", "card_number|\"222240534324000١\"",
      "card_number|\"2222 405343240001\"", "cvv|\"12\"", "cvv|\"12345\"",
      "cvv|\"12a\"", "cvv|\"١٢٣\"", "expiry_month|0", "expiry_month|13",
      "expiry_month|-1", "expiry_year|10000", "currency|\"JPY\"", "currency|\"eur\"",
      "currency|\"EU\"", "currency|\"EURO\"", "amount|0", "amount|-1"}, delimiter = '|')
  void rejectsFieldBoundariesWithApiFieldNames(String field, String jsonValue,
      CapturedOutput output) throws Exception {
    ObjectNode request = request();
    request.set(field, objectMapper.readTree(jsonValue));

    JsonNode rejected = reject(request.toString(), output);

    assertThat(errorFor(rejected, field).path("message").asText()).isNotBlank();
  }

  @ParameterizedTest
  @CsvSource({"12, 2026", "11, 2026", "12, 2025", "1, 0", "1, -1", "1, 2147483647"})
  void includesCombinedExpiryViolations(int month, int year, CapturedOutput output)
      throws Exception {
    ObjectNode request = request();
    request.put("expiry_month", month);
    request.put("expiry_year", year);

    JsonNode rejected = reject(request.toString(), output);

    assertThat(errorFor(rejected, "expiry").path("message").asText())
        .isEqualTo("expiry must be in a future month");
  }

  @Test
  void reportsAllRequiredFieldsInStableOrder(CapturedOutput output) throws Exception {
    JsonNode rejected = reject("{}", output);

    assertThat(rejected.path("errors").size()).isEqualTo(6);
    String[] fields = {"amount", "card_number", "currency", "cvv", "expiry_month", "expiry_year"};
    for (int index = 0; index < fields.length; index++) {
      assertThat(rejected.path("errors").get(index).path("field").asText())
          .isEqualTo(fields[index]);
    }
  }

  @ParameterizedTest
  @CsvSource(value = {
      "card_number|2222405343240001", "cvv|123", "expiry_month|\"1\"",
      "expiry_year|\"2030\"", "amount|\"100\"", "amount|1.5", "expiry_month|1.5",
      "expiry_year|2030.5", "amount|9223372036854775808", "expiry_month|2147483648",
      "expiry_year|2147483648", "card_number|true", "cvv|false", "currency|123",
      "amount|true", "card_number|{}", "cvv|[]", "amount|\"\""}, delimiter = '|')
  void rejectsCoercionAndOverflowWithoutConversionDiagnostics(String field, String jsonValue,
      CapturedOutput output) throws Exception {
    ObjectNode request = request();
    request.set(field, objectMapper.readTree(jsonValue));

    JsonNode rejected = reject(request.toString(), output);

    assertThat(rejected.has("errors")).isFalse();
  }

  @ParameterizedTest
  @MethodSource("invalidDocuments")
  void rejectsMissingMalformedAndTrailingJson(String body, CapturedOutput output) throws Exception {
    JsonNode rejected = reject(body, output);

    assertThat(rejected.has("errors")).isFalse();
  }

  static Stream<String> invalidDocuments() {
    return Stream.of("", " ", "null", "[]", "true", "{",
        "{\"card_number\":\"" + CARD_NUMBER + "\",\"cvv\":\"" + CVV + "\"",
        VALID_REQUEST + "{}", VALID_REQUEST + "[]", VALID_REQUEST + "true",
        VALID_REQUEST + "garbage");
  }

  @ParameterizedTest
  @ValueSource(strings = {"GBP", "USD", "EUR"})
  void acceptsNextMonthAndTheMaximumAmountWithoutLosingDigits(String currency) throws Exception {
    ObjectNode request = request();
    request.put("card_number", "0000000000000000001");
    request.put("cvv", "0000");
    request.put("expiry_year", 2027);
    request.put("currency", currency);
    request.put("amount", Long.MAX_VALUE);
    bank.expect(ExpectedCount.once(), requestTo(BANK_URL))
        .andRespond(withSuccess(AUTHORIZED, MediaType.APPLICATION_JSON));

    MvcResult result = mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
            .content(request + " \r\n\t"))
        .andExpect(status().isCreated()).andReturn();

    JsonNode payment = objectMapper.readTree(result.getResponse().getContentAsString());
    assertThat(payment.size()).isEqualTo(7);
    assertThat(payment.path("cardNumberLastFour").asText()).isEqualTo("0001");
    assertThat(payment.path("amount").longValue()).isEqualTo(Long.MAX_VALUE);
    assertThat(payment.path("currency").asText()).isEqualTo(currency);
    assertThat(repository.get(UUID.fromString(payment.path("id").asText()))).isPresent();
    verify(repository).add(any());
  }

  @ParameterizedTest
  @CsvSource({"503, 503", "400, 502", "429, 502", "500, 502", "502, 502", "504, 502",
      "201, 502", "202, 502", "204, 502", "302, 502", "599, 502"})
  void mapsBankStatusesWithoutSavingOrRetrying(int upstream, int expected, CapturedOutput output)
      throws Exception {
    bank.expect(ExpectedCount.once(), requestTo(BANK_URL))
        .andRespond(withStatus(HttpStatusCode.valueOf(upstream))
            .header(HttpHeaders.RETRY_AFTER, "30")
            .contentType(MediaType.APPLICATION_JSON).body(upstream < 400 ? AUTHORIZED : SECRET));

    assertBankFailure(expected, expected == 503 ? "Acquiring bank is unavailable"
        : "Acquiring bank returned an invalid response", output);
  }

  @ParameterizedTest
  @CsvSource({"refused, 503, true", "dns, 503, true", "handshake, 503, true",
      "timeout, 504, false", "wrapped-timeout, 504, false", "dropped, 502, false"})
  void mapsTransportFailuresWithoutSavingOrRetrying(String kind, int expected,
      boolean retryable, CapturedOutput output) throws Exception {
    IOException cause = switch (kind) {
      case "refused" -> new ConnectException(SECRET);
      case "dns" -> new UnknownHostException(SECRET);
      case "handshake" -> new SSLHandshakeException(SECRET);
      case "timeout" -> new SocketTimeoutException(SECRET);
      case "dropped" -> new EOFException(SECRET);
      default -> new IOException(SECRET, new SocketTimeoutException(SECRET));
    };
    bank.expect(ExpectedCount.once(), requestTo(BANK_URL)).andRespond(withException(cause));

    String message = switch (expected) {
      case 503 -> "Acquiring bank is unavailable";
      case 504 -> "Acquiring bank request timed out";
      default -> "Acquiring bank returned an invalid response";
    };
    assertBankFailure(expected, message, output, retryable);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "{}", "{\"authorized\":true}",
      "{\"authorized\":\"" + CARD_NUMBER + "\",\"authorization_code\":\"" + CVV + "\"}"})
  void mapsInvalidBankBodiesWithoutEchoingTheUpstreamResponse(String body, CapturedOutput output)
      throws Exception {
    bank.expect(ExpectedCount.once(), requestTo(BANK_URL))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    assertBankFailure(502, "Acquiring bank returned an invalid response", output);
  }

  @ParameterizedTest
  @ValueSource(strings = {HttpHeaders.CONTENT_LENGTH, HttpHeaders.CONTENT_TYPE})
  void mapsMalformedBankHeadersToASafeTechnicalFailure(String header, CapturedOutput output)
      throws Exception {
    bank.expect(ExpectedCount.once(), requestTo(BANK_URL)).andRespond(httpRequest -> {
      MockClientHttpResponse response = new MockClientHttpResponse(
          AUTHORIZED.getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
      response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
      response.getHeaders().set(header, SECRET);
      return response;
    });

    assertBankFailure(502, "Acquiring bank returned an invalid response", output);
  }

  @Test
  void mapsATimeoutDuringJsonReadingWithoutSaving(CapturedOutput output) throws Exception {
    bank.expect(ExpectedCount.once(), requestTo(BANK_URL)).andRespond(httpRequest -> {
      MockClientHttpResponse response =
          new MockClientHttpResponse(timingOutAfter(), HttpStatus.OK);
      response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
      return response;
    });

    assertBankFailure(504, "Acquiring bank request timed out", output);
  }

  @ParameterizedTest
  @ValueSource(strings = {"not-a-uuid", "00000000-0000-0000-0000-00000000000g", CARD_NUMBER, " "})
  void returnsASafeBadIdErrorWithoutCallingTheBank(String id, CapturedOutput output)
      throws Exception {
    MvcResult result = mvc.perform(get("/payment/{id}", id))
        .andExpect(status().isBadRequest()).andReturn();

    assertMessageOnly(result, "Payment ID is invalid", output);
    verify(repository, never()).add(any());
  }

  @Test
  void preservesTheSafeNotFoundResponseWithoutCallingTheBank(CapturedOutput output)
      throws Exception {
    MvcResult result = mvc.perform(get("/payment/" + UUID.randomUUID()))
        .andExpect(status().isNotFound()).andReturn();

    assertMessageOnly(result, "Page not found", output);
    verify(repository, never()).add(any());
  }

  private ObjectNode request() throws IOException {
    return (ObjectNode) objectMapper.readTree(VALID_REQUEST);
  }

  private JsonNode reject(String body, CapturedOutput output) throws Exception {
    MvcResult result = mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
            .content(body))
        .andExpect(status().isBadRequest()).andReturn();

    JsonNode json = safeBody(result, output);
    assertThat(json.path("status").asText()).isEqualTo("Rejected");
    assertThat(json.path("message").asText()).isEqualTo("Payment request is invalid");
    assertThat(json.has("id")).isFalse();
    assertThat(json.size()).isEqualTo(json.has("errors") ? 3 : 2);
    for (JsonNode error : json.path("errors")) {
      assertThat(error.size()).isEqualTo(2);
      assertThat(error.has("field") && error.has("message")).isTrue();
    }
    verify(repository, never()).add(any());
    return json;
  }

  private void assertBankFailure(int expected, String message, CapturedOutput output)
      throws Exception {
    assertBankFailure(expected, message, output, false);
  }

  private void assertBankFailure(int expected, String message, CapturedOutput output,
      boolean retryable) throws Exception {
    MvcResult result = mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
            .content(VALID_REQUEST))
        .andExpect(status().is(expected)).andReturn();

    JsonNode json = safeBody(result, output);
    assertThat(json.size()).isEqualTo(4);
    assertThat(json.path("message").asText()).isEqualTo(message);
    assertThat(UUID.fromString(json.path("attemptId").asText()).version()).isEqualTo(4);
    assertThat(json.path("outcomeUnknown").isBoolean()).isTrue();
    assertThat(json.path("outcomeUnknown").booleanValue()).isEqualTo(!retryable);
    assertThat(json.path("retryable").isBoolean()).isTrue();
    assertThat(json.path("retryable").booleanValue()).isEqualTo(retryable);
    assertThat(result.getResponse().getHeader(HttpHeaders.RETRY_AFTER))
        .isEqualTo(retryable ? "1" : null);
    verify(repository, never()).add(any());
  }

  private void assertMessageOnly(MvcResult result, String message, CapturedOutput output)
      throws IOException {
    JsonNode json = safeBody(result, output);
    assertThat(json.size()).isEqualTo(1);
    assertThat(json.path("message").asText()).isEqualTo(message);
  }

  private JsonNode safeBody(MvcResult result, CapturedOutput output) throws IOException {
    String body = result.getResponse().getContentAsString();
    assertThat(body).doesNotContain(CARD_NUMBER, "bank-secret")
        .doesNotContainPattern("(?<![A-Za-z0-9])" + CVV + "(?![A-Za-z0-9])");
    assertThat(output.getAll()).doesNotContain(CARD_NUMBER, "bank-secret");
    assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isNull();
    return objectMapper.readTree(body);
  }

  private static JsonNode errorFor(JsonNode rejection, String field) {
    for (JsonNode error : rejection.path("errors")) {
      if (field.equals(error.path("field").asText())) {
        return error;
      }
    }
    throw new AssertionError("Missing validation error for " + field);
  }

  private static InputStream timingOutAfter() {
    return new InputStream() {
      private final byte[] bytes = "{\"authorized\":true,".getBytes(StandardCharsets.UTF_8);
      private int position;

      @Override
      public int read() throws IOException {
        if (position < bytes.length) {
          return bytes[position++] & 0xff;
        }
        throw new SocketTimeoutException(SECRET);
      }
    };
  }
}