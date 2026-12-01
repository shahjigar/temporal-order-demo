package com.example.orders.activities;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface ShippingActivities {

    /** Returns the tracking number. Never creates a second label for the same order, even across retries. */
    String createShipment(String orderId, String address, String idempotencyKey);

    /** Compensation. Cancels any label for the order, including one created by a call that timed out. */
    void cancelShipment(String orderId);
}
