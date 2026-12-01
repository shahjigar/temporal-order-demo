package com.example.orders.mocks;

/** Business failure: retrying will not help, so the activity retry policy lists this as non-retryable. */
public class OutOfStockException extends RuntimeException {
    public OutOfStockException(String message) {
        super(message);
    }
}
