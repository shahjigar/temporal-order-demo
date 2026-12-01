package com.example.orders.activities;

import org.springframework.stereotype.Component;

import com.example.orders.mocks.MockNotificationService;

import io.temporal.spring.boot.ActivityImpl;

@Component
@ActivityImpl(taskQueues = TaskQueues.ORDERS)
public class NotificationActivitiesImpl implements NotificationActivities {

    private final MockNotificationService notifications;

    public NotificationActivitiesImpl(MockNotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public void sendConfirmation(String orderId, String customerId, String trackingNumber) {
        notifications.send(orderId + "-confirmation", orderId, customerId,
                "Your order " + orderId + " shipped, tracking " + trackingNumber);
    }

    @Override
    public void sendFailureNotice(String orderId, String customerId, String reason) {
        notifications.send(orderId + "-failure", orderId, customerId,
                "We could not complete order " + orderId + ": " + reason);
    }
}
