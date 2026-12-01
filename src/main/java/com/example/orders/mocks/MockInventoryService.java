package com.example.orders.mocks;

import java.io.Serializable;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.example.orders.model.LineItem;

@Component
public class MockInventoryService {

    private record Reservation(String id, String orderId, int units) implements Serializable {
    }

    private static class State implements Serializable {
        final HashMap<String, Reservation> byIdempotencyKey = new HashMap<>();
        final HashMap<String, Reservation> activeByOrder = new HashMap<>();
    }

    private static final String STORE_KEY = "inventory";

    private final ChaosConfig chaos;
    private final Ledger ledger;
    private final MockStore store;
    private final State s;

    public MockInventoryService(ChaosConfig chaos, Ledger ledger, MockStore store) {
        this.chaos = chaos;
        this.ledger = ledger;
        this.store = store;
        this.s = store.load(STORE_KEY, State::new);
    }

    public synchronized String reserve(String idempotencyKey, String orderId, List<LineItem> items) {
        if (chaos.isInventoryOutOfStock()) {
            throw new OutOfStockException("out of stock: " + items.get(0).sku());
        }
        Reservation existing = s.byIdempotencyKey.get(idempotencyKey);
        if (existing != null) {
            ledger.record(orderId, "inventory", "IDEMPOTENT_REPLAY", "reserve -> " + existing.id());
            return existing.id();
        }
        int units = items.stream().mapToInt(LineItem::quantity).sum();
        Reservation r = new Reservation("res_" + UUID.randomUUID().toString().substring(0, 8), orderId, units);
        s.byIdempotencyKey.put(idempotencyKey, r);
        s.activeByOrder.put(orderId, r);
        store.save(STORE_KEY, s);
        ledger.record(orderId, "inventory", "RESERVED", String.valueOf(units));
        return r.id();
    }

    /** Release by order reference so it is safe to call even if reserve never succeeded. */
    public synchronized void releaseForOrder(String orderId) {
        Reservation r = s.activeByOrder.remove(orderId);
        if (r == null) {
            ledger.record(orderId, "inventory", "RELEASE_NOOP", "nothing reserved");
            return;
        }
        store.save(STORE_KEY, s);
        ledger.record(orderId, "inventory", "RELEASED", String.valueOf(r.units()));
    }

    public synchronized int activeReservations() {
        return s.activeByOrder.size();
    }
}
