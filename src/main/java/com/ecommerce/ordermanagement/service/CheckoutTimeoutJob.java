package com.ecommerce.ordermanagement.service;

import com.ecommerce.ordermanagement.config.AppProperties;
import com.ecommerce.ordermanagement.model.OrderStatus;
import com.ecommerce.ordermanagement.repository.OrderRepository;
import java.time.Clock;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Cancels checkouts that wait too long for stock or payment, for example while a service is down.
 * Safe with several pods: each order is cancelled under its row lock, and a pod that comes second
 * finds it already final.
 */
@Component
@Slf4j
public class CheckoutTimeoutJob {

    private final OrderRepository orderRepository;
    private final CheckoutProcess checkoutProcess;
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
    public CheckoutTimeoutJob(OrderRepository orderRepository, CheckoutProcess checkoutProcess, Clock clock, AppProperties properties) {
        this.orderRepository = orderRepository;
        this.checkoutProcess = checkoutProcess;
        this.clock = clock;
        this.batchSize = properties.checkout().sweepBatchSize();
    }

    /**
     * Cancels overdue orders.
     *
     * @return how many were cancelled
     */
    @Scheduled(fixedDelayString = "${app.checkout.sweep-interval}", initialDelayString = "${app.checkout.sweep-interval}")
    public int cancelOverdueCheckouts() {
        int cancelled = 0;
        for (var orderId : orderRepository.findOverdue(OrderStatus.PENDING, clock.instant(), Limit.of(batchSize))) {
            try {
                if (checkoutProcess.cancelIfOverdue(orderId)) {
                    cancelled++;
                }
            } catch (RuntimeException exception) {
                log.warn("Could not cancel overdue order {}; next sweep retries", orderId, exception);
            }
        }
        if (cancelled > 0) {
            log.info("Cancelled {} checkouts that took too long", cancelled);
        }
        return cancelled;
    }
}
