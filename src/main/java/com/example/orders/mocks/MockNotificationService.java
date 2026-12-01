package com.example.orders.mocks;

import java.util.HashSet;

import org.springframework.stereotype.Component;

@Component
public class MockNotificationService {

    private static final String STORE_KEY = "notifications";

    private final ChaosConfig chaos;
    private final Ledger ledger;
    private final MockStore store;
    private final HashSet<String> sentKeys;

    public MockNotificationService(ChaosConfig chaos, Ledger ledger, MockStore store) {
        this.chaos = chaos;
        this.ledger = ledger;
        this.store = store;
        this.sentKeys = store.load(STORE_KEY, HashSet::new);
    }

    public synchronized void send(String idempotencyKey, String orderId, String customerId, String message) {
        if (chaos.consumeNotificationFailure()) {
            throw new IllegalStateException("email provider rate limited");
        }
        if (!sentKeys.add(idempotencyKey)) {
            ledger.record(orderId, "notification", "IDEMPOTENT_REPLAY", idempotencyKey);
            return;
        }
        store.save(STORE_KEY, sentKeys);
        ledger.record(orderId, "notification", "SENT", customerId + ": " + message);
    }
}
