package com.varshasellen.transfers.jobs;

import com.varshasellen.transfers.config.TransferProperties;
import com.varshasellen.transfers.domain.Transfer;
import com.varshasellen.transfers.domain.TransferFile;
import com.varshasellen.transfers.domain.TransferRepository;
import com.varshasellen.transfers.domain.TransferStatus;
import com.varshasellen.transfers.service.TransferMetrics;
import com.varshasellen.transfers.storage.FileStorage;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expiry and purge, safe to run on any number of instances at once.
 *
 * <p>Each batch runs in its own transaction and claims rows with {@code FOR UPDATE SKIP LOCKED}.
 * A row is claimed by exactly one instance; the others skip it and take the next rows. When the
 * claiming transaction commits, the row no longer matches the "due" query, so nobody claims it again.
 * No leader election, no distributed lock, nothing to clean up after a crash: a crashed instance's
 * transaction rolls back and its rows become claimable again.
 */
@Service
public class TransferLifecycleJobs {

    private static final Logger log = LoggerFactory.getLogger(TransferLifecycleJobs.class);

    private final TransferRepository repository;
    private final FileStorage storage;
    private final TransferMetrics metrics;
    private final TransferProperties props;
    private final Clock clock;
    private final TransactionTemplate tx;

    public TransferLifecycleJobs(TransferRepository repository, FileStorage storage, TransferMetrics metrics,
                                 TransferProperties props, Clock clock, PlatformTransactionManager txManager) {
        this.repository = repository;
        this.storage = storage;
        this.metrics = metrics;
        this.props = props;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    /** @return how many transfers this caller expired */
    public int expireDue() {
        int total = 0;
        int batch;
        do {
            batch = runInTx(this::expireBatch);
            metrics.expired(batch); // counted after commit, so a rolled-back batch is never counted
            total += batch;
        } while (batch == props.jobs().batchSize());
        if (total > 0) {
            log.info("Expired {} transfers", total);
        }
        return total;
    }

    /** @return how many transfers this caller purged */
    public int purgeDue() {
        int total = 0;
        int batch;
        do {
            batch = runInTx(this::purgeBatch);
            metrics.purged(batch);
            total += batch;
        } while (batch == props.jobs().batchSize());
        if (total > 0) {
            log.info("Purged {} transfers", total);
        }
        return total;
    }

    private int expireBatch() {
        Instant now = clock.instant();
        List<UUID> ids = repository.lockIdsDueForExpiry(now, props.jobs().batchSize());
        if (ids.isEmpty()) {
            return 0;
        }
        List<Transfer> transfers = repository.findAllById(ids);
        transfers.forEach(t -> t.transitionTo(TransferStatus.EXPIRED));
        return transfers.size();
    }

    private int purgeBatch() {
        Instant cutoff = clock.instant().minus(props.graceWindow());
        List<UUID> ids = repository.lockIdsDueForPurge(cutoff, props.jobs().batchSize());
        if (ids.isEmpty()) {
            return 0;
        }
        List<Transfer> transfers = repository.findAllById(ids);
        List<String> keys = transfers.stream()
                .flatMap(t -> t.getFiles().stream())
                .map(TransferFile::getStorageKey)
                .toList();
        // Delete first: if storage fails the transaction rolls back and the batch is retried next run.
        storage.delete(keys);
        transfers.forEach(t -> t.transitionTo(TransferStatus.PURGED));
        return transfers.size();
    }

    private int runInTx(java.util.function.IntSupplier work) {
        Integer result = tx.execute(status -> work.getAsInt());
        return result == null ? 0 : result;
    }
}
