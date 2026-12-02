# expiring-transfers

Share files through a link that expires. If a link expires too soon, the owner can bring it back within a 14 day grace window. After that, a purge job deletes the files.

Spring Boot 3, Java 21, PostgreSQL, S3 (MinIO locally). The spec it was built from: [specs/expiring-transfers.md](specs/expiring-transfers.md).

## How it works

```mermaid
flowchart LR
    C[Client] -- "1. create (file list)" --> API[Spring Boot API]
    API -- "tokens + presigned PUT URLs" --> C
    C -- "2. upload bytes directly" --> S3[(S3 / MinIO)]
    C -- "3. confirm each file" --> API
    API -- "HEAD object, check size" --> S3
    R[Recipient] -- "4. download (X-Share-Token)" --> API
    API -- "presigned GET URLs, 5 min" --> R
    R -- "fetch bytes" --> S3
    API <--> DB[(PostgreSQL)]
    J[Expiry and purge jobs<br/>any number of instances] --> DB
    J -- "delete after grace window" --> S3
```

File bytes never pass through the service. It hands out presigned URLs and keeps the state.

```
PENDING_UPLOAD --all files confirmed--> ACTIVE --expiry--> EXPIRED --grace window over--> PURGED
PENDING_UPLOAD --expiry--> EXPIRED                          EXPIRED --owner restores--> ACTIVE
```

## Design decisions

| Decision | Why |
|---|---|
| Expiry and purge jobs claim rows with `SELECT ... FOR UPDATE SKIP LOCKED`, in batches, one transaction per batch | Any number of instances can run the jobs at the same time and each transfer is still handled exactly once. No leader election, no distributed lock. If an instance crashes, its transaction rolls back and the rows become available again. Tested with two concurrent runs over 250 transfers. |
| Expiry is checked against `expiresAt` on every request, not only by the job | A late or stopped job never makes a link live longer than promised. |
| Status changes only through `Transfer.transitionTo`, backed by an explicit transition table | Illegal changes (for example PURGED to ACTIVE) throw, and the table is tested exhaustively. |
| Tokens are 256 random bits and only their SHA-256 hashes are stored | A database leak does not leak working links. Comparison is constant time. |
| Tokens travel only in headers (`X-Share-Token`, `X-Owner-Token`), never in URLs | URLs end up in access logs, proxy logs and browser history. A share link carries the token after `#`, which browsers never send to servers. The response DTO masks tokens in `toString()` because Spring logs response bodies at DEBUG. A test runs the full flow at TRACE level and checks the tokens never appear in the output. |
| Upload confirmation checks the object's real size in storage | A client cannot activate a transfer by confirming files it never uploaded. |
| Download takes a row lock on the transfer | Two simultaneous downloads cannot both get under the download limit. |
| Restoring keeps the download count | The limit protects the sender, so a restore should not reset it. |
| `java.time.Clock` is injected everywhere | Tests move time forward instead of sleeping. |
| All errors are RFC 7807 `application/problem+json` with a stable `type` | Clients branch on `type` (`transfer-expired`, `download-limit-reached`, `transfer-purged`, ...), not on message text. Expired responses also say whether the transfer can still be restored. |

## API

| Method and path | Auth | Result |
|---|---|---|
| `POST /api/transfers` | none | 201, `shareToken`, `ownerToken`, presigned upload URLs (15 min) |
| `POST /api/transfers/{id}/files/{fileId}/complete` | `X-Owner-Token` | Confirms an upload. The transfer turns ACTIVE when the last file is confirmed |
| `GET /api/transfers/{id}` | `X-Owner-Token` | Status, expiry, download count |
| `POST /api/transfers/{id}/restore` | `X-Owner-Token` | EXPIRED to ACTIVE with 7 more days, inside the grace window |
| `POST /api/downloads` | `X-Share-Token` | Counts one download, returns presigned download URLs (5 min) |

Limits: 1 to 20 files, at most 2 GB declared in total, expiry 1 to 30 days (default 7), optional download limit 1 to 100.

Metrics at `/actuator/metrics`: `transfers.created`, `transfers.expired`, `transfers.restored`, `transfers.purged`.

## Run it

Requires Java 21, Maven and Docker.

```bash
docker compose up -d          # Postgres on 5432, MinIO on 9000
mvn spring-boot:run
```

```bash
curl -s -X POST localhost:8080/api/transfers -H 'Content-Type: application/json' \
  -d '{"files":[{"name":"hello.txt","sizeBytes":5,"contentType":"text/plain"}]}'
```

## Tests

```bash
mvn verify
```

The integration tests start real PostgreSQL and MinIO containers with Testcontainers, upload and download real bytes through the presigned URLs, and cover every acceptance criterion in the spec (one nested test class per criterion in `TransferApiTest`).

## Benchmark

`bench/transfers.js` (k6) runs two scenarios for 60 seconds each: creating transfers and requesting downloads.

```bash
k6 run bench/transfers.js
```

Results on a MacBook Air (M-series), app and containers on the same machine:

| Scenario | Target rate | Throughput | p95 latency | Errors |
|---|---|---|---|---|
| Create transfer (2 files) | 200 req/s | _to fill in_ | _to fill in_ | _to fill in_ |
| Request download | 400 req/s | _to fill in_ | _to fill in_ | _to fill in_ |

The download scenario sends every request to the same transfer, so it also measures contention on that transfer's row lock. This is the worst case, not the typical one.

## Not in scope

Previews, user accounts, a web UI, virus scanning, payments.
