package com.example.orders.workflow;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;

import com.example.orders.activities.InventoryActivities;
import com.example.orders.activities.NotificationActivities;
import com.example.orders.activities.PaymentActivities;
import com.example.orders.activities.ShippingActivities;
import com.example.orders.activities.TaskQueues;
import com.example.orders.model.OrderRequest;
import com.example.orders.model.OrderState;
import com.example.orders.model.OrderStatus;
import com.example.orders.model.ReviewDecision;

import io.temporal.failure.ActivityFailure;
import io.temporal.failure.ApplicationFailure;
import io.temporal.failure.TimeoutFailure;
import io.temporal.spring.boot.WorkflowImpl;
import io.temporal.workflow.Saga;
import io.temporal.workflow.Workflow;

/**
 * submit -> authorize payment -> reserve inventory -> create shipment -> capture payment -> send confirmation.
 *
 * Every compensation is registered *before* its forward step runs and is keyed by order ID, so it is safe even
 * when the forward call's outcome is unknown (timed out after possibly succeeding). Capture is the point of no
 * return: once money moves, failures are no longer rolled back by the saga.
 */
@WorkflowImpl(taskQueues = TaskQueues.ORDERS)
public class OrderWorkflowImpl implements OrderWorkflow {

    private static final Logger log = Workflow.getLogger(OrderWorkflowImpl.class);

    private final PaymentActivities payment =
            Workflow.newActivityStub(PaymentActivities.class, OrderActivityOptions.PAYMENT);
    private final InventoryActivities inventory =
            Workflow.newActivityStub(InventoryActivities.class, OrderActivityOptions.INVENTORY);
    private final ShippingActivities shipping =
            Workflow.newActivityStub(ShippingActivities.class, OrderActivityOptions.SHIPPING);
    private final NotificationActivities notifications =
            Workflow.newActivityStub(NotificationActivities.class, OrderActivityOptions.NOTIFICATION);

    private final PaymentActivities paymentCompensation =
            Workflow.newActivityStub(PaymentActivities.class, OrderActivityOptions.COMPENSATION);
    private final InventoryActivities inventoryCompensation =
            Workflow.newActivityStub(InventoryActivities.class, OrderActivityOptions.COMPENSATION);
    private final ShippingActivities shippingCompensation =
            Workflow.newActivityStub(ShippingActivities.class, OrderActivityOptions.COMPENSATION);

    private final OrderState state = new OrderState();
    private String cancelReason;
    private boolean paymentCaptured;
    private ReviewDecision reviewDecision;

    private static final class OrderCancelled extends RuntimeException {
        OrderCancelled(String reason) {
            super(reason);
        }
    }

    @Override
    public OrderState processOrder(OrderRequest req) {
        String orderId = req.orderId();
        state.orderId = orderId;
        state.customerId = req.customerId();
        Workflow.upsertTypedSearchAttributes(OrderSearchAttributes.CUSTOMER_ID.valueSet(req.customerId()));
        transition(OrderStatus.RECEIVED, "SUBMIT", "order received, total " + req.amountCents() + " cents");

        Saga saga = new Saga(new Saga.Options.Builder().setParallelCompensation(false).build());
        try {
            step(req, "AUTHORIZE_PAYMENT");
            saga.addCompensation(paymentCompensation::voidAuthorization, orderId);
            state.authorizationId = payment.authorizePayment(orderId, req.amountCents(), orderId + "-auth");
            transition(OrderStatus.PAYMENT_AUTHORIZED, "AUTHORIZE_PAYMENT", "authorized " + state.authorizationId);

            step(req, "RESERVE_INVENTORY");
            saga.addCompensation(inventoryCompensation::releaseInventory, orderId);
            state.reservationId = inventory.reserveInventory(orderId, req.items(), orderId + "-reserve");
            transition(OrderStatus.INVENTORY_RESERVED, "RESERVE_INVENTORY", "reserved " + state.reservationId);

            step(req, "CREATE_SHIPMENT");
            saga.addCompensation(shippingCompensation::cancelShipment, orderId);
            state.trackingNumber = createShipmentWithManualReview(req);
            transition(OrderStatus.SHIPMENT_CREATED, "CREATE_SHIPMENT", "label " + state.trackingNumber);

            step(req, "CAPTURE_PAYMENT");
            payment.capturePayment(orderId, state.authorizationId, orderId + "-capture");
            paymentCaptured = true;
            transition(OrderStatus.PAYMENT_CAPTURED, "CAPTURE_PAYMENT", "captured " + state.authorizationId);
        } catch (ActivityFailure | OrderCancelled e) {
            boolean cancelled = e instanceof OrderCancelled;
            state.failureReason = cancelled ? "cancelled: " + e.getMessage() : rootCauseMessage(e);
            transition(OrderStatus.COMPENSATING, state.currentStep, "rolling back: " + state.failureReason);
            saga.compensate();
            transition(cancelled ? OrderStatus.CANCELLED : OrderStatus.FAILED, "COMPENSATE",
                    "payment voided, inventory released, labels cancelled");
            notifyBestEffort(() -> notifications.sendFailureNotice(orderId, req.customerId(), state.failureReason));
            return state;
        }

        step(req, "SEND_CONFIRMATION");
        notifyBestEffort(() -> notifications.sendConfirmation(orderId, req.customerId(), state.trackingNumber));
        transition(OrderStatus.COMPLETED, "DONE", "order complete");
        return state;
    }

    /**
     * Shipping is the step where a timeout is genuinely ambiguous. Activity retries plus reconcile-before-create
     * handle the common case. If retries are exhausted we do not guess: park the order for a human and wait
     * durably (for days if needed) for a decision.
     */
    private String createShipmentWithManualReview(OrderRequest req) {
        while (true) {
            try {
                return shipping.createShipment(req.orderId(), req.shippingAddress(), req.orderId() + "-ship");
            } catch (ActivityFailure e) {
                state.failureReason = rootCauseMessage(e);
                transition(OrderStatus.MANUAL_REVIEW, "CREATE_SHIPMENT",
                        "shipping outcome unknown after retries (" + state.failureReason + "), waiting for support");
                reviewDecision = null;
                Workflow.await(() -> reviewDecision != null || cancelReason != null);
                checkCancelled();
                if (reviewDecision == ReviewDecision.COMPENSATE) {
                    throw e;
                }
                state.failureReason = null;
                record("CREATE_SHIPMENT", "support chose RETRY");
            }
        }
    }

    @Override
    public OrderState getState() {
        return state;
    }

    @Override
    public void cancel(String reason) {
        if (paymentCaptured) {
            record("CANCEL", "cancel ignored, payment already captured; use the refund flow");
            return;
        }
        cancelReason = reason == null || reason.isBlank() ? "requested by customer" : reason;
        record("CANCEL", "cancel requested: " + cancelReason);
    }

    @Override
    public void resolveManualReview(ReviewDecision decision) {
        if (state.status != OrderStatus.MANUAL_REVIEW) {
            record("MANUAL_REVIEW", "ignored review decision " + decision + ", order is " + state.status);
            return;
        }
        reviewDecision = decision;
        record("MANUAL_REVIEW", "support decision: " + decision);
    }

    /** Marks the step and, for demos, pauses so the order can be watched or the worker killed mid-flight. */
    private void step(OrderRequest req, String name) {
        checkCancelled();
        state.currentStep = name;
        if (req.stepDelaySeconds() > 0) {
            Workflow.await(Duration.ofSeconds(req.stepDelaySeconds()), () -> cancelReason != null);
            checkCancelled();
        }
    }

    private void checkCancelled() {
        if (cancelReason != null && !paymentCaptured) {
            throw new OrderCancelled(cancelReason);
        }
    }

    private void transition(OrderStatus status, String step, String message) {
        state.status = status;
        state.currentStep = step;
        Workflow.upsertTypedSearchAttributes(OrderSearchAttributes.ORDER_STATUS.valueSet(status.name()));
        record(step, status + ": " + message);
        log.info("order {} -> {} ({})", state.orderId, status, message);
    }

    private void record(String step, String message) {
        String at = Instant.ofEpochMilli(Workflow.currentTimeMillis()).toString();
        state.timeline.add(new OrderState.TimelineEvent(at, step, message));
    }

    private void notifyBestEffort(Runnable send) {
        try {
            send.run();
        } catch (ActivityFailure e) {
            record("NOTIFY", "notification failed, not rolling back the order: " + rootCauseMessage(e));
        }
    }

    private static String rootCauseMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) {
            t = t.getCause();
        }
        if (t instanceof ApplicationFailure af) {
            return af.getOriginalMessage();
        }
        if (t instanceof TimeoutFailure tf) {
            return "timed out (" + tf.getTimeoutType() + ")";
        }
        return t.getMessage();
    }
}
