package com.varshasellen.transfers.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    /** Row lock so two concurrent downloads cannot both slip under the download limit. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transfer t where t.shareTokenHash = :hash")
    Optional<Transfer> findByShareTokenHashForUpdate(@Param("hash") String hash);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from Transfer t where t.id = :id")
    Optional<Transfer> findByIdForUpdate(@Param("id") UUID id);

    /**
     * Claims a batch of transfers due for expiry. SKIP LOCKED means a second instance running
     * the same job at the same moment gets a different batch instead of the same rows.
     */
    @Query(value = """
            select id from transfers
            where status in ('PENDING_UPLOAD', 'ACTIVE') and expires_at <= :now
            order by expires_at
            limit :batchSize
            for update skip locked
            """, nativeQuery = true)
    List<UUID> lockIdsDueForExpiry(@Param("now") Instant now, @Param("batchSize") int batchSize);

    /** Same claiming pattern for transfers whose grace window has ended. */
    @Query(value = """
            select id from transfers
            where status = 'EXPIRED' and expires_at <= :cutoff
            order by expires_at
            limit :batchSize
            for update skip locked
            """, nativeQuery = true)
    List<UUID> lockIdsDueForPurge(@Param("cutoff") Instant cutoff, @Param("batchSize") int batchSize);
}
