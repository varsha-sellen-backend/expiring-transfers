# Spec: Expiring file transfers

## Goal
Share files through a link that expires. Expired transfers can be recovered by the owner within a grace window.

## Rules
- A transfer has 1 to 20 files and a declared total size of at most 2 GB.
- Creation returns a shareToken (for recipients) and an ownerToken (for management).
- Default expiry is 7 days, the owner can choose 1 to 30 days. Optional download limit of 1 to 100.
- Status: PENDING_UPLOAD, ACTIVE, EXPIRED, PURGED.
- Expired transfers keep their files for a 14 day grace window. The owner can restore them.
- After the grace window a purge job deletes the files and the transfer becomes PURGED.

## Acceptance criteria
1. Creating a transfer with 2 files returns 201, both tokens, and presigned upload URLs valid for 15 minutes.
2. A declared total over 2 GB returns 400 with an RFC 7807 body listing the invalid field.
3. A transfer becomes ACTIVE only after every file is confirmed uploaded.
4. A download before expiry returns a presigned download URL valid for 5 minutes and counts one download.
5. A download after the limit is reached returns 410, type "download-limit-reached".
6. A download after expiry returns 410, type "transfer-expired", and states whether it can be restored.
7. The owner restores an EXPIRED transfer within the grace window: it becomes ACTIVE with 7 more days, the download count is unchanged.
8. Restoring after the grace window returns 409, type "transfer-purged".
9. Two instances running the expiry job at the same time expire each transfer exactly once.
10. Tokens have at least 128 bits of randomness and are never written to logs.

## Design constraints
- Storage sits behind a FileStorage interface. The S3 implementation is the only one, tested against MinIO with Testcontainers.
- Status changes only through a state machine with explicit allowed transitions.
- Inject java.time.Clock so expiry is testable.
- Micrometer counters for created, expired, restored and purged transfers.

## Non-goals
Previews, user accounts, a web UI, virus scanning, payments.
