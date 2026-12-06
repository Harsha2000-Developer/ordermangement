package com.ecommerce.ordermanagement.domain;

import com.ecommerce.ordermanagement.config.AppProperties;
import com.ecommerce.ordermanagement.persistence.OrderRepository;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cancels checkouts that wait too long for stock or payment, for example while a service is down.
 * Safe with several pods: each order is cancelled under its row lock, and a pod that comes second
 * finds it already final.
 */
@Component
public class CheckoutTimeouts {

    private static final Logger log = LoggerFactory.getLogger(CheckoutTimeouts.class);

    private final OrderRepository orders;
    private final OrderSaga saga;
    private final Clock clock;
    private final int batchSize;

    /**
     * Creates the job.
     *
     * @param orders orders
     * @param saga cancels each order in its own transaction
     * @param clock clock
     * @param properties supplies the batch size
     */
    public CheckoutTimeouts(OrderRepository orders, OrderSaga saga, Clock clock, AppProperties properties) {
        this.orders = orders;
        this.saga = saga;
        this.clock = clock;
        this.batchSize = properties.checkout().sweepBatchSize();
    }

    /**
     * Cancels overdue orders.
     *
     * @return how many were cancelled
     */
    @Scheduled(fixedDelayString = "${app.checkout.sweep-interval}", initialDelayString = "${app.checkout.sweep-interval}")
    public int cancelOverdue() {
        int cancelled = 0;
        for (var orderId : orders.findOverdue(OrderStatus.PENDING, clock.instant(), Limit.of(batchSize))) {
            try {
                if (saga.expire(orderId)) {
                    cancelled++;
                }
            } catch (RuntimeException exception) {
                log.warn("Could not cancel overdue order {}; next sweep retries", orderId, exception);
            }
        }
        return cancelled;
    }
}
