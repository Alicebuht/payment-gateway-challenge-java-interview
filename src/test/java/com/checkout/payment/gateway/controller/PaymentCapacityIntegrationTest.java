package com.checkout.payment.gateway.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkout.payment.gateway.bank.AcquiringBankClient;
import com.checkout.payment.gateway.bank.BankClientException;
import com.checkout.payment.gateway.bank.BankClientException.Reason;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import com.checkout.payment.gateway.support.PaymentTestConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest(properties = "gateway.max-concurrent-payments=1")
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(PaymentTestConfiguration.class)
@MockBean(AcquiringBankClient.class)
@ExtendWith(OutputCaptureExtension.class)
class PaymentCapacityIntegrationTest {

  private static final String REQUEST = """
      {"card_number":"0000000000000001","expiry_month":1,"expiry_year":2030,
       "currency":"GBP","amount":100,"cvv":"012"}
      """;

  private final MockMvc mvc;
  private final ObjectMapper mapper;
  private final AcquiringBankClient bank;
  private final PaymentsRepository repository;

  @Autowired
  PaymentCapacityIntegrationTest(MockMvc mvc, ObjectMapper mapper, AcquiringBankClient bank,
      PaymentsRepository repository) {
    this.mvc = mvc;
    this.mapper = mapper;
    this.bank = bank;
    this.repository = repository;
  }

  @Test
  void preservesValidationAndLookupDuringOverload(CapturedOutput output)
      throws Exception {
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    AtomicInteger calls = new AtomicInteger();
    when(bank.processPayment(any())).thenAnswer(invocation -> {
      int call = calls.incrementAndGet();
      if (call == 1) {
        throw new BankClientException(Reason.TIMEOUT);
      }
      if (call == 3) {
        entered.countDown();
        if (!release.await(5, TimeUnit.SECONDS)) {
          throw new IllegalStateException("Bank fixture timed out");
        }
      }
      return PaymentStatus.AUTHORIZED;
    });
    failure(submit(REQUEST, 504), true, false, "Acquiring bank request timed out");
    MvcResult seed = submit(REQUEST, 201);
    String location = seed.getResponse().getHeader(HttpHeaders.LOCATION);
    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      Future<MvcResult> active = worker.submit(() -> submit(REQUEST, 201));
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      String busy = "Gateway payment processing is busy";
      UUID first = failure(submit(REQUEST, 503), false, true, busy);
      UUID second = failure(submit(REQUEST, 503), false, true, busy);
      assertThat(first).isNotEqualTo(second);
      assertThat(output.getAll()).containsOnlyOnce("Payment capacity exhausted attemptId=")
          .contains("Payment capacity exhausted attemptId=" + first)
          .doesNotContain("0000000000000001", "cvv=");
      submit(REQUEST.replace("0000000000000001", "invalid"), 400);
      Assertions.assertNotNull(location);
      mvc.perform(get(location).accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk());
      assertThat(calls.get()).isEqualTo(3);
      release.countDown();
      assertThat(active.get(5, TimeUnit.SECONDS).getResponse().getHeader(HttpHeaders.LOCATION))
          .isNotEqualTo(location);
      submit(REQUEST, 201);
      mvc.perform(get(location).accept(MediaType.APPLICATION_JSON)).andExpect(status().isOk());
      verify(bank, times(4)).processPayment(any());
    } finally {
      release.countDown();
      worker.shutdownNow();
      assertThat(worker.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
    }
  }

  private MvcResult submit(String request, int expected) throws Exception {
    return mvc.perform(post("/payment").contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON).content(request))
        .andExpect(status().is(expected)).andReturn();
  }

  private UUID failure(MvcResult result, boolean unknown, boolean retryable, String message)
      throws Exception {
    JsonNode body = mapper.readTree(result.getResponse().getContentAsString());
    assertThat(body.size()).isEqualTo(4);
    UUID id = UUID.fromString(body.path("attemptId").asText());
    assertThat(id.version()).isEqualTo(4);
    assertThat(body.path("message").asText()).isEqualTo(message);
    assertThat(body.path("outcomeUnknown").isBoolean()).isTrue();
    assertThat(body.path("outcomeUnknown").booleanValue()).isEqualTo(unknown);
    assertThat(body.path("retryable").isBoolean()).isTrue();
    assertThat(body.path("retryable").booleanValue()).isEqualTo(retryable);
    assertThat(result.getResponse().getHeader(HttpHeaders.RETRY_AFTER))
        .isEqualTo(retryable ? "1" : null);
    assertThat(result.getResponse().getHeader(HttpHeaders.LOCATION)).isNull();
    assertThat(repository.get(id)).isEmpty();
    mvc.perform(get("/payment/" + id).accept(MediaType.APPLICATION_JSON))
        .andExpect(status().isNotFound());
    return id;
  }
}