package com.checkout.payment.gateway.model;

import java.util.UUID;

public record PaymentFailureResponse(UUID attemptId, String message,
    boolean outcomeUnknown, boolean retryable) {
}