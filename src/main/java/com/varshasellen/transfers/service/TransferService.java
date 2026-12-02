package com.varshasellen.transfers.service;

import com.varshasellen.transfers.api.ApiException;
import com.varshasellen.transfers.api.InvalidRequestException;
import com.varshasellen.transfers.api.dto.CreateTransferRequest;
import com.varshasellen.transfers.api.dto.Responses.CreatedTransfer;
import com.varshasellen.transfers.api.dto.Responses.Download;
import com.varshasellen.transfers.api.dto.Responses.DownloadLink;
import com.varshasellen.transfers.api.dto.Responses.TransferView;
import com.varshasellen.transfers.api.dto.Responses.UploadInstruction;
import com.varshasellen.transfers.config.TransferProperties;
import com.varshasellen.transfers.domain.Transfer;
import com.varshasellen.transfers.domain.TransferFile;
import com.varshasellen.transfers.domain.TransferRepository;
import com.varshasellen.transfers.domain.TransferStatus;
import com.varshasellen.transfers.storage.FileStorage;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TransferService {

    private final TransferRepository repository;
    private final FileStorage storage;
    private final Tokens tokens;
    private final TransferMetrics metrics;
    private final TransferProperties props;
    private final Clock clock;

    public TransferService(TransferRepository repository, FileStorage storage, Tokens tokens,
                           TransferMetrics metrics, TransferProperties props, Clock clock) {
        this.repository = repository;
        this.storage = storage;
        this.tokens = tokens;
        this.metrics = metrics;
        this.props = props;
        this.clock = clock;
    }

    @Transactional
    public CreatedTransfer create(CreateTransferRequest request) {
        checkTotalSize(request.files());

        Instant now = clock.instant();
        Duration lifetime = request.expiresInDays() == null
                ? props.defaultExpiry()
                : Duration.ofDays(request.expiresInDays());
        String shareToken = tokens.newToken();
        String ownerToken = tokens.newToken();

        Transfer transfer = new Transfer(UUID.randomUUID(), Tokens.hash(shareToken), Tokens.hash(ownerToken),
                now, now.plus(lifetime), request.downloadLimit());
        List<UploadInstruction> uploads = new ArrayList<>();
        for (CreateTransferRequest.FileSpec spec : request.files()) {
            TransferFile file = transfer.addFile(spec.name(), spec.sizeBytes(), spec.contentType());
            uploads.add(new UploadInstruction(file.getId(), file.getFileName(), file.getSizeBytes(),
                    storage.presignUpload(file.getStorageKey(), props.uploadUrlTtl()).toString(),
                    now.plus(props.uploadUrlTtl())));
        }
        repository.save(transfer);
        metrics.created();

        return new CreatedTransfer(transfer.getId(), shareToken, ownerToken, transfer.getStatus(),
                transfer.getExpiresAt(), uploads);
    }

    /**
     * Confirms one upload by checking the object really exists with the declared size.
     * Idempotent, and the transfer turns ACTIVE when the last file is confirmed.
     */
    @Transactional
    public TransferView completeUpload(UUID transferId, UUID fileId, String ownerToken) {
        Transfer transfer = lockForOwner(transferId, ownerToken);
        Instant now = clock.instant();
        if (transfer.isExpiredAt(now)) {
            throw ApiException.transferExpired(transfer.isRestorableAt(now, props.graceWindow()));
        }
        TransferFile file = transfer.file(fileId).orElseThrow(ApiException::fileNotFound);
        if (!file.isUploaded()) {
            OptionalLong actual = storage.objectSize(file.getStorageKey());
            if (actual.isEmpty()) {
                throw ApiException.uploadMissing();
            }
            if (actual.getAsLong() != file.getSizeBytes()) {
                throw ApiException.uploadSizeMismatch(file.getSizeBytes(), actual.getAsLong());
            }
            file.markUploaded();
        }
        if (transfer.getStatus() == TransferStatus.PENDING_UPLOAD && transfer.allFilesUploaded()) {
            transfer.transitionTo(TransferStatus.ACTIVE);
        }
        return TransferView.of(transfer);
    }

    @Transactional(readOnly = true)
    public TransferView get(UUID transferId, String ownerToken) {
        Transfer transfer = repository.findById(transferId)
                .filter(t -> Tokens.matches(ownerToken, t.getOwnerTokenHash()))
                .orElseThrow(ApiException::transferNotFound);
        return TransferView.of(transfer);
    }

    /** One call is one download: it counts once and returns short-lived links for every file. */
    @Transactional
    public Download download(String shareToken) {
        Transfer transfer = repository.findByShareTokenHashForUpdate(Tokens.hash(shareToken))
                .orElseThrow(ApiException::transferNotFound);
        Instant now = clock.instant();
        if (transfer.isExpiredAt(now)) {
            throw ApiException.transferExpired(transfer.isRestorableAt(now, props.graceWindow()));
        }
        if (transfer.getStatus() != TransferStatus.ACTIVE) {
            throw ApiException.transferNotReady();
        }
        if (transfer.isDownloadLimitReached()) {
            throw ApiException.downloadLimitReached(transfer.getDownloadLimit());
        }
        transfer.recordDownload();

        Instant urlExpiresAt = now.plus(props.downloadUrlTtl());
        List<DownloadLink> links = transfer.getFiles().stream()
                .map(f -> new DownloadLink(f.getId(), f.getFileName(), f.getSizeBytes(),
                        storage.presignDownload(f.getStorageKey(), f.getFileName(), f.getContentType(),
                                props.downloadUrlTtl()).toString(),
                        urlExpiresAt))
                .toList();
        return new Download(transfer.getId(), transfer.getDownloadCount(), transfer.getDownloadLimit(), links);
    }

    @Transactional
    public TransferView restore(UUID transferId, String ownerToken) {
        Transfer transfer = lockForOwner(transferId, ownerToken);
        Instant now = clock.instant();
        if (transfer.isPastGraceWindow(now, props.graceWindow())) {
            throw ApiException.transferPurged();
        }
        if (!transfer.isExpiredAt(now)) {
            throw ApiException.transferNotExpired();
        }
        if (!transfer.allFilesUploaded()) {
            throw ApiException.transferNotReady();
        }
        transfer.restore(now, props.restoreExtension());
        metrics.restored();
        return TransferView.of(transfer);
    }

    private Transfer lockForOwner(UUID transferId, String ownerToken) {
        // Same 404 for "no such id" and "wrong token", so ids cannot be probed.
        return repository.findByIdForUpdate(transferId)
                .filter(t -> Tokens.matches(ownerToken, t.getOwnerTokenHash()))
                .orElseThrow(ApiException::transferNotFound);
    }

    private void checkTotalSize(List<CreateTransferRequest.FileSpec> files) {
        long max = props.maxTotalBytes();
        long total = 0;
        for (CreateTransferRequest.FileSpec file : files) {
            // Checked per step, so twenty huge values cannot overflow the sum.
            if (file.sizeBytes() > max - total) {
                throw new InvalidRequestException("files",
                        "declared total size must be at most " + max + " bytes (2 GB)");
            }
            total += file.sizeBytes();
        }
    }
}
