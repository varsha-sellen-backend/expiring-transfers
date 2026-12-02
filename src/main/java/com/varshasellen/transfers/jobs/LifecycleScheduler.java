package com.varshasellen.transfers.jobs;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "transfers.jobs.enabled", havingValue = "true", matchIfMissing = true)
public class LifecycleScheduler {

    private final TransferLifecycleJobs jobs;

    public LifecycleScheduler(TransferLifecycleJobs jobs) {
        this.jobs = jobs;
    }

    @Scheduled(fixedDelayString = "${transfers.jobs.expiry-interval}", initialDelayString = "PT10S")
    void expire() {
        jobs.expireDue();
    }

    @Scheduled(fixedDelayString = "${transfers.jobs.purge-interval}", initialDelayString = "PT30S")
    void purge() {
        jobs.purgeDue();
    }
}
