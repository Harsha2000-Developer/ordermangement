-- Orders and the state of their checkout saga. The client chooses the ID, so retries are safe.
create table orders (
    id              uuid                     primary key,
    customer_id     uuid                     not null,
    cart_revision   bigint                   not null,
    total           numeric(14, 2)           not null check (total > 0),
    status          varchar(20)              not null
        check (status in ('PENDING', 'CONFIRMED', 'OUT_OF_STOCK', 'PAYMENT_DECLINED', 'FAILED')),
    step            varchar(30)              not null
        check (step in ('RESERVING_STOCK', 'AUTHORIZING_PAYMENT', 'COMMITTING_STOCK', 'DONE')),
    failure_reason  varchar(60),
    payment_id      varchar(100),
    created_at      timestamp with time zone not null,
    updated_at      timestamp with time zone not null,
    deadline        timestamp with time zone,
    version         bigint                   not null,
    -- One order per cart revision: the same cart cannot be bought twice.
    constraint uq_orders_customer_cart unique (customer_id, cart_revision)
);

create index ix_orders_customer_created on orders (customer_id, created_at desc);
create index ix_orders_pending_deadline on orders (deadline) where status = 'PENDING';

create table order_lines (
    order_id      uuid           not null references orders (id),
    product_id    uuid           not null,
    product_name  varchar(160)   not null,
    quantity      integer        not null check (quantity between 1 and 1000),
    unit_price    numeric(12, 2) not null check (unit_price > 0),
    primary key (order_id, product_id)
);

-- Local copies fed by carts.v1 and products.v1.
create table known_carts (
    user_id   uuid   primary key,
    revision  bigint not null
);

create table known_cart_items (
    user_id     uuid    not null references known_carts (user_id),
    product_id  uuid    not null,
    quantity    integer not null check (quantity between 1 and 1000),
    primary key (user_id, product_id)
);

create table known_products (
    product_id  uuid           primary key,
    name        varchar(160)   not null,
    price       numeric(12, 2) not null,
    active      boolean        not null,
    revision    bigint         not null
);

-- Idempotent consumer: IDs of events already handled.
create table processed_events (
    event_id      uuid                     primary key,
    event_type    varchar(200)             not null,
    processed_at  timestamp with time zone not null
);

create index ix_processed_events_processed_at on processed_events (processed_at);

-- Transactional outbox: events saved with the change that caused them, then relayed to Kafka.
create table outbox_messages (
    id            uuid                     primary key,
    topic         varchar(200)             not null,
    message_key   varchar(200)             not null,
    event_type    varchar(200)             not null,
    payload       jsonb                    not null,
    created_at    timestamp with time zone not null,
    published_at  timestamp with time zone,
    attempts      integer                  not null default 0
);

create index ix_outbox_pending on outbox_messages (created_at, id) where published_at is null;
create index ix_outbox_published on outbox_messages (published_at) where published_at is not null;
