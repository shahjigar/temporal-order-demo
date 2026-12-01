package com.example.orders.activities;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface NotificationActivities {

    void sendConfirmation(String orderId, String customerId, String trackingNumber);

    void sendFailureNotice(String orderId, String customerId, String reason);
}
