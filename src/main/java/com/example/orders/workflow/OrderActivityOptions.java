package com.example.orders.workflow;

import java.time.Duration;

import com.example.orders.mocks.OutOfStockException;
import com.example.orders.mocks.PaymentDeclinedException;

import io.temporal.activity.ActivityOptions;
import io.temporal.common.RetryOptions;

/**
 * Timeouts and retry policies, tuned per downstream system.
 * StartToClose bounds a single attempt; ScheduleToClose bounds all attempts including backoff.
 */
final class OrderActivityOptions {

    static final ActivityOptions PAYMENT = ActivityOptions.newBuilder()
            // One attempt must finish within 10s (gateway call + processing). If it hangs, Temporal fails
            // this attempt and retries according to RetryOptions below.
            .setStartToCloseTimeout(Duration.ofSeconds(10))
            .setRetryOptions(RetryOptions.newBuilder()
                    // Wait 1s before the first retry after a retryable failure (timeout, 5xx, network).
                    .setInitialInterval(Duration.ofSeconds(1))
                    // Exponential backoff: 1s, then 2s, then 4s... (interval * coefficient each retry).
                    .setBackoffCoefficient(2.0)
                    // Cap backoff so a later retry never waits more than 10s between attempts.
                    .setMaximumInterval(Duration.ofSeconds(10))
                    // At most 3 tries total (1 original + 2 retries). Then the workflow sees ActivityFailure.
                    .setMaximumAttempts(3)
                    // Card declined is a business rejection, not a transient error — fail immediately, no retry.
                    .setDoNotRetry(PaymentDeclinedException.class.getName())
                    .build())
            .build();

    static final ActivityOptions INVENTORY = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(5))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2.0)
                    .setMaximumAttempts(5)
                    .setDoNotRetry(OutOfStockException.class.getName())
                    .build())
            .build();

    /** Kept short so the "timed out after creating the label" demo resolves in seconds, not minutes. */
    static final ActivityOptions SHIPPING = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(5))
            .setScheduleToCloseTimeout(Duration.ofMinutes(2))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setBackoffCoefficient(2.0)
                    .setMaximumInterval(Duration.ofSeconds(8))
                    .setMaximumAttempts(4)
                    .build())
            .build();

    /** Not on the critical path, so keep trying for a long time; a late email beats no email. */
    static final ActivityOptions NOTIFICATION = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(10))
            .setScheduleToCloseTimeout(Duration.ofHours(1))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setMaximumInterval(Duration.ofMinutes(1))
                    .build())
            .build();

    /** Compensations must eventually succeed, so retry without an attempt cap for up to a day. */
    static final ActivityOptions COMPENSATION = ActivityOptions.newBuilder()
            .setStartToCloseTimeout(Duration.ofSeconds(10))
            .setScheduleToCloseTimeout(Duration.ofDays(1))
            .setRetryOptions(RetryOptions.newBuilder()
                    .setInitialInterval(Duration.ofSeconds(1))
                    .setMaximumInterval(Duration.ofMinutes(5))
                    .build())
            .build();

    private OrderActivityOptions() {
    }
}
