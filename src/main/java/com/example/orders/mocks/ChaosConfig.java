package com.example.orders.mocks;

import org.springframework.stereotype.Component;

/**
 * Failure-injection switches for the mock external systems. Changed at runtime through POST /chaos.
 * Counters ("...FailNTimes", "...TimeoutsRemaining") are consumed one per call, so they model transient faults.
 */
@Component
public class ChaosConfig {

    private int paymentFailNTimes;
    private int captureFailNTimes;
    private boolean paymentDecline;
    private boolean inventoryOutOfStock;
    private int shippingTimeoutsRemaining;
    private boolean shippingDown;
    private boolean shippingIdempotencySupported = true;
    private long shippingLatencyMs;
    private int notificationFailNTimes;

    public synchronized void reset() {
        paymentFailNTimes = 0;
        captureFailNTimes = 0;
        paymentDecline = false;
        inventoryOutOfStock = false;
        shippingTimeoutsRemaining = 0;
        shippingDown = false;
        shippingIdempotencySupported = true;
        shippingLatencyMs = 0;
        notificationFailNTimes = 0;
    }

    synchronized boolean consumePaymentFailure() {
        if (paymentFailNTimes > 0) {
            paymentFailNTimes--;
            return true;
        }
        return false;
    }

    synchronized boolean consumeCaptureFailure() {
        if (captureFailNTimes > 0) {
            captureFailNTimes--;
            return true;
        }
        return false;
    }

    synchronized boolean consumeShippingTimeout() {
        if (shippingTimeoutsRemaining > 0) {
            shippingTimeoutsRemaining--;
            return true;
        }
        return false;
    }

    synchronized boolean consumeNotificationFailure() {
        if (notificationFailNTimes > 0) {
            notificationFailNTimes--;
            return true;
        }
        return false;
    }

    public synchronized int getPaymentFailNTimes() { return paymentFailNTimes; }
    public synchronized void setPaymentFailNTimes(int v) { paymentFailNTimes = v; }

    public synchronized int getCaptureFailNTimes() { return captureFailNTimes; }
    public synchronized void setCaptureFailNTimes(int v) { captureFailNTimes = v; }

    public synchronized boolean isPaymentDecline() { return paymentDecline; }
    public synchronized void setPaymentDecline(boolean v) { paymentDecline = v; }

    public synchronized boolean isInventoryOutOfStock() { return inventoryOutOfStock; }
    public synchronized void setInventoryOutOfStock(boolean v) { inventoryOutOfStock = v; }

    public synchronized int getShippingTimeoutsRemaining() { return shippingTimeoutsRemaining; }
    public synchronized void setShippingTimeoutsRemaining(int v) { shippingTimeoutsRemaining = v; }

    public synchronized boolean isShippingDown() { return shippingDown; }
    public synchronized void setShippingDown(boolean v) { shippingDown = v; }

    public synchronized boolean isShippingIdempotencySupported() { return shippingIdempotencySupported; }
    public synchronized void setShippingIdempotencySupported(boolean v) { shippingIdempotencySupported = v; }

    public synchronized long getShippingLatencyMs() { return shippingLatencyMs; }
    public synchronized void setShippingLatencyMs(long v) { shippingLatencyMs = v; }

    public synchronized int getNotificationFailNTimes() { return notificationFailNTimes; }
    public synchronized void setNotificationFailNTimes(int v) { notificationFailNTimes = v; }
}
