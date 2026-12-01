package com.example.orders.model;

/** What a support engineer decides when an order is parked in MANUAL_REVIEW. */
public enum ReviewDecision {
    /** The provider is healthy again; try the ambiguous step again (safe because it is idempotent). */
    RETRY,
    /** Give up on the order and roll back everything that was done. */
    COMPENSATE
}
