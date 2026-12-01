package com.example.orders.activities;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.example.orders.mocks.Ledger;
import com.example.orders.mocks.MockShippingApi;

import io.temporal.activity.Activity;
import io.temporal.spring.boot.ActivityImpl;

@Component
@ActivityImpl(taskQueues = TaskQueues.ORDERS)
public class ShippingActivitiesImpl implements ShippingActivities {

    private static final Logger log = LoggerFactory.getLogger(ShippingActivitiesImpl.class);

    private final MockShippingApi shippingApi;
    private final Ledger ledger;

    public ShippingActivitiesImpl(MockShippingApi shippingApi, Ledger ledger) {
        this.shippingApi = shippingApi;
        this.ledger = ledger;
    }

    @Override
    public String createShipment(String orderId, String address, String idempotencyKey) {
        int attempt = Activity.getExecutionContext().getInfo().getAttempt();

        // A previous attempt may have created the label and then timed out before we saw the response.
        // Reconcile against the provider first so a retry never creates a second label.
        if (attempt > 1) {
            var existing = shippingApi.findActiveLabelByReference(orderId);
            if (existing.isPresent()) {
                String tracking = existing.get().trackingNumber();
                log.info("attempt {} for {}: found label {} from an earlier attempt, reusing it", attempt, orderId, tracking);
                ledger.record(orderId, "shipping", "RECONCILED", "attempt " + attempt + " reused " + tracking);
                return tracking;
            }
        }
        return shippingApi.createLabel(idempotencyKey, orderId, address);
    }

    @Override
    public void cancelShipment(String orderId) {
        shippingApi.cancelLabelsForOrder(orderId);
    }
}
