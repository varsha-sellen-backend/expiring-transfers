package com.varshasellen.transfers.service;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

@Component
public class TransferMetrics {

    private final Counter created;
    private final Counter expired;
    private final Counter restored;
    private final Counter purged;

    public TransferMetrics(MeterRegistry registry) {
        this.created = registry.counter("transfers.created");
        this.expired = registry.counter("transfers.expired");
        this.restored = registry.counter("transfers.restored");
        this.purged = registry.counter("transfers.purged");
    }

    public void created() {
        created.increment();
    }

    public void expired(int count) {
        expired.increment(count);
    }

    public void restored() {
        restored.increment();
    }

    public void purged(int count) {
        purged.increment(count);
    }
}
