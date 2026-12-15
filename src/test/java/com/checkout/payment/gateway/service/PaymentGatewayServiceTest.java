package com.checkout.payment.gateway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.checkout.payment.gateway.bank.AcquiringBankClient;
import com.checkout.payment.gateway.bank.BankClientException;
import com.checkout.payment.gateway.bank.BankClientException.Reason;
import com.checkout.payment.gateway.configuration.GatewayCapacityProperties;
import com.checkout.payment.gateway.enums.PaymentStatus;
import com.checkout.payment.gateway.exception.PaymentAttemptException;
import com.checkout.payment.gateway.model.Payment;
import com.checkout.payment.gateway.model.PostPaymentRequest;
import com.checkout.payment.gateway.repository.PaymentsRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;

@ExtendWith(MockitoExtension.class)
class PaymentGatewayServiceTest {

  private static final PostPaymentRequest REQUEST =
      new PostPaymentRequest("0000000000000001", 1, 2030, "EUR", 2147483648L, "012");

  @Mock
  private PaymentsRepository repository;
  @Mock
  private AcquiringBankClient bank;

  private PaymentGatewayService service;
  private Logger logger;
  private Level previousLevel;
  private boolean previousAdditive;
  private ListAppender<ILoggingEvent> events;

  @BeforeEach
  void setUp() {
    service = new PaymentGatewayService(repository, bank, new GatewayCapacityProperties(32));
    logger = (Logger) LoggerFactory.getLogger(PaymentGatewayService.class);
    previousLevel = logger.getLevel();
    previousAdditive = logger.isAdditive();
    events = new ListAppender<>();
    events.start();
    logger.addAppender(events);
    logger.setLevel(Level.WARN);
    logger.setAdditive(false);
  }

  @AfterEach
  void restoreLogging() {
    logger.setLevel(previousLevel);
    logger.setAdditive(previousAdditive);
    logger.detachAppender(events);
    events.stop();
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
    assertThat(events.list).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(Reason.class)
  void correlatesAndLogsBankFailuresWithoutSavingOrRetrying(Reason reason) {
    BankClientException failure = new BankClientException(reason);
    when(bank.processPayment(REQUEST)).thenThrow(failure);

    PaymentAttemptException exception = catchThrowableOfType(
        () -> service.processPayment(REQUEST), PaymentAttemptException.class);
    assertThat(exception.attemptId().version()).isEqualTo(4);
    assertThat(exception.reason()).isEqualTo(reason);
    assertThat(exception.getMessage()).isEqualTo(failure.getMessage());
    assertThat(exception.getCause()).isNull();
    assertThat(events.list).singleElement().satisfies(event -> {
      assertThat(event.getLevel()).isEqualTo(Level.WARN);
      assertThat(event.getFormattedMessage()).contains("attemptId=" + exception.attemptId(),
          "reason=" + reason).containsPattern("elapsedMs=[0-9]+")
          .doesNotContain(REQUEST.cardNumber(), "cvv=");
      assertThat(event.getThrowableProxy()).isNull();
    });

    verify(bank).processPayment(REQUEST);
    verifyNoMoreInteractions(bank);
    verifyNoInteractions(repository);
  }

  @Test
  void assignsDifferentReferencesToSeparateFailedAttempts() {
    when(bank.processPayment(REQUEST)).thenThrow(new BankClientException(Reason.UNAVAILABLE));

    PaymentAttemptException first = catchThrowableOfType(
        () -> service.processPayment(REQUEST), PaymentAttemptException.class);
    PaymentAttemptException second = catchThrowableOfType(
        () -> service.processPayment(REQUEST), PaymentAttemptException.class);

    assertThat(first.attemptId()).isNotEqualTo(second.attemptId());
    assertThat(events.list).hasSize(2);
    verify(bank, times(2)).processPayment(REQUEST);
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