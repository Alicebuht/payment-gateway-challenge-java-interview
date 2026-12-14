package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.checkout.payment.gateway.bank.AcquiringBankClient;
import com.checkout.payment.gateway.bank.BankClientException;
import com.checkout.payment.gateway.bank.BankClientException.Reason;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class PaymentGatewayServiceTest {

  private static final PostPaymentRequest REQUEST =
      new PostPaymentRequest("0000000000000001", 1, 2030, "EUR", 2147483648L, "012");

  @Mock
  private PaymentsRepository repository;
  @Mock
  private AcquiringBankClient bank;

  private PaymentGatewayService service;

  @BeforeEach
  void setUp() {
    service = new PaymentGatewayService(repository, bank);
  }

  @ParameterizedTest
  @EnumSource(value = PaymentStatus.class, names = {"AUTHORIZED", "DECLINED"})
  void storesAndReturnsOneSafePaymentOnlyAfterTheBankDecision(PaymentStatus status) {
    when(bank.processPayment(REQUEST)).thenReturn(status);

    Payment payment = service.processPayment(REQUEST);

    assertThat(payment.id()).isNotNull();
    assertThat(payment.id().version()).isEqualTo(4);
    assertThat(payment).isEqualTo(new Payment(payment.id(), status, "0001", 1, 2030,
        "EUR", 2147483648L));
    assertThat(payment.toString()).doesNotContain(REQUEST.cardNumber(), "cvv=");
    InOrder order = inOrder(bank, repository);
    order.verify(bank).processPayment(REQUEST);
    order.verify(repository).add(same(payment));
    order.verifyNoMoreInteractions();
  }

  @ParameterizedTest
  @EnumSource(Reason.class)
  void propagatesBankFailuresWithoutSavingOrRetrying(Reason reason) {
    BankClientException failure = new BankClientException(reason);
    when(bank.processPayment(REQUEST)).thenThrow(failure);

    assertThatThrownBy(() -> service.processPayment(REQUEST)).isSameAs(failure);

    verify(bank).processPayment(REQUEST);
    verifyNoMoreInteractions(bank);
    verifyNoInteractions(repository);
  }

  @Test
  void assignsDifferentIdsToSeparatePaymentAttempts() {
    when(bank.processPayment(REQUEST)).thenReturn(PaymentStatus.AUTHORIZED);

    Payment first = service.processPayment(REQUEST);
    Payment second = service.processPayment(REQUEST);

    assertThat(first.id()).isNotEqualTo(second.id());
    verify(repository).add(same(first));
    verify(repository).add(same(second));
    verify(bank, times(2)).processPayment(REQUEST);
    verifyNoMoreInteractions(repository, bank);
  }
}