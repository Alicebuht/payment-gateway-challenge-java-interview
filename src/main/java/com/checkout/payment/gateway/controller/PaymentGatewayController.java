package com.checkout.payment.gateway.controller;

import com.checkout.payment.gateway.model.ErrorResponse;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PaymentFailureResponse;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.model.RejectedPaymentResponse;
import com.checkout.payment.gateway.service.PaymentGatewayService;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class PaymentGatewayController {

  private final PaymentGatewayService paymentGatewayService;

  public PaymentGatewayController(PaymentGatewayService paymentGatewayService) {
    this.paymentGatewayService = paymentGatewayService;
  }

  @PostMapping(value = "/payment", produces = MediaType.APPLICATION_JSON_VALUE)
  @ApiResponse(responseCode = "201", description = "Authorized or declined payment created",
      headers = @Header(name = HttpHeaders.LOCATION, required = true,
          description = "Relative URI for retrieving the payment",
          schema = @Schema(type = "string", format = "uri-reference")))
  @ApiResponse(responseCode = "400", description = "Invalid payment request",
      content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
          schema = @Schema(implementation = RejectedPaymentResponse.class)))
  @ApiResponse(responseCode = "502", description = "Unconfirmed or invalid bank response",
      content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
          schema = @Schema(implementation = PaymentFailureResponse.class)))
  @ApiResponse(responseCode = "503", description = "Bank unavailable or gateway busy. "
      + "Check retryable before resubmitting. A bank 503 has an unknown outcome.",
      headers = @Header(name = HttpHeaders.RETRY_AFTER,
          description = "Minimum wait in seconds. Present only when retryable is true.",
          schema = @Schema(type = "integer", example = "1")),
      content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
          schema = @Schema(implementation = PaymentFailureResponse.class)))
  @ApiResponse(responseCode = "504", description = "Bank timed out",
      content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
          schema = @Schema(implementation = PaymentFailureResponse.class)))
  @ApiResponse(responseCode = "406", description = "Unsupported response format",
      content = @Content)
  public ResponseEntity<Payment> processPayment(@Valid @RequestBody PostPaymentRequest request) {
    Payment payment = paymentGatewayService.processPayment(request);
    return ResponseEntity.created(URI.create("/payment/" + payment.id())).body(payment);
  }

  @GetMapping(value = "/payment/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
  @ApiResponse(responseCode = "200", description = "Stored payment")
  @ApiResponse(responseCode = "400", description = "Invalid payment ID",
      content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
          schema = @Schema(implementation = ErrorResponse.class)))
  @ApiResponse(responseCode = "404", description = "Payment not found",
      content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
          schema = @Schema(implementation = ErrorResponse.class)))
  @ApiResponse(responseCode = "406", description = "Unsupported response format",
      content = @Content)
  public ResponseEntity<Payment> getPaymentById(@PathVariable UUID id) {
    return new ResponseEntity<>(paymentGatewayService.getPaymentById(id), HttpStatus.OK);
  }
}