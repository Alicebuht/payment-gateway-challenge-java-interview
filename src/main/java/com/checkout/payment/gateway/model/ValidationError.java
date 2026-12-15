package com.checkout.payment.gateway.model;

public record ValidationError(String field, String message) {
}