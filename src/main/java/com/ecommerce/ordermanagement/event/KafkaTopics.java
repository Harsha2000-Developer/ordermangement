package com.ecommerce.ordermanagement.event;

/** Kafka topic names used by this service. */
public final class KafkaTopics {

    /** Order outcomes, keyed by order ID. Published. */
    public static final String ORDERS = "orders.v1";
    /** Commands to inventory, keyed by order ID. Published. */
    public static final String INVENTORY_COMMANDS = "inventory.commands.v1";
    /** Commands to payments, keyed by order ID. Published. */
    public static final String PAYMENT_COMMANDS = "payments.commands.v1";
    /** Cart snapshots. Consumed: checkout buys a cart revision from this copy. */
    public static final String CARTS = "carts.v1";
    /** Product snapshots. Consumed for names, prices and availability. */
    public static final String PRODUCTS = "products.v1";
    /** Inventory replies. Consumed by the saga. */
    public static final String INVENTORY = "inventory.v1";
    /** Payment replies. Consumed by the saga. */
    public static final String PAYMENTS = "payments.v1";

    private KafkaTopics() {}

    /**
     * Name of the dead-letter topic for a consumed topic.
     *
     * @param topic consumed topic
     * @param service this service's name
     * @return for example {@code payments.v1.ordermanagement.dlt}
     */
    public static String deadLetter(String topic, String service) {
        return topic + "." + service + ".dlt";
    }
}
