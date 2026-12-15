package com.checkout.payment.gateway.controller;

import static org.hamcrest.Matchers.aMapWithSize;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class PaymentGatewayControllerTest {

  @Autowired
  private MockMvc mvc;
  @Autowired
  PaymentsRepository paymentsRepository;

  @ParameterizedTest
  @EnumSource(value = PaymentStatus.class, names = {"AUTHORIZED", "DECLINED"})
  void whenPaymentExistsThenOnlySafePaymentDetailsAreReturned(PaymentStatus paymentStatus)
      throws Exception {
    Payment payment = new Payment(UUID.randomUUID(), paymentStatus, "0001", 1, 2027,
        "USD", 2147483648L);

    paymentsRepository.add(payment);

    mvc.perform(get("/payment/" + payment.id()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$", aMapWithSize(7)))
        .andExpect(jsonPath("$.id").value(payment.id().toString()))
        .andExpect(jsonPath("$.status").value(payment.status().getName()))
        .andExpect(jsonPath("$.cardNumberLastFour").value("0001"))
        .andExpect(jsonPath("$.expiryMonth").value(payment.expiryMonth()))
        .andExpect(jsonPath("$.expiryYear").value(payment.expiryYear()))
        .andExpect(jsonPath("$.currency").value(payment.currency()))
        .andExpect(jsonPath("$.amount").value(payment.amount()));
  }

  @Test
  void whenPaymentWithIdDoesNotExistThen404IsReturned() throws Exception {
    mvc.perform(get("/payment/" + UUID.randomUUID()))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message").value("Page not found"));
  }

  @Test
  void openApiSeparatesStoredDecisionsFromValidationRejections() throws Exception {
    String responses = "$.paths['/payment'].post.responses";
    String schema = ".content['application/json'].schema['$ref']";
    mvc.perform(get("/v3/api-docs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath(responses + "['201'].headers.Location").exists())
        .andExpect(jsonPath(responses + "['201']" + schema).value("#/components/schemas/Payment"))
        .andExpect(jsonPath(responses + "['400']" + schema)
            .value("#/components/schemas/RejectedPaymentResponse"))
        .andExpect(jsonPath("$.components.schemas.Payment.properties.status.enum",
            containsInAnyOrder("Authorized", "Declined")))
        .andExpect(jsonPath("$.components.schemas.RejectedPaymentResponse.properties.status.enum",
            contains("Rejected")))
        .andExpect(jsonPath("$.components.schemas.PostPaymentRequest.properties.amount.minimum")
            .value(1));
  }

  @Test
  void openApiDescribesLookupResultsAndErrors() throws Exception {
    String responses = "$.paths['/payment/{id}'].get.responses";
    String schema = ".content['application/json'].schema['$ref']";
    mvc.perform(get("/v3/api-docs"))
        .andExpect(status().isOk())
        .andExpect(jsonPath(responses + "['200']" + schema).value("#/components/schemas/Payment"))
        .andExpect(jsonPath(responses + "['400']" + schema)
            .value("#/components/schemas/ErrorResponse"))
        .andExpect(jsonPath(responses + "['404']" + schema)
            .value("#/components/schemas/ErrorResponse"))
        .andExpect(jsonPath(responses + "['406']").exists())
        .andExpect(jsonPath(responses + "['406'].content").doesNotExist());
  }
}