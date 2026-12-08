package com.ecommerce.ordermanagement.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Provides a UTC {@link Clock} so time-dependent code can be tested with a fixed clock. */
@Configuration(proxyBeanMethods = false)
public class ClockConfig {

    /**
     * System clock in UTC.
     *
     * @return the clock used for event timestamps
     */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
