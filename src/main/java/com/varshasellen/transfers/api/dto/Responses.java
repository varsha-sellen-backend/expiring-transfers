package com.varshasellen.transfers.api.dto;

import com.varshasellen.transfers.domain.Transfer;
import com.varshasellen.transfers.domain.TransferFile;
import com.varshasellen.transfers.domain.TransferStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Response bodies. Grouped in one file because each is a plain record. */
public final class Responses {

    private Responses() {
    }

    /** The only response that ever contains the raw tokens. */
    public record CreatedTransfer(
            UUID transferId,
            String shareToken,
            String ownerToken,
            TransferStatus status,
            Instant expiresAt,
            List<UploadInstruction> uploads) {

        /**
         * Spring MVC logs response bodies with toString() at DEBUG/TRACE. The default record
         * toString would print both tokens, so they are masked here.
         */
        @Override
        public String toString() {
            return "CreatedTransfer[transferId=" + transferId + ", shareToken=***, ownerToken=***, status="
                    + status + ", expiresAt=" + expiresAt + ", uploads=" + uploads.size() + "]";
        }
    }

    public record UploadInstruction(UUID fileId, String name, long sizeBytes, String uploadUrl, Instant urlExpiresAt) {
    }

    public record TransferView(
            UUID transferId,
            TransferStatus status,
            Instant expiresAt,
            Integer downloadLimit,
            int downloadCount,
            List<FileView> files) {

        public static TransferView of(Transfer t) {
            return new TransferView(t.getId(), t.getStatus(), t.getExpiresAt(), t.getDownloadLimit(),
                    t.getDownloadCount(), t.getFiles().stream().map(FileView::of).toList());
        }
    }

    public record FileView(UUID fileId, String name, long sizeBytes, boolean uploaded) {

        static FileView of(TransferFile f) {
            return new FileView(f.getId(), f.getFileName(), f.getSizeBytes(), f.isUploaded());
        }
    }

    public record Download(UUID transferId, int downloadCount, Integer downloadLimit, List<DownloadLink> files) {
    }

    public record DownloadLink(UUID fileId, String name, long sizeBytes, String downloadUrl, Instant urlExpiresAt) {
    }
}
