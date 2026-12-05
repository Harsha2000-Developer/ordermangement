#!/usr/bin/env python3
"""Exercise checkout against the six running development services."""
from concurrent.futures import ThreadPoolExecutor
from decimal import Decimal
from json import dumps, loads
from urllib.error import HTTPError
from urllib.request import ProxyHandler, Request, build_opener
from uuid import uuid4

USERS, PRODUCTS, INVENTORY, CARTS, PAYMENTS, ORDERS = range(9001, 9007)
HTTP = build_opener(ProxyHandler({}))


def request(port, path, method="GET", body=None, expected=200):
    data = body if isinstance(body, bytes) else None if body is None else dumps(body).encode()
    call = Request(f"http://127.0.0.1:{port}{path}", data=data, method=method,
                   headers={"Content-Type": "application/json"})
    try:
        with HTTP.open(call, timeout=20) as response:
            status, payload = response.status, response.read()
    except HTTPError as response:
        with response:
            status, payload = response.code, response.read()
            assert response.headers.get_content_type() == "application/problem+json", response.headers
    acceptable = (expected,) if isinstance(expected, int) else expected
    assert status in acceptable, f"{method} {port}{path}: expected {expected}, got {status}: {payload!r}"
    return loads(payload, parse_float=Decimal) if payload else None


def new_user():
    return request(USERS, "/users", "POST",
                   {"name": "Checkout smoke test", "email": f"{uuid4()}@example.test"}, 201)["id"]


def product(name, price, available):
    product_id = request(PRODUCTS, "/products", "POST",
                         {"name": name, "price": price, "active": True}, 201)["id"]
    request(INVENTORY, f"/inventory/{product_id}", "PUT", {"available": available})
    return product_id


def stock(product_id):
    return request(INVENTORY, f"/inventory/{product_id}")["available"]


def add(user, product_id, quantity):
    request(CARTS, f"/carts/{user}/items/{product_id}", "PUT", {"quantity": quantity})


def cart(user):
    return request(CARTS, f"/carts/{user}")


def checkout(user, order_id, mode="APPROVE", expected=200):
    return request(ORDERS, f"/orders/{order_id}", "PUT",
                   {"userId": user, "paymentMode": mode}, expected)


def validation_smoke():
    def invalid(port, path, body, field, method="PUT"):
        error = request(port, path, method, body, expected=400)
        assert error["status"] == 400 and error["detail"] == "Request validation failed"
        assert field in {item["field"] for item in error["violations"]}, error
        assert error["instance"] == path

    invalid(USERS, "/users", {"name": " ", "email": "invalid"}, "email", "POST")
    email = f"{uuid4()}@example.test"
    user = request(USERS, "/users", "POST", {"name": " Ada ", "email": f" {email.upper()} "}, 201)
    assert (user["name"], user["email"]) == ("Ada", email)
    duplicate = request(USERS, "/users", "POST", {"name": "Other", "email": email}, 409)
    assert duplicate["detail"] == "Email already registered" and email not in dumps(duplicate)
    other = new_user()
    request(USERS, f"/users/{other}", "PUT", {"name": "Other", "email": email}, 409)
    assert request(USERS, f"/users/{other}")["email"] != email
    bad_id = request(USERS, "/users/invalid-uuid", expected=400)
    assert bad_id["parameter"] == "id"

    invalid(PRODUCTS, "/products", {"name": "Notebook", "price": 2.001, "active": True}, "price", "POST")
    malformed = request(PRODUCTS, "/products", "POST", b'{"name":', 400)
    assert "invalid JSON values" in malformed["detail"]
    request(PRODUCTS, "/products", "POST", b'{"name":"N","price":5,"active":true} {}', 400)
    item = product("Validation sample", 5, 4)
    invalid(INVENTORY, f"/inventory/{item}", {"available": -1}, "available")
    assert stock(item) == 4
    reserve = f"/reservations/{uuid4()}"
    invalid(INVENTORY, reserve, {"items": [None]}, "items[0]")
    line = {"productId": item, "quantity": 1}
    repeated = request(INVENTORY, reserve, "PUT", {"items": [line, line]}, 400)
    assert repeated["detail"] == "Product IDs must be unique" and stock(item) == 4

    cart_item = f"/carts/{user['id']}/items/{item}"
    invalid(CARTS, cart_item, {"quantity": 0}, "quantity")
    request(CARTS, cart_item, "PUT", {"quantity": 1.9}, 400)
    request(CARTS, cart_item, "PUT", {"quantity": "1"}, 400)
    assert cart(user["id"])["items"] == []
    request(CARTS, f"/carts/{uuid4()}", expected=404)

    payment = f"/payments/{uuid4()}"
    invalid(PAYMENTS, payment, {"amount": -1, "mode": "APPROVE"}, "amount")
    request(PAYMENTS, payment, "PUT", {"amount": 5, "mode": 0}, 400)
    request(PAYMENTS, payment, expected=404)
    terms = {"amount": 5, "mode": "APPROVE"}
    assert request(PAYMENTS, payment, "PUT", terms) == request(PAYMENTS, payment, "PUT", terms)
    request(PAYMENTS, payment, "PUT", {"amount": 6, "mode": "APPROVE"}, 409)

    order = f"/orders/{uuid4()}"
    invalid(ORDERS, order, {"userId": user["id"]}, "paymentMode")
    request(ORDERS, order, "PUT", {"userId": user["id"], "paymentMode": "UNKNOWN"}, 400)
    request(ORDERS, order, expected=404)
    print("All six APIs returned structured errors and rejected invalid input without changing business data.")


def smoke():
    user = new_user()
    assert request(USERS, f"/users/{user}")["id"] == user
    first = product("Notebook", 12.50, 6)
    second = product("Pencil", 2.25, 3)
    add(user, first, 2)
    add(user, second, 4)
    unavailable = str(uuid4())
    assert checkout(user, unavailable)["status"] == "OUT_OF_STOCK"
    assert (stock(first), stock(second)) == (6, 3)
    request(PAYMENTS, f"/payments/{unavailable}", expected=404)
    print("Insufficient stock leaves every item unchanged and skips payment.")

    old_revision = cart(user)["revision"]
    add(user, second, 1)
    request(CARTS, f"/carts/{user}/snapshots/{old_revision}", "DELETE", expected=204)
    assert len(cart(user)["items"]) == 2

    decline_id = str(uuid4())
    declined = checkout(user, decline_id, "DECLINE")
    assert declined["status"] == "PAYMENT_DECLINED"
    assert (stock(first), stock(second)) == (6, 3)
    assert request(PAYMENTS, f"/payments/{decline_id}")["outcome"] == "DECLINED"
    assert len(cart(user)["items"]) == 2
    print("A declined payment restores stock and keeps the cart.")

    order_id = str(uuid4())
    with ThreadPoolExecutor(max_workers=2) as executor:
        responses = list(executor.map(lambda _: checkout(user, order_id), range(2)))
    approved = responses[0]
    assert approved == responses[1] == checkout(user, order_id)
    assert approved["status"] == "CONFIRMED"
    assert approved["total"] == Decimal("27.25") and approved["currency"] == "USD"
    assert len(approved["items"]) == 2
    assert request(ORDERS, f"/orders/{order_id}") == approved
    payment = request(PAYMENTS, f"/payments/{order_id}")
    assert payment["outcome"] == "APPROVED" and payment["amount"] == approved["total"]
    assert (stock(first), stock(second)) == (4, 2)
    assert cart(user)["items"] == []
    request(INVENTORY, f"/reservations/{order_id}/release", "PUT", expected=409)
    checkout(user, order_id, "DECLINE", expected=409)
    print(f"Order {order_id} confirmed for USD 27.25. Concurrent retries charge and reserve once.")

    last = product("Last item", 5, 1)
    other = new_user()
    add(user, last, 1)
    add(other, last, 1)
    with ThreadPoolExecutor(max_workers=2) as executor:
        competing = list(executor.map(lambda buyer: checkout(buyer, str(uuid4())), [user, other]))
    assert {order["status"] for order in competing} == {"CONFIRMED", "OUT_OF_STOCK"}
    assert stock(last) == 0
    print("Two customers competing for the last unit cannot oversell.")

    available = product("Single cart item", 5, 2)
    customer = new_user()
    add(customer, available, 1)

    def submit_order(_):
        order_id = str(uuid4())
        response = checkout(customer, order_id, expected=(200, 400, 409))
        if response["status"] == "CONFIRMED":
            return "CONFIRMED"
        # The losing request sees either the claimed revision or the cleared cart.
        assert response["status"] in {400, 409}
        request(ORDERS, f"/orders/{order_id}", expected=404)
        return "REJECTED"

    with ThreadPoolExecutor(max_workers=2) as executor:
        duplicate_cart = list(executor.map(submit_order, range(2)))
    assert sorted(duplicate_cart) == ["CONFIRMED", "REJECTED"]
    assert stock(available) == 1
    print("One cart revision can produce only one confirmed order.")


if __name__ == "__main__":
    validation_smoke()
    smoke()
