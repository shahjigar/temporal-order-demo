package com.example.orders.mocks;

import java.io.Serializable;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.stereotype.Component;

/**
 * Append-only record of every side effect the mock external systems actually performed.
 * Used to prove "one charge, one label, nothing left reserved" regardless of how many retries happened.
 */
@Component
public class Ledger {

    public record Entry(String at, String orderId, String system, String action, String detail)
            implements Serializable {
    }

    public record OrderSummary(
            int authorizations,
            int voids,
            int captures,
            int labelsCreated,
            int labelsCancelled,
            int unitsReserved,
            int unitsReleased) {
    }

    private static final String STORE_KEY = "ledger";

    private final MockStore store;
    private final ArrayList<Entry> entries;

    public Ledger(MockStore store) {
        this.store = store;
        this.entries = store.load(STORE_KEY, ArrayList::new);
    }

    public synchronized void record(String orderId, String system, String action, String detail) {
        entries.add(new Entry(Instant.now().toString(), orderId, system, action, detail));
        store.save(STORE_KEY, entries);
    }

    public synchronized List<Entry> entries() {
        return List.copyOf(entries);
    }

    public synchronized List<Entry> entriesFor(String orderId) {
        return entries.stream().filter(e -> e.orderId().equals(orderId)).toList();
    }

    public synchronized long count(String orderId, String system, String action) {
        return entries.stream()
                .filter(e -> e.orderId().equals(orderId) && e.system().equals(system) && e.action().equals(action))
                .count();
    }

    public synchronized Map<String, OrderSummary> summary() {
        Map<String, OrderSummary> result = new TreeMap<>();
        entries.stream().map(Entry::orderId).distinct().forEach(id -> result.put(id, summaryFor(id)));
        return result;
    }

    public synchronized OrderSummary summaryFor(String orderId) {
        return new OrderSummary(
                (int) count(orderId, "payment", "AUTHORIZED"),
                (int) count(orderId, "payment", "VOIDED"),
                (int) count(orderId, "payment", "CAPTURED"),
                (int) count(orderId, "shipping", "LABEL_CREATED"),
                (int) count(orderId, "shipping", "LABEL_CANCELLED"),
                entries.stream()
                        .filter(e -> e.orderId().equals(orderId) && e.action().equals("RESERVED"))
                        .mapToInt(e -> Integer.parseInt(e.detail().replaceAll("\\D+", "")))
                        .sum(),
                entries.stream()
                        .filter(e -> e.orderId().equals(orderId) && e.action().equals("RELEASED"))
                        .mapToInt(e -> Integer.parseInt(e.detail().replaceAll("\\D+", "")))
                        .sum());
    }

    public synchronized void clear() {
        entries.clear();
        store.save(STORE_KEY, entries);
    }
}
