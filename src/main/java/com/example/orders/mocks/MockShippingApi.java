package com.example.orders.mocks;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Stands in for a third-party shipping/label provider.
 * The interesting chaos mode is "timeout after create": the label is created on the provider side,
 * but the response never makes it back before our activity times out.
 */
@Component
public class MockShippingApi {

    private static final Logger log = LoggerFactory.getLogger(MockShippingApi.class);

    public record Label(String trackingNumber, String orderId, boolean cancelled) implements Serializable {
    }

    private static class State implements Serializable {
        final HashMap<String, String> trackingByIdempotencyKey = new HashMap<>();
        final HashMap<String, ArrayList<Label>> labelsByOrder = new HashMap<>();
    }

    private static final String STORE_KEY = "shipping";

    private final ChaosConfig chaos;
    private final Ledger ledger;
    private final MockStore store;
    private final State s;

    public MockShippingApi(ChaosConfig chaos, Ledger ledger, MockStore store) {
        this.chaos = chaos;
        this.ledger = ledger;
        this.store = store;
        this.s = store.load(STORE_KEY, State::new);
    }

    public String createLabel(String idempotencyKey, String orderId, String address) {
        if (chaos.isShippingDown()) {
            throw new IllegalStateException("shipping provider 503 Service Unavailable");
        }
        sleep(chaos.getShippingLatencyMs());

        String tracking;
        synchronized (this) {
            String existing = chaos.isShippingIdempotencySupported() ? s.trackingByIdempotencyKey.get(idempotencyKey) : null;
            if (existing != null) {
                ledger.record(orderId, "shipping", "IDEMPOTENT_REPLAY", "createLabel -> " + existing);
                return existing;
            }
            tracking = "1Z" + UUID.randomUUID().toString().substring(0, 10).toUpperCase();
            s.trackingByIdempotencyKey.put(idempotencyKey, tracking);
            s.labelsByOrder.computeIfAbsent(orderId, k -> new ArrayList<>()).add(new Label(tracking, orderId, false));
            store.save(STORE_KEY, s);
            ledger.record(orderId, "shipping", "LABEL_CREATED", tracking + " to " + address);
        }

        if (chaos.consumeShippingTimeout()) {
            log.warn("[chaos] label {} created for {}, now hanging so the caller times out", tracking, orderId);
            sleep(15_000);
        }
        return tracking;
    }

    /** Lookup by our own order reference, the "reconcile before retry" path for providers without idempotency keys. */
    public synchronized Optional<Label> findActiveLabelByReference(String orderId) {
        return s.labelsByOrder.getOrDefault(orderId, new ArrayList<>()).stream().filter(l -> !l.cancelled()).findFirst();
    }

    /** Cancel every active label for the order, safe to call when none exist. */
    public synchronized void cancelLabelsForOrder(String orderId) {
        List<Label> labels = s.labelsByOrder.getOrDefault(orderId, new ArrayList<>());
        boolean any = false;
        for (int i = 0; i < labels.size(); i++) {
            Label l = labels.get(i);
            if (!l.cancelled()) {
                labels.set(i, new Label(l.trackingNumber(), orderId, true));
                ledger.record(orderId, "shipping", "LABEL_CANCELLED", l.trackingNumber());
                any = true;
            }
        }
        if (any) {
            store.save(STORE_KEY, s);
        } else {
            ledger.record(orderId, "shipping", "CANCEL_NOOP", "no active label");
        }
    }

    private static void sleep(long ms) {
        if (ms <= 0) {
            return;
        }
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
