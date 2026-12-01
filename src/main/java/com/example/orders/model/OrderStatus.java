package com.example.orders.model;

public enum OrderStatus {
    RECEIVED,
    PAYMENT_AUTHORIZED,
    INVENTORY_RESERVED,
    SHIPMENT_CREATED,
    PAYMENT_CAPTURED,
    COMPLETED,
    MANUAL_REVIEW,
    COMPENSATING,
    CANCELLED,
    FAILED
}
