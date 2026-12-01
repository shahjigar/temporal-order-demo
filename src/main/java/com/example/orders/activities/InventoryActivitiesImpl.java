package com.example.orders.activities;

import java.util.List;

import org.springframework.stereotype.Component;

import com.example.orders.mocks.MockInventoryService;
import com.example.orders.model.LineItem;

import io.temporal.spring.boot.ActivityImpl;

@Component
@ActivityImpl(taskQueues = TaskQueues.ORDERS)
public class InventoryActivitiesImpl implements InventoryActivities {

    private final MockInventoryService inventory;

    public InventoryActivitiesImpl(MockInventoryService inventory) {
        this.inventory = inventory;
    }

    @Override
    public String reserveInventory(String orderId, List<LineItem> items, String idempotencyKey) {
        return inventory.reserve(idempotencyKey, orderId, items);
    }

    @Override
    public void releaseInventory(String orderId) {
        inventory.releaseForOrder(orderId);
    }
}
