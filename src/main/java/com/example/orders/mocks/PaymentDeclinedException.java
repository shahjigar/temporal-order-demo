package com.example.orders.mocks;

/** Business failure: retrying will not help, so the activity retry policy lists this as non-retryable. */
public class PaymentDeclinedException extends RuntimeException {
    public PaymentDeclinedException(String message) {
        super(message);
    }
}
