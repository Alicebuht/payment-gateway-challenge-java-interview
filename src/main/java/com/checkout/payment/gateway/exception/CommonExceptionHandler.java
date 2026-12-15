package com.checkout.payment.gateway.exception;

import com.checkout.payment.gateway.bank.BankClientException.Reason;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.ErrorResponse;
import com.checkout.payment.gateway.model.PaymentFailureResponse;
import com.checkout.payment.gateway.model.RejectedPaymentResponse;
import com.checkout.payment.gateway.model.ValidationError;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@ControllerAdvice
public class CommonExceptionHandler {

  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ResponseEntity<RejectedPaymentResponse> handleInvalidPaymentRequest(
      MethodArgumentNotValidException exception) {
    List<ValidationError> errors = exception.getBindingResult().getAllErrors().stream()
        .map(error -> new ValidationError(error instanceof FieldError field
            ? inputField(field.getField()) : "expiry",
            error.getDefaultMessage() == null ? "is invalid" : error.getDefaultMessage()))
        .distinct()
        .sorted(Comparator.comparing(ValidationError::field)
            .thenComparing(ValidationError::message))
        .toList();
    return rejected(errors);
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  public ResponseEntity<RejectedPaymentResponse> handleUnreadablePaymentRequest() {
    // Framework exception text can include rejected values or the raw JSON document.
    return rejected(List.of());
  }

  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  public ResponseEntity<ErrorResponse> handleInvalidPaymentId() {
    return ResponseEntity.badRequest().body(new ErrorResponse("Payment ID is invalid"));
  }

  @ExceptionHandler(MissingPathVariableException.class)
  public ResponseEntity<ErrorResponse> handleMissingPaymentId(
      MissingPathVariableException exception) {
    String message = exception.isMissingAfterConversion()
        ? "Payment ID is invalid" : "Request could not be processed";
    HttpStatus status = exception.isMissingAfterConversion()
        ? HttpStatus.BAD_REQUEST : HttpStatus.INTERNAL_SERVER_ERROR;
    return ResponseEntity.status(status).body(new ErrorResponse(message));
  }

  @ExceptionHandler(PaymentAttemptException.class)
  public ResponseEntity<PaymentFailureResponse> handleBankFailure(
      PaymentAttemptException exception) {
    HttpStatus status = switch (exception.reason()) {
      case CONNECT_FAILED, UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
      case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
      case INVALID_RESPONSE -> HttpStatus.BAD_GATEWAY;
    };
    boolean notSent = exception.reason() == Reason.CONNECT_FAILED;
    return paymentFailure(status, new PaymentFailureResponse(
        exception.attemptId(), exception.getMessage(), !notSent, notSent));
  }

  @ExceptionHandler(PaymentNotFoundException.class)
  public ResponseEntity<ErrorResponse> handlePaymentNotFound() {
    return new ResponseEntity<>(new ErrorResponse("Page not found"),
        HttpStatus.NOT_FOUND);
  }

  @ExceptionHandler(GatewayCapacityException.class)
  public ResponseEntity<PaymentFailureResponse> handleGatewayCapacity(
      GatewayCapacityException exception) {
    return paymentFailure(HttpStatus.SERVICE_UNAVAILABLE, new PaymentFailureResponse(
        exception.attemptId(), exception.getMessage(), false, true));
  }

  private static ResponseEntity<PaymentFailureResponse> paymentFailure(
      HttpStatus status, PaymentFailureResponse body) {
    ResponseEntity.BodyBuilder response = ResponseEntity.status(status);
    if (body.retryable()) {
      response.header(HttpHeaders.RETRY_AFTER, "1");
    }
    return response.body(body);
  }

  private static ResponseEntity<RejectedPaymentResponse> rejected(List<ValidationError> errors) {
    return ResponseEntity.badRequest().body(new RejectedPaymentResponse(PaymentStatus.REJECTED,
        "Payment request is invalid", errors));
  }

  private static String inputField(String field) {
    return switch (field) {
      case "cardNumber" -> "card_number";
      case "expiryMonth" -> "expiry_month";
      case "expiryYear" -> "expiry_year";
      case "currency", "amount", "cvv" -> field;
      default -> "request";
    };
  }
}