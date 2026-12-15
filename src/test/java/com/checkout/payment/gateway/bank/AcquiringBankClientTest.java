package com.checkout.payment.gateway.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.checkout.payment.gateway.bank.BankClientException.Reason;
import com.checkout.payment.gateway.configuration.ApplicationConfiguration;
import com.checkout.payment.gateway.configuration.BankClientProperties;
import com.checkout.payment.gateway.configuration.JacksonConfiguration;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.ConnectException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.stream.Stream;
import javax.net.ssl.SSLHandshakeException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.client.RestClientTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;
import org.springframework.test.web.client.ExpectedCount;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

@RestClientTest(value = AcquiringBankClient.class, properties = {
    "bank.base-url=http://localhost:8080",
    "bank.connect-timeout=2s",
    "bank.read-timeout=5s"})
@Import({ApplicationConfiguration.class, JacksonConfiguration.class})
class AcquiringBankClientTest {

  private static final String CARD_NUMBER = "0000000000000001";
  private static final String CVV = "012";
  private static final String PAYMENTS_URL = "http://localhost:8080/payments";
  private static final String AUTHORIZED = """
      {"authorized": true, "authorization_code": "bank-code"}
      """;

  @Autowired
  private AcquiringBankClient client;
  @Autowired
  private RestTemplate restTemplate;
  @Autowired
  private MockRestServiceServer server;
  @Autowired
  private ObjectMapper objectMapper;

  @BeforeEach
  void resetExpectations() {
    server.reset();
  }

  @AfterEach
  void verifySingleAttempt() {
    server.verify();
  }

  @Test
  void sendsExactlyTheSimulatorContractWithLeadingZeroes() {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andExpect(method(HttpMethod.POST))
        .andExpect(header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE))
        .andExpect(content().contentType(MediaType.APPLICATION_JSON))
        .andExpect(content().json("""
            {"card_number": "0000000000000001", "expiry_date": "01/2030",
             "currency": "GBP", "amount": 100, "cvv": "012"}
            """, true))
        .andRespond(withSuccess(AUTHORIZED, MediaType.APPLICATION_JSON));

    assertThat(client.processPayment(request(100L))).isEqualTo(PaymentStatus.AUTHORIZED);
  }

  @ParameterizedTest
  @CsvSource({"true, AUTHORIZED", "false, DECLINED"})
  void usesTheBankDecisionInsteadOfInferringItFromCardDigits(boolean authorized,
      PaymentStatus expected) {
    String body = "{\"authorized\":" + authorized + ",\"authorization_code\":\""
        + (authorized ? "bank-code" : "") + "\"}";
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    assertThat(client.processPayment(request(100L))).isEqualTo(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{\"authorized\":false}",
      "{\"authorized\":false,\"authorization_code\":null}",
      "{\"authorized\":false,\"authorization_code\":\"\"}"})
  void acceptsDeclinesWithoutAnAuthorizationCode(String body) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    assertThat(client.processPayment(request(100L))).isEqualTo(PaymentStatus.DECLINED);
  }

  @ParameterizedTest
  @CsvSource({"1, 2030, 01/2030", "9, 2030, 09/2030", "10, 2030, 10/2030",
      "12, 2030, 12/2030", "12, 9999, 12/9999"})
  void formatsExpiryWithZeroPadding(int month, int year, String expiry) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andExpect(jsonPath("$.expiry_date").value(expiry))
        .andRespond(withSuccess(AUTHORIZED, MediaType.APPLICATION_JSON));

    PostPaymentRequest paymentRequest =
        new PostPaymentRequest(CARD_NUMBER, month, year, "GBP", 100L, CVV);
    assertThat(client.processPayment(paymentRequest)).isEqualTo(PaymentStatus.AUTHORIZED);
  }

  @ParameterizedTest
  @ValueSource(longs = {1, 2147483648L, Long.MAX_VALUE})
  void forwardsIntegerAmountsWithoutPrecisionLoss(long amount) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andExpect(httpRequest -> {
          MockClientHttpRequest captured = (MockClientHttpRequest) httpRequest;
          JsonNode value = objectMapper.readTree(captured.getBodyAsBytes()).get("amount");
          assertThat(value.isIntegralNumber()).isTrue();
          assertThat(value.longValue()).isEqualTo(amount);
        })
        .andRespond(withSuccess(AUTHORIZED, MediaType.APPLICATION_JSON));

    assertThat(client.processPayment(request(amount))).isEqualTo(PaymentStatus.AUTHORIZED);
  }

  @ParameterizedTest
  @CsvSource({"http://bank.example, http://bank.example/payments",
      "http://bank.example/, http://bank.example/payments",
      "HTTPS://bank.example/gateway, HTTPS://bank.example/gateway/payments",
      "https://bank.example/gateway, https://bank.example/gateway/payments",
      "https://bank.example/gateway/, https://bank.example/gateway/payments",
      "https://bank.example/acquiring%20bank/, https://bank.example/acquiring%20bank/payments"})
  void appendsTheBankRouteWithoutLosingTheConfiguredBasePath(String baseUrl, String expected) {
    AcquiringBankClient configured = new AcquiringBankClient(restTemplate,
        new BankClientProperties(URI.create(baseUrl),
            Duration.ofSeconds(2), Duration.ofSeconds(5)));
    server.expect(ExpectedCount.once(), requestTo(expected))
        .andRespond(withSuccess(AUTHORIZED, MediaType.APPLICATION_JSON));

    assertThat(configured.processPayment(request(100L))).isEqualTo(PaymentStatus.AUTHORIZED);
  }

  @Test
  void allowsAdditionalBankMetadata() {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(withSuccess("""
            {"authorized": true, "authorization_code": "bank-code", "bank_reference": "extra"}
            """, MediaType.APPLICATION_JSON));

    assertThat(client.processPayment(request(100L))).isEqualTo(PaymentStatus.AUTHORIZED);
  }

  @ParameterizedTest
  @ValueSource(strings = {"", " ", "null", "{}", "[]", "true", "{",
      "{\"authorized\":null}", "{\"authorized\":\"true\"}", "{\"authorized\":\"false\"}",
      "{\"authorized\":1}", "{\"authorized\":0}", "{\"authorized\":1.0}",
      "{\"authorized\":{}}", "{\"authorized\":[]}", "{\"authorized\":true}",
      "{\"authorized\":true,\"authorization_code\":null}",
      "{\"authorized\":true,\"authorization_code\":\"\"}",
      "{\"authorized\":true,\"authorization_code\":\"   \"}",
      "{\"authorized\":true,\"authorization_code\":123}",
      "{\"authorized\":true,\"authorization_code\":true}",
      "{\"authorized\":false,\"authorization_code\":123}",
      "{\"authorized\":true,\"authorization_code\":\"code\"}{}",
      "{\"authorized\":true,\"authorization_code\":\"code\"}garbage"})
  void rejectsMalformedOrIncompleteSuccessfulResponses(String body) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

    assertFailure(Reason.INVALID_RESPONSE);
  }

  @ParameterizedTest
  @CsvSource({"201, INVALID_RESPONSE", "202, INVALID_RESPONSE", "204, INVALID_RESPONSE",
      "302, INVALID_RESPONSE", "307, INVALID_RESPONSE", "400, INVALID_RESPONSE",
      "429, INVALID_RESPONSE", "500, INVALID_RESPONSE", "502, INVALID_RESPONSE",
      "503, UNAVAILABLE", "504, INVALID_RESPONSE", "599, INVALID_RESPONSE"})
  void classifiesUnexpectedHttpStatusesWithoutRetrying(int status, Reason expected) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(withStatus(HttpStatusCode.valueOf(status))
            .contentType(MediaType.APPLICATION_JSON)
            .body(status < 400 ? AUTHORIZED : "bank-secret " + CARD_NUMBER + " " + CVV));

    assertFailure(expected);
  }

  @ParameterizedTest
  @ValueSource(strings = {"text/plain", "text/html", "bank-secret " + CARD_NUMBER + " " + CVV})
  void rejectsUnexpectedResponseContentTypes(String contentType) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(httpRequest -> {
          MockClientHttpResponse response = new MockClientHttpResponse(
              AUTHORIZED.getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
          response.getHeaders().set(HttpHeaders.CONTENT_TYPE, contentType);
          return response;
        });

    assertFailure(Reason.INVALID_RESPONSE);
  }

  @ParameterizedTest
  @ValueSource(strings = {"not-a-number", "9223372036854775808",
      "bank-secret " + CARD_NUMBER + " " + CVV})
  void sanitizesMalformedOrOverflowedResponseContentLengths(String contentLength) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(httpRequest -> {
          MockClientHttpResponse response = new MockClientHttpResponse(
              AUTHORIZED.getBytes(StandardCharsets.UTF_8), HttpStatus.OK);
          response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
          response.getHeaders().set(HttpHeaders.CONTENT_LENGTH, contentLength);
          return response;
        });

    assertFailure(Reason.INVALID_RESPONSE);
  }

  @ParameterizedTest
  @ValueSource(strings = {"{\"authorized\":true,\"authorization_code\":\"bank-code\"", AUTHORIZED})
  void reportsTimeoutsWhileReadingOrFinishingTheJsonDocument(String prefix) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(httpRequest -> {
          MockClientHttpResponse response =
              new MockClientHttpResponse(timingOutAfter(prefix), HttpStatus.OK);
          response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
          return response;
        });

    assertFailure(Reason.TIMEOUT);
  }

  @ParameterizedTest
  @MethodSource("transportFailures")
  void classifiesTransportFailuresWithoutRetrying(IOException cause, Reason expected) {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(withException(cause));

    assertFailure(expected);
  }

  static Stream<Arguments> transportFailures() {
    return Stream.of(
        Arguments.of(new ConnectException("refused"), Reason.CONNECT_FAILED),
        Arguments.of(new UnknownHostException("unresolved"), Reason.CONNECT_FAILED),
        Arguments.of(new SSLHandshakeException("untrusted certificate"), Reason.CONNECT_FAILED),
        Arguments.of(new IOException("wrapper", new ConnectException("refused")),
            Reason.CONNECT_FAILED),
        Arguments.of(new IOException("bank-secret " + CARD_NUMBER + " " + CVV),
            Reason.INVALID_RESPONSE),
        Arguments.of(new EOFException("response lost"), Reason.INVALID_RESPONSE),
        Arguments.of(new SocketException("connection reset"), Reason.INVALID_RESPONSE),
        Arguments.of(new SocketTimeoutException("deadline"), Reason.TIMEOUT),
        Arguments.of(new IOException("wrapper", new SocketTimeoutException("nested")),
            Reason.TIMEOUT),
        Arguments.of(new HttpConnectTimeoutException("connect deadline"), Reason.TIMEOUT),
        Arguments.of(new HttpTimeoutException("read deadline"), Reason.TIMEOUT));
  }

  @Test
  void doesNotRetainRawConversionErrorsInTheFailure() {
    server.expect(ExpectedCount.once(), requestTo(PAYMENTS_URL))
        .andRespond(withSuccess("{\"authorized\":\"" + CARD_NUMBER
            + "\",\"authorization_code\":\"" + CVV + "\"}", MediaType.APPLICATION_JSON));

    assertFailure(Reason.INVALID_RESPONSE);
  }

  @Test
  void bankWireModelsDoNotExposeValuesInStringOutput() {
    assertThat(new BankPaymentRequest(CARD_NUMBER, "01/2030", "GBP", 100L, CVV).toString())
        .doesNotContain(CARD_NUMBER, CVV);
    assertThat(new BankPaymentResponse(true, "bank-secret").toString())
        .doesNotContain("bank-secret");
  }

  private static InputStream timingOutAfter(String prefix) {
    return new InputStream() {
      private final byte[] bytes = prefix.getBytes(StandardCharsets.UTF_8);
      private int position;

      @Override
      public int read() throws IOException {
        if (position < bytes.length) {
          return bytes[position++] & 0xff;
        }
        throw new SocketTimeoutException("bank-secret " + CARD_NUMBER + " " + CVV);
      }
    };
  }

  private void assertFailure(Reason expected) {
    BankClientException exception = catchThrowableOfType(
        () -> client.processPayment(request(100L)), BankClientException.class);

    assertThat(exception).isNotNull();
    assertThat(exception.reason()).isEqualTo(expected);
    assertThat(exception.getCause()).isNull();
    assertThat(exception.getSuppressed()).isEmpty();
    StringWriter output = new StringWriter();
    exception.printStackTrace(new PrintWriter(output));
    assertThat(output.toString()).doesNotContain(CARD_NUMBER, CVV, "bank-secret");
  }

  private static PostPaymentRequest request(long amount) {
    return new PostPaymentRequest(CARD_NUMBER, 1, 2030, "GBP", amount, CVV);
  }
}