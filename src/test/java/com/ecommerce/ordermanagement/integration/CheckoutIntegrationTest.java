package com.ecommerce.ordermanagement.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.ecommerce.ordermanagement.event.KafkaTopics;
import com.ecommerce.ordermanagement.event.outgoing.CheckoutCommands;
import com.ecommerce.ordermanagement.event.outgoing.OrderEvents;
import com.ecommerce.ordermanagement.model.Order;
import com.ecommerce.ordermanagement.model.OrderLine;
import com.ecommerce.ordermanagement.model.OrderStatus;
import com.ecommerce.ordermanagement.repository.CartCopyRepository;
import com.ecommerce.ordermanagement.repository.OrderRepository;
import com.ecommerce.ordermanagement.repository.ProductCopyRepository;
import com.ecommerce.ordermanagement.service.CheckoutTimeoutJob;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The checkout saga against real Postgres and Kafka. The test plays inventory and payments: it
 * reads the commands the service sends and publishes the replies those services would send.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class CheckoutIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(30);

    @Autowired
    private MockMvc mvc;
    @Autowired
    private KafkaTemplate<String, String> kafka;
    @Autowired
    private KafkaAdmin kafkaAdmin;
    @Autowired
    private CartCopyRepository cartCopyRepository;
    @Autowired
    private ProductCopyRepository productCopyRepository;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private CheckoutTimeoutJob timeouts;
    @Autowired
    private JsonMapper json;
    @MockitoBean
    private JwtDecoder jwtDecoder;

    private final ConcurrentLinkedQueue<ConsumerRecord<String, String>> received = new ConcurrentLinkedQueue<>();
    private Thread poller;
    private volatile boolean polling = true;

    @BeforeAll
    void startReading() {
        KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafkaAdmin.getConfigurationProperties().get("bootstrap.servers"),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"), new StringDeserializer(), new StringDeserializer());
        consumer.subscribe(List.of(KafkaTopics.INVENTORY_COMMANDS, KafkaTopics.PAYMENT_COMMANDS, KafkaTopics.ORDERS));
        poller = Thread.ofVirtual().start(() -> {
            while (polling) {
                consumer.poll(Duration.ofMillis(200)).forEach(received::add);
            }
            consumer.close();
        });
    }

    @AfterAll
    void stopReading() throws InterruptedException {
        polling = false;
        poller.join(5000);
    }

    @Test
    void paidOrderIsConfirmed() throws Exception {
        UUID user = UUID.randomUUID();
        UUID lamp = product("Lamp", "24.99");
        long revision = cart(user, lamp, 2);
        UUID order = UUID.randomUUID();

        mvc.perform(checkout(order, revision).with(customer(user)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.total").value(49.98));
        // Retrying the same request is harmless.
        mvc.perform(checkout(order, revision).with(customer(user))).andExpect(status().isOk());

        JsonNode reserve = awaitMessage(KafkaTopics.INVENTORY_COMMANDS, order, CheckoutCommands.RESERVE_STOCK);
        assertThat(reserve.get("data").get("items").get(0).get("productId").asString()).isEqualTo(lamp.toString());
        assertThat(reserve.get("data").get("items").get(0).get("quantity").asInt()).isEqualTo(2);

        reply(KafkaTopics.INVENTORY, order, "com.ecommerce.inventory.StockReserved", "{\"orderId\":\"%s\"}".formatted(order));
        JsonNode authorize = awaitMessage(KafkaTopics.PAYMENT_COMMANDS, order, CheckoutCommands.AUTHORIZE_PAYMENT);
        assertThat(authorize.get("data").get("amount").decimalValue()).isEqualByComparingTo("49.98");
        assertThat(authorize.get("data").get("customerId").asString()).isEqualTo(user.toString());

        reply(KafkaTopics.PAYMENTS, order, "com.ecommerce.payments.PaymentAuthorized",
                "{\"orderId\":\"%s\",\"paymentId\":\"sim_%s\",\"amount\":49.98}".formatted(order, order));
        awaitMessage(KafkaTopics.INVENTORY_COMMANDS, order, CheckoutCommands.COMMIT_RESERVATION);

        reply(KafkaTopics.INVENTORY, order, "com.ecommerce.inventory.ReservationCommitted", "{\"orderId\":\"%s\"}".formatted(order));
        JsonNode confirmed = awaitMessage(KafkaTopics.ORDERS, order, OrderEvents.CONFIRMED);
        assertThat(confirmed.get("data").get("cartRevision").asLong()).isEqualTo(revision);
        assertThat(confirmed.get("data").get("customerId").asString()).isEqualTo(user.toString());

        mvc.perform(get("/api/v1/orders/" + order).with(customer(user)))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));
        // The same cart revision cannot be bought again, and strangers cannot see the order.
        mvc.perform(checkout(UUID.randomUUID(), revision).with(customer(user)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CART_ALREADY_ORDERED"));
        mvc.perform(get("/api/v1/orders/" + order).with(customer(UUID.randomUUID()))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/orders").with(customer(user))).andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void declinedPaymentReleasesTheStock() throws Exception {
        UUID user = UUID.randomUUID();
        long revision = cart(user, product("Piano", "9000.00"), 1);
        UUID order = UUID.randomUUID();

        mvc.perform(checkout(order, revision).with(customer(user))).andExpect(status().isAccepted());
        awaitMessage(KafkaTopics.INVENTORY_COMMANDS, order, CheckoutCommands.RESERVE_STOCK);
        reply(KafkaTopics.INVENTORY, order, "com.ecommerce.inventory.StockReserved", "{\"orderId\":\"%s\"}".formatted(order));
        awaitMessage(KafkaTopics.PAYMENT_COMMANDS, order, CheckoutCommands.AUTHORIZE_PAYMENT);
        reply(KafkaTopics.PAYMENTS, order, "com.ecommerce.payments.PaymentDeclined",
                "{\"orderId\":\"%s\",\"reason\":\"LIMIT_EXCEEDED\"}".formatted(order));

        awaitMessage(KafkaTopics.INVENTORY_COMMANDS, order, CheckoutCommands.RELEASE_RESERVATION);
        JsonNode failed = awaitMessage(KafkaTopics.ORDERS, order, OrderEvents.FAILED);
        assertThat(failed.get("data").get("status").asString()).isEqualTo("PAYMENT_DECLINED");
        mvc.perform(get("/api/v1/orders/" + order).with(customer(user)))
                .andExpect(jsonPath("$.status").value("PAYMENT_DECLINED"))
                .andExpect(jsonPath("$.failureReason").value("LIMIT_EXCEEDED"));
    }

    @Test
    void checkoutWaitsForTheCartCopyToCatchUp() throws Exception {
        UUID user = UUID.randomUUID();
        mvc.perform(checkout(UUID.randomUUID(), 0).with(customer(user)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CART_NOT_SYNCED"));
    }

    @Test
    void overdueOrdersAreCancelledAndCompensated() {
        UUID id = UUID.randomUUID();
        Instant past = Instant.now().minus(Duration.ofMinutes(10));
        orderRepository.saveAndFlush(new Order(id, UUID.randomUUID(), 1,
                Map.of(UUID.randomUUID(), new OrderLine("Lamp", 1, BigDecimal.TEN)), past, past.plusSeconds(120)));

        assertThat(timeouts.cancelOverdueCheckouts()).isGreaterThanOrEqualTo(1);

        assertThat(orderRepository.findById(id)).get().satisfies(order -> {
            assertThat(order.getStatus()).isEqualTo(OrderStatus.FAILED);
            assertThat(order.getFailureReason()).isEqualTo("CHECKOUT_TIMEOUT");
        });
        awaitMessage(KafkaTopics.INVENTORY_COMMANDS, id, CheckoutCommands.RELEASE_RESERVATION);
    }

    private UUID product(String name, String price) {
        UUID id = UUID.randomUUID();
        reply(KafkaTopics.PRODUCTS, id, "com.ecommerce.products.ProductCreated",
                "{\"productId\":\"%s\",\"name\":\"%s\",\"price\":%s,\"active\":true,\"revision\":0}".formatted(id, name, price));
        await().atMost(WAIT).until(() -> productCopyRepository.existsById(id));
        return id;
    }

    private long cart(UUID user, UUID product, int quantity) {
        long revision = 3;
        reply(KafkaTopics.CARTS, user, "com.ecommerce.carts.CartChanged",
                "{\"userId\":\"%s\",\"revision\":%d,\"items\":[{\"productId\":\"%s\",\"quantity\":%d}]}"
                        .formatted(user, revision, product, quantity));
        await().atMost(WAIT).until(() -> cartCopyRepository.findById(user).map(cart -> cart.getRevision() == revision).orElse(false));
        return revision;
    }

    private JsonNode awaitMessage(String topic, UUID key, String type) {
        return await().atMost(WAIT).until(() -> received.stream()
                .filter(record -> record.topic().equals(topic) && key.toString().equals(record.key()))
                .map(record -> json.readTree(record.value()))
                .filter(envelope -> type.equals(envelope.get("type").asString()))
                .findFirst().orElse(null), Objects::nonNull);
    }

    private void reply(String topic, UUID key, String type, String data) {
        kafka.send(topic, key.toString(), """
                {"id":"%s","type":"%s","source":"/test","subject":"%s","time":"2026-12-05T12:00:00Z",
                 "dataVersion":1,"data":%s}""".formatted(UUID.randomUUID(), type, key, data)).join();
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder checkout(UUID order, long revision) {
        return put("/api/v1/orders/" + order).contentType(MediaType.APPLICATION_JSON)
                .content("{\"cartRevision\":" + revision + "}");
    }

    private static RequestPostProcessor customer(UUID id) {
        return jwt().jwt(token -> token.subject(id.toString())).authorities(new SimpleGrantedAuthority("ROLE_CUSTOMER"));
    }
}
