package com.varshasellen.transfers.config;

import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ClockConfig {

    /** Every time-dependent decision reads this clock, so tests can move time forward. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}
