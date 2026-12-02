# Temporal Retail Order Demo (Java, Spring Boot)

An order saga on Temporal:

**submit -> authorize payment -> reserve inventory -> create shipment -> capture payment -> send confirmation**

Payment, inventory, shipping, and notifications are in-memory mocks with runtime failure injection (`/chaos`), plus a `/ledger` that records every side effect the "external systems" actually performed. The ledger is how you prove there were no duplicate charges, no duplicate labels, and no stranded reservations.

## Run it

Prerequisites: JDK 17+, Maven, and the Temporal CLI (`brew install temporal`).

```bash
# Terminal 1: Temporal dev server with the search attributes the workflow uses
temporal server start-dev --ui-port 8233 \
  --search-attribute OrderStatus=Keyword \
  --search-attribute CustomerId=Keyword

# Terminal 2: the app (REST API on :8080 plus a Temporal worker on task queue "orders")
mvn spring-boot:run

# Tests (in-memory Temporal test server, no dev server needed)
mvn test
```

Temporal Web UI: http://localhost:8233

## Layout

```
api/OrderController          REST: submit, status (query), cancel (signal), review (signal), chaos, ledger
workflow/OrderWorkflow(Impl) the saga
workflow/OrderActivityOptions per-system timeouts and retry policies
activities/*                 thin activity wrappers over the mocks
mocks/*                      payment gateway, inventory, shipping API, notifications, ChaosConfig, Ledger
```

## Demo script

Reset between scenarios with `curl -X DELETE localhost:8080/chaos`.

**1. Happy path**
```bash
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' \
  -d '{"orderId":"A100","stepDelaySeconds":2}'
curl -s localhost:8080/orders/A100 | jq          # live status + timeline (workflow query)
curl -s localhost:8080/ledger/A100 | jq          # 1 auth, 1 label, 1 capture
```
Submit `A100` again and you get **409**: workflow ID = order ID, so duplicate submissions are rejected.

**2. Transient payment outage (retries)**
```bash
curl -s -X POST localhost:8080/chaos -H 'content-type: application/json' -d '{"paymentFailNTimes":2}'
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' -d '{"orderId":"A200"}'
```
The UI shows attempts 1 and 2 failing, then attempt 3 succeeding. The ledger shows exactly one authorization.

**3. Business failure: card declined (non-retryable)**
```bash
curl -s -X POST localhost:8080/chaos -H 'content-type: application/json' -d '{"paymentDecline":true}'
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' -d '{"orderId":"A300"}'
```
One attempt, no retries (`PaymentDeclinedException` is in `doNotRetry`). The order ends in `FAILED`, and a failure notice is sent.

**4. Out of stock (compensation)**
```bash
curl -s -X POST localhost:8080/chaos -H 'content-type: application/json' -d '{"inventoryOutOfStock":true}'
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' -d '{"orderId":"A400"}'
curl -s localhost:8080/ledger/A400 | jq          # AUTHORIZED then VOIDED, nothing captured
```

**4b. Capture keeps failing (full rollback)**
```bash
curl -s -X POST localhost:8080/chaos -H 'content-type: application/json' -d '{"captureFailNTimes":3}'
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' -d '{"orderId":"A450"}'
curl -s localhost:8080/ledger/A450 | jq          # LABEL_CANCELLED, RELEASED, VOIDED; nothing captured
```
Capture is the last step, so payment is authorized, stock is reserved, and a label exists by the time it runs. After 3 failed attempts, the saga undoes all three in reverse order.

**5. Shipping timed out after it may already have created a label (the follow-up question)**
```bash
curl -s -X POST localhost:8080/chaos -H 'content-type: application/json' \
  -d '{"shippingTimeoutsRemaining":1,"shippingIdempotencySupported":false}'
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' -d '{"orderId":"A500"}'
curl -s localhost:8080/ledger/A500 | jq
```
Attempt 1 creates label `1Z...` and then hangs past the 5s StartToClose timeout. Attempt 2 reconciles with the provider by order reference, finds the label, and reuses it. The ledger shows `LABEL_CREATED` once and `RECONCILED` once. Set `shippingIdempotencySupported:true` to show the other layer: the provider dedupes on the `A500-ship` idempotency key.

**6. Shipping down: park for a human (manual review)**
```bash
curl -s -X POST localhost:8080/chaos -H 'content-type: application/json' -d '{"shippingDown":true}'
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' -d '{"orderId":"A600"}'
temporal workflow list --query 'OrderStatus="MANUAL_REVIEW"'     # the on-call queue
curl -s -X POST localhost:8080/chaos -H 'content-type: application/json' -d '{"shippingDown":false}'
curl -s -X POST 'localhost:8080/orders/A600/review?decision=RETRY'     # or decision=COMPENSATE
```

**7. Worker crash mid-order (durable execution)**
```bash
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' \
  -d '{"orderId":"A700","stepDelaySeconds":10}'
# Ctrl-C the app while it is on RESERVE_INVENTORY, wait, then: mvn spring-boot:run
```
The workflow resumes where it left off, and the ledger shows no repeated authorization. The mock systems persist their state under `target/mock-state/` so they survive the restart, the way real external systems would. Run `rm -rf target/mock-state` to start fresh.

**8. Customer cancels before capture**
```bash
curl -s -X POST localhost:8080/orders -H 'content-type: application/json' \
  -d '{"orderId":"A800","stepDelaySeconds":5}'
curl -s -X POST 'localhost:8080/orders/A800/cancel?reason=changed+mind'
```
Compensations run in reverse order. After capture, the cancel is ignored and recorded on the timeline, because the order can only be refunded at that point.

## Design notes / talking points

**Ordering.** Authorize first and capture last: the customer is never charged for something we cannot reserve and ship. Capture is the point of no return. Before capture, a failure triggers the saga rollback; after capture, fixing a problem means a refund or a manual process.

**Retries and timeouts** (`OrderActivityOptions`)
- StartToClose bounds a single attempt and catches hung calls. ScheduleToClose bounds the whole retry budget.
- Retries use exponential backoff with a cap on attempts for the critical-path steps.
- Business errors (declined card, out of stock) are non-retryable. Infrastructure errors (503s, timeouts) are retried.
- Notifications retry for an hour and never fail the order.
- Compensations retry for up to a day. A rollback must eventually succeed.

**Ambiguous side effects.** Three layers:
1. Deterministic idempotency keys (`{orderId}-auth`, `-reserve`, `-ship`, `-capture`) are generated in the workflow, so every retry sends the same key.
2. Reconcile before retry: on attempt > 1, ask the provider what already exists for this order reference.
3. Compensations are registered before the forward call and keyed by order ID, not by the call's return value. A label created by a call that timed out still gets cancelled on rollback.

If the outcome is still unknown, don't guess. Park the order in `MANUAL_REVIEW` and wait durably for a signal from support.

**Visibility for support and on-call**
- Every attempt, failure, and timeout is in the workflow's event history in the UI.
- `GET /orders/{id}` uses a workflow query to return the current step and a business-level timeline. This answers "what happened to order X?" with no log spelunking.
- Search attributes `OrderStatus` and `CustomerId` give you queues such as `OrderStatus="MANUAL_REVIEW"` and per-customer lookups.
- In production, add SDK metrics (Micrometer/Prometheus) for activity failure rate, schedule-to-start latency, and workflow counts by status.

**Where Postgres fits.** Temporal owns process state; Postgres owns business data. Checkout writes the order row and then starts the workflow with `workflowId = order-{orderId}`. That start is idempotent: a retry of the start gets "already started". Status changes are written back through an activity, or projected from workflow state.

**Phased rollout**
1. Shadow: start workflows alongside the legacy flow, with side-effecting activities in no-op or read-only mode. Compare outcomes.
2. Canary: a feature flag in checkout routes a percentage of orders (or one region or category) to Temporal.
3. Ramp to 100%, keeping the legacy path as a fallback for new orders.
4. Retire the old orchestration.

To change workflow code while orders are in flight, use Worker Versioning or `Workflow.getVersion` so running orders replay deterministically.

**Scaling.** Use a single `orders` task queue to start. Split into per-domain task queues and workers (payments, fulfillment) when teams want independent deploys or rate limits, for example to respect a shipping provider's API quota.
