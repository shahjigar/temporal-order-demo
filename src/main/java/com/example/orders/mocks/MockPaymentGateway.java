package com.example.orders.mocks;

import java.io.Serializable;
import java.util.HashMap;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Stands in for a card payment gateway that supports idempotency keys (like Stripe). */
@Component
public class MockPaymentGateway {

    private enum AuthState { AUTHORIZED, CAPTURED, VOIDED }

    private static class State implements Serializable {
        final HashMap<String, String> authIdByIdempotencyKey = new HashMap<>();
        final HashMap<String, String> authIdByOrder = new HashMap<>();
        final HashMap<String, AuthState> authStates = new HashMap<>();
    }

    private static final String STORE_KEY = "payment";

    private final ChaosConfig chaos;
    private final Ledger ledger;
    private final MockStore store;
    private final State s;

    public MockPaymentGateway(ChaosConfig chaos, Ledger ledger, MockStore store) {
        this.chaos = chaos;
        this.ledger = ledger;
        this.store = store;
        this.s = store.load(STORE_KEY, State::new);
    }

    public synchronized String authorize(String idempotencyKey, String orderId, long amountCents) {
        if (chaos.consumePaymentFailure()) {
            throw new IllegalStateException("payment gateway 503 Service Unavailable");
        }
        if (chaos.isPaymentDecline()) {
            throw new PaymentDeclinedException("card declined: insufficient funds");
        }
        
        //sleep for 11 seconds to simulate a slow payment gateway and payment auth failure
        //try {
        // Thread.sleep(11000);
        // } catch (InterruptedException e) {
        //     throw new RuntimeException(e);
        // }

        String existing = s.authIdByIdempotencyKey.get(idempotencyKey);
        if (existing != null) {
            ledger.record(orderId, "payment", "IDEMPOTENT_REPLAY", "authorize -> " + existing);
            return existing;
        }
        String authId = "auth_" + UUID.randomUUID().toString().substring(0, 8);
        s.authIdByIdempotencyKey.put(idempotencyKey, authId);
        s.authIdByOrder.put(orderId, authId);
        s.authStates.put(authId, AuthState.AUTHORIZED);
        store.save(STORE_KEY, s);
        ledger.record(orderId, "payment", "AUTHORIZED", authId + " for " + amountCents + " cents");
        return authId;
    }

    public synchronized void capture(String idempotencyKey, String orderId, String authId) {
        if (chaos.consumeCaptureFailure()) {
            throw new IllegalStateException("payment gateway 503 Service Unavailable (capture)");
        }
        AuthState state = s.authStates.get(authId);
        if (state == AuthState.CAPTURED) {
            ledger.record(orderId, "payment", "IDEMPOTENT_REPLAY", "capture " + authId);
            return;
        }
        if (state != AuthState.AUTHORIZED) {
            throw new IllegalStateException("cannot capture " + authId + " in state " + state);
        }
        s.authStates.put(authId, AuthState.CAPTURED);
        store.save(STORE_KEY, s);
        ledger.record(orderId, "payment", "CAPTURED", authId);
    }

    /** Void by order reference so it is safe to call even if authorize never succeeded. */
    public synchronized void voidAuthorizationForOrder(String orderId) {
        String authId = s.authIdByOrder.get(orderId);
        if (authId == null || s.authStates.get(authId) != AuthState.AUTHORIZED) {
            ledger.record(orderId, "payment", "VOID_NOOP", "nothing to void");
            return;
        }
        s.authStates.put(authId, AuthState.VOIDED);
        store.save(STORE_KEY, s);
        ledger.record(orderId, "payment", "VOIDED", authId);
    }
}
