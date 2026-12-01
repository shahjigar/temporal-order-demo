package com.example.orders.api;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.orders.activities.TaskQueues;
import com.example.orders.mocks.ChaosConfig;
import com.example.orders.mocks.Ledger;
import com.example.orders.model.LineItem;
import com.example.orders.model.OrderRequest;
import com.example.orders.model.OrderState;
import com.example.orders.model.ReviewDecision;
import com.example.orders.workflow.OrderWorkflow;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.temporal.api.enums.v1.WorkflowIdReusePolicy;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowExecutionAlreadyStarted;
import io.temporal.client.WorkflowNotFoundException;
import io.temporal.client.WorkflowOptions;

@RestController
public class OrderController {

    private final WorkflowClient client;
    private final ChaosConfig chaos;
    private final Ledger ledger;
    private final ObjectMapper mapper;

    public OrderController(WorkflowClient client, ChaosConfig chaos, Ledger ledger, ObjectMapper mapper) {
        this.client = client;
        this.chaos = chaos;
        this.ledger = ledger;
        this.mapper = mapper;
    }

    /**
     * Checkout calls this. The order ID becomes the workflow ID, and REJECT_DUPLICATE means a double-click or a
     * checkout retry cannot start a second workflow for the same order.
     */
    @PostMapping("/orders")
    public ResponseEntity<Map<String, String>> submit(@RequestBody(required = false) OrderRequest body) {
        OrderRequest req = withDefaults(body);
        String workflowId = OrderWorkflow.workflowId(req.orderId());
        OrderWorkflow wf = client.newWorkflowStub(OrderWorkflow.class, WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.ORDERS)
                .setWorkflowId(workflowId)
                .setWorkflowIdReusePolicy(WorkflowIdReusePolicy.WORKFLOW_ID_REUSE_POLICY_REJECT_DUPLICATE)
                .build());
        try {
            WorkflowClient.start(wf::processOrder, req);
        } catch (WorkflowExecutionAlreadyStarted e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("orderId", req.orderId(), "workflowId", workflowId, "error", "order already submitted"));
        }
        return ResponseEntity.accepted().body(Map.of(
                "orderId", req.orderId(),
                "workflowId", workflowId,
                "ui", "http://localhost:8233/namespaces/default/workflows/" + workflowId));
    }

    @GetMapping("/orders/{orderId}")
    public ResponseEntity<?> status(@PathVariable String orderId) {
        try {
            return ResponseEntity.ok(stub(orderId).getState());
        } catch (WorkflowNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/orders/{orderId}/cancel")
    public ResponseEntity<OrderState> cancel(@PathVariable String orderId,
                                             @RequestParam(defaultValue = "requested by customer") String reason) {
        OrderWorkflow wf = stub(orderId);
        wf.cancel(reason);
        return ResponseEntity.accepted().body(wf.getState());
    }

    @PostMapping("/orders/{orderId}/review")
    public ResponseEntity<OrderState> review(@PathVariable String orderId, @RequestParam ReviewDecision decision) {
        OrderWorkflow wf = stub(orderId);
        wf.resolveManualReview(decision);
        return ResponseEntity.accepted().body(wf.getState());
    }

    @GetMapping("/chaos")
    public ChaosConfig getChaos() {
        return chaos;
    }

    /** Partial update, e.g. {"paymentFailNTimes": 2} or {"shippingTimeoutsRemaining": 1}. */
    @PostMapping("/chaos")
    public ChaosConfig setChaos(@RequestBody Map<String, Object> changes) throws Exception {
        mapper.updateValue(chaos, changes);
        return chaos;
    }

    @DeleteMapping("/chaos")
    public ChaosConfig resetChaos() {
        chaos.reset();
        return chaos;
    }

    @GetMapping("/ledger")
    public Map<String, Ledger.OrderSummary> ledgerSummary() {
        return ledger.summary();
    }

    @GetMapping("/ledger/{orderId}")
    public Map<String, Object> ledgerForOrder(@PathVariable String orderId) {
        return Map.of("summary", ledger.summaryFor(orderId), "entries", ledger.entriesFor(orderId));
    }

    private OrderWorkflow stub(String orderId) {
        return client.newWorkflowStub(OrderWorkflow.class, OrderWorkflow.workflowId(orderId));
    }

    private static OrderRequest withDefaults(OrderRequest body) {
        String orderId = body != null && body.orderId() != null
                ? body.orderId()
                : "ord-" + UUID.randomUUID().toString().substring(0, 6);
        if (body == null) {
            return new OrderRequest(orderId, "c-42", 4999,
                    List.of(new LineItem("SKU-RED-SHOE", 1), new LineItem("SKU-SOCKS", 2)),
                    "1 Main St, Springfield", 0);
        }
        return new OrderRequest(
                orderId,
                body.customerId() != null ? body.customerId() : "c-42",
                body.amountCents() > 0 ? body.amountCents() : 4999,
                body.items() != null && !body.items().isEmpty() ? body.items() : List.of(new LineItem("SKU-RED-SHOE", 1)),
                body.shippingAddress() != null ? body.shippingAddress() : "1 Main St, Springfield",
                body.stepDelaySeconds());
    }
}
