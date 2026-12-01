package com.example.orders.activities;

import java.util.List;

import com.example.orders.model.LineItem;

import io.temporal.activity.ActivityInterface;

@ActivityInterface
public interface InventoryActivities {

    String reserveInventory(String orderId, List<LineItem> items, String idempotencyKey);

    /** Compensation. Keyed by order so it is safe even if the reservation outcome was unknown. */
    void releaseInventory(String orderId);
}
