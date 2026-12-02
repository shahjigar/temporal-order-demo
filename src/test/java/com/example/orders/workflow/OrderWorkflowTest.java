package com.example.orders.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.example.orders.activities.InventoryActivitiesImpl;
import com.example.orders.activities.NotificationActivitiesImpl;
import com.example.orders.activities.PaymentActivitiesImpl;
import com.example.orders.activities.ShippingActivitiesImpl;
import com.example.orders.activities.TaskQueues;
import com.example.orders.mocks.ChaosConfig;
import com.example.orders.mocks.Ledger;
import com.example.orders.mocks.MockInventoryService;
import com.example.orders.mocks.MockNotificationService;
import com.example.orders.mocks.MockPaymentGateway;
import com.example.orders.mocks.MockShippingApi;
import com.example.orders.mocks.MockStore;
import com.example.orders.model.LineItem;
import com.example.orders.model.OrderRequest;
import com.example.orders.model.OrderState;
import com.example.orders.model.OrderStatus;
import com.example.orders.model.ReviewDecision;

import io.temporal.api.enums.v1.IndexedValueType;
import io.temporal.client.WorkflowClient;
import io.temporal.client.WorkflowOptions;
import io.temporal.client.WorkflowStub;
import io.temporal.testing.TestWorkflowEnvironment;
import io.temporal.worker.Worker;

class OrderWorkflowTest {

    private TestWorkflowEnvironment env;
    private WorkflowClient client;
    private ChaosConfig chaos;
    private Ledger ledger;
    private MockInventoryService inventory;

    @BeforeEach
    void setUp() {
        env = TestWorkflowEnvironment.newInstance();
        env.registerSearchAttribute("OrderStatus", IndexedValueType.INDEXED_VALUE_TYPE_KEYWORD);
        env.registerSearchAttribute("CustomerId", IndexedValueType.INDEXED_VALUE_TYPE_KEYWORD);

        MockStore store = MockStore.inMemory();
        chaos = new ChaosConfig();
        ledger = new Ledger(store);
        inventory = new MockInventoryService(chaos, ledger, store);

        Worker worker = env.newWorker(TaskQueues.ORDERS);
        worker.registerWorkflowImplementationTypes(OrderWorkflowImpl.class);
        worker.registerActivitiesImplementations(
                new PaymentActivitiesImpl(new MockPaymentGateway(chaos, ledger, store)),
                new InventoryActivitiesImpl(inventory),
                new ShippingActivitiesImpl(new MockShippingApi(chaos, ledger, store), ledger),
                new NotificationActivitiesImpl(new MockNotificationService(chaos, ledger, store)));
        env.start();
        client = env.getWorkflowClient();
    }

    @AfterEach
    void tearDown() {
        env.close();
    }

    @Test
    void happyPathChargesOnceAndShipsOnce() {
        OrderState result = run("o-happy");

        assertThat(result.status).isEqualTo(OrderStatus.COMPLETED);
        assertThat(result.trackingNumber).startsWith("1Z");
        Ledger.OrderSummary s = ledger.summaryFor("o-happy");
        assertThat(s.authorizations()).isEqualTo(1);
        assertThat(s.captures()).isEqualTo(1);
        assertThat(s.labelsCreated()).isEqualTo(1);
        assertThat(ledger.count("o-happy", "notification", "SENT")).isEqualTo(1);
    }

    @Test
    void transientPaymentErrorsAreRetriedWithoutDoubleCharging() {
        chaos.setPaymentFailNTimes(2);

        OrderState result = run("o-flaky");

        assertThat(result.status).isEqualTo(OrderStatus.COMPLETED);
        assertThat(ledger.summaryFor("o-flaky").authorizations()).isEqualTo(1);
        assertThat(ledger.summaryFor("o-flaky").captures()).isEqualTo(1);
    }

    @Test
    void declinedPaymentIsNotRetriedAndNothingIsLeftBehind() {
        chaos.setPaymentDecline(true);

        OrderState result = run("o-declined");

        assertThat(result.status).isEqualTo(OrderStatus.FAILED);
        assertThat(result.failureReason).contains("declined");
        Ledger.OrderSummary s = ledger.summaryFor("o-declined");
        assertThat(s.authorizations()).isZero();
        assertThat(s.captures()).isZero();
        assertThat(inventory.activeReservations()).isZero();
    }

    @Test
    void outOfStockVoidsTheAuthorization() {
        chaos.setInventoryOutOfStock(true);

        OrderState result = run("o-oos");

        assertThat(result.status).isEqualTo(OrderStatus.FAILED);
        Ledger.OrderSummary s = ledger.summaryFor("o-oos");
        assertThat(s.authorizations()).isEqualTo(1);
        assertThat(s.voids()).isEqualTo(1);
        assertThat(s.captures()).isZero();
        assertThat(inventory.activeReservations()).isZero();
    }

    @Test
    void captureFailingAllRetriesRollsBackEveryEarlierStep() {
        chaos.setCaptureFailNTimes(3);

        OrderState result = run("o-capture-fail");

        assertThat(result.status).isEqualTo(OrderStatus.FAILED);
        assertThat(result.failureReason).contains("capture");
        Ledger.OrderSummary s = ledger.summaryFor("o-capture-fail");
        assertThat(s.authorizations()).isEqualTo(1);
        assertThat(s.captures()).isZero();
        assertThat(s.voids()).isEqualTo(1);
        assertThat(s.labelsCreated()).isEqualTo(1);
        assertThat(s.labelsCancelled()).isEqualTo(1);
        assertThat(s.unitsReleased()).isEqualTo(s.unitsReserved());
        assertThat(inventory.activeReservations()).isZero();
    }

    @Test
    void shippingTimeoutAfterLabelCreatedDoesNotCreateSecondLabel() {
        chaos.setShippingTimeoutsRemaining(1);
        chaos.setShippingIdempotencySupported(false);

        OrderState result = run("o-ship-timeout");

        assertThat(result.status).isEqualTo(OrderStatus.COMPLETED);
        Ledger.OrderSummary s = ledger.summaryFor("o-ship-timeout");
        assertThat(s.labelsCreated()).isEqualTo(1);
        assertThat(s.captures()).isEqualTo(1);
        assertThat(ledger.count("o-ship-timeout", "shipping", "RECONCILED")).isEqualTo(1);
    }

    @Test
    void shippingOutageParksOrderForManualReviewThenCompensates() {
        chaos.setShippingDown(true);
        OrderWorkflow wf = newStub("o-ship-down");
        WorkflowClient.start(wf::processOrder, request("o-ship-down"));

        waitForStatus(wf, OrderStatus.MANUAL_REVIEW);
        wf.resolveManualReview(ReviewDecision.COMPENSATE);
        OrderState result = WorkflowStub.fromTyped(wf).getResult(OrderState.class);

        assertThat(result.status).isEqualTo(OrderStatus.FAILED);
        Ledger.OrderSummary s = ledger.summaryFor("o-ship-down");
        assertThat(s.voids()).isEqualTo(1);
        assertThat(s.captures()).isZero();
        assertThat(inventory.activeReservations()).isZero();
    }

    @Test
    void manualReviewRetryCompletesOrderOnceProviderRecovers() {
        chaos.setShippingDown(true);
        OrderWorkflow wf = newStub("o-ship-retry");
        WorkflowClient.start(wf::processOrder, request("o-ship-retry"));

        waitForStatus(wf, OrderStatus.MANUAL_REVIEW);
        chaos.setShippingDown(false);
        wf.resolveManualReview(ReviewDecision.RETRY);
        OrderState result = WorkflowStub.fromTyped(wf).getResult(OrderState.class);

        assertThat(result.status).isEqualTo(OrderStatus.COMPLETED);
        assertThat(ledger.summaryFor("o-ship-retry").labelsCreated()).isEqualTo(1);
    }

    @Test
    void cancelBeforeCaptureRollsBack() {
        WorkflowStub stub = client.newUntypedWorkflowStub("OrderWorkflow", options("o-cancel"));
        stub.signalWithStart("cancel", new Object[] {"changed my mind"}, new Object[] {request("o-cancel")});

        OrderState result = stub.getResult(OrderState.class);

        assertThat(result.status).isEqualTo(OrderStatus.CANCELLED);
        assertThat(ledger.summaryFor("o-cancel").captures()).isZero();
    }

    private OrderState run(String orderId) {
        return newStub(orderId).processOrder(request(orderId));
    }

    private OrderWorkflow newStub(String orderId) {
        return client.newWorkflowStub(OrderWorkflow.class, options(orderId));
    }

    private static WorkflowOptions options(String orderId) {
        return WorkflowOptions.newBuilder()
                .setTaskQueue(TaskQueues.ORDERS)
                .setWorkflowId(OrderWorkflow.workflowId(orderId))
                .build();
    }

    private static OrderRequest request(String orderId) {
        return new OrderRequest(orderId, "c-42", 4999, List.of(new LineItem("SKU-RED-SHOE", 2)), "1 Main St", 0);
    }

    private void waitForStatus(OrderWorkflow wf, OrderStatus expected) {
        long deadline = System.currentTimeMillis() + 30_000;
        while (wf.getState().status != expected) {
            assertThat(System.currentTimeMillis()).as("waiting for " + expected).isLessThan(deadline);
            env.sleep(Duration.ofSeconds(1));
        }
    }
}
