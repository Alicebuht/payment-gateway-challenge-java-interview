package com.checkout.payment.gateway.bank;

import com.checkout.payment.gateway.bank.BankClientException.Reason;
import com.checkout.payment.gateway.configuration.BankClientProperties;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.SSLHandshakeException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

@Component
public final class AcquiringBankClient {

  private final RestTemplate restTemplate;
  private final URI paymentsUri;

  public AcquiringBankClient(@Qualifier("bankRestTemplate") RestTemplate restTemplate,
      BankClientProperties properties) {
    this.restTemplate = restTemplate;
    this.paymentsUri = UriComponentsBuilder.fromUri(properties.baseUrl())
        .pathSegment("payments").build(true).toUri();
  }

  /** Processes a request that has already passed gateway validation. */
  public PaymentStatus processPayment(PostPaymentRequest request) {
    HttpHeaders headers = new HttpHeaders();
    headers.setContentType(MediaType.APPLICATION_JSON);
    headers.setAccept(List.of(MediaType.APPLICATION_JSON));
    BankPaymentRequest bankRequest = new BankPaymentRequest(request.cardNumber(),
        String.format(Locale.ROOT, "%02d/%04d", request.expiryMonth(), request.expiryYear()),
        request.currency(), request.amount(), request.cvv());

    try {
      ResponseEntity<BankPaymentResponse> response = restTemplate.postForEntity(paymentsUri,
          new HttpEntity<>(bankRequest, headers), BankPaymentResponse.class);
      return paymentStatus(response);
    } catch (ResourceAccessException exception) {
      if (isTimeout(exception)) {
        throw new BankClientException(Reason.TIMEOUT);
      }
      // Other I/O failures may follow receipt by the bank; do not call them an outage.
      throw new BankClientException(isConnectionFailure(exception)
          ? Reason.CONNECT_FAILED : Reason.INVALID_RESPONSE);
    } catch (RestClientResponseException exception) {
      throw new BankClientException(exception.getStatusCode().value() == 503
          ? Reason.UNAVAILABLE : Reason.INVALID_RESPONSE);
    } catch (RestClientException | InvalidMediaTypeException | NumberFormatException exception) {
      // Conversion may wrap timeouts; malformed numeric headers can expose raw values.
      throw new BankClientException(isTimeout(exception)
          ? Reason.TIMEOUT : Reason.INVALID_RESPONSE);
    }
  }

  private static PaymentStatus paymentStatus(ResponseEntity<BankPaymentResponse> response) {
    BankPaymentResponse body = response.getBody();
    if (response.getStatusCode().value() != HttpStatus.OK.value()
        || body == null || body.authorized() == null
        || (body.authorized()
        && (body.authorizationCode() == null || body.authorizationCode().isBlank()))) {
      throw new BankClientException(Reason.INVALID_RESPONSE);
    }
    return body.authorized() ? PaymentStatus.AUTHORIZED : PaymentStatus.DECLINED;
  }

  private static boolean isTimeout(Throwable exception) {
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
        return true;
      }
    }
    return false;
  }

  private static boolean isConnectionFailure(Throwable exception) {
    for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
      if (cause instanceof ConnectException || cause instanceof UnknownHostException
          || cause instanceof SSLHandshakeException) {
        return true;
      }
    }
    return false;
  }
}