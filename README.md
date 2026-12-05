# E-commerce microservices

The six services use Spring Boot and Java 17 or newer. Each service owns its H2 database. Spring Data JPA repositories store the data, and Hibernate creates or updates tables from the entity mappings. They communicate over HTTP, and the order service coordinates checkout.

## Run the stack

Place the six checkouts next to one another using their repository names and run these commands from their shared parent directory on Linux:

```sh
ordermangement/dev/stack.sh build
ordermangement/dev/stack.sh start
ordermangement/dev/stack.sh status
```

The build installs a checksum-verified JDK and Maven under `.ecommerce/`, runs each repository's tests, and packages six executable JARs. Startup logs and development databases are in `.ecommerce/`. Use `ordermangement/dev/stack.sh stop` to stop the services managed by the script. Set `ECOMMERCE_DATA_DIR` before starting a stopped stack to use a separate data directory.

```sh
python3 ordermangement/dev/smoke.py
```

The smoke test creates sample records against the running stack. It verifies request validation and error responses across all six APIs, along with successful checkout, insufficient stock, declined payments, concurrent retries, and competition for the last unit.

## API

All prices and payment amounts are in USD. IDs are UUIDs. The development stack listens on loopback.

| Repository | Port | Endpoints |
| --- | --- | --- |
| `usermanagement` | 9001 | `POST /users`, `GET /users`, `GET /users/{id}`, `PUT /users/{id}` |
| `productmanagement` | 9002 | `POST /products`, `GET /products`, `GET /products/{id}`, `PUT /products/{id}` |
| `inventorymanagement` | 9003 | `GET /inventory/{productId}`, `PUT /inventory/{productId}` |
| `cartService` | 9004 | `GET /carts/{userId}`, `DELETE /carts/{userId}`, `PUT /carts/{userId}/items/{productId}`, `DELETE /carts/{userId}/items/{productId}` |
| `paymentService` | 9005 | `GET /payments/{orderId}` |
| `ordermangement` | 9006 | `PUT /orders/{orderId}`, `GET /orders/{orderId}`, `GET /orders?userId={userId}` |

1. Create a user with `{"name":"Ada","email":"ada@example.test"}`.
2. Create a product with `{"name":"Notebook","price":12.50,"active":true}`. Set its sellable stock with `{"available":10}`. Inventory validates the product with the catalog.
3. Set the cart item quantity with `{"quantity":2}`. The cart service validates the user and product.
4. Generate an order UUID and submit `{"userId":"<user UUID>","paymentMode":"APPROVE"}` to the order service. Use `DECLINE` to exercise the simulated payment decline.

Checkout snapshots cart quantities and catalog prices before reserving all items together. A confirmed order consumes the reservation and clears the cart if it still matches the snapshot revision. A decline restores stock, and a stock shortage skips payment. After a transient gateway error, repeat the same order ID and body to resume a pending checkout. Use a new ID for a new checkout after a terminal stock shortage or decline. Inventory reservation, payment write, and conditional cart deletion are service-to-service operations.

## API errors

Error responses use `application/problem+json`. Request validation failures return HTTP 400 with a `violations` list. Each violation contains a field and a message. Invalid UUIDs, malformed JSON, and invalid JSON types also return HTTP 400. Missing resources return HTTP 404, while duplicate email addresses and conflicting retries return HTTP 409.

A failed dependency call returns HTTP 502. A database lock failure returns HTTP 503 with `Retry-After`. After either response during checkout, retry with the same order ID and body. Checkout outcomes such as `OUT_OF_STOCK` and `PAYMENT_DECLINED` are saved order states returned in the response body.

For separate processes, build with `bash mvnw verify` in each checkout using a full JDK. Start each packaged JAR from its checkout directory. Override `PORT`, `SERVER_ADDRESS`, and `DATABASE_URL` as needed. Use a distinct database per service. Configure peer URLs with `USERS_SERVICE_URL`, `PRODUCTS_SERVICE_URL`, `CART_SERVICE_URL`, `INVENTORY_SERVICE_URL`, and `PAYMENTS_SERVICE_URL`. Defaults point to the loopback ports above.

Payments are simulated. The development API uses trusted local callers and has no authentication. Use the loopback defaults for development.
