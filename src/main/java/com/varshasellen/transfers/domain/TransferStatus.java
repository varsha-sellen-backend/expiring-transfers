package com.varshasellen.transfers.domain;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Transfer lifecycle. Every status change goes through {@link #canTransitionTo}.
 *
 * <pre>
 * PENDING_UPLOAD --all files confirmed--> ACTIVE --expiry--> EXPIRED --grace over--> PURGED
 *        |                                                   |
 *        +--------------------expiry------------------------>+
 *                                        EXPIRED --owner restore--> ACTIVE
 * </pre>
 */
public enum TransferStatus {
    PENDING_UPLOAD,
    ACTIVE,
    EXPIRED,
    PURGED;

    private static final Map<TransferStatus, Set<TransferStatus>> ALLOWED = Map.of(
            PENDING_UPLOAD, EnumSet.of(ACTIVE, EXPIRED),
            ACTIVE, EnumSet.of(EXPIRED),
            EXPIRED, EnumSet.of(ACTIVE, PURGED),
            PURGED, EnumSet.noneOf(TransferStatus.class));

    public boolean canTransitionTo(TransferStatus next) {
        return ALLOWED.get(this).contains(next);
    }
}
