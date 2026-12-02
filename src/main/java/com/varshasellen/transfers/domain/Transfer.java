package com.varshasellen.transfers.domain;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Entity
@Table(name = "transfers")
public class Transfer {

    @Id
    private UUID id;

    @Column(name = "share_token_hash", nullable = false, unique = true, length = 64)
    private String shareTokenHash;

    @Column(name = "owner_token_hash", nullable = false, length = 64)
    private String ownerTokenHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TransferStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @Column(name = "download_limit")
    private Integer downloadLimit;

    @Column(name = "download_count", nullable = false)
    private int downloadCount;

    @Column(name = "total_size_bytes", nullable = false)
    private long totalSizeBytes;

    /** Wrapper type on purpose: a null version tells Spring Data the entity is new (persist, not merge). */
    @Version
    private Long version;

    @OneToMany(mappedBy = "transfer", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position")
    private List<TransferFile> files = new ArrayList<>();

    protected Transfer() {
        // for JPA
    }

    public Transfer(UUID id, String shareTokenHash, String ownerTokenHash, Instant createdAt,
                    Instant expiresAt, Integer downloadLimit) {
        this.id = id;
        this.shareTokenHash = shareTokenHash;
        this.ownerTokenHash = ownerTokenHash;
        this.status = TransferStatus.PENDING_UPLOAD;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.downloadLimit = downloadLimit;
    }

    public TransferFile addFile(String fileName, long sizeBytes, String contentType) {
        UUID fileId = UUID.randomUUID();
        String storageKey = "transfers/" + id + "/" + fileId;
        TransferFile file = new TransferFile(fileId, this, files.size(), fileName, sizeBytes, contentType, storageKey);
        files.add(file);
        totalSizeBytes += sizeBytes;
        return file;
    }

    /** The only way the status changes. */
    public void transitionTo(TransferStatus next) {
        if (!status.canTransitionTo(next)) {
            throw new IllegalTransitionException(status, next);
        }
        status = next;
    }

    /** Expired either by the job (status) or by time, so a late job never makes a link live longer. */
    public boolean isExpiredAt(Instant now) {
        return status == TransferStatus.EXPIRED
                || status == TransferStatus.PURGED
                || !now.isBefore(expiresAt);
    }

    public boolean isPastGraceWindow(Instant now, Duration graceWindow) {
        return status == TransferStatus.PURGED || !now.isBefore(expiresAt.plus(graceWindow));
    }

    public boolean isRestorableAt(Instant now, Duration graceWindow) {
        return isExpiredAt(now) && !isPastGraceWindow(now, graceWindow) && allFilesUploaded();
    }

    public boolean allFilesUploaded() {
        return !files.isEmpty() && files.stream().allMatch(TransferFile::isUploaded);
    }

    public boolean isDownloadLimitReached() {
        return downloadLimit != null && downloadCount >= downloadLimit;
    }

    public void recordDownload() {
        downloadCount++;
    }

    /** Restore keeps the download count: the limit protects the sender, a restore should not reset it. */
    public void restore(Instant now, Duration extension) {
        if (status == TransferStatus.EXPIRED) {
            transitionTo(TransferStatus.ACTIVE);
        }
        // An ACTIVE transfer past its expiry (job not run yet) only needs a new expiry.
        expiresAt = now.plus(extension);
    }

    public Optional<TransferFile> file(UUID fileId) {
        return files.stream().filter(f -> f.getId().equals(fileId)).findFirst();
    }

    public UUID getId() {
        return id;
    }

    public String getShareTokenHash() {
        return shareTokenHash;
    }

    public String getOwnerTokenHash() {
        return ownerTokenHash;
    }

    public TransferStatus getStatus() {
        return status;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public Integer getDownloadLimit() {
        return downloadLimit;
    }

    public int getDownloadCount() {
        return downloadCount;
    }

    public long getTotalSizeBytes() {
        return totalSizeBytes;
    }

    public List<TransferFile> getFiles() {
        return Collections.unmodifiableList(files);
    }

    /** Deliberately leaves out token hashes. */
    @Override
    public String toString() {
        return "Transfer[id=" + id + ", status=" + status + ", expiresAt=" + expiresAt + "]";
    }
}
