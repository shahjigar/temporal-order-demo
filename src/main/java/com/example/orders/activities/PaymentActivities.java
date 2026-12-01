package com.example.orders.activities;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface PaymentActivities {

    String authorizePayment(String orderId, long amountCents, String idempotencyKey);

    void capturePayment(String orderId, String authorizationId, String idempotencyKey);

    /** Compensation. Keyed by order so it is safe even if the authorization outcome was unknown. */
    void voidAuthorization(String orderId);
}
