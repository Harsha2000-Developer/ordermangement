package com.ecommerce.ordermanagement;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Entry point of the order service.
 *
 * <p>The service owns orders and orchestrates checkout as a saga over Kafka: it sends commands on
 * {@code inventory.commands.v1} and {@code payments.commands.v1}, applies the replies from
 * {@code inventory.v1} and {@code payments.v1}, and publishes outcomes on {@code orders.v1}. It
 * prices orders from local copies of carts ({@code carts.v1}) and products ({@code products.v1}),
 * so it never calls another service.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class OrdermanagementApplication {

    /**
     * Starts the application.
     *
     * @param args command line arguments passed to Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(OrdermanagementApplication.class, args);
    }
}
