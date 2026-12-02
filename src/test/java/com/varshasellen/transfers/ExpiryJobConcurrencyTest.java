package com.varshasellen.transfers;

import static org.assertj.core.api.Assertions.assertThat;

import com.varshasellen.transfers.api.dto.CreateTransferRequest;
import com.varshasellen.transfers.api.dto.CreateTransferRequest.FileSpec;
import com.varshasellen.transfers.jobs.TransferLifecycleJobs;
import com.varshasellen.transfers.service.TransferService;
import com.varshasellen.transfers.support.IntegrationTestBase;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * AC9: two instances run the expiry job at the same moment. Simulated with two threads sharing one
 * database, which is what matters: the guarantee comes from row locks in Postgres, not from the JVM.
 * A small batch size forces many interleaved batches.
 */
@TestPropertySource(properties = "transfers.jobs.batch-size=10")
class ExpiryJobConcurrencyTest extends IntegrationTestBase {

    private static final int TRANSFERS = 250;

    @Autowired
    private TransferService service;

    @Autowired
    private TransferLifecycleJobs lifecycleJobs;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void twoConcurrentRunsExpireEachTransferExactlyOnce() throws Exception {
        jdbc.update("delete from transfers");
        for (int i = 0; i < TRANSFERS; i++) {
            service.create(new CreateTransferRequest(List.of(new FileSpec("f" + i + ".txt", 10, "text/plain")), null, null));
        }
        clock.advance(Duration.ofDays(8));
        double expiredBefore = counter("transfers.expired");

        CountDownLatch start = new CountDownLatch(1);
        Callable<Integer> instance = () -> {
            start.await();
            return lifecycleJobs.expireDue();
        };
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Integer> first = pool.submit(instance);
            Future<Integer> second = pool.submit(instance);
            start.countDown();

            int expiredByFirst = first.get(60, TimeUnit.SECONDS);
            int expiredBySecond = second.get(60, TimeUnit.SECONDS);

            assertThat(expiredByFirst + expiredBySecond).isEqualTo(TRANSFERS);
        } finally {
            pool.shutdownNow();
        }

        assertThat(counter("transfers.expired") - expiredBefore).isEqualTo(TRANSFERS);
        assertThat(jdbc.queryForObject("select count(*) from transfers where status = 'EXPIRED'", Integer.class))
                .isEqualTo(TRANSFERS);
        assertThat(lifecycleJobs.expireDue()).isZero();
    }
}
