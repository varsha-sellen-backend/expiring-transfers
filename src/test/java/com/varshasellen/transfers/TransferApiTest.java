package com.varshasellen.transfers;

import static org.assertj.core.api.Assertions.assertThat;

import com.varshasellen.transfers.storage.FileStorage;
import com.varshasellen.transfers.support.IntegrationTestBase;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** One nested class per acceptance criterion in specs/expiring-transfers.md. */
class TransferApiTest extends IntegrationTestBase {

    private static final long GB = 1024L * 1024 * 1024;

    @Autowired
    private FileStorage storage;

    @Nested
    class AC1_Create {

        @Test
        void returns201WithBothTokensAndUploadUrlsValidFor15Minutes() {
            double createdBefore = counter("transfers.created");

            ResponseEntity<Map<String, Object>> response =
                    postCreate(Map.of("files", List.of(file("a.txt", 5), file("b.txt", 5))));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
            assertThat(response.getHeaders().getLocation()).isNotNull();
            Map<String, Object> body = response.getBody();
            assertThat(body.get("shareToken")).isNotNull().isNotEqualTo(body.get("ownerToken"));
            assertThat(body.get("ownerToken")).isNotNull();
            assertThat(body).containsEntry("status", "PENDING_UPLOAD");
            assertThat(Instant.parse((String) body.get("expiresAt"))).isEqualTo(T0.plus(Duration.ofDays(7)));

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> uploads = (List<Map<String, Object>>) body.get("uploads");
            assertThat(uploads).hasSize(2);
            for (Map<String, Object> upload : uploads) {
                assertThat((String) upload.get("uploadUrl")).contains("X-Amz-Expires=900");
                assertThat(Instant.parse((String) upload.get("urlExpiresAt"))).isEqualTo(T0.plus(Duration.ofMinutes(15)));
            }
            assertThat(counter("transfers.created")).isEqualTo(createdBefore + 1);
        }

        @Test
        void ownerCanChooseExpiryBetween1And30Days() {
            Created created = create(Map.of("files", List.of(file("a.txt", 5)), "expiresInDays", 30));
            assertThat(Instant.parse((String) get(created).getBody().get("expiresAt")))
                    .isEqualTo(T0.plus(Duration.ofDays(30)));

            assertThat(postCreate(Map.of("files", List.of(file("a.txt", 5)), "expiresInDays", 31)).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }

        @Test
        void rejectsMoreThan20Files() {
            List<Map<String, Object>> files = java.util.stream.IntStream.rangeClosed(1, 21)
                    .mapToObj(i -> file("f" + i + ".txt", 1))
                    .toList();
            ResponseEntity<Map<String, Object>> response = postCreate(Map.of("files", files));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(fields(response)).contains("files");
        }
    }

    @Nested
    class AC2_SizeLimit {

        @Test
        void declaredTotalOver2GbReturns400ProblemListingTheField() {
            ResponseEntity<Map<String, Object>> response =
                    postCreate(Map.of("files", List.of(file("big1.bin", GB), file("big2.bin", GB + 1))));

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_PROBLEM_JSON);
            assertThat(response.getBody()).containsEntry("type", "validation-error");
            assertThat(fields(response)).containsExactly("files");
        }

        @Test
        void exactly2GbIsAccepted() {
            assertThat(postCreate(Map.of("files", List.of(file("a.bin", GB), file("b.bin", GB)))).getStatusCode())
                    .isEqualTo(HttpStatus.CREATED);
        }

        @Test
        void hugeSizesCannotOverflowTheTotal() {
            ResponseEntity<Map<String, Object>> response = postCreate(Map.of("files",
                    List.of(file("a.bin", Long.MAX_VALUE), file("b.bin", Long.MAX_VALUE))));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        }
    }

    @Nested
    class AC3_Activation {

        @Test
        void becomesActiveOnlyWhenEveryFileIsConfirmed() {
            Created created = create(Map.of("files", List.of(file("a.txt", 5), file("b.txt", 5))));

            upload(created.uploadUrl(0), "hello");
            assertThat(complete(created, created.fileId(0)).getBody()).containsEntry("status", "PENDING_UPLOAD");

            ResponseEntity<Map<String, Object>> notUploaded = complete(created, created.fileId(1));
            assertThat(notUploaded.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(notUploaded.getBody()).containsEntry("type", "upload-missing");

            assertThat(download(created.shareToken()).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

            upload(created.uploadUrl(1), "world");
            assertThat(complete(created, created.fileId(1)).getBody()).containsEntry("status", "ACTIVE");
        }

        @Test
        void rejectsAnUploadWhoseSizeDiffersFromTheDeclaredSize() {
            Created created = create(Map.of("files", List.of(file("a.txt", 5))));
            upload(created.uploadUrl(0), "hi");

            ResponseEntity<Map<String, Object>> response = complete(created, created.fileId(0));
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getBody()).containsEntry("type", "upload-size-mismatch");
        }

        @Test
        void confirmingTwiceIsHarmless() {
            Created created = createActive(null);
            assertThat(complete(created, created.fileId(0)).getBody()).containsEntry("status", "ACTIVE");
        }

        @Test
        void wrongOwnerTokenLooksLikeAMissingTransfer() {
            Created created = create(Map.of("files", List.of(file("a.txt", 5))));
            Created forged = new Created(created.transferId(), created.shareToken(), "not-the-token", created.uploads());
            assertThat(complete(forged, created.fileId(0)).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Nested
    class AC4_Download {

        @Test
        void returnsDownloadUrlsValidFor5MinutesAndCountsOneDownload() {
            Created created = createActive(null);

            ResponseEntity<Map<String, Object>> response = download(created.shareToken());

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).containsEntry("downloadCount", 1);
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> files = (List<Map<String, Object>>) response.getBody().get("files");
            assertThat(files).hasSize(2);
            String url = (String) files.get(0).get("downloadUrl");
            assertThat(url).contains("X-Amz-Expires=300");
            assertThat(Instant.parse((String) files.get(0).get("urlExpiresAt"))).isEqualTo(T0.plus(Duration.ofMinutes(5)));
            assertThat(fetch(url)).isEqualTo("hello");

            assertThat(get(created).getBody()).containsEntry("downloadCount", 1);
        }

        @Test
        void unknownShareTokenReturns404() {
            assertThat(download("no-such-token").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
    }

    @Nested
    class AC5_DownloadLimit {

        @Test
        void downloadAfterTheLimitReturns410() {
            Created created = createActive(1);
            assertThat(download(created.shareToken()).getStatusCode()).isEqualTo(HttpStatus.OK);

            ResponseEntity<Map<String, Object>> response = download(created.shareToken());

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GONE);
            assertThat(response.getBody()).containsEntry("type", "download-limit-reached");
            assertThat(get(created).getBody()).containsEntry("downloadCount", 1);
        }
    }

    @Nested
    class AC6_DownloadAfterExpiry {

        @Test
        void returns410AndSaysItCanBeRestored() {
            Created created = createActive(null);
            clock.advance(Duration.ofDays(7)); // exactly at expiry: no longer valid

            ResponseEntity<Map<String, Object>> response = download(created.shareToken());

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GONE);
            assertThat(response.getBody()).containsEntry("type", "transfer-expired").containsEntry("restorable", true);
        }

        @Test
        void saysItCannotBeRestoredAfterTheGraceWindow() {
            Created created = createActive(null);
            clock.advance(Duration.ofDays(7 + 14));

            ResponseEntity<Map<String, Object>> response = download(created.shareToken());

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.GONE);
            assertThat(response.getBody()).containsEntry("type", "transfer-expired").containsEntry("restorable", false);
        }
    }

    @Nested
    class AC7_Restore {

        @Test
        void restoresWithinGraceWindowFor7MoreDaysKeepingTheDownloadCount() {
            Created created = createActive(null);
            download(created.shareToken());
            double restoredBefore = counter("transfers.restored");

            clock.advance(Duration.ofDays(8));
            jobs.expireDue();
            assertThat(get(created).getBody()).containsEntry("status", "EXPIRED");

            ResponseEntity<Map<String, Object>> response = restore(created);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).containsEntry("status", "ACTIVE").containsEntry("downloadCount", 1);
            assertThat(Instant.parse((String) response.getBody().get("expiresAt")))
                    .isEqualTo(T0.plus(Duration.ofDays(8 + 7)));
            assertThat(download(created.shareToken()).getBody()).containsEntry("downloadCount", 2);
            assertThat(counter("transfers.restored")).isEqualTo(restoredBefore + 1);
        }

        @Test
        void restoringATransferThatHasNotExpiredReturns409() {
            Created created = createActive(null);
            ResponseEntity<Map<String, Object>> response = restore(created);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getBody()).containsEntry("type", "transfer-not-expired");
        }
    }

    @Nested
    class AC8_AfterGraceWindow {

        @Test
        void restoreReturns409AndThePurgeJobDeletesTheFiles() {
            Created created = createActive(null);
            double purgedBefore = counter("transfers.purged");
            clock.advance(Duration.ofDays(7 + 14));

            ResponseEntity<Map<String, Object>> response = restore(created);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
            assertThat(response.getBody()).containsEntry("type", "transfer-purged");

            jobs.expireDue();
            jobs.purgeDue();

            assertThat(get(created).getBody()).containsEntry("status", "PURGED");
            String key = "transfers/" + created.transferId() + "/" + created.fileId(0);
            assertThat(storage.objectSize(key)).isEmpty();
            assertThat(counter("transfers.purged")).isGreaterThan(purgedBefore);
            assertThat(restore(created).getBody()).containsEntry("type", "transfer-purged");
        }

        @Test
        void filesAreKeptDuringTheGraceWindow() {
            Created created = createActive(null);
            clock.advance(Duration.ofDays(7 + 13));

            jobs.expireDue();
            jobs.purgeDue();

            assertThat(get(created).getBody()).containsEntry("status", "EXPIRED");
            String key = "transfers/" + created.transferId() + "/" + created.fileId(0);
            assertThat(storage.objectSize(key)).hasValue(5);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<String> fields(ResponseEntity<Map<String, Object>> response) {
        List<Map<String, Object>> errors = (List<Map<String, Object>>) response.getBody().get("errors");
        return errors.stream().map(e -> (String) e.get("field")).toList();
    }
}
