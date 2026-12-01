package com.example.orders.activities;

import org.springframework.stereotype.Component;

import com.example.orders.mocks.MockPaymentGateway;

import io.temporal.spring.boot.ActivityImpl;

@Component
@ActivityImpl(taskQueues = TaskQueues.ORDERS)
public class PaymentActivitiesImpl implements PaymentActivities {

    private final MockPaymentGateway gateway;

    public PaymentActivitiesImpl(MockPaymentGateway gateway) {
        this.gateway = gateway;
    }

    @Override
    public String authorizePayment(String orderId, long amountCents, String idempotencyKey) {
        return gateway.authorize(idempotencyKey, orderId, amountCents);
    }

    @Override
    public void capturePayment(String orderId, String authorizationId, String idempotencyKey) {
        gateway.capture(idempotencyKey, orderId, authorizationId);
    }

    @Override
    public void voidAuthorization(String orderId) {
        gateway.voidAuthorizationForOrder(orderId);
    }
}
