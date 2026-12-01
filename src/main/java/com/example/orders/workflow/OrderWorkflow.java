package com.example.orders.workflow;

import com.example.orders.model.OrderRequest;
import com.example.orders.model.OrderState;
import com.example.orders.model.ReviewDecision;

import io.temporal.workflow.QueryMethod;
import io.temporal.workflow.SignalMethod;
import io.temporal.workflow.WorkflowInterface;
import io.temporal.workflow.WorkflowMethod;

@WorkflowInterface
public interface OrderWorkflow {

    static String workflowId(String orderId) {
        return "order-" + orderId;
    }

    @WorkflowMethod
    OrderState processOrder(OrderRequest request);

    @QueryMethod
    OrderState getState();

    /** Honored until payment is captured. After that the order can only be refunded. */
    @SignalMethod
    void cancel(String reason);

    @SignalMethod
    void resolveManualReview(ReviewDecision decision);
}
