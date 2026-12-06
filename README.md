# ordermanagement

Order and checkout service for the ecommerce platform. It runs checkout as a saga over Kafka:
it holds stock with inventory, takes payment with payments, and confirms or undoes the order. It
never calls another service. A checkout request answers `202 Accepted` at once and the client
polls the order until it is final.

The overview of all services, the local stack and the AWS platform is in
[ecommerce-platform](../ecommerce-platform). (This repository's folder keeps its original name,
`ordermangement`; the service, image, chart and database are named `ordermanagement`/`orders`.)

| | |
| --- | --- |
| Language / framework | Java 21, Spring Boot 4.2 (virtual threads) |
| Storage | PostgreSQL 17, schema managed by Flyway |
| Messaging | Kafka: saga commands and replies, idempotent consumers, dead-letter topics, transactional outbox |
| Security | OAuth2 resource server, JWT bearer tokens |
| Ports | 9006 API, 9106 management locally; 8080 and 8081 in containers |

## Design

```
 carts.v1 ─────┐
 products.v1 ──┴─▶ messaging ──▶ CatalogService ──▶ known_carts, known_products
                                                          │ (priced from these copies)
 HTTPS + JWT ──▶ api ──▶ CheckoutService ──▶ orders (PENDING) + ReserveStock ──▶ outbox
                                                                                   │
 inventory.v1 ─┐                                                                   ▼
 payments.v1 ──┴─▶ messaging ──▶ OrderSaga ──▶ next command / outcome ──▶ outbox ──▶ Kafka
                                     ▲
                    CheckoutTimeouts ┘ (every 15 s: cancel orders past their deadline)
```

| Package | Responsibility |
| --- | --- |
| `api` | REST controller, request and response records, paging |
| `domain` | `Order` and its saga step, local copies of carts and products, `CheckoutService`, `OrderSaga`, `CheckoutTimeouts` |
| `persistence` | Spring Data repositories, row lock for saga updates, overdue-order query |
| `messaging` | Kafka listeners, envelope parsing and validation, idempotent inbox |
| `events` | Commands, `OrderConfirmed` / `OrderFailed`, topic names, outbox writer and relay |
| `security`, `error`, `config` | Same as the other services |

### Checkout saga

```
 PUT /orders/{id} ─▶ PENDING / RESERVING_STOCK ──ReserveStock──▶ inventory
                           │ StockReserved                 │ StockRejected ─▶ OUT_OF_STOCK
                           ▼
                     AUTHORIZING_PAYMENT ──AuthorizePayment──▶ payments
                           │ PaymentAuthorized             │ PaymentDeclined ─▶ ReleaseReservation, PAYMENT_DECLINED
                           ▼
                     COMMITTING_STOCK ──CommitReservation──▶ inventory
                           │ ReservationCommitted
                           ▼
                       CONFIRMED ──OrderConfirmed──▶ orders.v1 (cart empties that revision)

 No reply within 2 minutes while reserving or authorizing:
   FAILED (CHECKOUT_TIMEOUT), ReleaseReservation and, if payment was asked for, VoidPayment.
```

- **Nothing is called synchronously.** The order is priced from this service's copies of the
  cart (`carts.v1`) and products (`products.v1`). The customer names the cart revision they saw,
  so they pay for exactly that; if the copy has not caught up yet the request gets 409
  `CART_NOT_SYNCED` and the client retries.
- **Safe retries.** The client chooses the order ID. Repeating the same `PUT` returns the same
  order (200). One cart revision can be ordered once (`CART_ALREADY_ORDERED`).
- **Exactly-once effects.** Each state change and the command or event it causes are written in
  one transaction (outbox). Each consumed event ID is recorded in the same transaction as its
  effect (inbox), so redeliveries are skipped. Inventory and payments are also idempotent per
  order.
- **Ordering and concurrency.** Every message for an order uses the order ID as its key. Saga
  handlers and the timeout job lock the order row, so they never interleave. A reply that does not
  match the current step (a duplicate, or one that arrives after a timeout) is ignored: the
  compensating commands already sent undo whatever it reports.
- **Compensation.** Release and void are recorded by inventory and payments even if they arrive
  before the reserve or authorize, which are then refused. After payment is authorized there is
  no timeout: the stock hold cannot be lost, so the commit always finishes.
- **Consistency check.** An authorized amount different from the order total cancels the order
  (`PAYMENT_AMOUNT_MISMATCH`) and compensates.

Metrics: `orders.placed` and `orders.completed{status}` on `/actuator/prometheus`.

## API

All routes need `Authorization: Bearer <JWT>` with audience `ecommerce-api`. Swagger UI:
`http://localhost:9006/swagger-ui.html` (disabled in prod).

| Method and path | Who | Result |
| --- | --- | --- |
| `PUT /api/v1/orders/{orderId}` | any signed-in user, for their own cart | 202 new order (`PENDING`) with `Location`; 200 for a repeated request |
| `GET /api/v1/orders/{orderId}` | the buyer or `admin` | 200; 404 `ORDER_NOT_FOUND` (also for other customers' orders) |
| `GET /api/v1/orders?page=0&size=20` | any signed-in user | 200, the caller's orders, newest first |
| `GET /api/v1/orders?customerId={id}` | `admin` | 200, that customer's orders |

Checkout body: `{ "cartRevision": 3 }`, the `revision` from `GET /api/v1/carts/me`.

```json
{
  "id": "0b6a...",
  "customerId": "6f1d3a52-...",
  "status": "CONFIRMED",
  "failureReason": null,
  "items": [
    { "productId": "1cee...", "name": "Desk Lamp", "quantity": 2, "unitPrice": 24.99, "lineTotal": 49.98 }
  ],
  "total": 49.98,
  "currency": "USD",
  "cartRevision": 3,
  "createdAt": "2026-12-06T03:40:00Z",
  "updatedAt": "2026-12-06T03:40:01Z"
}
```

`status` is `PENDING`, then one of `CONFIRMED`, `OUT_OF_STOCK`, `PAYMENT_DECLINED` or `FAILED`.
`failureReason` gives the detail, such as `OUT_OF_STOCK`, `PRODUCT_UNAVAILABLE`,
`LIMIT_EXCEEDED` or `CHECKOUT_TIMEOUT`.

Errors are RFC 9457 problem JSON with a stable `code`:

| Code | Status | Meaning |
| --- | --- | --- |
| `VALIDATION_FAILED`, `MALFORMED_BODY`, `INVALID_PARAMETER` | 400 | Bad input |
| `UNAUTHENTICATED` / `ACCESS_DENIED` | 401 / 403 | No valid token / listing another customer's orders without `admin` |
| `ORDER_NOT_FOUND` | 404 | No such order for this caller |
| `CART_NOT_SYNCED` | 409 | The cart revision has not reached orders yet; retry in a moment |
| `CART_CHANGED` | 409 | The cart changed since that revision; show it again |
| `CART_EMPTY`, `PRODUCT_UNAVAILABLE` | 409 | Nothing to buy, or a product is no longer on sale |
| `CART_ALREADY_ORDERED`, `ORDER_ID_IN_USE`, `CONCURRENT_CHECKOUT` | 409 | Duplicate checkout |
| `RESOURCE_BUSY` | 503 | Database lock timeout; retry after `Retry-After` |
| `INTERNAL_ERROR` | 500 | Unexpected; quote `errorId` and `traceId` |

## Messages

Schemas: `contracts/events` in ecommerce-platform. All keyed by order ID unless noted.

**Published**

| Topic | Types |
| --- | --- |
| `inventory.commands.v1` | `ReserveStock {orderId, items[{productId, quantity}]}`, `CommitReservation {orderId}`, `ReleaseReservation {orderId}` |
| `payments.commands.v1` | `AuthorizePayment {orderId, customerId, amount}`, `VoidPayment {orderId}` |
| `orders.v1` | `OrderConfirmed {orderId, customerId, cartRevision, total, items}`, `OrderFailed {orderId, customerId, status, reason}` |

**Consumed**

| Topic | Types | Effect |
| --- | --- | --- |
| `carts.v1` (key user ID) | `CartChanged` | Updates the cart copy (newest revision wins) |
| `products.v1` (key product ID) | `ProductCreated`, `ProductUpdated` | Updates name, price, active (newest revision wins) |
| `inventory.v1` | `StockReserved`, `StockRejected`, `ReservationCommitted` | Advances the saga |
| `payments.v1` | `PaymentAuthorized`, `PaymentDeclined` | Advances the saga |

Failing messages are retried with backoff; invalid ones go to `<topic>.ordermanagement.dlt`.

## Configuration

| Variable | Default | Purpose |
| --- | --- | --- |
| `SPRING_PROFILES_ACTIVE` | none | `local`, `dev`, `staging` or `prod` |
| `PORT` / `MANAGEMENT_PORT` | 9006 / 9106 | API and actuator ports |
| `DATABASE_URL` | `jdbc:postgresql://localhost:5432/orders` | JDBC URL |
| `DATABASE_USERNAME` / `DATABASE_PASSWORD` | `orders` / empty | Database credentials (from Secrets Manager in AWS) |
| `DATABASE_POOL_SIZE` | 10 | Hikari pool size |
| `KAFKA_BOOTSTRAP_SERVERS` | `localhost:9092` | Kafka brokers |
| `KAFKA_LISTENER_CONCURRENCY` | 3 | Consumer threads per listener |
| `OAUTH2_ISSUER_URI` | `http://localhost:8180/realms/ecommerce` | Token issuer |
| `OAUTH2_AUDIENCE` | `ecommerce-api` | Required `aud` claim |
| `TRACING_SAMPLING_PROBABILITY` | 0.1 (1.0 local and dev) | Share of requests traced |
| `MANAGEMENT_OPENTELEMETRY_TRACING_EXPORT_OTLP_ENDPOINT` | unset | OTLP traces endpoint |

`app.*` settings are bound to the validated `AppProperties` record, so a bad value stops startup.
Checkout settings: `app.checkout.timeout` (2m), `app.checkout.sweep-interval` (15s),
`app.checkout.sweep-batch-size` (100). Profiles: `local` (Compose, creates topics), `test`
(Testcontainers), `dev` / `staging` / `prod` (EKS, MSK over IAM, JSON logs, Swagger off in prod).

## How to run

### Tests

```bash
mvn verify
```

43 tests: entity rules, `CheckoutService` and `OrderSaga` unit tests (every branch, including
timeouts and late replies), MVC slice tests for the API and security, listener routing,
ArchUnit layer rules, and `CheckoutSagaIntegrationTest`, which runs the confirmed, declined and
timeout paths against real Postgres and Kafka (Testcontainers) with the test playing inventory
and payments. Without Docker the integration tests are skipped. CI enforces 80% line coverage
(currently 91%); the report is in `target/site/jacoco/index.html`.

### Locally with the platform stack

```bash
cd ../ecommerce-platform
docker compose up -d                 # everything, including this service on :9006
python scripts/smoke-test.py         # end-to-end checkout through all services
```

Or run only this service from your IDE against the stack:

```bash
docker compose -f ../ecommerce-platform/compose.yaml up -d postgres kafka keycloak
SPRING_PROFILES_ACTIVE=local mvn spring-boot:run
```

Check out alice's cart and poll the order:

```bash
TOKEN=$(curl -s -d grant_type=password -d client_id=ecommerce-cli -d username=alice -d password=alice \
  http://localhost:8180/realms/ecommerce/protocol/openid-connect/token | jq -r .access_token)
REV=$(curl -s localhost:9004/api/v1/carts/me -H "Authorization: Bearer $TOKEN" | jq .revision)
ORDER=$(uuidgen)
curl -s -X PUT localhost:9006/api/v1/orders/$ORDER -H "Authorization: Bearer $TOKEN" \
  -H 'Content-Type: application/json' -d "{\"cartRevision\":$REV}"
curl -s localhost:9006/api/v1/orders/$ORDER -H "Authorization: Bearer $TOKEN" | jq .status
```

### Docker image

```bash
docker build -t ecommerce/ordermanagement:dev .
```

Multi-stage build on Eclipse Temurin 21; runs as a non-root user with Spring Boot's layered jar.

### Kubernetes

```bash
helm upgrade --install ordermanagement deploy/helm/ordermanagement -n ecommerce \
  -f deploy/helm/ordermanagement/values-dev.yaml \
  --set image.tag=<git-sha> \
  --set config.DATABASE_URL=<terraform output database_jdbc_url> \
  --set externalSecret.remoteKey=<terraform output database_secret_arn> \
  --set config.KAFKA_BOOTSTRAP_SERVERS=<platform output msk_bootstrap_brokers_iam> \
  --set config.OAUTH2_ISSUER_URI=<issuer>
```

Deploys with probes, resource limits, a read-only root file system, an HPA, a
PodDisruptionBudget, a NetworkPolicy, a ServiceMonitor, an ALB Ingress for `/api/v1/orders` and
an ExternalSecret for the database credentials. Several replicas are safe: the outbox relay uses
`SKIP LOCKED`, saga updates lock the order row, and Kafka partitions spread the replies.

### AWS infrastructure (Terraform)

| Stack | Creates |
| --- | --- |
| `envs/shared` | ECR repository (immutable tags, scan on push) |
| `envs/dev`, `staging`, `prod` | RDS Postgres 17 (encrypted, SSL only, managed password, Multi-AZ in prod); topics `orders.v1`, `inventory.commands.v1`, `payments.commands.v1`; dead-letter topics; IAM role (read `carts.v1`, `products.v1`, `inventory.v1`, `payments.v1`) bound with EKS Pod Identity |

```bash
cp infra/terraform/envs/backend.hcl.example infra/terraform/envs/backend.hcl   # fill in the bucket
cd infra/terraform/envs/dev
terraform init -backend-config=../backend.hcl
terraform plan -var state_bucket=<bucket>
```

## CI/CD

`.github/workflows/ci.yml` calls the shared pipeline in `ecommerce-platform`: build and test,
CodeQL, dependency and image scans, Helm lint, Terraform checks and plan on pull requests; on
`main` it pushes the image to ECR and deploys to dev, then to staging and prod after approval in
GitHub environments.
