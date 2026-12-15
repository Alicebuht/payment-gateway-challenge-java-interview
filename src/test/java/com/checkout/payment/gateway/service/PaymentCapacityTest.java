package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.bank.AcquiringBankClient;
import com.checkout.payment.gateway.bank.BankClientException;
import com.checkout.payment.gateway.bank.BankClientException.Reason;
import com.checkout.payment.gateway.configuration.GatewayCapacityProperties;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.exception.GatewayCapacityException;
import com.checkout.payment.gateway.exception.PaymentAttemptException;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PaymentCapacityTest {

  private static final PostPaymentRequest REQUEST =
      new PostPaymentRequest("0000000000000001", 1, 2030, "GBP", 100L, "012");

  private final AcquiringBankClient bank = mock(AcquiringBankClient.class);

  @Test
  void rejectsOverflowBeforeTheBankAndAllowsReadsAndLaterPayments()
      throws InterruptedException, ExecutionException, TimeoutException {
    GatewayCapacityProperties properties = new GatewayCapacityProperties(1);
    PaymentsRepository repository = new PaymentsRepository();
    PaymentGatewayService service = new PaymentGatewayService(repository, bank, properties);
    Payment stored = new Payment(UUID.randomUUID(), PaymentStatus.DECLINED, "0002", 1, 2030,
        "GBP", 100L);
    repository.add(stored);
    CountDownLatch entered = new CountDownLatch(1);
    CountDownLatch release = new CountDownLatch(1);
    when(bank.processPayment(any())).thenAnswer(invocation -> {
      entered.countDown();
      if (!release.await(5, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Bank fixture timed out");
      }
      return PaymentStatus.AUTHORIZED;
    });
    ExecutorService worker = Executors.newSingleThreadExecutor();
    try {
      Future<Payment> first = worker.submit(() -> service.processPayment(REQUEST));
      assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
      GatewayCapacityException failure = catchThrowableOfType(
          () -> service.processPayment(REQUEST), GatewayCapacityException.class);
      assertThat(failure.getMessage()).isEqualTo("Gateway payment processing is busy");
      assertThat(repository.get(failure.attemptId())).isEmpty();
      verify(bank).processPayment(REQUEST);
      assertThat(service.getPaymentById(stored.id())).isEqualTo(stored);
      release.countDown();
      Payment created = first.get(5, TimeUnit.SECONDS);
      assertThat(service.getPaymentById(created.id())).isEqualTo(created);
      assertThat(service.processPayment(REQUEST).id()).isNotEqualTo(created.id());
      verify(bank, times(2)).processPayment(REQUEST);
    } finally {
      release.countDown();
      worker.shutdownNow();
      assertThat(worker.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
    }
  }

  @ParameterizedTest
  @EnumSource(Reason.class)
  void bankFailuresReleaseProcessingPermits(Reason reason) {
    GatewayCapacityProperties properties = new GatewayCapacityProperties(1);
    PaymentsRepository repository = new PaymentsRepository();
    PaymentGatewayService service = new PaymentGatewayService(repository, bank, properties);
    when(bank.processPayment(REQUEST)).thenThrow(new BankClientException(reason))
        .thenReturn(PaymentStatus.AUTHORIZED);

    PaymentAttemptException failure = catchThrowableOfType(
        () -> service.processPayment(REQUEST), PaymentAttemptException.class);
    assertThat(repository.get(failure.attemptId())).isEmpty();
    Payment created = service.processPayment(REQUEST);
    assertThat(repository.get(created.id())).contains(created);
    verify(bank, times(2)).processPayment(REQUEST);
  }

  @Test
  void unexpectedFailuresAlsoReleaseProcessingPermits() {
    GatewayCapacityProperties properties = new GatewayCapacityProperties(1);
    PaymentsRepository repository = new PaymentsRepository();
    PaymentGatewayService service = new PaymentGatewayService(repository, bank, properties);
    when(bank.processPayment(REQUEST)).thenThrow(new IllegalStateException("Fixture failure"))
        .thenReturn(PaymentStatus.DECLINED);
    assertThatThrownBy(() -> service.processPayment(REQUEST))
        .isInstanceOf(IllegalStateException.class);
    Payment created = service.processPayment(REQUEST);
    assertThat(repository.get(created.id())).contains(created);
  }
}