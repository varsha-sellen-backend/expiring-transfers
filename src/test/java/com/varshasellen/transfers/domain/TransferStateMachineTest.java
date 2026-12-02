package com.varshasellen.transfers.domain;

import static com.varshasellen.transfers.domain.TransferStatus.ACTIVE;
import static com.varshasellen.transfers.domain.TransferStatus.EXPIRED;
import static com.varshasellen.transfers.domain.TransferStatus.PENDING_UPLOAD;
import static com.varshasellen.transfers.domain.TransferStatus.PURGED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.api.Test;

class TransferStateMachineTest {

    private static final Instant NOW = Instant.parse("2026-01-05T10:00:00Z");

    @ParameterizedTest
    @EnumSource(TransferStatus.class)
    void onlyTheDocumentedTransitionsAreAllowed(TransferStatus from) {
        Set<TransferStatus> expected = switch (from) {
            case PENDING_UPLOAD -> EnumSet.of(ACTIVE, EXPIRED);
            case ACTIVE -> EnumSet.of(EXPIRED);
            case EXPIRED -> EnumSet.of(ACTIVE, PURGED);
            case PURGED -> EnumSet.noneOf(TransferStatus.class);
        };
        for (TransferStatus to : TransferStatus.values()) {
            assertThat(from.canTransitionTo(to)).as(from + " -> " + to).isEqualTo(expected.contains(to));
        }
    }

    @Test
    void illegalTransitionIsRejected() {
        Transfer transfer = newTransfer();
        assertThatThrownBy(() -> transfer.transitionTo(PURGED)).isInstanceOf(IllegalTransitionException.class);
        assertThat(transfer.getStatus()).isEqualTo(PENDING_UPLOAD);
    }

    @Test
    void expiryIsDecidedByTimeEvenBeforeTheJobRuns() {
        Transfer transfer = newTransfer();
        assertThat(transfer.isExpiredAt(NOW.plus(Duration.ofDays(7)).minusMillis(1))).isFalse();
        assertThat(transfer.isExpiredAt(NOW.plus(Duration.ofDays(7)))).isTrue();
    }

    @Test
    void restoreKeepsDownloadCountAndExtendsExpiry() {
        Transfer transfer = newTransfer();
        transfer.addFile("a.txt", 5, "text/plain").markUploaded();
        transfer.transitionTo(ACTIVE);
        transfer.recordDownload();
        transfer.transitionTo(EXPIRED);

        Instant later = NOW.plus(Duration.ofDays(10));
        assertThat(transfer.isRestorableAt(later, Duration.ofDays(14))).isTrue();
        transfer.restore(later, Duration.ofDays(7));

        assertThat(transfer.getStatus()).isEqualTo(ACTIVE);
        assertThat(transfer.getDownloadCount()).isEqualTo(1);
        assertThat(transfer.getExpiresAt()).isEqualTo(later.plus(Duration.ofDays(7)));
    }

    private static Transfer newTransfer() {
        return new Transfer(UUID.randomUUID(), "share-hash", "owner-hash", NOW, NOW.plus(Duration.ofDays(7)), null);
    }
}
