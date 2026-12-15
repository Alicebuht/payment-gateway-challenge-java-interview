package com.checkout.payment.gateway.service;

import com.checkout.payment.gateway.bank.AcquiringBankClient;
import com.checkout.payment.gateway.bank.BankClientException;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.exception.PaymentAttemptException;
import com.checkout.payment.gateway.exception.PaymentNotFoundException;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class PaymentGatewayService {

  private static final Logger LOG = LoggerFactory.getLogger(PaymentGatewayService.class);

  private final PaymentsRepository paymentsRepository;
  private final AcquiringBankClient acquiringBankClient;

  public PaymentGatewayService(PaymentsRepository paymentsRepository,
      AcquiringBankClient acquiringBankClient) {
    this.paymentsRepository = paymentsRepository;
    this.acquiringBankClient = acquiringBankClient;
  }

  public Payment getPaymentById(UUID id) {
    return paymentsRepository.get(id).orElseThrow(PaymentNotFoundException::new);
  }

  /** Processes a request that has already passed gateway validation. */
  public Payment processPayment(PostPaymentRequest paymentRequest) {
    UUID attemptId = UUID.randomUUID();
    long startedNanos = System.nanoTime();
    PaymentStatus status;
    try {
      status = acquiringBankClient.processPayment(paymentRequest);
    } catch (BankClientException failure) {
      long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos);
      LOG.warn("Payment attempt failed attemptId={} reason={} elapsedMs={}",
          attemptId, failure.reason().name(), elapsedMs);
      // Retain only the bank client's fixed message and reason, never upstream diagnostics.
      throw new PaymentAttemptException(attemptId, failure);
    }
    String cardNumber = paymentRequest.cardNumber();
    Payment payment = new Payment(attemptId, status,
        cardNumber.substring(cardNumber.length() - 4), paymentRequest.expiryMonth(),
        paymentRequest.expiryYear(), paymentRequest.currency(), paymentRequest.amount());
    paymentsRepository.add(payment);
    return payment;
  }
}