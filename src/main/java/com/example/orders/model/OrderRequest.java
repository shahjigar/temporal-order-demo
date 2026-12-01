package com.example.orders.model;

import java.util.List;

/**
 * @param amountCents        order total in cents, avoids floating point money
 * @param stepDelaySeconds   demo-only pause between steps so you can watch progress or kill the worker mid-flight
 */
public record OrderRequest(
        String orderId,
        String customerId,
        long amountCents,
        List<LineItem> items,
        String shippingAddress,
        int stepDelaySeconds) {

    public OrderRequest withOrderId(String id) {
        return new OrderRequest(id, customerId, amountCents, items, shippingAddress, stepDelaySeconds);
    }
}
